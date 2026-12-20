package com.nanahoshi.audioplayer.data

import androidx.room.withTransaction
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.playback.SubtitleSource
import java.io.File
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class CleanupAction { PURGE_AUDIO_COPIES, REMOVE_ORIGINAL_AND_SPLIT_AUDIO }

internal data class CleanupCopy(
    val action: CleanupAction, val id: Long, val file: File, val size: Long, val modified: Long,
)

internal fun TrackEntity.canRedownload(mappedJa: Boolean = false) = when (source) {
    TrackSource.LOCAL -> false
    TrackSource.BILIBILI -> !bvid.isNullOrBlank() && cid != null
    TrackSource.YOUTUBE -> !youtubeVideoId.isNullOrBlank()
    TrackSource.JAPANESE_ASMR -> (mappedJa || !remoteUrl.isNullOrBlank()) && !remoteUrl.isJaStoredFileIdentity()
    else -> !remoteUrl.isNullOrBlank()
}

internal fun cleanupAllowed(owners: Int, leased: Boolean, protected: Boolean) =
    owners == 1 && !leased && !protected

internal fun playbackCopies(rows: List<QueuedTrack>, ids: Set<Long>) =
    rows.filter { it.queueItemId in ids }

internal fun matchesWork(folder: Long?, key: String?, folders: Set<Long>, keys: Set<String>) =
    folder != null && folder in folders || key != null && key in keys

internal suspend fun protectedPlaybackRows(
    rows: List<QueuedTrack>, ids: Set<Long>, resolve: suspend (ContentIdentity) -> PlayableResolution,
): List<QueuedTrack> = buildList {
    for (row in playbackCopies(rows, ids)) {
        add(row)
        if (row.source != TrackSource.ASMR && row.source != TrackSource.DLSITE) continue
        if (row.trackId != null && row.remoteUrl.isNullOrBlank()) continue
        val identity = ContentIdentity.resolve(row) ?: continue
        when (val target = resolve(identity)) {
            is PlayableResolution.Saved -> add(row.copy(trackId = target.track.id, localUri = target.track.localUri))
            is PlayableResolution.Offline -> add(row.copy(localUri = target.uri))
            else -> Unit
        }
    }
}

internal fun QueuedTrack.protects(copy: CleanupCopy) = trackId == copy.id ||
    listOfNotNull(localUri, remoteUrl).any { canonicalLocalAudioPath(it) == copy.file.path }

internal fun queuedLocalPath(address: String): String? = when {
    address.startsWith('/') -> address
    address.startsWith("file:", true) -> "file:" + address.substring(5)
    else -> null
}

private val purgeLock = Mutex()

internal suspend fun AppDatabase.cleanupCopies(
    base: File, resolver: ContentIdentityResolver, live: () -> Set<Long> = { emptySet() },
) = purgeLock.withLock {
    reconcileLocked(this, base)
    candidates(base, resolver, live)
}

private suspend fun AppDatabase.candidates(
    base: File, resolver: ContentIdentityResolver, live: () -> Set<Long>,
): List<CleanupCopy> {
    val playback = protectedPlaybackRows(
        queue().snapshot(), live() + listOfNotNull(queue().playbackState()?.queueItemId), resolver::resolvePlayable,
    )
    val parents = folders().all().associateBy { it.id }
    val ledger = StorageLedger(base)
    val rows = tracks().storageReferences()
    val owners = rows.mapNotNull { it.localUri?.let(::canonicalLocalAudioPath) }.groupingBy { it }.eachCount()
    val downloads = downloads().protectedCopies()
    val speech = whisper().active() + whisper().pendingWork()
    val translations = translations().active()
    val jaStored = jaDownloads().storedEntries()
    val busy = (downloads.map { it.trackId } + speech.mapNotNull { it.trackId } +
        translations.mapNotNull { it.trackId } + jaStored.mapNotNull { it.trackId }).toSet()
    val protected = buildList {
        // Detached LOCAL/Bilibili rows can persist a path instead of a reconnect URL.
        addAll(queue().items().mapNotNull { it.remoteUrl?.let(::queuedLocalPath) })
        addAll(trackSubtitles().storageUris())
        addAll(files().withLocalUri().mapNotNull { it.localUri })
        addAll(parents.values.mapNotNull { it.coverUri })
        addAll(rows.mapNotNull { it.coverUri })
        addAll(downloads.mapNotNull { it.localPath })
        addAll(speech.mapNotNull { it.localPath })
        addAll(translations.mapNotNull { it.localUri })
        addAll(jaStored.mapNotNull { it.localPath })
    }.mapNotNullTo(hashSetOf(), ::canonicalLocalAudioPath)
    val originals = dlsiteOriginals().allEntries().associateBy { canonicalPath(it.localPath) }
    val splitRows = jaChapterSplits().storedEntries()
    val splitIds = splitRows.mapNotNullTo(hashSetOf()) { it.trackId }
    val splits = splitRows.associateBy { it.localPath?.let(::canonicalPath) }
    return rows.mapNotNull { track ->
        val raw = track.localUri?.takeIf { it.startsWith('/') } ?: return@mapNotNull null
        val file = File(raw).canonicalFile
        if (file.path != raw || !cleanupAllowed(owners[raw] ?: 0, track.id in busy, raw in protected)) return@mapNotNull null
        val media = if (track.source == TrackSource.JAPANESE_ASMR) japaneseAsmr().mediaForTrack(track.id) else null
        val ancestors = hashSetOf<Long>()
        val keys = mutableSetOf<String>()
        var parent = parents[track.folderId]
        while (parent != null && ancestors.add(parent.id)) {
            parent.asmrSourceId?.let(keys::add)
            parent.biliBvid?.let(keys::add)
            parent.asmrWorkId?.toString()?.let(keys::add)
            parent = parents[parent.parentId]
        }
        track.asmrWorkId?.toString()?.let(keys::add)
        originals[raw]?.workno?.let(keys::add)
        splits[raw]?.rj?.let(keys::add)
        media?.let {
            keys.add(it.postId)
            japaneseAsmr().post(it.postId)?.rj?.let(keys::add)
        }
        if (downloads.any {
                (it.trackId <= 0 && matchesWork(it.workFolderId, it.workKey, ancestors, keys)) ||
                    (it.remoteUrl != null && it.remoteUrl == track.remoteUrl)
            } ||
            speech.any { it.awaitRemoteUrl != null && it.awaitRemoteUrl == track.remoteUrl }) return@mapNotNull null
        val action = when (ledger.classify(file, track.source)) {
            StorageLedger.Bucket.AUDIO -> {
                if (!track.canRedownload(media != null) || raw in originals || raw in splits || track.id in splitIds) return@mapNotNull null
                if (track.source == TrackSource.BILIBILI &&
                    readyBiliAudio(base, track.bvid, track.cid)?.canonicalFile != file) return@mapNotNull null
                CleanupAction.PURGE_AUDIO_COPIES
            }
            StorageLedger.Bucket.ARCHIVE -> {
                val original = originals[raw]
                val originalAudio = track.source == TrackSource.DLSITE && original?.trackId == track.id &&
                    original.kind == DlsiteOriginalKind.AUDIO &&
                    file.startsWith(File(base.canonicalFile, "dlsite/${original.workno}/original"))
                val split = track.source == TrackSource.JAPANESE_ASMR && splits[raw]?.trackId == track.id &&
                    jaPublishedSplitFile(base, raw) == file
                if (!originalAudio && !split) return@mapNotNull null
                CleanupAction.REMOVE_ORIGINAL_AND_SPLIT_AUDIO
            }
            else -> return@mapNotNull null
        }
        CleanupCopy(action, track.id, file, file.length(), file.lastModified())
            .takeUnless { copy -> playback.any { it.protects(copy) } }
    }
}

// Atomic replacement leaves the previous complete journal readable even if a rewrite fails.
internal class PurgeJournal(base: File) {
    private val root = base.canonicalFile
    private val dir = File(root, ".purge-stage")
    private val journal = File(dir, "journal")
    val pending get() = journal.exists()

    fun prepare(files: List<File>): Map<File, File> {
        check(!pending && dir.canonicalFile == dir)
        return files.associateWith { File(dir, UUID.randomUUID().toString()) }.also(::write)
    }

    private fun write(entries: Map<File, File>) {
        if (entries.isEmpty()) {
            if (pending) check(journal.delete())
            return
        }
        check(dir.mkdirs() || dir.isDirectory)
        val tmp = File(dir, "journal.tmp")
        tmp.outputStream().use { stream ->
            val out = java.io.DataOutputStream(stream.buffered())
            out.writeInt(entries.size)
            entries.forEach { (original, staged) ->
                out.writeUTF(original.path)
                out.writeUTF(staged.name)
            }
            out.flush()
            stream.fd.sync()
        }
        check(tmp.renameTo(journal))
    }

    fun reconcile(referenced: Set<String>) {
        if (!pending) return
        check(dir.canonicalFile == dir)
        val entries = java.io.DataInputStream(journal.inputStream().buffered()).use { input ->
            buildMap {
                repeat(input.readInt()) {
                    val original = File(input.readUTF())
                    val staged = File(dir, input.readUTF())
                    check(original.startsWith(root) && !original.startsWith(dir) && original.canonicalFile == original)
                    check(staged.parentFile == dir && staged.canonicalFile == staged)
                    put(original, staged)
                }
            }
        }
        write(entries.filter { (original, staged) ->
            when {
                !staged.exists() -> false
                original.path !in referenced -> !staged.delete()
                original.exists() -> {
                    // Preserve both versions. A failed move remains retryable in the active journal.
                    val conflicts = File(dir, "conflicts")
                    val target = File(conflicts, staged.name)
                    conflicts.canonicalFile != conflicts || !(conflicts.mkdirs() || conflicts.isDirectory) ||
                        target.exists() || !staged.renameTo(target)
                }
                else -> {
                    original.parentFile?.mkdirs()
                    !staged.renameTo(original)
                }
            }
        })
    }
}

private suspend fun reconcileLocked(db: AppDatabase, base: File) {
    val journal = PurgeJournal(base)
    if (!journal.pending) return
    db.withTransaction {
        val paths = db.tracks().storageReferences().mapNotNull { it.localUri } +
            db.dlsiteOriginals().allEntries().map { it.localPath } +
            db.jaChapterSplits().storedEntries().mapNotNull { it.localPath }
        journal.reconcile(paths.mapNotNullTo(hashSetOf(), ::canonicalLocalAudioPath))
    }
}

internal suspend fun reconcilePendingPurges(db: AppDatabase, base: File) =
    purgeLock.withLock { reconcileLocked(db, base) }

internal suspend fun purgeCopies(
    db: AppDatabase, base: File, subtitles: SubtitleSource, action: CleanupAction, confirmed: List<CleanupCopy>,
    live: () -> Set<Long> = { emptySet() },
): Set<Long> = subtitles.generatedWriteLock.withLock {
    withContext(NonCancellable) {
        purgeLock.withLock {
            reconcileLocked(db, base)
            val journal = PurgeJournal(base)
            try {
                db.withTransaction {
                    val resolver = ContentIdentityResolver(subtitles.context, db)
                    val allowed = db.candidates(base, resolver, live).toSet()
                    val selected = confirmed.filter { it.action == action && it in allowed }.distinct()
                    val staged = journal.prepare(selected.map { it.file })
                    val changed = mutableSetOf<Long>()
                    val rows = db.queue().snapshot()
                    val saved = listOfNotNull(db.queue().playbackState()?.queueItemId)
                    for (copy in selected) {
                        val file = copy.file
                        val active = live() + saved
                        val playing = protectedPlaybackRows(rows, active, resolver::resolvePlayable)
                        // A transition during the suspending lookup invalidates this staging decision.
                        if (live() + saved != active || playing.any { it.protects(copy) }) continue
                        check(file.canonicalFile == file && file.isFile && file.length() == copy.size &&
                            file.lastModified() == copy.modified && file.renameTo(staged.getValue(file)))
                        db.tracks().clearLocalUri(copy.id)
                        if (action == CleanupAction.PURGE_AUDIO_COPIES) {
                            db.downloads().deleteFinishedForTrack(copy.id)
                        } else {
                            db.jaChapterSplits().clearPath(file.path)
                            db.dlsiteOriginals().clearAudioPath(file.path, copy.id)
                        }
                        changed.add(copy.id)
                    }
                    changed
                }
            } finally {
                // Room has committed or rolled back. Failed file operations remain journaled.
                reconcileLocked(db, base)
            }
        }
    }
}
