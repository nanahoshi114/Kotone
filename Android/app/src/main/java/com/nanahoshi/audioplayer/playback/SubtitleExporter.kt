package com.nanahoshi.audioplayer.playback

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.nanahoshi.audioplayer.data.CacheStore
import com.nanahoshi.audioplayer.data.safeSnapshot
import com.nanahoshi.audioplayer.data.sanitizeEntryName
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class SubtitleExportFormat(val extension: String) { SRT("srt"), LRC("lrc") }

data class SubtitleExportSnapshot(
    val trackTitle: String,
    val unshiftedCues: List<SubtitleCue>,
    val appliedOffsetMs: Long,
    val trackDurationMs: Long,
)

fun formatSubtitlesForExport(
    snapshot: SubtitleExportSnapshot,
    format: SubtitleExportFormat,
    displayMode: SubtitleDisplayMode,
    includeOffset: Boolean,
): String {
    val effectiveCues = if (includeOffset && snapshot.appliedOffsetMs != 0L) {
        offsetCues(snapshot.unshiftedCues, snapshot.appliedOffsetMs)
    } else snapshot.unshiftedCues
    val mode = if (effectiveCues.hasTranslation()) displayMode else SubtitleDisplayMode.ORIGINAL
    val cues = effectiveCues.sortedBy { it.startMs }
    return when (format) {
        SubtitleExportFormat.SRT -> buildString {
            var number = 1
            cues.forEachIndexed { index, cue ->
                val body = cue.line(mode).lineSequence().filterNot { it.isBlank() }.joinToString("\r\n")
                if (body.isEmpty()) return@forEachIndexed
                val start = cue.startMs.coerceAtLeast(0L)
                val end = cue.endMs.takeIf { it != Long.MAX_VALUE && it > start }
                    ?: cues.getOrNull(index + 1)?.startMs?.takeIf { it > start }
                    ?: snapshot.trackDurationMs.takeIf { it > start }
                    ?: (start + 5_000L)
                append(number++).append("\r\n")
                append(srtTime(start)).append(" --> ").append(srtTime(end.coerceAtLeast(start + 1)))
                append("\r\n").append(body).append("\r\n\r\n")
            }
        }
        SubtitleExportFormat.LRC -> buildString {
            val blocks = cues.mapNotNull { cue ->
                val lines = mutableListOf<String>()
                fun emit(text: String) {
                    val line = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
                    if (line.isNotEmpty()) lines += line
                }
                if (mode == SubtitleDisplayMode.BILINGUAL) {
                    emit(cue.text)
                    val translation = cue.translation?.trim().orEmpty()
                    if (translation.isNotEmpty() && translation != cue.text.trim()) emit(translation)
                } else emit(cue.line(mode))
                if (lines.isEmpty()) null else LrcCueBlock(cue.startMs.coerceAtLeast(0L), lines)
            }
            val hasCollision = blocks.map { it.ms / 10 }.toSet().size != blocks.size
            if (!hasCollision) {
                for (block in blocks) {
                    val stamp = String.format(
                        Locale.ROOT, "[%02d:%02d.%02d]",
                        block.ms / 60000, block.ms / 1000 % 60, block.ms % 1000 / 10,
                    )
                    for (line in block.lines) append(stamp).append(line).append('\n')
                }
            } else {
                var previousMs: Long? = null
                for (block in blocks) {
                    var ms = block.ms
                    previousMs?.let { previous -> if (ms <= previous) ms = previous + 1L }
                    previousMs = ms
                    val stamp = String.format(
                        Locale.ROOT, "[%02d:%02d.%03d]",
                        ms / 60000, ms / 1000 % 60, ms % 1000,
                    )
                    for (line in block.lines) append(stamp).append(line).append('\n')
                }
            }
        }
    }
}

private data class LrcCueBlock(val ms: Long, val lines: List<String>)

private fun srtTime(ms: Long): String = String.format(
    Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000,
)

fun suggestedSubtitleExportFileName(trackTitle: String, format: SubtitleExportFormat): String {
    val title = safeSnapshot(trackTitle)?.takeUnless { "://" in it || it.startsWith('/') || it.startsWith('\\') }
    val base = sanitizeEntryName(title.orEmpty().filterNot { it.isISOControl() }.trim('.', ' ').ifBlank { "subtitle" })
    return base.take(80) + "." + format.extension
}

// CacheStore protects against global trimming but exposes no lease query for local cleanup.
private val activeShares = ConcurrentHashMap.newKeySet<File>()

internal fun releaseSubtitleShare(cache: CacheStore, dir: File) {
    cache.release(dir)
    activeShares.remove(dir)
}

suspend fun writeSubtitleShareFile(
    context: Context,
    cache: CacheStore,
    fileName: String,
    content: String,
): Pair<File, Uri> {
    val root = File(context.cacheDir, "external-open/subtitles")
    val dir = File(root, UUID.randomUUID().toString())
    try {
        return withContext(Dispatchers.IO) {
            require(fileName == File(fileName).name && fileName !in listOf("", ".", ".."))
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60_000L
            root.listFiles()?.forEach {
                if (it.isDirectory && it.lastModified() < cutoff && it !in activeShares) it.deleteRecursively()
            }
            activeShares.add(dir)
            cache.protect(dir)
            check(dir.mkdirs())
            val file = File(dir, fileName)
            file.writeText(content, Charsets.UTF_8)
            dir to FileProvider.getUriForFile(context, context.packageName + ".files", file)
        }
    } catch (failure: Throwable) {
        dir.deleteRecursively()
        releaseSubtitleShare(cache, dir)
        throw failure
    }
}
