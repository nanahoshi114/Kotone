package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.playback.PlayerClient
import com.nanahoshi.audioplayer.playback.SeekOrPlayResult
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.SubtitleOffsetKey
import com.nanahoshi.audioplayer.playback.matchesSubtitleText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Optional, single-query measurements for instrumentation. Never retains search text or paths. */
internal class SubtitleSearchProfile : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SubtitleSearchProfile>

    private var start = System.nanoTime()
    var catalogNs = 0L
    var metadataNs = 0L
    var validationNs = 0L
    var candidatesNs = 0L
    var assemblyNs = 0L
    var checkedTracks = 0
    var fallback = false

    fun lap(): Long {
        val now = System.nanoTime()
        val elapsed = now - start
        start = now
        return elapsed
    }
}

data class SubtitleLibraryHit(
    val contentKey: String,
    val workKey: String,
    val trackId: Long,
    val trackTitle: String,
    val workTitle: String?,
    val startMs: Long,
    val endMs: Long,
    val matchedText: String,
    val secondaryText: String?,
    val ordinal: Int = -1,
    val revision: String = "",
    val editScopeKey: String? = null,
    val matchedTranslation: Boolean = false,
)

internal fun Map<Long, FolderEntity>.lineage(folderId: Long?): List<FolderEntity> = buildList {
    var id = folderId
    val seen = mutableSetOf<Long>()
    while (id != null && seen.add(id)) {
        val folder = this@lineage[id] ?: break
        add(folder)
        id = folder.parentId
    }
}

private fun List<FolderEntity>.workRoot() = firstOrNull { it.asmrSourceId != null || it.biliBvid != null }

internal fun List<FolderEntity>.workTitle(): String? = (workRoot() ?: firstOrNull())?.name

/** Scope snapshots to one search. A later tap must use fresh visibility data. */
internal class SubtitleVisibility(private val hiddenTracks: suspend (Long) -> Set<Long>) {
    private val byRoot = mutableMapOf<Long, Set<Long>>()

    suspend fun allows(trackId: Long, lineage: List<FolderEntity>): Boolean {
        val rootId = lineage.workRoot()?.id ?: return true
        return trackId !in byRoot.getOrPut(rootId) { hiddenTracks(rootId) }
    }
}

class SubtitleSearchRepository(
    private val db: AppDatabase,
    private val subtitles: SubtitleSource,
    private val contentResolver: ContentIdentityResolver,
    private val player: PlayerClient,
    private val hiddenEntries: HiddenWorkEntriesRepository,
    pendingOffsets: () -> Map<SubtitleOffsetKey, Long> = { emptyMap() },
) {
    private val cache = SubtitleSearchCache(db, subtitles, pendingOffsets)
    private fun visibility() = SubtitleVisibility { hiddenEntries.snapshot(it).tracks }

    private suspend fun visibleNow(trackId: Long): Boolean = withContext(Dispatchers.IO) {
        val track = db.tracks().getById(trackId) ?: return@withContext false
        val folders = db.folders().all().associateBy { it.id }
        visibility().allows(track.id, folders.lineage(track.folderId))
    }

    suspend fun search(
        query: String, workFolderId: Long? = null, maxPerTrack: Int = 5, maxTotal: Int = 80,
    ): List<SubtitleLibraryHit> = withContext(Dispatchers.IO) {
        if (query.isBlank() || maxPerTrack <= 0 || maxTotal <= 0) return@withContext emptyList()
        val folders = db.folders().all().associateBy { it.id }
        val tracks = if (workFolderId == null) db.tracks().observeAll().first() else {
            folders.keys.filter { id -> folders.lineage(id).any { it.id == workFolderId } }
                .chunked(500).flatMap { db.tracks().inFolders(it) }
        }
        val identities = contentResolver.resolveTracks(tracks)
        val visibility = visibility()
        val visible = tracks.filter { it.id in identities && visibility.allows(it.id, folders.lineage(it.folderId)) }
        val profile = currentCoroutineContext()[SubtitleSearchProfile]
        profile?.let { it.catalogNs = it.lap() }
        val matches = cache.matches(visible, folders, identities, query, maxPerTrack, maxTotal)
        profile?.lap()
        val hits = mutableListOf<SubtitleLibraryHit>()
        assemble@ for (track in visible) {
            currentCoroutineContext().ensureActive()
            val identity = identities[track.id] ?: continue
            val lineage = folders.lineage(track.folderId)
            for ((ordinal, cue, revision, scope) in matches[track.id].orEmpty()) {
                val translated = !matchesSubtitleText(cue.text, query)
                hits += SubtitleLibraryHit(
                    identity.contentKey, identity.workKey, track.id, track.title,
                    lineage.workTitle(), cue.startMs, cue.endMs,
                    if (translated) cue.translation.orEmpty() else cue.text,
                    if (translated) cue.text else cue.translation,
                    ordinal, revision, scope, translated,
                )
                if (hits.size >= maxTotal) break@assemble
            }
        }
        profile?.let { it.assemblyNs = it.lap() }
        hits
    }

    /** False means the caller should report unavailability, not that a newer tap won. */
    suspend fun jumpToHit(hit: SubtitleLibraryHit): Boolean {
        val start = withContext(Dispatchers.IO) {
            val track = db.tracks().getById(hit.trackId) ?: return@withContext null
            val identity = contentResolver.resolveTracks(listOf(track))[track.id] ?: return@withContext null
            if (identity.contentKey != hit.contentKey || !visibleNow(track.id)) return@withContext null
            val loaded = cache.current(track) ?: return@withContext null
            if (loaded.baseDisplayRevision != hit.revision || loaded.editScopeKey != hit.editScopeKey) return@withContext null
            val cue = loaded.cues.getOrNull(loaded.displayOrdinals.indexOf(hit.ordinal)) ?: return@withContext null
            val original = if (hit.matchedTranslation) hit.secondaryText else hit.matchedText
            val translated = if (hit.matchedTranslation) hit.matchedText else hit.secondaryText
            cue.startMs.takeIf { cue.text == original && cue.translation == translated }
        } ?: return false
        val result = player.seekOrPlayAt(
            start,
            matches = { it.contentKey == hit.contentKey },
            allowed = { visibleNow(hit.trackId) },
        ) {
            storedIdentity(hit.contentKey, hit.workKey)?.let { contentResolver.playable(it) }
        }
        return result != SeekOrPlayResult.UNAVAILABLE
    }
}
