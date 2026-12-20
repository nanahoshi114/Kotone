package com.nanahoshi.audioplayer.data

import android.content.Context
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.DownloadEntity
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

@ConsistentCopyVisibility
data class WorkStorageSummary internal constructor(
    val totalAppBytes: Long, val totalReclaimableAudioBytes: Long, val totalArchiveAndSplitBytes: Long,
    val totalSubtitleAndAttachmentBytes: Long, val items: List<WorkStorageItem>,
    internal val cleanup: List<CleanupCopy> = emptyList(),
)

internal fun Map<Long, Long?>.storageOwner(folderId: Long?): Long = this[folderId] ?: STANDALONE_ID

internal class StorageLedger(filesDir: File) {
    private val base = filesDir.canonicalFile
    internal enum class Bucket { AUDIO, ARCHIVE, EXTRA }
    private data class Stored(val bucket: Bucket, val size: Long)
    private val global = mutableMapOf<File, Stored>()
    private val works = mutableMapOf<Long, MutableMap<File, Stored>>()
    private val trackRoots = mutableMapOf<Long, Long>()

    fun add(root: Long, path: String?, audio: TrackSource? = null, trackId: Long? = null) {
        if (audio == TrackSource.LOCAL) return
        if (path == null || !path.startsWith('/')) return
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        if (!file.startsWith(base) || !file.isFile) return
        val bucket = classify(file, audio) ?: return
        record(root, file, bucket)
        if (trackId != null) trackRoots.putIfAbsent(trackId, root)
    }

    private fun record(root: Long, file: File, bucket: Bucket) {
        val stored = global.getOrPut(file) { Stored(bucket, file.length()) }
        works.getOrPut(root) { mutableMapOf() }[file] = stored
    }

    fun addFinished(root: Long, row: DownloadEntity) {
        val path = row.localPath?.takeIf { it.startsWith('/') } ?: return
        val file = runCatching { File(path).canonicalFile }.getOrNull() ?: return
        if (file in global || !file.startsWith(base) || !file.isFile) return
        // Physical catalog membership does not require a current transport format or source.
        val bucket = when (file.relativeTo(base).path.substringBefore('/')) {
            "dlsite", "japaneseasmr-downloads" -> Bucket.ARCHIVE
            "asmr", "youtube", "bilibili", "japaneseasmr" ->
                if (isSubtitleFile(file.name) || file.extension.equals("json", true)) Bucket.EXTRA else Bucket.AUDIO
            else -> return
        }
        record(root, file, bucket)
    }

    fun hasFiles(root: Long) = root in works

    private fun List<CleanupCopy>.bytes(action: CleanupAction) = sumOf { if (it.action == action) it.size else 0L }

    private fun List<CleanupCopy>.tracks(action: CleanupAction) = count { it.action == action }

    fun classify(file: File, audio: TrackSource?): Bucket? {
        if (!file.startsWith(base) || !file.isFile || audio == TrackSource.LOCAL) return null
        val dir = file.relativeTo(base).path.substringBefore('/')
        return when {
            dir == ".purge-stage" -> null
            dir in setOf("dlsite", "japaneseasmr-downloads", "japaneseasmr-splits") -> Bucket.ARCHIVE
            dir in setOf("covers", "subtitles", "custom-subtitles") -> Bucket.EXTRA
            isSubtitleFile(file.name) || file.extension.equals("json", true) -> Bucket.EXTRA
            audio == null -> Bucket.EXTRA
            dir == "asmr" && (audio == TrackSource.ASMR || audio == TrackSource.DLSITE) ||
                dir == "japaneseasmr" && audio == TrackSource.JAPANESE_ASMR ||
                dir == "youtube" && audio == TrackSource.YOUTUBE ||
                dir == "bilibili" && file.extension == "m4s" && audio == TrackSource.BILIBILI -> Bucket.AUDIO
            else -> null
        }
    }

    fun summary(roots: Map<FolderEntity, TrackSource>, cleanup: List<CleanupCopy> = emptyList()): WorkStorageSummary {
        val audio = CleanupAction.PURGE_AUDIO_COPIES
        val archive = CleanupAction.REMOVE_ORIGINAL_AND_SPLIT_AUDIO
        val byRoot = cleanup.groupBy { trackRoots[it.id] ?: STANDALONE_ID }
        fun Collection<Stored>.bytes(bucket: Bucket) = sumOf { if (it.bucket == bucket) it.size else 0L }
        val items = roots.map { (root, source) ->
            val rows = works[root.id].orEmpty().values
            val eligible = byRoot[root.id].orEmpty()
            val kind = when {
                root.id == STANDALONE_ID -> WorkStorageTargetKind.STANDALONE
                root.biliBvid != null -> WorkStorageTargetKind.BILIBILI_VIDEO
                root.asmrSourceId != null -> WorkStorageTargetKind.WORK
                else -> WorkStorageTargetKind.ORDINARY_FOLDER
            }
            WorkStorageItem(kind, root.id, root.name, root.asmrSourceId ?: root.biliBvid, source,
                eligible.bytes(audio), eligible.bytes(archive), rows.bytes(Bucket.EXTRA),
                rows.sumOf { it.size }, eligible.tracks(audio), eligible.tracks(archive))
        }.sortedWith(compareByDescending<WorkStorageItem> { it.totalBytes }.thenBy { it.folderId })
        return with(global.values) {
            WorkStorageSummary(sumOf { it.size }, cleanup.bytes(audio), cleanup.bytes(archive), bytes(Bucket.EXTRA), items, cleanup)
        }
    }
}

class WorkStorageAnalyzer(
    private val app: Context, private val db: AppDatabase, private val subtitles: SubtitleSource,
    private val splitCenter: JaChapterSplitCenter? = null,
    private val live: () -> Set<Long> = { emptySet() },
) {
    suspend fun analyze(): WorkStorageSummary = withContext(Dispatchers.IO) {
        reconcilePendingPurges(db, app.filesDir)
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
        // Finished rows may outlive the track or have no track at all. Never infer purge eligibility.
        for (row in db.downloads().finished()) {
            val owner = tracks[row.trackId] ?: owners[row.workFolderId] ?: codes[row.workKey] ?: STANDALONE_ID
            ledger.addFinished(owner, row)
        }
        val cleanup = db.cleanupCopies(app.filesDir, ContentIdentityResolver(app, db), live)
        val targets = if (STANDALONE_ID in sources || ledger.hasFiles(STANDALONE_ID)) {
            roots + FolderEntity(STANDALONE_ID, name = "", position = 0)
        } else roots
        ledger.summary(targets.associateWith {
            sources[it.id] ?: when {
                it.biliBvid != null -> TrackSource.BILIBILI
                it.asmrSourceId != null -> TrackSource.ASMR
                else -> TrackSource.LOCAL
            }
        }, cleanup)
    }

    internal suspend fun purge(action: CleanupAction, confirmed: List<CleanupCopy>): Set<Long> =
        withContext(Dispatchers.IO) {
            suspend fun execute() = purgeCopies(db, app.filesDir, subtitles, action, confirmed, live)
            if (splitCenter == null) execute() else splitCenter.withIdleSplits { execute() }
        }
}
