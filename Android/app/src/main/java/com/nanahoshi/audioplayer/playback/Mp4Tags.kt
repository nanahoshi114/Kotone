package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal data class Mp4Tags(val chapters: List<JaChapter> = emptyList(), val lyrics: String? = null)

// Only descend through the two known box paths. Skip mdat and unknown payloads by offset.
internal fun readMp4Tags(channel: FileChannel): Mp4Tags = readMp4Tags(channel, 0L)

internal fun readMp4Tags(channel: FileChannel, knownDurationMs: Long): Mp4Tags {
    var remainingBoxes = 4096
    var chapters: List<JaChapter>? = null
    var lyrics: String? = null
    var movieDurationMs: Long? = null
    val mediaData = mutableListOf<LongRange>()
    var moov: Pair<Long, Long>? = null
    fun read(offset: Long, size: Int): ByteBuffer {
        val buffer = ByteBuffer.allocate(size)
        while (buffer.hasRemaining()) {
            require(channel.read(buffer, offset + buffer.position()) > 0)
        }
        buffer.flip()
        return buffer
    }

    fun visit(start: Long, end: Long, parent: String, depth: Int) {
        require(depth <= 5)
        var pos = start
        while (end - pos >= 8) {
            require(remainingBoxes-- > 0)
            val header = read(pos, 8)
            val shortSize = header.int.toLong() and 0xffffffffL
            val type = String(ByteArray(4).also { header.get(it) }, Charsets.ISO_8859_1)
            val headerSize = if (shortSize == 1L) 16 else 8
            require(end - pos >= headerSize)
            val size = when (shortSize) {
                0L -> end - pos
                1L -> read(pos + 8, 8).long
                else -> shortSize
            }
            require(size >= headerSize && size <= end - pos)
            val body = pos + headerSize
            pos += size
            val bytes = pos - body
            when ("$parent/$type") {
                "/mdat" -> if (bytes > 0) mediaData += body until pos
                "/moov" -> {
                    if (moov == null) moov = body to pos
                    visit(body, pos, type, depth + 1)
                }
                "moov/udta", "meta/ilst", "ilst/©lyr" -> visit(body, pos, type, depth + 1)
                "udta/meta", "moov/meta" -> if (bytes >= 4) visit(body + 4, pos, type, depth + 1)
                "moov/mvhd" -> if (movieDurationMs == null && bytes >= 20) {
                    runCatching { parseMovieDurationMs(read(body, minOf(bytes, 32L).toInt())) }
                        .getOrNull()
                        ?.let { movieDurationMs = it }
                }
                "©lyr/data" -> if (lyrics == null && bytes in 9L..262152L) {
                    val data = read(body, bytes.toInt())
                    val charset = if (data.int == 2) Charsets.UTF_16BE else Charsets.UTF_8
                    lyrics = String(data.array(), 8, bytes.toInt() - 8, charset)
                }
                "udta/chpl" -> if (chapters == null && bytes in 5L..67329L) {
                    runCatching { parseChpl(read(body, bytes.toInt())) }
                        .getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { chapters = it }
                }
            }
        }
    }
    return try {
        visit(0, channel.size(), "", 0)
        val durationLimit = listOfNotNull(
            movieDurationMs,
            knownDurationMs.takeIf { it > 0L },
        ).minOrNull()
        val chpl = chapters?.takeIf { normalizeChapters(it, durationLimit ?: 0L).isNotEmpty() }
        val resolved = chpl ?: moov?.let { (start, end) ->
            runCatching { readQuickTimeChapters(channel, start, end, mediaData, durationLimit ?: 0L) }.getOrDefault(emptyList())
        }.orEmpty()
        Mp4Tags(resolved, lyrics)
    } catch (_: Exception) {
        Mp4Tags()
    }
}

private fun parseChpl(data: ByteBuffer): List<JaChapter> {
    val version = data.int ushr 24
    require(version in 0..1)
    // Some writers include the four reserved bytes even with a v0 full-box header.
    if (version == 1 || (data.remaining() >= 5 && data.getInt(data.position()) == 0)) data.int
    val count = data.get().toInt() and 255
    require(count * 9 <= data.remaining()) // unsigned byte caps the table at 255 entries
    return List(count) {
        val ticks = data.long
        require(ticks >= 0)
        val title = ByteArray(data.get().toInt() and 255)
        data.get(title)
        JaChapter(ticks / 10_000, String(title, Charsets.UTF_8))
    }
}

private fun parseMovieDurationMs(header: ByteBuffer): Long? {
    if (header.remaining() < 4) return null
    val version = header.get(0).toInt() and 0xFF
    val timescaleOffset: Int
    val durationOffset: Int
    val durationBytes: Int
    when (version) {
        0 -> {
            timescaleOffset = 12
            durationOffset = 16
            durationBytes = 4
        }
        1 -> {
            timescaleOffset = 20
            durationOffset = 24
            durationBytes = 8
        }
        else -> return null
    }
    if (header.remaining() < durationOffset + durationBytes) return null
    val timescale = header.getInt(timescaleOffset).toLong() and 0xffffffffL
    if (timescale <= 0L) return null
    val ticks = if (version == 0) {
        header.getInt(durationOffset).toLong() and 0xffffffffL
    } else {
        header.getLong(durationOffset)
    }
    if (ticks <= 0L) return null
    val wholeSeconds = ticks / timescale
    val remainder = ticks % timescale
    if (wholeSeconds > Long.MAX_VALUE / 1000L) return Long.MAX_VALUE
    val base = wholeSeconds * 1000L
    val extra = if (remainder == 0L) 0L else (remainder * 1000L + timescale - 1L) / timescale
    return if (base > Long.MAX_VALUE - extra) Long.MAX_VALUE else base + extra
}
