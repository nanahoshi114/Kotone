package com.nanahoshi.audioplayer.data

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
        val owners = mapOf(2L to 1L)
        fun add(folder: Long?, path: String, source: TrackSource, id: Long) {
            val file = base.resolve(path).apply { parentFile?.mkdirs(); writeText("abc") }
            ledger.add(owners.storageOwner(folder), file.path, source, id)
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
        ))
        assertEquals(9L, summary.totalAppBytes)
        assertEquals(9L, summary.totalReclaimableAudioBytes)
        assertEquals(2, summary.items.first().reclaimableTrackCount)
        assertEquals(listOf(WorkStorageTargetKind.STANDALONE, WorkStorageTargetKind.WORK,
            WorkStorageTargetKind.BILIBILI_VIDEO, WorkStorageTargetKind.ORDINARY_FOLDER), summary.items.map { it.targetKind })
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
            if (it == 3L) TrackSource.LOCAL else TrackSource.ASMR })
        assertEquals(9L, summary.totalAppBytes)
        assertEquals(3L, summary.totalReclaimableAudioBytes)
        assertEquals(3L, summary.totalArchiveAndSplitBytes)
        assertEquals(3L, summary.totalSubtitleAndAttachmentBytes)
        assertEquals(listOf(9L, 3L, 0L), summary.items.map { it.totalBytes })
        assertEquals(1, summary.items.first().reclaimableTrackCount)
        assertEquals(1, summary.items.first().archiveOrSplitTrackCount)
    }
}
