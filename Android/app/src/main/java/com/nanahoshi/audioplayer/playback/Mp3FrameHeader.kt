package com.nanahoshi.audioplayer.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.MpegAudioUtil
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal data class Mp3FrameInfo(
    val sampleRate: Int,
    val samplesPerFrame: Int,
    val version: Int,
    val layer: Int,
    val frameLength: Int,
)

private const val MAX_MP3_SCAN_BYTES = 64 * 1024
private const val MP3_HEADER_BYTES = 4

@androidx.annotation.OptIn(UnstableApi::class)
internal fun parseMp3FrameHeader(bytes: ByteArray, offset: Int = 0): Mp3FrameInfo? {
    if (offset < 0 || offset > bytes.size - MP3_HEADER_BYTES) return null
    val bits = ByteBuffer.wrap(bytes, offset, MP3_HEADER_BYTES).int
    val header = MpegAudioUtil.Header()
    if (!header.setForHeaderData(bits)) return null
    return Mp3FrameInfo(
        sampleRate = header.sampleRate,
        samplesPerFrame = header.samplesPerFrame,
        version = when (header.version) { 3 -> 1; 2 -> 2; else -> 25 },
        layer = 4 - ((bits ushr 17) and 3),
        frameLength = header.frameSize,
    )
}

internal fun mpegFramesToMillis(frames: Long, info: Mp3FrameInfo): Long? {
    if (frames < 0 || info.sampleRate <= 0 || info.samplesPerFrame <= 0) return null
    val factor = info.samplesPerFrame.toLong() * 1000L
    if (frames > Long.MAX_VALUE / factor) return null
    return frames * factor / info.sampleRate.toLong()
}

/** Only called for frame-based SYLT. Never infer an audio clock from tag payload bytes. */
internal fun readMp3FrameInfo(channel: FileChannel): Mp3FrameInfo? {
    return try {
        val fileSize = channel.size()
        var start = 0L
        var tags = 0
        while (start <= fileSize - 10L) {
            val header = channel.readExact(start, 10) ?: return null
            if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() ||
                header[2] != '3'.code.toByte()
            ) break
            val version = header[3].toInt() and 0xFF
            if (++tags > 2 || version !in 2..4) return null
            val tagSize = syncSafeSize(header, 6) ?: return null
            val footer = if (version == 4 && (header[5].toInt() and 0x10) != 0) 10L else 0L
            start += 10L + tagSize + footer
            if (start > fileSize) return null
        }
        val available = minOf(fileSize - start, MAX_MP3_SCAN_BYTES.toLong()).toInt()
        if (available < MP3_HEADER_BYTES) return null
        val bytes = channel.readExact(start, available) ?: return null
        for (index in 0..bytes.size - MP3_HEADER_BYTES) {
            if (bytes[index] != (-1).toByte() || (bytes[index + 1].toInt() and 0xE0) != 0xE0) continue
            val info = parseMp3FrameHeader(bytes, index) ?: continue
            // Demand consecutive complete frames; a lone sync word may be a truncated
            // sample, cover art or padding. Variable bitrate can change frame length.
            val nextOffset = index + info.frameLength
            val next = parseMp3FrameHeader(bytes, nextOffset) ?: continue
            if (next.version == info.version && next.layer == info.layer && next.sampleRate == info.sampleRate &&
                nextOffset + next.frameLength <= fileSize - start
            ) return info
        }
        null
    } catch (_: IOException) {
        null
    }
}

private fun syncSafeSize(bytes: ByteArray, offset: Int): Long? {
    var size = 0L
    for (index in 0 until 4) {
        val value = bytes[offset + index].toInt() and 0xFF
        if (value and 0x80 != 0) return null
        size = (size shl 7) or value.toLong()
    }
    return size
}

private fun FileChannel.readExact(offset: Long, length: Int): ByteArray? {
    if (offset < 0 || length < 0) return null
    val size = try { size() } catch (_: IOException) { return null }
    if (offset > size || length.toLong() > size - offset) return null
    val buffer = ByteBuffer.allocate(length)
    var position = offset
    while (buffer.hasRemaining()) {
        val read = try { read(buffer, position) } catch (_: IOException) { return null }
        if (read <= 0) return null
        position += read
    }
    return buffer.array()
}
