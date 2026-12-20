package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.data.db.DownloadEntity
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.ui.settings.analyzeWorkStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkStorageAnalyzerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun analysisFailureAllowsRetryButDoesNotSwallowCancellation() = runBlocking {
        assertNull(analyzeWorkStorage { error("unavailable") })
        val summary = StorageLedger(tmp.newFolder()).summary(emptyMap())
        assertSame(summary, analyzeWorkStorage { summary })
        val cancelled = CancellationException()
        val result = runCatching { analyzeWorkStorage { throw cancelled } }
        assertSame(cancelled, result.exceptionOrNull())
    }

    @Test fun standaloneAndDlsitePlayContributeToTotalsButLocalArchivesDoNot() {
        val base = tmp.newFolder()
        val ledger = StorageLedger(base)
        val eligible = mutableListOf<CleanupCopy>()
        val owners = mapOf(2L to 1L)
        fun add(folder: Long?, path: String, source: TrackSource, id: Long) {
            val file = base.resolve(path).apply { parentFile?.mkdirs(); writeText("abc") }
            ledger.add(owners.storageOwner(folder), file.path, source, id)
            if (source != TrackSource.LOCAL) {
                eligible += CleanupCopy(CleanupAction.PURGE_AUDIO_COPIES, id, file.canonicalFile, file.length(), file.lastModified())
            }
        }
        add(null, "youtube/one", TrackSource.YOUTUBE, 1)
        add(99, "asmr/2/two", TrackSource.DLSITE, 2)
        add(2, "asmr/1/three", TrackSource.DLSITE, 3)
        add(2, "dlsite/local", TrackSource.LOCAL, 4)
        val root = FolderEntity(1, name = "work", position = 0)
        val summary = ledger.summary(mapOf(
            root.copy(asmrSourceId = "RJ01234567") to TrackSource.DLSITE,
            root.copy(id = STANDALONE_ID) to TrackSource.LOCAL,
            root.copy(id = 3, biliBvid = "BV1") to TrackSource.BILIBILI,
            root.copy(id = 4) to TrackSource.LOCAL,
        ), eligible)
        assertEquals(9L, summary.totalAppBytes)
        assertEquals(9L, summary.totalReclaimableAudioBytes)
        assertEquals(2, summary.items.first().reclaimableTrackCount)
        assertEquals(listOf(WorkStorageTargetKind.STANDALONE, WorkStorageTargetKind.WORK,
            WorkStorageTargetKind.BILIBILI_VIDEO, WorkStorageTargetKind.ORDINARY_FOLDER), summary.items.map { it.targetKind })
    }

    @Test fun finishedDownloadsAndIneligibleTracksOnlyIncreasePhysicalBytes() {
        val base = tmp.newFolder().canonicalFile
        val ledger = StorageLedger(base)
        fun file(path: String) = base.resolve(path).apply { parentFile?.mkdirs(); writeText("abc") }
        val detached = file("youtube/detached")
        val row = DownloadEntity(trackId = 0, title = "", bytesDone = 3, bytesTotal = 3,
            status = DownloadStatus.DONE, error = null, localPath = detached.path)
        ledger.addFinished(STANDALONE_ID, row)
        ledger.addFinished(STANDALONE_ID, row.copy(localPath = base.resolve("youtube/./detached").path))
        for ((index, name) in listOf("playing", "protected", "no-address", "eligible").withIndex()) {
            val audio = file("asmr/$name")
            ledger.add(1, audio.path, TrackSource.ASMR, index + 1L)
            ledger.addFinished(STANDALONE_ID, row.copy(localPath = audio.path))
        }
        ledger.add(1, file("dlsite/archive").path, TrackSource.DLSITE, 5)
        val allowed = CleanupCopy(CleanupAction.PURGE_AUDIO_COPIES, 4, base.resolve("asmr/eligible"), 3, 0)
        val root = FolderEntity(1, name = "work", position = 0)
        val summary = ledger.summary(mapOf(root to TrackSource.ASMR,
            root.copy(id = STANDALONE_ID) to TrackSource.YOUTUBE), listOf(allowed))
        assertEquals(18L, summary.totalAppBytes)
        assertEquals(3L, summary.totalReclaimableAudioBytes)
        assertEquals(0L, summary.totalArchiveAndSplitBytes)
        assertEquals(listOf(1, 0), summary.items.map { it.reclaimableTrackCount })
        assertEquals(3L, summary.items.last().totalBytes)
    }

    @Test fun canonicalOwnershipAndBuckets() {
        val base = tmp.newFolder()
        fun file(path: String) = base.resolve(path).apply { parentFile?.mkdirs(); writeText("abc") }.path
        val audio = file("asmr/audio")
        val ledger = StorageLedger(base)
        ledger.add(1, audio, TrackSource.ASMR, 1)
        ledger.add(1, base.resolve("asmr/../asmr/audio").path, TrackSource.ASMR, 1)
        ledger.add(2, audio, TrackSource.ASMR, 2)
        ledger.add(1, file("japaneseasmr-splits/part"), TrackSource.JAPANESE_ASMR, 3)
        ledger.add(1, file("bilibili/sub.json"))
        ledger.add(3, "content://media/1", TrackSource.LOCAL)
        ledger.add(3, "file:$audio", TrackSource.LOCAL)
        ledger.add(3, audio, TrackSource.LOCAL)
        ledger.add(3, tmp.newFile().apply { writeText("outside") }.path, TrackSource.ASMR)
        val summary = ledger.summary((1L..3L).associate { FolderEntity(it, name = "work", position = 0) to
            if (it == 3L) TrackSource.LOCAL else TrackSource.ASMR },
            listOf(CleanupCopy(CleanupAction.REMOVE_ORIGINAL_AND_SPLIT_AUDIO, 3,
                base.resolve("japaneseasmr-splits/part").canonicalFile, 3, 0)))
        assertEquals(9L, summary.totalAppBytes)
        assertEquals(0L, summary.totalReclaimableAudioBytes)
        assertEquals(3L, summary.totalArchiveAndSplitBytes)
        assertEquals(3L, summary.totalSubtitleAndAttachmentBytes)
        assertEquals(listOf(9L, 3L, 0L), summary.items.map { it.totalBytes })
        assertEquals(0, summary.items.first().reclaimableTrackCount)
        assertEquals(1, summary.items.first().archiveOrSplitTrackCount)
    }
}
