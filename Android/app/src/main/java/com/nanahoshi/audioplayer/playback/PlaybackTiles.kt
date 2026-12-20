package com.nanahoshi.audioplayer.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.net.toUri
import com.nanahoshi.audioplayer.MainActivity
import com.nanahoshi.audioplayer.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun desktopTileState(enabled: Boolean, permitted: Boolean) =
    if (enabled && permitted) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE

internal fun sleepTileState(snapshot: PlaybackSnapshot) = when {
    !snapshot.media.isPlaying && !snapshot.hasActiveMedia -> Tile.STATE_UNAVAILABLE
    snapshot.sleepTimerActive -> Tile.STATE_ACTIVE
    else -> Tile.STATE_INACTIVE
}

abstract class PlaybackTile : TileService() {
    private var listener: Job? = null
    internal abstract fun stateOf(snapshot: PlaybackSnapshot): Int

    override fun onStartListening() {
        super.onStartListening()
        listener?.cancel()
        listener = CoroutineScope(Dispatchers.Main.immediate).launch {
            application.graph().playbackSnapshots.snapshots.collect { snapshot ->
                qsTile?.apply {
                    state = stateOf(snapshot)
                    updateTile()
                }
            }
        }
    }

    override fun onStopListening() {
        listener?.cancel()
        super.onStopListening()
    }

    override fun onDestroy() {
        listener?.cancel()
        super.onDestroy()
    }
}

class DesktopSubtitleTileService : PlaybackTile() {
    override fun stateOf(snapshot: PlaybackSnapshot) =
        desktopTileState(snapshot.desktopSubtitleEnabled, Settings.canDrawOverlays(this))

    override fun onClick() {
        val display = application.graph().subtitleDisplay
        if (Settings.canDrawOverlays(this)) {
            display.enableDesktop(!display.desktop.value.enabled)
            return
        }
        val settings = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri())
        if (settings.resolveActivity(packageManager) == null || !collapse(settings)) {
            collapse(Intent(this, MainActivity::class.java))
        }
    }

    private fun collapse(intent: Intent) = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else collapseLegacy(intent)
    }.isSuccess

    // The PendingIntent overload does not exist on API 24–33.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun collapseLegacy(intent: Intent) {
        check(Build.VERSION.SDK_INT < 34)
        startActivityAndCollapse(intent)
    }
}

class SleepTimerTileService : PlaybackTile() {
    override fun stateOf(snapshot: PlaybackSnapshot) = sleepTileState(snapshot)

    override fun onClick() {
        val graph = application.graph()
        val state = stateOf(graph.playbackSnapshots.snapshots.value)
        if (state == Tile.STATE_UNAVAILABLE) return
        val timer = graph.player.coordinator.sleep ?: return
        if (state == Tile.STATE_ACTIVE) timer.cancel() else timer.minutes(30 * 60_000L)
    }
}
