package com.nanahoshi.audioplayer.data

import android.content.Context
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.japaneseasmr.jaSplitChapterIdentity
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.translationOverlayName
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

enum class WorkStorageTargetKind { WORK, BILIBILI_VIDEO, ORDINARY_FOLDER, STANDALONE }

internal const val STANDALONE_ID = -1L

data class WorkStorageItem(
    val targetKind: WorkStorageTargetKind,
    val folderId: Long, val title: String, val sourceId: String?, val source: TrackSource,
    val reclaimableAudioBytes: Long, val archiveAndSplitBytes: Long, val subtitleAndAttachmentBytes: Long,
    val totalBytes: Long, val reclaimableTrackCount: Int, val archiveOrSplitTrackCount: Int,
)

data class WorkStorageSummary(
    val totalAppBytes: Long, val totalReclaimableAudioBytes: Long, val totalArchiveAndSplitBytes: Long,
    val totalSubtitleAndAttachmentBytes: Long, val items: List<WorkStorageItem>,
)

internal fun Map<Long, Long?>.storageOwner(folderId: Long?): Long = this[folderId] ?: STANDALONE_ID

internal class StorageLedger(filesDir: File) {
    private val base = filesDir.canonicalFile
    private enum class Bucket { AUDIO, ARCHIVE, EXTRA }
    private data class Stored(val bucket: Bucket, val size: Long)
    private val global = mutableMapOf<File, Stored>()
    private val works = mutableMapOf<Long, MutableMap<File, Stored>>()
    private val counted = mutableMapOf<Long, MutableMap<Bucket, MutableSet<Long>>>()

    fun add(root: Long, path: String?, audio: TrackSource? = null, trackId: Long? = null) {
        if (audio == TrackSource.LOCAL) return
        if (path == null || !path.startsWith('/')) return
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        if (!file.startsWith(base) || !file.isFile) return
        val dir = file.relativeTo(base).path.substringBefore('/')
        val bucket = when {
            dir in setOf("dlsite", "japaneseasmr-downloads", "japaneseasmr-splits") -> Bucket.ARCHIVE
            dir in setOf("covers", "subtitles", "custom-subtitles") -> Bucket.EXTRA
            dir == "bilibili" && file.extension == "json" -> Bucket.EXTRA
            audio == null -> Bucket.EXTRA
            dir == "asmr" && (audio == TrackSource.ASMR || audio == TrackSource.DLSITE) ||
                dir == "japaneseasmr" && audio == TrackSource.JAPANESE_ASMR ||
                dir == "youtube" && audio == TrackSource.YOUTUBE ||
                dir == "bilibili" && file.extension == "m4s" && audio == TrackSource.BILIBILI -> Bucket.AUDIO
            else -> return
        }
        val stored = global.getOrPut(file) { Stored(bucket, file.length()) }
        works.getOrPut(root) { mutableMapOf() }[file] = stored
        if (trackId != null) counted.getOrPut(root) { mutableMapOf() }
            .getOrPut(stored.bucket) { mutableSetOf() }.add(trackId)
    }

    fun summary(roots: Map<FolderEntity, TrackSource>): WorkStorageSummary {
        fun Collection<Stored>.bytes(bucket: Bucket) = sumOf { if (it.bucket == bucket) it.size else 0L }
        val items = roots.map { (root, source) ->
            val rows = works[root.id].orEmpty().values
            val counts = counted[root.id].orEmpty()
            val kind = when {
                root.id == STANDALONE_ID -> WorkStorageTargetKind.STANDALONE
                root.biliBvid != null -> WorkStorageTargetKind.BILIBILI_VIDEO
                root.asmrSourceId != null -> WorkStorageTargetKind.WORK
                else -> WorkStorageTargetKind.ORDINARY_FOLDER
            }
            WorkStorageItem(kind, root.id, root.name, root.asmrSourceId ?: root.biliBvid, source,
                rows.bytes(Bucket.AUDIO), rows.bytes(Bucket.ARCHIVE), rows.bytes(Bucket.EXTRA),
                rows.sumOf { it.size }, counts[Bucket.AUDIO].orEmpty().size, counts[Bucket.ARCHIVE].orEmpty().size)
        }.sortedWith(compareByDescending<WorkStorageItem> { it.totalBytes }.thenBy { it.folderId })
        return with(global.values) {
            WorkStorageSummary(sumOf { it.size }, bytes(Bucket.AUDIO), bytes(Bucket.ARCHIVE), bytes(Bucket.EXTRA), items)
        }
    }
}

class WorkStorageAnalyzer(
    private val app: Context, private val db: AppDatabase, private val subtitles: SubtitleSource,
) {
    suspend fun analyze(): WorkStorageSummary = withContext(Dispatchers.IO) {
        val ledger = StorageLedger(app.filesDir)
        val folders = db.folders().all().associateBy { it.id }
        val roots = folders.values.filter { it.asmrSourceId != null || it.biliBvid != null || it.parentId == null }
        val rootIds = roots.map { it.id }.toSet()
        val owners = folders.mapValues { (_, folder) ->
            val seen = hashSetOf<Long>()
            generateSequence(folder) { folders[it.parentId] }.takeWhile { seen.add(it.id) }
                .firstOrNull { it.id in rootIds }?.id
        }
        val codes = roots.mapNotNull { r -> r.asmrSourceId?.let { it to r.id } }.toMap()
        val sources = mutableMapOf<Long, TrackSource>()
        val tracks = mutableMapOf<Long, Long>()
        for (folder in folders.values) owners[folder.id]?.let { ledger.add(it, folder.coverUri) }
        for (track in db.tracks().observeAll().first()) {
            val root = owners.storageOwner(track.folderId)
            tracks[track.id] = root
            sources.putIfAbsent(root, track.source)
            ledger.add(root, track.localUri, track.source, track.id)
            ledger.add(root, track.coverUri)
            if (track.source == TrackSource.BILIBILI && track.bvid != null && track.cid != null) {
                ledger.add(root, biliAudioFile(app.filesDir, track.bvid, track.cid)?.path, track.source, track.id)
                ledger.add(root, biliSubtitleFile(app.filesDir, track.bvid, track.cid)?.path)
            }
        }
        for (file in db.files().observeAll().first()) owners[file.folderId]?.let { ledger.add(it, file.localUri) }
        for (binding in db.trackSubtitles().appFileBindings()) tracks[binding.trackId]?.let { ledger.add(it, binding.uri) }
        for (job in db.whisper().done()) tracks[job.trackId]?.let { ledger.add(it, subtitles.generatedFile(job.fingerprint).path) }
        val overlayFiles = cueFiles(File(app.filesDir, "subtitles"), overlay = true).associateBy { it.name }
        if (overlayFiles.isNotEmpty()) for (job in db.translations().overlayCandidates()) {
            val owner = tracks[job.trackId] ?: continue
            val overlayName = translationOverlayName(job) ?: continue
            ledger.add(owner, overlayFiles[overlayName]?.path)
        }
        for (entry in db.dlsiteOriginals().allEntries()) codes[entry.workno]?.let {
            ledger.add(it, entry.localPath, TrackSource.DLSITE, entry.trackId)
        }
        for (entry in db.jaDownloads().storedEntries()) codes[entry.rj]?.let {
            ledger.add(it, entry.localPath, TrackSource.JAPANESE_ASMR, entry.trackId)
        }
        for ((code, root) in codes) {
            for (pkg in db.jaDownloads().packages(code)) ledger.add(root, pkg.localPath)
            for (post in db.japaneseAsmr().postsForRoot(root)) ledger.add(root, post.coverUri)
        }
        val splits = db.jaChapterSplits()
        for (entry in splits.storedEntries()) {
            val root = codes[entry.rj] ?: continue
            val key = jaSplitChapterIdentity(entry.rj, entry.sourceKey, entry.contentVersion)
            if (entry.active || splits.hasReferences(entry.trackId, key, entry.localPath)) {
                ledger.add(root, entry.localPath, TrackSource.JAPANESE_ASMR, entry.trackId)
            }
        }
        val targets = if (STANDALONE_ID in sources) {
            roots + FolderEntity(STANDALONE_ID, name = "", position = 0)
        } else roots
        ledger.summary(targets.associateWith {
            sources[it.id] ?: when {
                it.biliBvid != null -> TrackSource.BILIBILI
                it.asmrSourceId != null -> TrackSource.ASMR
                else -> TrackSource.LOCAL
            }
        })
    }
}
