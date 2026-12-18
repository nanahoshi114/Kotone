package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.asmr.WorkFacts
import com.nanahoshi.audioplayer.data.db.*
import com.nanahoshi.audioplayer.playback.PlaybackContextBuilder
import com.nanahoshi.audioplayer.playback.QueuePlayable
import com.nanahoshi.audioplayer.ui.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LibraryMetadataFilterTest {
    private val facts = WorkFacts("Original", "Studio", listOf(" Voice ", "voice"), listOf("Tag", "Tag"), "2025-01-01", "RJ01234567")
    private val root = FolderEntity(1, name = "Z", position = 0, asmrSourceId = facts.sourceId, workMeta = facts.toJson())
    private val track = TrackEntity(1, TrackSource.ASMR, "B", "Singer", 1, null, null, null, null, null, 1, 1)
    private val identity = ContentIdentity("asmr:RJ01234567:key:a", "rj:RJ01234567", TrackSource.ASMR)

    @Test fun metadataCooldownIsPerWorkAndCancellationReleasesReservation() = runBlocking {
        var now = 0L
        val attempts = MetadataAttempts { now }
        val key = 1L to "RJ01234567"
        var runs = 0
        val failure = runCatching {
            attempts.run(key) {
                attempts.run(key) { runs++ }
                now = 100
                error("offline")
            }
        }
        assertTrue(failure.isFailure)
        now += 599_999
        attempts.run(key) { runs++ }
        assertEquals(0, runs)
        now++
        val cancelled = runCatching { attempts.run(key) { throw CancellationException() } }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        attempts.run(key) { runs++ }
        now += 600_000
        attempts.run(key) { runs++ }
        assertEquals(1, runs)
        attempts.run(1L to "RJ02345678") { runs++ }
        assertEquals(2, runs)
    }

    @Test fun invalidOriginalAncestorInvalidatesWholeDefaultPath() {
        val parent = FolderEntity(2, 1, "missing", 0, contentSource = TrackSource.DLSITE.name)
        val child = parent.copy(id = 3, parentId = 2, name = "child")
        val rows = listOf(track, track.copy(id = 2, folderId = 3))
        val tree = workEntryIndex(root, listOf(root, parent, child), rows, emptyMap())
        val pref = WorkListeningPrefEntity(tree.workKey, defaultFolderId = 3, updatedAtMs = 0)
        val original = LibraryRepository.OriginalContents(setOf(3L), emptySet(), emptySet())
        assertEquals(rows, visibleWorkTracks(tree, rows, HiddenEntries(), pref, original))
    }

    @Test fun searchAndFacetsUseCachedFacts() {
        val folders = listOf(root, root.copy(id = 2, asmrSourceId = "RJ12345678", workMeta = facts.copy(vas = listOf("Voice", "A")).toJson()))
        val index = LibraryMetadata().update(folders)
        assertSame(index.facts[1], index.update(folders).facts[1])
        assertTrue(index.update(listOf(root.copy(workMeta = null))).facts.isEmpty())
        for (query in listOf("studio", "voice", "original", "singer")) {
            val found = searchListing(query, LibrarySort.NAME, folders, listOf(track), emptyList(), facts = index.facts)
            assertTrue(root in found.folders)
            assertTrue(applySearchSourceFilter(found, LibrarySourceFilter.LOCAL).folders.isEmpty())
            assertTrue(searchListing(query, LibrarySort.NAME, folders, listOf(track), emptyList(), 2, index.facts).folders.isEmpty())
        }
        assertEquals(listOf(2, 1), index.facets().getValue(LibraryFacetKind.VA).map { it.workCount })
        assertEquals(2, index.facets().getValue(LibraryFacetKind.TAG).single().workCount)
        assertTrue(facts.copy(circle = "").needsLibraryMeta())
    }

    @Test fun rootOrderAndPlaybackAreIndependent() {
        val folders = listOf(root.copy(id = 3, name = "A", addedAt = 2, workMeta = null),
            root.copy(id = 2, name = "B", addedAt = 2, workMeta = null), root)
        val index = LibraryMetadata().update(folders)
        val states = mapOf(1L to WorkActivity(WorkCompletionStatus.COMPLETED, 100))
        fun order(sort: LibrarySort) = LibraryListing(folders, emptyList()).project(sort, index, states,
            null, WorkCompletionFilter.ALL).folders.map { it.id }
        assertEquals(listOf(3L, 2L, 1L), order(LibrarySort.NAME))
        assertEquals(listOf(2L, 3L, 1L), order(LibrarySort.ADDED))
        assertEquals(listOf(1L, 2L, 3L), order(LibrarySort.RECENT_PLAYED))
        assertEquals(listOf(1L, 2L, 3L), order(LibrarySort.RELEASE_DATE))
        for (mode in LibrarySort.entries) {
            val context = PlaybackContextBuilder.tracks(listOf(track, track.copy(id = 2, title = "A")), 0,
                effectiveLibrarySort(mode, root.id))!!
            assertEquals(listOf(2L, 1L), context.items.map { (it as QueuePlayable.Saved).track.id })
            assertEquals(1, context.startIndex)
        }
    }

    @Test fun hiddenSubtreeDefaultFolderAndLegacyProgress() {
        val child = FolderEntity(2, 1, "child", 0)
        val rows = listOf(track, track.copy(id = 2, folderId = 2), track.copy(id = 3, source = TrackSource.DLSITE))
        val tree = workEntryIndex(root, listOf(root, child), rows, mapOf(1L to identity))
        val hidden = tree.hidden(listOf(HiddenWorkEntryEntity(tree.workKey, "FOLDER", tree.folders.getValue(2).key, 0)))
        val pref = WorkListeningPrefEntity(tree.workKey, defaultFolderId = 2, updatedAtMs = 0)
        val original = LibraryRepository.OriginalContents(emptySet(), emptySet(), emptySet())
        assertEquals(listOf(track), visibleWorkTracks(tree, rows, hidden, pref, original))
        assertEquals(listOf(rows[1]), visibleWorkTracks(tree, rows, HiddenEntries(), pref, original))
        val row = ListeningProgressEntity("asmr:RJ1234567:key:a", "rj:RJ1234567", positionMs = 0, durationMs = 1,
            completed = true, lastPlayedAtMs = 4, titleSnapshot = "", sourceKind = "ASMR")
        val progress = mapOf(row.contentKey to row)
        val exact = row.copy(contentKey = identity.contentKey, completed = false, lastPlayedAtMs = 12)
        fun activity(position: Long) = activityFor(listOf(identity),
            progress + (identity.contentKey to exact.copy(positionMs = position)), emptyMap())
        assertEquals(WorkActivity(WorkCompletionStatus.COMPLETED, 4), activity(0))
        assertEquals(WorkActivity(WorkCompletionStatus.IN_PROGRESS, 12), activity(1))
        assertEquals(WorkCompletionStatus.UNSTARTED, activityFor(emptyList(), progress, emptyMap()).status)
        assertEquals(WorkCompletionStatus.UNSTARTED, activityFor(listOf(identity), emptyMap(), emptyMap()).status)
        assertEquals(WorkCompletionStatus.IN_PROGRESS, activityFor(listOf(identity, null), progress, emptyMap()).status)
        assertEquals(WorkActivity(WorkCompletionStatus.COMPLETED, 8),
            activityFor(listOf(identity), progress, mapOf(identity.contentKey to 8)))
    }

    @Test fun activeFilterCountIncludesSourceAtRootOnly() {
        val facet = LibraryFacetFilter(LibraryFacetKind.TAG, "Tag")
        assertEquals(
            0,
            countActiveLibraryFilters(
                isRoot = true,
                sourceFilter = LibrarySourceFilter.ALL,
                offlineOnly = false,
                withSubtitlesOnly = false,
                completionFilter = WorkCompletionFilter.ALL,
                activeFacet = null,
            ),
        )
        assertEquals(
            5,
            countActiveLibraryFilters(
                isRoot = true,
                sourceFilter = LibrarySourceFilter.ASMR,
                offlineOnly = true,
                withSubtitlesOnly = true,
                completionFilter = WorkCompletionFilter.IN_PROGRESS,
                activeFacet = facet,
            ),
        )
        assertEquals(
            0,
            countActiveLibraryFilters(
                isRoot = false,
                sourceFilter = LibrarySourceFilter.BILIBILI,
                offlineOnly = false,
                withSubtitlesOnly = false,
                completionFilter = WorkCompletionFilter.COMPLETED,
                activeFacet = facet,
            ),
        )
        assertEquals(
            1,
            countActiveLibraryFilters(
                isRoot = false,
                sourceFilter = LibrarySourceFilter.BILIBILI,
                offlineOnly = true,
                withSubtitlesOnly = false,
                completionFilter = WorkCompletionFilter.COMPLETED,
                activeFacet = facet,
            ),
        )
        assertEquals(
            2,
            countActiveLibraryFilters(
                isRoot = false,
                sourceFilter = LibrarySourceFilter.YOUTUBE,
                offlineOnly = true,
                withSubtitlesOnly = true,
                completionFilter = WorkCompletionFilter.UNSTARTED,
                activeFacet = facet,
            ),
        )
    }
}
