package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.HistoryAndAssetsDao
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.RecentPlaybackEntity
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PostReviewTest {
    @get:Rule val temp = TemporaryFolder()
    private val row = QueuedTrack(1, 0, 7, TrackSource.LOCAL, "a", null, 0, null,
        null, null, null, null, null, null, null, null)

    @Test fun restartRestoresReferencedFilesAndDropsOrphans() {
        val root = temp.newFolder().canonicalFile
        val files = listOf("rollback", "commit", "not-staged").map { root.resolve(it).apply { writeText(name) } }
        val staged = PurgeJournal(root).prepare(files)
        for (file in files.take(2)) assertTrue(file.renameTo(staged.getValue(file)))
        assertNull(StorageLedger(root).classify(staged.getValue(files.first()), null))
        PurgeJournal(root).reconcile(setOf(files.first().path))
        assertEquals("rollback", files.first().readText())
        assertFalse(files[1].exists())
        assertTrue(files.last().exists())
        assertTrue(staged.values.none { it.exists() })
        assertFalse(PurgeJournal(root).pending)
    }

    @Test fun conflictingRestoreQuarantinesStagedAndAllowsNextPurge() {
        val root = temp.newFolder().canonicalFile
        val original = root.resolve("track").apply { writeText("old") }
        val journal = PurgeJournal(root)
        val staged = journal.prepare(listOf(original)).getValue(original)
        assertTrue(original.renameTo(staged))
        original.writeText("replacement")
        PurgeJournal(root).reconcile(setOf(original.path))
        assertFalse(journal.pending)
        val other = root.resolve("other").apply { writeText("unrelated") }
        val next = journal.prepare(listOf(other)).getValue(other)
        assertTrue(other.renameTo(next))
        journal.reconcile(emptySet())
        assertFalse(next.exists())
        assertFalse(journal.pending)
        assertEquals("replacement", original.readText())
        assertEquals("old", root.resolve(".purge-stage/conflicts").resolve(staged.name).readText())
    }

    @Test fun inactiveQueueProtectsOnlyDirectLocalAddresses() {
        assertEquals("/audio", queuedLocalPath("/audio"))
        assertEquals("file:/audio", queuedLocalPath("FILE:/audio"))
        assertNull(queuedLocalPath("https://example.org/audio"))
        assertNull(queuedLocalPath("ja-split:chapter"))
    }

    @Test fun failedUnlinkStaysJournaledUntilRetry() {
        val root = temp.newFolder().canonicalFile
        val file = root.resolve("a")
        val staged = PurgeJournal(root).prepare(listOf(file)).getValue(file)
        staged.mkdir()
        val child = staged.resolve("busy").apply { createNewFile() }
        PurgeJournal(root).reconcile(emptySet())
        assertTrue(PurgeJournal(root).pending)
        assertTrue(child.delete())
        PurgeJournal(root).reconcile(emptySet())
        assertFalse(PurgeJournal(root).pending)
    }

    @Test fun activeAndSuspendedProtectIdAndCanonicalPathsAndAffectSummary() {
        val file = temp.newFile().canonicalFile
        val copy = CleanupCopy(CleanupAction.PURGE_AUDIO_COPIES, 7, file, 0, 0)
        val suspended = row.copy(queueItemId = 2, trackId = null, localUri = requireNotNull(file.parent) + "/./" + file.name)
        val active = playbackCopies(listOf(row, suspended, row.copy(queueItemId = 3)), setOf(1, 2))
        assertEquals(2, active.size)
        assertTrue(active.all { it.protects(copy) })
        assertTrue(suspended.copy(localUri = null, remoteUrl = file.path).protects(copy))
        val summary = WorkStorageSummary(0, 0, 0, 0, emptyList())
        assertNotEquals(summary, summary.copy(cleanup = listOf(copy)))
    }

    @Test fun mappedJaAndWorkOwnership() {
        val ja = row.toTrack().copy(source = TrackSource.JAPANESE_ASMR)
        assertTrue(ja.canRedownload(mappedJa = true))
        assertFalse(ja.canRedownload())
        assertFalse(ja.copy(remoteUrl = JA_FILE_PREFIX + "id").canRedownload(true))
        assertFalse(matchesWork(8, "RJ02", setOf(7), setOf("RJ01")))
        assertTrue(matchesWork(7, null, setOf(7), emptySet()))
        assertTrue(matchesWork(null, "RJ01", emptySet(), setOf("RJ01")))
    }

    @Test fun canonicalGrantAliasesConflictWithOtherOwnersOrBatch() {
        fun identity(uri: String) = checkNotNull(ContentIdentity.resolve(row.copy(localUri = uri)))
        val direct = identity("content://p/document/a%2Fb")
        val tree = identity("content://p/tree/a/document/a%2fb")
        assertThrows(BindingConflict::class.java) { checkContentTargets(mapOf(1L to direct), mapOf(2L to tree)) }
        assertThrows(BindingConflict::class.java) { checkContentTargets(emptyMap(), mapOf(1L to direct, 2L to tree)) }
        checkContentTargets(mapOf(1L to direct), mapOf(1L to tree))
    }

    @Test fun importClaimsExcludeExistingAndBatchAliases() {
        val direct = "content://p/document/a%2Fb"
        val tree = "content://p/tree/a/document/a%2fb"
        val saved = row.toTrack().copy(localUri = direct)
        val existing = LocalClaims(listOf(saved))
        assertEquals(saved, existing.owner(tree))
        assertFalse(existing.claim(tree))
        assertTrue(existing.claim(tree, replacing = saved.id))
        val batch = LocalClaims(emptyList())
        assertTrue(batch.claim(tree))
        assertFalse(batch.claim(direct))
        assertTrue(batch.claim("content://p/document/c"))
    }

    @Test fun reimportRefreshesWithoutLosingTheReport() = runBlocking {
        val scan = ScanResult(0, repaired = setOf(7, 8))
        val calls = mutableListOf<Set<Long>>()
        assertSame(scan, scan.refreshRepaired { calls.add(it) })
        ScanResult(1).refreshRepaired { calls.add(it) }
        assertEquals(listOf(scan.repaired), calls)
    }

    @Test fun detachedOccurrenceProtectsOnlyResolvedCopyWhileActiveOrSuspended() = runBlocking {
        val file = temp.newFile().canonicalFile
        val copy = CleanupCopy(CleanupAction.PURGE_AUDIO_COPIES, 7, file, 0, 0)
        for (source in listOf(TrackSource.ASMR, TrackSource.DLSITE)) {
            val detached = row.copy(trackId = null, source = source, workSourceId = "RJ01234567",
                fileKey = "01.mp3", remoteUrl = "https://example.invalid/audio")
            val rows = listOf(detached, detached.copy(queueItemId = 2, fileKey = "02.mp3"))
            val preview = protectedPlaybackRows(rows, setOf(1)) {
                assertEquals(ContentIdentity.resolve(detached), it)
                PlayableResolution.Saved(row.toTrack().copy(localUri = file.path))
            }
            assertTrue(preview.any { it.protects(copy) })
            assertFalse(preview.any { it.protects(copy.copy(id = 8, file = temp.newFile())) })
            val staging = protectedPlaybackRows(rows, setOf(1)) { PlayableResolution.Offline(file.path) }
            assertTrue(staging.any { it.protects(copy) })
            assertTrue(protectedPlaybackRows(rows, emptySet()) { error("inactive") }.isEmpty())
        }
    }

    @Test fun repairEvidenceAndIndependentLinks() {
        assertFalse(strongRepair(true, true, 180_000, 3_600_000))
        assertTrue(strongRepair(true, true, 180_000, 182_000))
        assertTrue(strongRepair(true, true, 180_000, 0))
        assertFalse(strongRepair(false, true, 0, 0))
        assertFalse(strongRepair(true, false, 1, 2002))
        assertTrue(strongRepair(true, true, 0, 0))
        assertTrue(strongRepair(false, false, 5000, 3000))
        val nested = FolderEntity(2, 1, "nested", 0, treeUri = "tree")
        assertTrue(skipLinkedChild(matchDirectory(listOf(nested), "nested", null)))
        assertEquals(nested, linkedRoot(listOf(nested), "tree"))
        assertNull(linkedRoot(listOf(nested.copy(biliBvid = "BV")), "tree"))
    }

    @Test fun adoptIdentityMovesRecentAndKeepsNewestAndUnrelatedSiblings() = runBlocking {
        val rows = mutableMapOf<String, RecentPlaybackEntity>()
        val type = HistoryAndAssetsDao::class.java
        val dao = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "recentForWork" -> rows[args[0]]
                "removeRecent" -> { rows.remove(args[0]); Unit }
                "saveRecent" -> { val r = args[0] as RecentPlaybackEntity; rows[r.workKey] = r; Unit }
                "progress" -> null
                "offsets" -> emptyList<Any>()
                else -> Unit
            }
        } as HistoryAndAssetsDao
        val old = ContentIdentity("a", "x", TrackSource.LOCAL)
        val new = ContentIdentity("b", "y", TrackSource.LOCAL)
        val recent = RecentPlaybackEntity("x", "a", 8, "title", sourceKind = "LOCAL")
        for (time in listOf(5L, 10L)) {
            rows["x"] = recent
            rows["y"] = recent.copy(workKey = "y", contentKey = "b", playedAtMs = time)
            dao.adoptIdentity(old, new, 7, indexed = true)
            assertNull(rows["x"])
            assertEquals(maxOf(8L, time), rows.getValue("y").playedAtMs)
            assertEquals("b", rows.getValue("y").contentKey)
        }
        rows["x"] = recent.copy(contentKey = "sibling")
        dao.adoptIdentity(old, new, 7, indexed = true)
        assertEquals("sibling", rows.getValue("x").contentKey)
    }
}
