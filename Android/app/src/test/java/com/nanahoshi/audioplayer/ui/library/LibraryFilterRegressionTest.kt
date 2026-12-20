package com.nanahoshi.audioplayer.ui.library

import com.nanahoshi.audioplayer.data.HiddenEntries
import com.nanahoshi.audioplayer.data.LibraryRepository
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackIdentityHints
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.playback.DoneSubtitleJobs
import com.nanahoshi.audioplayer.playback.badgeIdentityHints
import com.nanahoshi.audioplayer.playback.subtitleQueueRow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilterRegressionTest {
    private val track = TrackEntity(
        id = 1, source = TrackSource.ASMR, title = "01.wav", artist = null, durationMs = 0,
        coverUri = null, localUri = null, bvid = null, cid = null, page = null, addedAt = 0, folderId = 3,
    )

    @Test fun onlyVisibleDescendantsKeepFilteredParents() {
        val folders = listOf(FolderEntity(2, null, "work", 0), FolderEntity(3, 2, "child", 0)).associateBy { it.id }
        val old = track.copy(id = 4, source = TrackSource.DLSITE)
        val original = LibraryRepository.OriginalContents(setOf(3), setOf(5), emptySet())
        for (filter in listOf(LibraryMatches(setOf(1, 4), null), LibraryMatches(null, setOf(1, 4)))) {
            fun parents(hidden: HiddenEntries) = filter.withParents(
                visibleMatchTracks(listOf(track, old), hidden, original), folders,
            ).parents
            assertTrue(parents(HiddenEntries(tracks = setOf(1))).isEmpty())
            assertEquals(setOf(2L, 3L), parents(HiddenEntries()))
        }
    }

    @Test fun hintsAreBatchedAndMissingOrAmbiguousRowsDoNotTriggerFallbackQueries() = runBlocking {
        val tracks = (1L..2000L).map { track.copy(id = it) } + track + track.copy(id = 2001, source = TrackSource.LOCAL)
        val calls = mutableListOf<List<Long>>()
        val hints = badgeIdentityHints(tracks) { ids ->
            calls.add(ids)
            ids.filterNot { it == 2L }.map { TrackIdentityHints(it, "RJ01234567", "audio/$it") } +
                if (1L in ids) listOf(TrackIdentityHints(1L, "RJ01234568", "other")) else emptyList()
        }
        assertEquals(listOf(500, 500, 500, 500), calls.map { it.size })
        assertEquals((1L..2000L).toList(), calls.flatten())
        assertNull(subtitleQueueRow(track, null, hints[1]).workSourceId)
        assertNull(subtitleQueueRow(tracks[1], null, hints[2]).fileKey)
        assertEquals("RJ01234567", subtitleQueueRow(tracks[2], null, hints[3]).workSourceId)
    }

    @Test fun newestDoneJobPerKeyIsSelectedBeforeCheckingIdentity() {
        val key = "asmr:RJ01234567:key:one"
        val old = WhisperJobEntity(
            id = 1, title = "one", fingerprint = "a", trackId = 1, localPath = null, remoteJobId = null,
            status = DownloadStatus.DONE, progress = 1f, error = null, awaitRemoteUrl = null,
        )
        val newer = old.copy(id = 2, awaitRemoteUrl = "asmr:RJ01234567:key:other")
        val legacy = old.copy(id = 3, trackId = null, awaitRemoteUrl = key)
        val local = old.copy(id = 4, trackId = null, localPath = "/audio.wav")
        val jobs = DoneSubtitleJobs(listOf(local, newer, old, legacy))
        assertNull(jobs.find(1, "asmr:RJ01234567:key:third", null))
        assertEquals(legacy, jobs.find(1, key, null))
        assertEquals(local, jobs.find(1, key, "/audio.wav"))
        assertNull(jobs.find(2, null, null))
    }

    @Test fun directoryVisitsReuseScopeButNeverDisplayAnotherRequestsResult() {
        val root = WorkFolderRequest(listOf(1), TrackSource.ASMR)
        val sub = WorkFolderRequest(listOf(1, 2), TrackSource.ASMR)
        assertEquals(root.matchScope, sub.matchScope)
        assertNotEquals(root.matchScope, WorkFolderRequest(listOf(1), TrackSource.DLSITE).matchScope)
        assertNotEquals(root.matchScope, WorkFolderRequest(listOf(3), TrackSource.ASMR).matchScope)
        val result = FilteredWorkFolder(root, false, true, LibraryListing(emptyList(), emptyList()))
        assertTrue(result.isCurrent(root, false, true))
        assertFalse(result.isCurrent(root, false, false))
        assertFalse(result.isCurrent(root, true, true))
        assertFalse(result.isCurrent(sub, false, true))
        assertFalse(result.isCurrent(WorkFolderRequest(root.pathIds, root.source), false, true))
    }

    @Test fun navigationReusesScanAndRetryReplacesFailure() = runBlocking {
        withTimeout(5_000) {
            val root = WorkFolderRequest(listOf(1), TrackSource.ASMR)
            val requests = MutableStateFlow(root)
            val retry = MutableStateFlow(0)
            val scans = mutableListOf<MatchScope>()
            val results = filteredWorkListings(
                requests, flowOf(false to true), retry,
                folder = { _, _ -> flowOf(LibraryListing(emptyList(), listOf(LibraryEntry.Audio(track)))) },
                matches = { _, _, scope ->
                    scans += scope
                    flowOf(if (scans.size == 1) null else LibraryMatches(null, setOf(track.id)))
                },
            ).filterNotNull().produceIn(this)
            try {
                assertNull(results.receive().listing)
                retry.value++
                assertEquals(1, results.receive().listing?.entries?.size)
                val child = WorkFolderRequest(listOf(1, 3), root.source)
                requests.value = child
                assertTrue(results.receive().request === child)
                requests.value = root
                assertTrue(results.receive().request === root)
                assertEquals(listOf(root.matchScope, root.matchScope), scans)
                requests.value = WorkFolderRequest(listOf(1), TrackSource.DLSITE)
                assertEquals(TrackSource.DLSITE, results.receive().request.source)
                assertEquals(3, scans.size)
            } finally {
                results.cancel()
            }
        }
    }

    @Test fun disablingFilterCancelsUnfinishedScanAndEmitsUnfilteredList() = runBlocking {
        withTimeout(5_000) {
            val flags = MutableStateFlow(false to true)
            val started = CompletableDeferred<Unit>()
            val cancelled = CompletableDeferred<Unit>()
            val list = LibraryListing(emptyList(), listOf(LibraryEntry.Audio(track)))
            val results = filteredWorkListings(
                flowOf(WorkFolderRequest(listOf(1), null)), flags, flowOf(0),
                folder = { _, _ -> flowOf(list) },
                matches = { _, subtitles, _ ->
                    if (!subtitles) flowOf(LibraryMatches(null, null)) else flow {
                        started.complete(Unit)
                        try {
                            kotlinx.coroutines.awaitCancellation()
                        } finally {
                            cancelled.complete(Unit)
                        }
                    }
                },
            ).filterNotNull().produceIn(this)
            try {
                started.await()
                flags.value = false to false
                cancelled.await()
                val result = results.receive()
                assertFalse(result.subtitlesOnly)
                assertEquals(list, result.listing)
            } finally {
                results.cancel()
            }
        }
    }

    @Test fun onlyAncestorsOfIntersectionAndSubtitlePlaybackCandidatesSurvive() {
        val tree = listOf(
            FolderEntity(id = 1, name = "root", position = 0),
            FolderEntity(id = 2, parentId = 1, name = "a", position = 0),
            FolderEntity(id = 3, parentId = 2, name = "b", position = 0),
            FolderEntity(id = 4, parentId = 1, name = "other", position = 1),
        )
        val tracks = listOf(track, track.copy(id = 2, folderId = 4), track.copy(id = 3, folderId = 4))
        val matches = LibraryMatches(setOf(1, 2), setOf(1, 3)).withParents(tracks, tree.associateBy { it.id })
        assertEquals(setOf(1L, 2L, 3L), matches.parents)
        val result = matches.apply(LibraryListing(tree, tracks.map { LibraryEntry.Audio(it) }))
        assertEquals(listOf(LibraryEntry.Audio(track, true)), result.entries)
        assertEquals(listOf(track, tracks.last()), result.playbackCandidates)
    }
}
