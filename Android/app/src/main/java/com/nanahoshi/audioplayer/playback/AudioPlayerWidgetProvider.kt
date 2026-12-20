package com.nanahoshi.audioplayer.playback

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.nanahoshi.audioplayer.AudioPlayerApplication
import com.nanahoshi.audioplayer.MainActivity
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class AudioPlayerWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != CONTROL) return super.onReceive(context, intent)
        val action = WidgetAction.entries.firstOrNull { it.name == intent.getStringExtra("action") } ?: return
        val app = context.applicationContext as AudioPlayerApplication
        receiveAsync {
            val expectedId = app.graph.playbackSnapshots.snapshots.value.media.id
            val handled = tryWidgetRequest { app.graph.player.widgetAction(action, expectedId) }
            if (handled != true) {
                // Keep a direct activity PendingIntent for launchers that restrict background starts.
                render(app, WidgetMedia())
                app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as AudioPlayerApplication
        receiveAsync {
            val graph = app.graph
            val snapshots = graph.playbackSnapshots.snapshots
            val initial = snapshots.value
            if (initial.hasActiveMedia) {
                render(app, initial.media)
                return@receiveAsync
            }
            // An upgrade may have a Room queue but no snapshot yet. Never write from a passive read.
            val fallback = tryWidgetRequest { graph.db.restorableWidgetMedia(app, initial.media.id) }
            if (snapshots.value == initial) render(app, fallback ?: WidgetMedia())
        }
    }

    // Leave time within the broadcast budget to publish the OPEN route on failure.
    private suspend fun <T> tryWidgetRequest(block: suspend () -> T): T? = try {
        withTimeoutOrNull(6000) { block() }
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private fun receiveAsync(block: suspend () -> Unit) {
        val result = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                withTimeoutOrNull(8500) { block() }
            } catch (_: Exception) {
                // A stale launcher action must not crash the process or force a service start.
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        private const val CONTROL = "com.nanahoshi.audioplayer.WIDGET_CONTROL"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        private fun pending(context: Context, action: WidgetAction): PendingIntent {
            if (action == WidgetAction.OPEN) {
                return PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), FLAGS)
            }
            val control = Intent(context, AudioPlayerWidgetProvider::class.java)
                .setAction(CONTROL).putExtra("action", action.name)
            return PendingIntent.getBroadcast(context, action.ordinal, control, FLAGS)
        }

        internal suspend fun render(app: android.app.Application, media: WidgetMedia) {
            try {
                publish(app, media)
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                android.util.Log.w("AudioWidget", "Update failed: ${error.javaClass.simpleName}")
            }
        }

        private suspend fun publish(app: android.app.Application, media: WidgetMedia) {
            val expected = app.graph().playbackSnapshots.snapshots.value.media
            val manager = AppWidgetManager.getInstance(app) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(app, AudioPlayerWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = RemoteViews(app.packageName, R.layout.widget_audio_player).apply {
                setTextViewText(R.id.widget_title, media.title.ifBlank { app.getString(R.string.app_name) })
                setTextViewText(R.id.widget_artist, media.artist)
                setViewVisibility(R.id.widget_artist, if (media.artist.isBlank()) View.GONE else View.VISIBLE)
                setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher)
                setImageViewResource(
                    R.id.widget_toggle, if (media.isPlaying) R.drawable.ic_desktop_pause else R.drawable.ic_desktop_play,
                )
                setContentDescription(
                    R.id.widget_toggle, app.getString(if (media.isPlaying) R.string.a11y_pause else R.string.a11y_play),
                )
                fun bind(id: Int, action: WidgetAction) {
                    setOnClickPendingIntent(id, pending(app, widgetRoute(media.hasQueue, action)))
                }
                bind(R.id.widget_card, WidgetAction.OPEN)
                bind(R.id.widget_toggle, WidgetAction.TOGGLE)
                bind(R.id.widget_previous, WidgetAction.PREVIOUS)
                bind(R.id.widget_next, WidgetAction.NEXT)
            }
            manager.updateAppWidget(ids, views)
            val cover = media.coverUri?.takeIf { it.isNotBlank() } ?: return
            val bitmap = withContext(Dispatchers.IO) {
                val request = ImageRequest.Builder(app).data(cover)
                    .size(WIDGET_COVER_SIZE, WIDGET_COVER_SIZE).allowHardware(false).build()
                val result = app.imageLoader.execute(request) as? SuccessResult
                result?.drawable?.toBitmap(WIDGET_COVER_SIZE, WIDGET_COVER_SIZE)
            } ?: return
            currentCoroutineContext().ensureActive()
            if (app.graph().playbackSnapshots.snapshots.value.media != expected) return
            views.setImageViewBitmap(R.id.widget_cover, bitmap)
            manager.updateAppWidget(ids, views)
        }
    }
}
