package com.nanahoshi.audioplayer.playback

import java.nio.ByteBuffer
import java.nio.charset.Charset

private fun id3Charset(value: Int): Charset? = when (value and 0xFF) {
    0 -> Charsets.ISO_8859_1
    1 -> Charsets.UTF_16
    2 -> Charsets.UTF_16BE
    3 -> Charsets.UTF_8
    else -> null
}

private fun id3FieldWidth(charset: Charset): Int =
    if (charset == Charsets.UTF_16 || charset == Charsets.UTF_16BE) 2 else 1

private fun id3FieldEnd(bytes: ByteArray, start: Int, width: Int): Int? {
    var pos = start
    while (pos + width <= bytes.size) {
        if (bytes[pos].toInt() == 0 && bytes[pos + width - 1].toInt() == 0) return pos
        pos += width
    }
    return null
}

internal fun id3Lyrics(
    bytes: ByteArray,
    synced: Boolean,
    mp3FrameInfo: Mp3FrameInfo? = null,
): List<SubtitleCue> {
    if (bytes.size < (if (synced) 7 else 5)) return emptyList()
    val charset = id3Charset(bytes[0].toInt()) ?: return emptyList()
    val width = id3FieldWidth(charset)
    var pos = if (synced) 6 else 4
    fun field(): String? {
        val end = id3FieldEnd(bytes, pos, width) ?: return null
        val value = String(bytes, pos, end - pos, charset)
        pos = end + width
        return value
    }
    field() ?: return emptyList() // content descriptor
    if (!synced) {
        return embeddedLyrics(String(bytes, pos, bytes.size - pos, charset))
    }
    val timeFormat = bytes[4].toInt() and 0xFF
    val frameInfo = if (timeFormat == 1) mp3FrameInfo else null
    if (timeFormat != 2 && (timeFormat != 1 || frameInfo == null)) return emptyList()
    val lines = sortedMapOf<Long, StringBuilder>()
    val data = ByteBuffer.wrap(bytes)
    while (pos < bytes.size && lines.size < 8192) {
        val text = field() ?: return emptyList()
        if (bytes.size - pos < 4) return emptyList()
        val rawTime = data.getInt(pos).toLong() and 0xffffffffL
        pos += 4
        val time = if (timeFormat == 2) {
            rawTime
        } else {
            mpegFramesToMillis(rawTime, frameInfo ?: return emptyList()) ?: return emptyList()
        }
        if (text.isNotBlank()) lines.getOrPut(time) { StringBuilder() }.append(text)
    }
    val entries = lines.entries.toList()
    return entries.mapIndexed { index, line ->
        SubtitleCue(line.key, entries.getOrNull(index + 1)?.key ?: Long.MAX_VALUE, line.value.toString().trim())
    }
}

/** Unsynchronized ID3 lyrics text after the encoding/language/content-descriptor header. */
internal fun id3UnsynchronizedText(bytes: ByteArray): String? {
    if (bytes.size < 5) return null
    val charset = id3Charset(bytes[0].toInt()) ?: return null
    val width = id3FieldWidth(charset)
    val descriptorEnd = id3FieldEnd(bytes, 4, width) ?: return null
    val contentStart = descriptorEnd + width
    if (contentStart > bytes.size) return null
    return String(bytes, contentStart, bytes.size - contentStart, charset)
}
