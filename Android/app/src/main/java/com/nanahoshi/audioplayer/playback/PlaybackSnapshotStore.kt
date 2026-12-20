package com.nanahoshi.audioplayer.playback

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class WidgetMedia(
    val id: String? = null,
    val title: String = "",
    val artist: String = "",
    val coverUri: String? = null,
    val isPlaying: Boolean = false,
) {
    val hasQueue get() = id != null
}

internal data class PlaybackSnapshot(
    val media: WidgetMedia = WidgetMedia(),
    val hasActiveMedia: Boolean = false,
    val sleepTimerActive: Boolean = false,
    val deadlineEpochMs: Long? = null,
    val desktopSubtitleEnabled: Boolean = false,
)

internal interface SnapshotPersistence {
    fun read(): WidgetMedia
    fun write(media: WidgetMedia)
}

private class SnapshotPreferences(context: Context) : SnapshotPersistence {
    private val prefs = context.getSharedPreferences("playback_snapshot", Context.MODE_PRIVATE)
    override fun read() = WidgetMedia(
        prefs.getString("id", null), prefs.getString("title", null).orEmpty(),
        prefs.getString("artist", null).orEmpty(), prefs.getString("cover", null),
    )

    override fun write(media: WidgetMedia) {
        prefs.edit {
            putString("id", media.id)
            putString("title", media.title)
            putString("artist", media.artist)
            putString("cover", media.coverUri)
        }
    }
}

// Only formal queue metadata survives process death. Timers and playback belong to the live service.
internal class PlaybackSnapshotStore(private val disk: SnapshotPersistence) {
    constructor(context: Context) : this(SnapshotPreferences(context))

    private var durable = disk.read().copy(isPlaying = false)
    private val current = MutableStateFlow(PlaybackSnapshot(durable))
    val snapshots = current.asStateFlow()

    @Synchronized
    fun update(change: (PlaybackSnapshot) -> PlaybackSnapshot) {
        val next = change(current.value)
        if (next == current.value) return
        val saved = next.media.copy(isPlaying = false)
        if (!isTrialMediaId(saved.id) && durable != saved) {
            disk.write(saved)
            durable = saved
        }
        current.value = next
    }

    @Synchronized
    fun stopped() {
        current.value = PlaybackSnapshot(durable, desktopSubtitleEnabled = current.value.desktopSubtitleEnabled)
    }
}

internal enum class WidgetAction { OPEN, TOGGLE, PREVIOUS, NEXT }

internal fun widgetRoute(hasQueue: Boolean, action: WidgetAction) =
    if (hasQueue) action else WidgetAction.OPEN

internal const val WIDGET_COVER_SIZE = 160
