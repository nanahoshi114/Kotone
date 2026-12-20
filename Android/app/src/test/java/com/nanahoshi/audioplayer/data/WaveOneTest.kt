package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WaveOneTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun stableDirectoryWinsAndAmbiguousNamesFailClosed() {
        val old = FolderEntity(1, name = "disc", position = 0, treeDocumentId = "stable")
        val second = old.copy(id = 2, treeDocumentId = "other")
        assertEquals(old, matchDirectory(listOf(old, second), "renamed", "stable"))
        assertEquals(old, matchDirectory(listOf(old), "disc", "new"))
        assertNull(matchDirectory(listOf(old), "Disc", "new"))
        assertTrue(runCatching { matchDirectory(listOf(old, second), "disc", null) }.exceptionOrNull() is BindingConflict)
    }

    @Test fun diffRetainsMissingAndSeparatesNewAudio() {
        val diff = diffTree(setOf("old", "same"), setOf("same", "new"))
        assertEquals(setOf("old"), diff.missing)
        assertEquals(setOf("same"), diff.unchanged)
        assertEquals(setOf("new"), diff.added)
    }

    @Test fun movedFileRequiresUniquePairAndFreeDestination() {
        assertEquals(4L, uniqueMove(listOf(4L), listOf("new")))
        assertNull(uniqueMove(listOf(4L, 5L), listOf("new")))
        assertNull(uniqueMove(listOf(4L), listOf("one", "two")))
        checkBindingOwner(4, null)
        checkBindingOwner(4, 4)
        assertTrue(runCatching { checkBindingOwner(4, 5) }.exceptionOrNull() is BindingConflict)
    }

    @Test fun siblingsProtectBothNamespaces() {
        assertTrue(retainLocalWork("old", "new", listOf("old")))
        assertTrue(retainLocalWork("old", "new", listOf("new")))
        assertFalse(retainLocalWork("old", "new", listOf("other")))
        assertFalse(retainLocalWork("old", "old", listOf("old")))
    }

    @Test fun protectedDataCannotBeAudioCopies() {
        val root = temp.newFolder()
        val ledger = StorageLedger(root)
        fun bucket(path: String, source: TrackSource?) = ledger.classify(
            root.resolve(path).apply { parentFile?.mkdirs(); writeText("test") }.canonicalFile, source,
        )
        assertEquals(StorageLedger.Bucket.AUDIO, bucket("bilibili/BV/1.m4s", TrackSource.BILIBILI))
        assertEquals(StorageLedger.Bucket.AUDIO, bucket("asmr/RJ/1.wav", TrackSource.DLSITE))
        assertNull(bucket("asmr/local.wav", TrackSource.LOCAL))
        for (path in listOf("bilibili/BV/1.json", "subtitles/sub.srt", "custom-subtitles/cue", "covers/cover.jpg")) {
            assertEquals(StorageLedger.Bucket.EXTRA, bucket(path, TrackSource.BILIBILI))
        }
        assertEquals(StorageLedger.Bucket.EXTRA, bucket("asmr/attachment", null))
        for (path in listOf("dlsite/RJ/original/a.wav", "japaneseasmr-splits/chapter", "japaneseasmr-downloads/package")) {
            assertEquals(StorageLedger.Bucket.ARCHIVE, bucket(path, TrackSource.DLSITE))
        }
        ledger.add(1, "file:" + root.resolve("asmr/RJ/1.wav").path, TrackSource.ASMR)
        ledger.add(1, "content://provider/1", TrackSource.ASMR)
        assertEquals(0L, ledger.summary(emptyMap()).totalAppBytes)
    }

    @Test fun aliasesLeasesAndOfflineOnlyTracksAreExcluded() {
        assertTrue(cleanupAllowed(1, false, false))
        assertFalse(cleanupAllowed(2, false, false))
        assertFalse(cleanupAllowed(1, true, false))
        assertFalse(cleanupAllowed(1, false, true))
        val row = TrackEntity(1, TrackSource.LOCAL, "intro", null, 0, null, "/files/asmr/a", null, null, null, 0)
        assertFalse(row.canRedownload())
        assertFalse(row.copy(source = TrackSource.ASMR).canRedownload())
        assertTrue(row.copy(source = TrackSource.ASMR, remoteUrl = "https://example.invalid/test").canRedownload())
    }
}
