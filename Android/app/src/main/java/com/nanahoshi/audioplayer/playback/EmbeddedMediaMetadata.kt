package com.nanahoshi.audioplayer.playback

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.MetadataRetriever
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal data class EmbeddedMediaMetadata(
    val chapters: List<JaChapter> = emptyList(),
    val cues: List<SubtitleCue> = emptyList(),
    val plainLyrics: String? = null,
)

internal fun displayedEmbeddedLyrics(text: String?): String? =
    text?.trim()?.takeIf { it.isNotEmpty() }

internal fun normalizeChapters(raw: List<JaChapter>, durationMs: Long): List<JaChapter> =
    raw.asSequence()
        .filter { it.startMs >= 0 && it.startMs < Long.MAX_VALUE && (durationMs <= 0 || it.startMs < durationMs) }
        .map { it.copy(title = it.title.take(256).replace('\u0000', ' ').trim()) }
        .filter { it.title.isNotEmpty() }
        .distinctBy { it.startMs }
        .sortedBy { it.startMs }
        .toList()

internal class TagProbes<K>(private val retain: Boolean = true) {
    private val lock = Mutex()
    private val cache = LinkedHashMap<K, EmbeddedMediaMetadata>(32, 0.75f, true)
    private val pending = mutableMapOf<K, CompletableDeferred<EmbeddedMediaMetadata>>()

    suspend fun load(key: K, probe: suspend () -> EmbeddedMediaMetadata): EmbeddedMediaMetadata {
        while (true) {
            val mine = CompletableDeferred<EmbeddedMediaMetadata>()
            val shared = lock.withLock {
                cache[key]?.let { return it }
                pending.getOrPut(key) { mine }
            }
            if (shared !== mine) {
                try {
                    return shared.await()
                } catch (_: CancellationException) {
                    // Only a surviving waiter may retry with its own descriptor and lifetime.
                    currentCoroutineContext().ensureActive()
                    lock.withLock { pending.remove(key, shared) }
                    continue
                }
            }
            try {
                val result = probe()
                if (retain) lock.withLock {
                    cache[key] = result
                    if (cache.size > 32) cache.remove(cache.keys.first())
                }
                mine.complete(result)
                return result
            } catch (error: Throwable) {
                mine.completeExceptionally(error)
                throw error
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { lock.withLock { pending.remove(key, mine) } }
            }
        }
    }
}

internal object EmbeddedTags {
    private data class Key(val uri: Uri, val size: Long, val modified: Long, val knownDurationMs: Long)
    private data class OpenKey(val uri: Uri, val knownDurationMs: Long)
    // Coalesce concurrent opens, but always recheck file attributes on a later request.
    private val opens = TagProbes<OpenKey>(retain = false)
    private val probes = TagProbes<Key>()

    suspend fun load(
        context: Context,
        path: String?,
        knownDurationMs: Long = 0L,
    ): EmbeddedMediaMetadata = withContext(Dispatchers.IO) {
        if (path.isNullOrBlank()) return@withContext EmbeddedMediaMetadata()
        val uri = if (path.startsWith('/')) Uri.fromFile(File(path)) else Uri.parse(path)
        if (uri.scheme != "file" && uri.scheme != "content") return@withContext EmbeddedMediaMetadata()
        opens.load(OpenKey(uri, knownDurationMs)) { read(context, uri, knownDurationMs) }
    }

    private suspend fun read(context: Context, uri: Uri, knownDurationMs: Long): EmbeddedMediaMetadata {
        return try {
            val resolver = context.contentResolver
            val fd = resolver.openFileDescriptor(uri, "r") ?: return EmbeddedMediaMetadata()
            ParcelFileDescriptor.AutoCloseInputStream(fd).use { stream ->
                val channel = stream.channel
                val size = channel.size()
                if (size <= 0) return EmbeddedMediaMetadata()
                channel.position(0)
                val modified = if (uri.scheme == "file") File(requireNotNull(uri.path)).lastModified()
                else runCatching {
                    val column = DocumentsContract.Document.COLUMN_LAST_MODIFIED
                    resolver.query(uri, arrayOf(column), null, null, null)?.use {
                        if (it.moveToFirst()) it.getLong(it.getColumnIndexOrThrow(column)) else null
                    }
                }.getOrNull() ?: 0L
                val key = Key(uri, size, modified, knownDurationMs)
                probes.load(key) {
                    extract(context, uri, readMp4Tags(channel, knownDurationMs)) { readMp3FrameInfo(channel) }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            EmbeddedMediaMetadata()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun extract(
        context: Context,
        uri: Uri,
        mp4: Mp4Tags,
        frameInfo: () -> Mp3FrameInfo?,
    ): EmbeddedMediaMetadata {
        val tags = EmbeddedTagCollector(frameInfo)
        tags.chapters.addAll(mp4.chapters)
        mp4.lyrics?.let(tags::lyrics)
        try {
            MetadataRetriever.Builder(context, MediaItem.fromUri(uri)).build().use { reader ->
                val groups = withTimeoutOrNull(8_000L) {
                    val future = reader.retrieveTrackGroups()
                    suspendCancellableCoroutine<androidx.media3.exoplayer.source.TrackGroupArray> { continuation ->
                        continuation.invokeOnCancellation { future.cancel(true) }
                        future.addListener({
                            continuation.resumeWith(runCatching { future.get() })
                        }, { it.run() })
                    }
                } ?: return@use
                for (i in 0 until minOf(groups.length, 32)) {
                    val group = groups[i]
                    for (j in 0 until minOf(group.length, 16)) {
                        val metadata = group.getFormat(j).metadata ?: continue
                        for (k in 0 until minOf(metadata.length(), 4096)) tags.add(metadata[k])
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // A failed Media3 probe must not discard independently parsed MP4 tags.
        }
        return tags.result()
    }
}

private val chapterKey = Regex("CHAPTER([0-9]{1,4})(NAME)?")
private val clock = Regex("""(\d{1,5}):([0-5]\d):([0-5]\d)(?:[.,](\d{1,3}))?""")
private val lrcLikeLine = Regex("""\[\s*\d{1,6}\s*:\s*\d{1,2}(?:[.:]\d{1,3})?\s*]""")
private const val MAX_EMBEDDED_LYRICS_CHARS = 262144

private fun normalizeEmbeddedLyricsText(raw: String): String? {
    if (raw.length > MAX_EMBEDDED_LYRICS_CHARS) return null
    val text = raw.trim('\u0000', '\uFEFF')
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace('\u0000', ' ')
        .trim()
    if (text.none { !it.isWhitespace() && it != '\uFFFD' && !it.isISOControl() }) return null
    return text
}

private fun isLyricsField(name: String?): Boolean {
    if (name == null || name.length > 64) return false
    return when (name.uppercase().filterNot { it == '-' || it == '_' || it == ' ' }) {
        "USLT", "SYLT", "©LYR", "LYRIC", "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS",
        "UNSYNCHRONIZEDLYRICS", "SYNCHRONIZEDLYRICS", "UNSYNCHRONISEDLYRICS", "SYNCHRONISEDLYRICS" -> true
        else -> false
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class EmbeddedTagCollector(frameInfo: () -> Mp3FrameInfo? = { null }) {
    private val mp3FrameInfo by lazy(LazyThreadSafetyMode.NONE, frameInfo)
    val chapters = mutableListOf<JaChapter>()
    private val comments = mutableMapOf<String, String>()
    private var cues = emptyList<SubtitleCue>()
    private var plainLyrics: String? = null

    fun lyrics(text: String) {
        val normalized = normalizeEmbeddedLyricsText(text) ?: return
        val timed = embeddedLyrics(normalized)
        if (timed.isNotEmpty()) {
            if (cues.isEmpty()) cues = timed
            return
        }
        if (lrcLikeLine.containsMatchIn(normalized)) return
        if (plainLyrics == null) plainLyrics = normalized
    }

    fun add(entry: Metadata.Entry) {
        when (entry) {
            is ChapterFrame -> if (chapters.size < 2048) {
                val title = (0 until entry.subFrameCount).asSequence()
                    .mapNotNull { entry.getSubFrame(it) as? TextInformationFrame }
                    .firstOrNull { it.id == "TIT2" }?.values?.firstOrNull()
                chapters += JaChapter(entry.startTimeMs.toLong(), title ?: entry.chapterId)
            }
            is VorbisComment -> {
                val key = entry.key.uppercase()
                if (chapterKey.matches(key) && comments.size < 4096) comments[key] = entry.value.take(256)
                if (isLyricsField(key)) lyrics(entry.value)
            }
            is TextInformationFrame -> if (isLyricsField(entry.id) ||
                (entry.id == "TXXX" && isLyricsField(entry.description))
            ) {
                if (entry.values.size <= 4096 &&
                    entry.values.sumOf { it.length.toLong() + 1 } <= MAX_EMBEDDED_LYRICS_CHARS + 1
                ) lyrics(entry.values.joinToString("\n"))
            }
            is BinaryFrame -> if (entry.data.size <= MAX_EMBEDDED_LYRICS_CHARS) {
                when (entry.id) {
                    "©lyr" -> lyrics(String(entry.data, Charsets.UTF_8))
                    "USLT" -> id3UnsynchronizedText(entry.data)?.let(::lyrics)
                    "SYLT" -> if (cues.isEmpty()) {
                        val info = if (entry.data.getOrNull(4)?.toInt() == 1) mp3FrameInfo else null
                        cues = id3Lyrics(entry.data, true, info)
                    }
                }
            }
        }
    }

    fun result(): EmbeddedMediaMetadata {
        val combined = chapters.toMutableList()
        for ((key, value) in comments) {
            if (key.endsWith("NAME")) continue
            val (h, m, s, fraction) = clock.matchEntire(value.trim())?.destructured ?: continue
            val time = ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + fraction.padEnd(3, '0').toLong()
            combined += JaChapter(time, comments[key + "NAME"] ?: key)
        }
        return EmbeddedMediaMetadata(normalizeChapters(combined, 0), cues, plainLyrics)
    }
}
