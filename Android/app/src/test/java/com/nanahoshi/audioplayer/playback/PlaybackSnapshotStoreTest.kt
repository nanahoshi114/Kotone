package com.nanahoshi.audioplayer.playback

import android.service.quicksettings.Tile
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class PlaybackSnapshotStoreTest {
    private class Disk : SnapshotPersistence {
        var saved = WidgetMedia()
        var writes = 0
        override fun read() = saved
        override fun write(media: WidgetMedia) {
            saved = media
            writes++
        }
    }

    @Test fun restartRestoresMetadataNotLivePlaybackOrTimer() {
        val disk = Disk()
        val store = PlaybackSnapshotStore(disk)
        val media = WidgetMedia("7", "Title", "Artist", "cover")
        store.update { it.copy(media = media, hasActiveMedia = true) }
        store.update { it.copy(media = media.copy(isPlaying = true), sleepTimerActive = true, deadlineEpochMs = 42) }
        store.update { it.copy(desktopSubtitleEnabled = true) }
        store.update { it }
        assertTrue(store.snapshots.value.media.isPlaying)
        assertEquals(42L, store.snapshots.value.deadlineEpochMs)
        assertTrue(store.snapshots.value.desktopSubtitleEnabled)
        store.update { it.copy(media = WidgetMedia("trial:1")) }
        assertEquals(1, disk.writes)
        assertEquals(PlaybackSnapshot(media), PlaybackSnapshotStore(disk).snapshots.value)
        store.stopped()
        assertEquals(media, store.snapshots.value.media)
        store.update { it.copy(media = WidgetMedia()) }
        assertFalse(PlaybackSnapshotStore(disk).snapshots.value.media.hasQueue)
    }

    @Test fun passiveReadsAndConcurrentDemand() {
        val builds = AtomicInteger()
        val controller by controllerConnection { builds.incrementAndGet() }
        val store = PlaybackSnapshotStore(Disk())
        repeat(10) { sleepTileState(store.snapshots.value) }
        assertEquals(0, builds.get())
        List(12) { thread { controller.hashCode() } }.forEach { it.join() }
        assertEquals(1, builds.get())
    }

    @Test fun coldActionCannotTakeOverNewQueueOrTrial() {
        val owner = QueueOwnership()
        val initial = owner.queueGeneration
        assertTrue(owner.acceptsWidget(initial, WidgetAction.TOGGLE))
        owner.beginTrial(SuspendedQueueSnapshot(7, 0, 0, false, 0))
        assertFalse(owner.acceptsWidget(initial, WidgetAction.TOGGLE))
        assertFalse(owner.acceptsWidget(owner.queueGeneration, WidgetAction.NEXT))
        assertTrue(owner.acceptsWidget(owner.queueGeneration, WidgetAction.TOGGLE))
        owner.advance()
        assertFalse(owner.acceptsWidget(initial, WidgetAction.TOGGLE))
    }

    @Test fun widgetRoutes() {
        for (action in WidgetAction.entries) {
            assertEquals(WidgetAction.OPEN, widgetRoute(false, action))
            assertEquals(action, widgetRoute(true, action))
        }
        assertEquals(160, WIDGET_COVER_SIZE)
    }

    @Test fun tilesRequireLiveMediaAndOverlayPermission() {
        assertEquals(Tile.STATE_ACTIVE, desktopTileState(true, true))
        assertEquals(Tile.STATE_INACTIVE, desktopTileState(true, false))
        assertEquals(Tile.STATE_INACTIVE, desktopTileState(false, true))
        val idle = PlaybackSnapshot(WidgetMedia("1"))
        assertEquals(Tile.STATE_UNAVAILABLE, sleepTileState(idle))
        val active = idle.copy(hasActiveMedia = true)
        assertEquals(Tile.STATE_INACTIVE, sleepTileState(active))
        assertEquals(Tile.STATE_ACTIVE, sleepTileState(active.copy(sleepTimerActive = true)))
    }
}
