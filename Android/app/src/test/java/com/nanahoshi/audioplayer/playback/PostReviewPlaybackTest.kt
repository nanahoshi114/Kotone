package com.nanahoshi.audioplayer.playback

import androidx.media3.common.Player
import com.nanahoshi.audioplayer.data.LocalAudio
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PostReviewPlaybackTest {
    @get:Rule val temp = TemporaryFolder()
    private val detached = QueuedTrack(1, 0, null, TrackSource.LOCAL, "a", null, 0, null,
        null, null, null, null, null, null, "RJ01234567", "intro.mp3")

    @Test fun refreshRetainsSuppressionAndBufferingPauses() {
        val owner = QueueOwnership()
        owner.repeatFor(7, Player.REPEAT_MODE_ONE, true)
        val selection = SuspendedQueueSnapshot(7, 1, 1200, true, Player.REPEAT_MODE_ONE)
        assertEquals(selection.copy(repeatMode = Player.REPEAT_MODE_OFF), selection.forBindingRefresh(owner))
        assertEquals(PlaybackToggle.PAUSE, widgetToggle(Player.STATE_BUFFERING, true))
        assertEquals(PlaybackToggle.REPLAY, widgetToggle(Player.STATE_ENDED, true))
    }

    @Test fun coldWidgetUsesDetachedLocalTarget() = runBlocking {
        val file = temp.newFile().apply { writeText("a") }
        val row = detached.copy(remoteUrl = file.path)
        assertTrue(row.widgetPlayable { LocalAudio.hasStoredCopy(remoteUrl) })
        assertFalse(detached.widgetPlayable { LocalAudio.hasStoredCopy(remoteUrl) })
    }

    @Test fun staleOrUnreadableColdWidgetRoutesToActivity() = runBlocking {
        val stale = WidgetMedia("1", "old")
        val unresolved = detached.copy(source = TrackSource.ASMR, workno = null, fileKey = null)
        for (row in listOf(null, detached.copy(queueItemId = 2), detached, unresolved)) {
            val media = coldWidgetMedia(stale.id, row) { queueItemId != 1L }
            assertEquals(WidgetAction.OPEN, widgetRoute(media.hasQueue, WidgetAction.TOGGLE))
        }
        assertTrue(coldWidgetMedia(null, detached) { true }.hasQueue)
        assertTrue(coldWidgetMedia("1", detached) { true }.hasQueue)
    }

    @Test fun survivingWaiterRetriesCancelledOwner() = runBlocking {
        val probes = TagProbes<String>()
        val owner = async(start = CoroutineStart.UNDISPATCHED) {
            probes.load("key") { kotlinx.coroutines.awaitCancellation() }
        }
        val result = EmbeddedMediaMetadata()
        val waiter = async(start = CoroutineStart.UNDISPATCHED) { probes.load("key") { result } }
        owner.cancel()
        assertSame(result, withTimeout(2000) { waiter.await() })
        assertSame(result, probes.load("key") { error("cache miss") })
    }

    @Test fun slowProbeOnlyBlocksSameKey() = runBlocking {
        val probes = TagProbes<String>()
        val gate = CompletableDeferred<Unit>()
        val slow = async(start = CoroutineStart.UNDISPATCHED) {
            probes.load("a") { gate.await(); EmbeddedMediaMetadata() }
        }
        val shared = async(start = CoroutineStart.UNDISPATCHED) { probes.load("a") { error("duplicate") } }
        withTimeout(2000) { probes.load("b") { EmbeddedMediaMetadata() } }
        assertFalse(shared.isCompleted)
        gate.complete(Unit)
        assertSame(slow.await(), shared.await())
        assertSame(slow.await(), probes.load("a") { error("cache miss") })
    }

    @Test fun cancelledProbeDoesNotPoisonRetriesOrCacheAnOpen() = runBlocking {
        val opens = TagProbes<String>(retain = false)
        val stalled = async(start = CoroutineStart.UNDISPATCHED) {
            opens.load("file") { kotlinx.coroutines.awaitCancellation() }
        }
        stalled.cancel()
        stalled.join()
        val fresh = EmbeddedMediaMetadata()
        assertSame(fresh, opens.load("file") { fresh })
        assertNotSame(fresh, opens.load("file") { EmbeddedMediaMetadata() })
    }

    @Test fun detachedLibraryAndNoneOverrideEmbeddedLyrics() = runBlocking {
        for (source in listOf(TrackSource.ASMR, TrackSource.DLSITE)) {
            val row = detached.copy(source = source)
            val saved = row.detachedSubtitleTrack { identity ->
                assertEquals(source, identity.source)
                row.toTrack().copy(id = 9)
            }
            assertEquals(9L, saved?.id)
            val empty = TrackSubtitles(emptyList())
            assertSame(empty, empty.withEmbeddedFallback(saved != null, { "" }) { error("NONE") })
            val cues = listOf(SubtitleCue(0, 1, "library"))
            val library = TrackSubtitles(cues, sourceKind = SubtitleSourceKind.LIBRARY_FILE)
            assertSame(library, library.withEmbeddedFallback(false, { "" }) { error("library") })
            assertEquals(SubtitleSourceKind.EMBEDDED, empty.withEmbeddedFallback(false, { "" }) { cues }.sourceKind)
        }
    }
}
