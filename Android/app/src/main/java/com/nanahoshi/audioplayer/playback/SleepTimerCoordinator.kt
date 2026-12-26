package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.jaSplitEntry
import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import com.nanahoshi.audioplayer.japaneseasmr.jaWorkPathKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SleepTimerState {
    data object Off : SleepTimerState
    data class Minutes(val totalMs: Long) : SleepTimerState
    data class EndOfTrack(val mediaId: String) : SleepTimerState
    data class EndOfChapter(val queueItemId: Long, val boundaryMs: Long) : SleepTimerState
}

internal class SleepSignals {
    val state = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
    val remaining = MutableStateFlow<Long?>(null)
    val notice = MutableStateFlow<Long?>(null)
}

internal interface SleepOutput {
    var volume: Float
    var pauseAtEnd: Boolean
    val mediaId: String?
    val positionMs: Long
    val durationMs: Long
    val playing: Boolean
    fun pause()
}

/** All operations, including listener callbacks, run on the service player thread. */
internal class SleepTimerCoordinator(
    private val scope: CoroutineScope,
    private val output: SleepOutput,
    private val signals: SleepSignals,
    private val ownership: QueueOwnership,
    private val elapsedMs: () -> Long,
    private val chapterEnd: suspend (Long, Long, Long) -> Long?,
    private val onChapterUnavailable: () -> Unit = {},
    private val onStarted: () -> Unit = {},
    private val onExpired: () -> Unit = {},
) {
    private var timerGeneration = 0L
    private var worker: Job? = null
    private var lookupGeneration = 0L
    private var deadlineElapsedMs: Long = 0L
    private var activeTotalMs: Long = 0L
    private var originalVolume: Float? = null
    private val state get() = signals.state.value

    fun deadlineEpochMs(): Long? = if (state is SleepTimerState.Minutes) {
        System.currentTimeMillis() + (deadlineElapsedMs - elapsedMs()).coerceAtLeast(0L)
    } else null

    fun minutes(totalMs: Long) {
        if (totalMs <= 0) return
        cancel()
        val generation = timerGeneration
        val start = elapsedMs()
        deadlineElapsedMs = start + totalMs
        activeTotalMs = totalMs
        signals.state.value = SleepTimerState.Minutes(totalMs)
        signals.notice.value = null
        onStarted()
        worker = scope.launch {
            try {
                runCountdown(generation)
            } finally {
                if (generation == timerGeneration) finish(generation, false)
            }
        }
    }

    fun extend(deltaMs: Long): Boolean {
        if (deltaMs <= 0L || state !is SleepTimerState.Minutes || deadlineElapsedMs <= elapsedMs()) return false
        if (deltaMs > Long.MAX_VALUE - deadlineElapsedMs) return false
        restoreFadeVolume()
        deadlineElapsedMs += deltaMs
        activeTotalMs += deltaMs
        signals.state.value = SleepTimerState.Minutes(activeTotalMs)
        signals.remaining.value = (deadlineElapsedMs - elapsedMs()).coerceAtLeast(1L)
        return true
    }

    private suspend fun runCountdown(generation: Long) {
        while (generation == timerGeneration) {
            val left = deadlineElapsedMs - elapsedMs()
            if (left <= 0) {
                finish(generation, true)
                break
            }
            signals.remaining.value = left
            if (left <= 30_000 && output.playing) {
                val initial = originalVolume ?: output.volume.also { originalVolume = it }
                output.volume = initial * (left.toFloat() / minOf(30_000L, activeTotalMs))
            }
            delay(minOf(if (left <= 30_000) 100L else 1000L, left))
        }
    }

    fun track() {
        val id = output.mediaId ?: return
        cancel()
        signals.notice.value = null
        signals.state.value = SleepTimerState.EndOfTrack(id)
        output.pauseAtEnd = true
        onStarted()
    }

    fun chapter() {
        val id = output.mediaId?.toLongOrNull() ?: return
        val position = output.positionMs
        val duration = output.durationMs
        val lookup = ++lookupGeneration
        scope.launch {
            val end = chapterEnd(id, position, duration)
            if (end == null) {
                if (lookup == lookupGeneration && output.mediaId == id.toString()) {
                    onChapterUnavailable()
                }
                return@launch
            }
            if (lookup != lookupGeneration || output.mediaId != id.toString() ||
                end <= maxOf(position, output.positionMs)) return@launch
            cancel()
            val generation = timerGeneration
            worker = coroutineContext[Job]
            signals.notice.value = null
            signals.state.value = SleepTimerState.EndOfChapter(id, end)
            output.pauseAtEnd = true
            onStarted()
            while (generation == timerGeneration && output.mediaId == id.toString()) {
                if (output.positionMs >= end) {
                    finish(generation, true)
                    break
                }
                delay(50)
            }
        }
    }

    fun transition(id: String?) {
        lookupGeneration++
        val target = when (val current = state) {
            is SleepTimerState.EndOfTrack -> current.mediaId
            is SleepTimerState.EndOfChapter -> current.queueItemId.toString()
            else -> return
        }
        if (target != id) cancel()
    }

    fun handoffPaused() {
        if (state is SleepTimerState.Minutes) restoreFadeVolume()
    }

    private fun restoreFadeVolume() {
        val restore = originalVolume ?: return
        originalVolume = null
        output.volume = restore
    }

    fun playbackChanged(ended: Boolean = false) {
        if (ended && (state is SleepTimerState.EndOfTrack || state is SleepTimerState.EndOfChapter)) {
            finish(timerGeneration, true)
        } else if (!ended && state is SleepTimerState.Minutes && originalVolume != null) {
            cancel()
        }
    }

    fun cancel() = finish(timerGeneration, false)

    private fun finish(generation: Long, expired: Boolean) {
        if (generation != timerGeneration) return
        worker?.cancel()
        worker = null
        deadlineElapsedMs = 0L
        activeTotalMs = 0L
        lookupGeneration++
        val boundary = state is SleepTimerState.EndOfTrack || state is SleepTimerState.EndOfChapter
        signals.state.value = SleepTimerState.Off
        signals.remaining.value = null
        try {
            if (boundary) output.pauseAtEnd = false
            if (expired) {
                onExpired()
                ownership.expireSleep()
                signals.notice.value = System.currentTimeMillis()
                output.pause()
            }
        } finally {
            if (generation == timerGeneration) {
                timerGeneration++
                restoreFadeVolume()
            }
        }
    }
}

internal suspend fun AppDatabase.chapterBoundary(
    queueItemId: Long,
    positionMs: Long,
    resolver: ChapterResolver? = null,
    durationFallbackMs: Long = 0L,
): Long? = withContext(Dispatchers.IO) {
    val row = queue().snapshot().firstOrNull { it.queueItemId == queueItemId } ?: return@withContext null
    if (row.source == TrackSource.JAPANESE_ASMR) {
        val split = row.trackId?.let { jaChapterSplits().entryForTrack(it) } ?: jaSplitEntry(row.remoteUrl)
        if (split != null) return@withContext split.durationMs.takeIf { split.active && it > positionMs }
        val source = row.trackId?.let { jaDownloads().entryForTrack(it) }
            ?: row.localUri?.let { jaDownloads().entryForPath(it) }
            ?: if (row.workno != null && row.fileKey != null) jaDownloads().entry(row.workno, row.fileKey) else null
        if (source != null) {
            val active = jaChapterSplits().activeEntriesForSource(source.rj, jaWorkPathKey(source.relativePath))
            active.singleOrNull { positionMs in (it.actualStartUs / 1000) until (it.actualEndUs / 1000) }
                ?.actualEndUs?.div(1000)?.let { return@withContext it }
        }
    }
    val chapters = resolver?.resolve(row) ?: return@withContext null
    nextChapterBoundary(chapters, positionMs, maxOf(row.durationMs, durationFallbackMs))
}

internal fun nextChapterBoundary(chapters: List<JaChapter>, positionMs: Long, durationMs: Long): Long? {
    if (chapters.isEmpty()) return null
    return chapters.firstOrNull { it.startMs > positionMs }?.startMs
        ?: durationMs.takeIf { it > positionMs }
        ?: Long.MAX_VALUE
}
