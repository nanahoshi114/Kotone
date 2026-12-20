package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal data class Mp4Tags(val chapters: List<JaChapter> = emptyList(), val lyrics: String? = null)

// Only descend through the two known box paths. Skip mdat and unknown payloads by offset.
internal fun readMp4Tags(channel: FileChannel): Mp4Tags {
    var remainingBoxes = 4096
    var chapters: List<JaChapter>? = null
    var lyrics: String? = null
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
                "/moov", "moov/udta", "meta/ilst", "ilst/©lyr" -> visit(body, pos, type, depth + 1)
                "udta/meta", "moov/meta" -> if (bytes >= 4) visit(body + 4, pos, type, depth + 1)
                "©lyr/data" -> if (lyrics == null && bytes in 9L..262152L) {
                    val data = read(body, bytes.toInt())
                    val charset = if (data.int == 2) Charsets.UTF_16BE else Charsets.UTF_8
                    lyrics = String(data.array(), 8, bytes.toInt() - 8, charset)
                }
                "udta/chpl" -> if (chapters == null && bytes in 5L..67329L) {
                    chapters = parseChpl(read(body, bytes.toInt()))
                }
            }
        }
    }
    return try {
        visit(0, channel.size(), "", 0)
        Mp4Tags(chapters.orEmpty(), lyrics)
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
