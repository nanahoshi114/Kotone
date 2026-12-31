package com.nanahoshi.audioplayer.data

import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.core.net.toUri
import androidx.room.withTransaction
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.SubtitleSearchTrackEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.playback.LoadedSubtitles
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.SubtitleOffsetKey
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.buildSubtitleSearchIndex
import com.nanahoshi.audioplayer.playback.generatedBadgeJobs
import com.nanahoshi.audioplayer.playback.matchesSubtitleText
import com.nanahoshi.audioplayer.playback.offsetCues
import com.nanahoshi.audioplayer.playback.overlayBases
import com.nanahoshi.audioplayer.playback.subtitleQueueRow
import com.nanahoshi.audioplayer.playback.searchSubtitleCues
import com.nanahoshi.audioplayer.playback.subtitleFormatRank
import com.nanahoshi.audioplayer.playback.subtitleIndexKey
import com.nanahoshi.audioplayer.playback.withOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

internal data class LocalMatch(val ordinal: Int, val cue: SubtitleCue, val revision: String, val scope: String?)

/** The index is disposable. Never use the last successful projection after a failed read. */
internal class SubtitleSearchCache(
    private val db: AppDatabase,
    private val source: SubtitleSource,
    private val pending: () -> Map<SubtitleOffsetKey, Long>,
) {
    private val mutex = Mutex()
    private val dao = db.subtitleSearch()

    suspend fun current(track: TrackEntity): LoadedSubtitles? {
        val loaded = source.loadLocalProjection(track) ?: return null
        val key = loaded.offsetKey ?: return loaded
        val offset = pending().entries.firstOrNull {
            it.key.contentKey == key.contentKey && it.key.subtitleSourceKey == key.subtitleSourceKey
        }?.value
        return if (offset == null) loaded else loaded.withOffset(offset)
    }

    suspend fun matches(
        tracks: List<TrackEntity>,
        folders: Map<Long, FolderEntity>,
        identities: Map<Long, ContentIdentity>,
        query: String,
        limit: Int,
        total: Int,
    ): Map<Long, List<LocalMatch>> = matches(tracks, folders, identities, query, limit, total, resolve = null)

    internal suspend fun matches(
        tracks: List<TrackEntity>,
        folders: Map<Long, FolderEntity>,
        identities: Map<Long, ContentIdentity>,
        query: String,
        limit: Int,
        total: Int,
        resolve: ((TrackEntity) -> Boolean)?,
    ): Map<Long, List<LocalMatch>> = mutex.withLock {
        if (tracks.isEmpty()) return@withLock emptyMap()
        val profile = currentCoroutineContext()[SubtitleSearchProfile]
        try {
            indexed(tracks, folders, identities, query, limit, total, resolve)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            profile?.fallback = true
            // E.g. no space to publish derived rows. Keep search usable without the cache.
            val result = mutableMapOf<Long, List<LocalMatch>>()
            var remaining = total
            for (track in tracks) {
                currentCoroutineContext().ensureActive()
                if (resolve != null && !resolve(track)) continue
                val loaded = current(track) ?: continue
                val hits = searchSubtitleCues(loaded.cues, query).take(minOf(limit, remaining)).map {
                    LocalMatch(loaded.displayOrdinals[it.cueIndex], it.cue, loaded.baseDisplayRevision, loaded.editScopeKey)
                }
                result[track.id] = hits
                remaining -= hits.size
                if (remaining == 0) break
            }
            result
        }
    }

    private suspend fun indexed(
        tracks: List<TrackEntity>,
        folders: Map<Long, FolderEntity>,
        identities: Map<Long, ContentIdentity>,
        query: String,
        limit: Int,
        total: Int,
        resolve: ((TrackEntity) -> Boolean)?,
    ): Map<Long, List<LocalMatch>> {
        val profile = currentCoroutineContext()[SubtitleSearchProfile]
        val files = db.files().observeAll().first().associateBy { it.id }
        val root = source.context.filesDir
        val overlays = File(root, "subtitles").listFiles().orEmpty()
            .filter { it.name.startsWith("extra-") }.sortedBy { it.name }
            .groupBy { it.nameWithoutExtension.substringAfter("extra-").substringBefore('-') }
            .mapValues { (_, files) -> sha256Hex(files.joinToString { it.stamp() }) }
        val directories = mutableMapOf<File, String>()
        val library = files.values.filter { subtitleFormatRank(it.name) != null }
            .groupBy { folders.lineage(it.folderId).lastOrNull()?.id }
        val libraryStamps = mutableMapOf<Long?, String>()
        val offsets = db.history().allOffsets().associate {
            (it.contentKey to it.subtitleSourceKey) to it.offsetMs
        }.toMutableMap()
        pending().forEach { (key, value) -> offsets[key.contentKey to key.subtitleSourceKey] = value }
        val needle = subtitleIndexKey(query).trim()
        val result = mutableMapOf<Long, MutableList<LocalMatch>>()
        var count = 0
        // Validate a small prefix first. Dense queries usually fill the entire result here.
        // Sparse queries still visit every visible track, using larger batches to amortize Room calls.
        val prefix = ((total - 1) / limit + 1).coerceIn(1, 128)
        var start = 0
        while (start < tracks.size && count < total) {
            currentCoroutineContext().ensureActive()
            val capacity = if (start == 0) prefix else 384
            val batch = if (resolve == null) {
                val end = minOf(tracks.size, start + capacity)
                tracks.subList(start, end).also { start = end }
            } else {
                // Backfill missing identities so the original visible batch boundaries are preserved.
                profile?.let { it.metadataNs += it.lap() }
                val valid = ArrayList<TrackEntity>(minOf(capacity, tracks.size - start))
                while (start < tracks.size && valid.size < capacity) {
                    currentCoroutineContext().ensureActive()
                    val track = tracks[start++]
                    if (resolve(track)) valid.add(track)
                }
                profile?.let { it.identityNs += it.lap() }
                if (valid.isEmpty()) break
                valid
            }
            val batchIds = batch.map { it.id }
            val old = dao.completeTracks(batchIds).associateBy { it.trackId }
            val bindings = db.trackSubtitles().getForTracks(batchIds).associateBy { it.trackId }
            fun automatic(id: Long) = bindings[id]?.kind.let { it == null || it == TrackSubtitleKind.GENERATED }
            val jobs = source.generatedBadgeJobs(batch.filter { automatic(it.id) })
            profile?.let { it.metadataNs += it.lap() }
            val states = mutableMapOf<Long, SubtitleSearchTrackEntity>()
            for (track in batch) {
                currentCoroutineContext().ensureActive()
                val id = track.id
                val binding = bindings[id]
                val auto = automatic(id)
                val path = when (binding?.kind) {
                    TrackSubtitleKind.LIBRARY_FILE -> files[binding.fileId]?.localUri
                    TrackSubtitleKind.APP_FILE, TrackSubtitleKind.EXTERNAL_URI -> binding.uri
                    else -> track.localUri
                }
                val audio = path?.asFile()
                val lineage = if (auto) folders.lineage(track.folderId) else emptyList()
                val group = lineage.lastOrNull()?.id
                val catalog = if (!auto) "" else libraryStamps.getOrPut(group) {
                    val entries = library[group].orEmpty()
                    if (entries.any { it.localUri != null && it.localUri.asFile() == null }) "volatile"
                    else sha256Hex(entries.joinToString { file ->
                        "${file.id}:${file.fileHash}:${folders.lineage(file.folderId)}:${file.name}:${file.localUri?.asFile()?.stamp()}"
                    })
                }
                val overlayStamps = if (overlays.isEmpty()) emptyList() else {
                    val row = if (track.source == TrackSource.JAPANESE_ASMR) source.subtitleQueueRow(track)
                    else subtitleQueueRow(track, null, null)
                    source.overlayBases(row).mapNotNull { overlays[it.nameWithoutExtension.removePrefix("extra-")] }
                }
                val stamp = sha256Hex(buildString {
                    append("1|").append(identities[id]).append(track).append(binding).append(overlayStamps)
                    append(audio?.stamp())
                    if (auto) {
                        append(source.allowsCrossSourceFallback()).append(lineage).append(catalog)
                        jobs[id]?.let { append(it.id).append(source.generatedFile(it.fingerprint).stamp()) }
                        if (track.bvid != null && track.cid != null) {
                            append(biliSubtitleFile(root, track.bvid, track.cid)?.stamp())
                        }
                        audio?.parentFile?.let { dir ->
                            append(directories.getOrPut(dir) {
                                sha256Hex(dir.listFiles().orEmpty().filter { subtitleFormatRank(it.name) != null }
                                    .sortedBy { it.name }.joinToString { it.stamp() })
                            })
                        }
                    }
                })
                // SAF grants and provider contents can change without a filesystem timestamp.
                val reusable = binding?.kind != TrackSubtitleKind.EXTERNAL_URI &&
                    (path == null || audio != null) && catalog != "volatile"
                // A transient read failure is not proof that a bound file has no subtitles.
                val boundFile = binding?.kind == TrackSubtitleKind.APP_FILE ||
                    binding?.kind == TrackSubtitleKind.LIBRARY_FILE
                val cached = old[id]?.takeIf {
                    reusable && it.localState == stamp && !(boundFile && it.cueCount == 0 && audio?.isFile == true)
                }
                val state = cached ?: rebuild(track, stamp)
                if (state.cueCount > 0) states[id] = state
            }

            profile?.let {
                it.validationNs += it.lap()
                it.checkedTracks += batch.size
            }
            for (ids in states.keys.chunked(128)) {
                var lastTrack = 0L
                var lastCue = -1
                val open = ids.toMutableSet()
                while (open.isNotEmpty()) {
                    val page = dao.candidates(open.toList(), needle, 512, lastTrack, lastCue)
                    for (row in page) {
                        if (row.trackId !in open) continue
                        val state = states.getValue(row.trackId)
                        val shift = offsets[state.offsetContentKey to state.offsetSourceKey]
                            ?: bindings[row.trackId]?.takeIf { state.offsetSourceKey?.startsWith(it.kind + ":") == true }
                                ?.offsetMs ?: 0L
                        val raw = SubtitleCue(row.startMs, row.endMs, row.originalText, row.translationText)
                        val cue = offsetCues(listOf(raw), shift).firstOrNull() ?: continue
                        if (!matchesSubtitleText(cue.text, query) && !matchesSubtitleText(cue.translation.orEmpty(), query)) continue
                        val list = result.getOrPut(row.trackId) { mutableListOf() }
                        list += LocalMatch(row.cueIndex, cue, state.sourceRevision, state.editScopeKey)
                        if (list.size == limit) open.remove(row.trackId)
                        count++
                    }
                    if (page.size < 512) break
                    lastTrack = page.last().trackId
                    lastCue = page.last().cueIndex
                }
                // SQL order is not the library order. Only truncate after a whole batch.
                if (count >= total) break
            }
            profile?.let { it.candidatesNs += it.lap() }
        }
        return result
    }

    private suspend fun rebuild(track: TrackEntity, stamp: String): SubtitleSearchTrackEntity =
        source.generatedWriteLock.withLock {
            val loaded = source.loadLocalProjection(track)
            val projection = buildSubtitleSearchIndex(
                track.id, loaded?.baseDisplayRevision.orEmpty(), loaded?.editScopeKey, loaded?.offsetKey,
                stamp, loaded?.editedCues.orEmpty(), System.currentTimeMillis(),
            )
            db.withTransaction {
                dao.deleteCues(track.id)
                dao.upsertTrack(projection.track)
                if (projection.cues.isNotEmpty()) dao.upsertCues(projection.cues)
            }
            projection.track
        }
}

private fun String.asFile(): File? = when {
    startsWith("/") -> File(this)
    startsWith("file:") -> toUri().path?.let(::File)
    else -> null
}

// A replacement can preserve both byte length and mtime. Include file identity and change time.
// Only the digest of this signature is stored. Never retain a stat result across searches.
private fun File.stamp(): String = try {
    val stat = Os.stat(path)
    buildString {
        append(path).append(':').append(OsConstants.S_ISREG(stat.st_mode) && canRead())
        append(':').append(stat.st_dev).append(':').append(stat.st_ino).append(':').append(stat.st_size)
        if (Build.VERSION.SDK_INT >= 27) {
            append(':').append(stat.st_mtim.tv_sec).append(':').append(stat.st_mtim.tv_nsec)
            append(':').append(stat.st_ctim.tv_sec).append(':').append(stat.st_ctim.tv_nsec)
        } else {
            append(':').append(lastModified()).append(':').append(stat.st_ctime)
        }
    }
} catch (_: ErrnoException) {
    "$path:missing"
}
