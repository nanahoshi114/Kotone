package com.nanahoshi.audioplayer.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import kotlin.io.path.createTempDirectory

class StagedFileLeasesTest {
    private fun inStage(block: suspend (File) -> Unit) = runBlocking {
        val dir = createTempDirectory("stage-race").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun sweepThatStartedBeforeCopyDoesNotUnlinkTheOpenTemp() = inStage { directory ->
        val temp = File(directory, "stage-open.tmp")
        val orphan = File(directory, "abandoned.tmp").apply { writeText("old") }
        lateinit var leases: StagedFileLeases
        var writer: FileOutputStream? = null
        val root = object : File(directory.path) {
            override fun listFiles(): Array<File>? {
                // Force the interleaving between taking the keep set and enumerating files.
                leases.holdStaged(temp.absolutePath)
                writer = temp.outputStream().also { it.write(1) }
                return super.listFiles()
            }
        }
        leases = StagedFileLeases(root)
        try {
            leases.sweep { emptyList() }
            checkNotNull(writer).write(2)
        } finally {
            writer?.close()
            leases.releaseStaged(temp.absolutePath)
        }
        assertTrue("copy must still have a directory entry", temp.isFile)
        assertTrue(temp.readBytes().contentEquals(byteArrayOf(1, 2)))
        assertFalse(orphan.exists())
    }

    @Test fun publicationDuringStaleDatabaseReadSurvivesUntilNoLongerReferenced() = inStage { root ->
        val leases = StagedFileLeases(root)
        val dest = File(root, "published").apply { writeText("prior") }
        leases.sweep {
            // Simulate commit + release after Room read its snapshot, before it returned.
            leases.holdStaged(dest.path)
            dest.writeText("complete")
            leases.releaseStaged(dest.path)
            emptyList()
        }
        assertTrue("stale Room snapshot deleted the published file", dest.exists())
        assertEquals("complete", dest.readText())
        leases.sweep { listOf(dest.path) }
        assertTrue(dest.exists())
        leases.sweep { emptyList() }
        assertFalse(dest.exists())
    }

    @Test fun leaseAtSweepStartAndBothOverlappingSweepsProtectTheFile() = inStage { root ->
        val leases = StagedFileLeases(root)
        val file = File(root, "leased").apply { writeText("data") }
        leases.holdStaged(file.path)
        leases.sweep {
            leases.sweep {
                leases.releaseStaged(file.path)
                emptyList()
            }
            assertTrue(file.exists())
            emptyList()
        }
        assertTrue(file.exists())
        leases.sweep { emptyList() }
        assertFalse(file.exists())
    }

    @Test fun cancellationDuringEnumerationStopsDeletionUntilNextSweep() = inStage { directory ->
        val orphan = File(directory, "old.tmp").apply { writeText("old") }
        lateinit var worker: Job
        val root = object : File(directory.path) {
            override fun listFiles(): Array<File>? = super.listFiles().also { worker.cancel() }
        }
        val leases = StagedFileLeases(root)
        coroutineScope {
            worker = launch(start = CoroutineStart.LAZY) { leases.sweep { emptyList() } }
            worker.join()
        }
        assertTrue(worker.isCancelled)
        assertTrue(orphan.exists())
        leases.sweep { emptyList() }
        assertFalse(orphan.exists())
    }

    @Test fun cancelledSweepAndReleasedRetryDoNotPreventLaterCleanup() = inStage { root ->
        withTimeout(5_000) {
            val leases = StagedFileLeases(root)
            val entered = CompletableDeferred<Unit>()
            val blocked = CompletableDeferred<List<String>>()
            val sweep = launch {
                leases.sweep {
                    entered.complete(Unit)
                    blocked.await()
                }
            }
            entered.await()
            val retry = leases.createTemp("retry-")
            retry.writeText("valid")
            leases.holdStaged(retry.path)
            assertTrue(leases.shared(retry.path))
            sweep.cancelAndJoin()
            leases.releaseStaged(retry.path)
            leases.sweep { emptyList() }
            assertFalse(leases.shared(retry.path))
            assertEquals("valid", retry.readText())
            leases.releaseStaged(retry.path)
            leases.sweep { emptyList() }
            assertFalse(retry.exists())
        }
    }
}
