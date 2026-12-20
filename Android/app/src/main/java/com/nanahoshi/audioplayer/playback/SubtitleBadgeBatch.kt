package com.nanahoshi.audioplayer.playback

import androidx.core.net.toUri
import com.nanahoshi.audioplayer.data.JA_FILE_PREFIX
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.DownloadEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackIdentityHints
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.data.downloadLookupUrl
import com.nanahoshi.audioplayer.data.isJaSplitIdentity
import com.nanahoshi.audioplayer.data.jaPublishedSplitFile
import com.nanahoshi.audioplayer.data.whisperRemoteIdentity
import com.nanahoshi.audioplayer.japaneseasmr.jaAudioIdentity
import com.nanahoshi.audioplayer.japaneseasmr.jaIdentity
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

internal suspend fun badgeIdentityHints(
    tracks: List<TrackEntity>,
    lookup: suspend (List<Long>) -> List<TrackIdentityHints>,
): Map<Long, TrackIdentityHints?> = tracks.asSequence()
    .filter { it.source == TrackSource.ASMR || it.source == TrackSource.DLSITE || it.source == TrackSource.JAPANESE_ASMR }
    .map { it.id }.distinct().toList().chunked(500)
    .flatMap { lookup(it) }.groupBy { it.id }.mapValues { it.value.singleOrNull() }

// Mirror latestDoneFor{Track,Url,Path}: select the newest in each bucket BEFORE checking identity.
internal class DoneSubtitleJobs(jobs: List<WhisperJobEntity>) {
    private val ordered = jobs.sortedBy { it.id }
    private val tracks = ordered.associateBy { it.trackId }
    private val urls = ordered.associateBy { it.awaitRemoteUrl }
    private val paths = ordered.associateBy { it.localPath }
    val hasPaths = paths.keys.any { it != null }

    fun find(trackId: Long, key: String?, path: String?): WhisperJobEntity? =
        listOfNotNull(tracks[trackId], key?.let(urls::get), path?.let(paths::get))
            .filter { matchesGeneratedIdentity(key, it.awaitRemoteUrl) }.maxByOrNull { it.id }
}

/** Only valid for this scan. Null entries must not cause per-track database lookups. */
internal class SubtitlePaths(
    val downloads: Map<String?, DownloadEntity>,
    val posts: Map<String?, List<DownloadEntity>>,
    val files: Map<Pair<String, String>, String?>,
    private val splits: Map<Triple<String, String, String>, String?>,
) {
    fun splitPath(filesDir: File, identity: String): String? {
        val uri = identity.toUri()
        val key = Triple(
            uri.getQueryParameter("rj") ?: return null,
            uri.getQueryParameter("source") ?: return null,
            uri.getQueryParameter("version") ?: return null,
        )
        return jaPublishedSplitFile(filesDir, splits[key])?.takeIf { it.isFile && it.length() > 0 }?.path
    }
}

internal suspend fun SubtitleSource.generatedBadgeJobs(tracks: List<TrackEntity>): Map<Long, WhisperJobEntity> {
    if (tracks.isEmpty()) return emptyMap()
    val done = db.whisper().done()
    if (done.isEmpty()) return emptyMap()
    val jobs = DoneSubtitleJobs(done)
    val hints = badgeIdentityHints(tracks, db.queue()::identityHints)
    val media = tracks.map { it.id }.distinct().chunked(500)
        .flatMap { db.japaneseAsmr().mediaForTracks(it) }
        .groupBy { it.trackId }.mapValues { it.value.first() }
    val rows = tracks.map { track ->
        val ja = media[track.id]
        val row = subtitleQueueRow(track, ja?.takeIf { track.source == TrackSource.JAPANESE_ASMR }, hints[track.id])
        val identity = row.jaAudioIdentity() ?: ja?.let { jaIdentity(it.postId, it.mediaKey) }
        row to identity
    }
    val paths = if (!jobs.hasPaths) null else {
        val urls = rows.mapNotNull { (row, ja) -> if (ja == null) row.downloadLookupUrl() else null }.distinct()
        val identities = rows.mapNotNull { it.second }
        val posts = identities.mapNotNull { it.toUri().getQueryParameter("post") }.distinct()
        val files = if (identities.any { it.startsWith(JA_FILE_PREFIX) }) db.jaDownloads().storedEntries() else emptyList()
        val splits = if (identities.any { it.isJaSplitIdentity() }) db.jaChapterSplits().storedEntries() else emptyList()
        SubtitlePaths(
            urls.chunked(500).flatMap { db.downloads().latestForUrls(it) }.associateBy { it.remoteUrl },
            posts.chunked(500).flatMap { db.downloads().finishedForPosts(it) }.groupBy { it.workKey },
            files.associate { (it.rj to it.relativePath) to it.localPath },
            splits.associate { Triple(it.rj, it.sourceKey, it.contentVersion) to it.localPath },
        )
    }
    return buildMap {
        for ((row, identity) in rows) {
            currentCoroutineContext().ensureActive()
            val id = requireNotNull(row.trackId)
            val path = paths?.let { storedAudioPath(row, row.localUri, identity, it) }
            jobs.find(id, identity ?: row.whisperRemoteIdentity(), path)?.let { put(id, it) }
        }
    }
}
