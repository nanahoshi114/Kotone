package com.nanahoshi.audioplayer.playback

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp3FrameHeaderTest {
    private fun int(n: Int): ByteArray = ByteBuffer.allocate(4).putInt(n).array()
    private fun header(vararg bytes: Int): ByteArray = ByteArray(bytes.size) { bytes[it].toByte() }
    private fun syncSafe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 21) and 0x7F).toByte(),
        ((value ushr 14) and 0x7F).toByte(),
        ((value ushr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )

    private fun mp3(bytes: ByteArray): Mp3FrameInfo? {
        val file = File.createTempFile("frame", ".mp3")
        try {
            file.writeBytes(bytes)
            return file.inputStream().use { readMp3FrameInfo(it.channel) }
        } finally {
            file.delete()
        }
    }

    @Test fun parsesMpegVersionsLayersAndSampleRates() {
        val mpeg1Layer3 = parseMp3FrameHeader(header(0xFF, 0xFB, 0x90, 0x00))
        assertEquals(Mp3FrameInfo(44_100, 1152, 1, 3, 417), mpeg1Layer3)
        val mpeg1Layer2 = parseMp3FrameHeader(header(0xFF, 0xFD, 0xA4, 0x00))
        assertEquals(Mp3FrameInfo(48_000, 1152, 1, 2, 576), mpeg1Layer2)
        val mpeg1Layer1 = parseMp3FrameHeader(header(0xFF, 0xFF, 0xC0, 0x00))
        assertEquals(Mp3FrameInfo(44_100, 384, 1, 1, 416), mpeg1Layer1)
        val mpeg2Layer3 = parseMp3FrameHeader(header(0xFF, 0xF3, 0x80, 0x00))
        assertEquals(Mp3FrameInfo(22_050, 576, 2, 3, 208), mpeg2Layer3)
        val mpeg25Layer3 = parseMp3FrameHeader(header(0xFF, 0xE3, 0x80, 0x00))
        assertEquals(Mp3FrameInfo(11_025, 576, 25, 3, 417), mpeg25Layer3)
        val padded = parseMp3FrameHeader(header(0xFF, 0xFB, 0x92, 0x00))
        assertEquals(418, padded?.frameLength)
        assertEquals(mpeg1Layer3, parseMp3FrameHeader(byteArrayOf(9, 9) + header(0xFF, 0xFB, 0x90, 0x00), 2))
    }

    @Test fun rejectsInvalidAndOutOfBoundsHeaders() {
        val invalid = listOf(
            byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte()),
            header(0xFE, 0xFB, 0x90, 0x00),
            header(0xFF, 0xEB, 0x90, 0x00),
            header(0xFF, 0xE1, 0x90, 0x00),
            header(0xFF, 0xFB, 0x00, 0x00),
            header(0xFF, 0xFB, 0xF0, 0x00),
            header(0xFF, 0xFB, 0x9C, 0x00),
            header(0xFF, 0xFB, 0x90, 0x00).copyOf(2),
        )
        for (bytes in invalid) assertNull(parseMp3FrameHeader(bytes))
        val valid = header(0xFF, 0xFB, 0x90, 0x00)
        assertNull(parseMp3FrameHeader(valid, -1))
        assertNull(parseMp3FrameHeader(valid, 1))
        assertNull(parseMp3FrameHeader(ByteArray(0)))
    }

    @Test fun convertsFramesWithOverflowGuard() {
        val info = Mp3FrameInfo(44_100, 1152, 1, 3, 417)
        assertEquals(0L, mpegFramesToMillis(0, info))
        assertEquals(26L, mpegFramesToMillis(1, info))
        assertEquals(2612L, mpegFramesToMillis(100, info))
        assertNull(mpegFramesToMillis(-1, info))
        assertNull(mpegFramesToMillis(Long.MAX_VALUE, info))
        assertNull(mpegFramesToMillis(10, info.copy(sampleRate = 0)))
        assertNull(mpegFramesToMillis(10, info.copy(samplesPerFrame = 0)))
    }

    @Test fun readsLocalFrameHeaderAfterId3TagsAndScansGarbage() {
        val header = header(0xFF, 0xFB, 0x90, 0x00)
        val single = header + ByteArray(413)
        val frames = single + single
        val expected = Mp3FrameInfo(44_100, 1152, 1, 3, 417)
        assertNull(mp3(header))
        assertNull(mp3(single))
        assertNull(mp3(single + header))
        assertEquals(expected, mp3(frames))
        val id3Body = ByteArray(32) { 0x11 }
        val id3 = "ID3".toByteArray() + byteArrayOf(4, 0, 0) + syncSafe(id3Body.size) + id3Body
        assertEquals(expected, mp3(id3 + frames))
        val footerTag = "ID3".toByteArray() + byteArrayOf(4, 0, 0x10) + syncSafe(20) + ByteArray(30)
        assertEquals(expected, mp3(footerTag + frames))
        assertEquals(expected, mp3(id3 + id3 + frames))
        assertEquals(expected, mp3(ByteArray(700) { 0x20 } + frames))
        assertNull(mp3("ID3".toByteArray() + byteArrayOf(3, 0, 0) + syncSafe(frames.size) + frames))
    }

    @Test fun rejectsMismatchedNextFrameAndMalformedTags() {
        val frame = header(0xFF, 0xFB, 0x90, 0x00) + ByteArray(413)
        assertNull(mp3(frame + ByteArray(4)))
        val mpeg2 = header(0xFF, 0xF3, 0x80, 0x00) + ByteArray(204)
        assertNull(mp3(frame + mpeg2))
        val id3 = "ID3".toByteArray() + byteArrayOf(4, 0, 0)
        val oversized = id3 + byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F)
        assertNull(mp3(oversized))
        assertNull(mp3(oversized + frame + frame))
        val invalid = id3 + byteArrayOf(0x80.toByte(), 0, 0, 0)
        assertNull(mp3(invalid + frame + frame))
    }

    @Test fun syltFrameCountFormatRequiresResolvedFrameHeader() {
        val info = Mp3FrameInfo(44_100, 1152, 1, 3, 417)
        val bytes = sylt(format = 1, entries = listOf("A" to 100, "B" to 200))
        assertTrue(id3Lyrics(bytes, true, null).isEmpty())
        assertTrue(id3Lyrics(bytes, true, info.copy(sampleRate = 0)).isEmpty())
        val cues = id3Lyrics(bytes, true, info)
        assertEquals(2, cues.size)
        assertEquals(2612L, cues[0].startMs)
        assertEquals(mpegFramesToMillis(200, info), cues[0].endMs)
        assertEquals("A", cues[0].text)
        assertEquals(mpegFramesToMillis(200, info), cues[1].startMs)
        assertEquals(Long.MAX_VALUE, cues[1].endMs)
        val millis = sylt(format = 2, entries = listOf("X" to 120, "Y" to 500))
        assertEquals(SubtitleCue(120, 500, "X"), id3Lyrics(millis, true, info).first())
        val outOfOrder = sylt(format = 2, entries = listOf("Late" to 900, "Early" to 100))
        assertEquals(listOf(100L, 900L), id3Lyrics(outOfOrder, true, info).map { it.startMs })
        val utf16 = sylt(format = 1, entries = listOf("歌" to 100), encoding = 1)
        assertEquals("歌", id3Lyrics(utf16, true, info).single().text)
    }

    @Test fun rejectsMalformedSyltAndUnsyncedDescriptorVariants() {
        assertTrue(id3Lyrics(byteArrayOf(3, 101, 110, 103, 1, 1), true, null).isEmpty())
        for (format in listOf(0, 3, 255)) {
            assertTrue(id3Lyrics(sylt(format, listOf("A" to 10)), true, Mp3FrameInfo(44_100, 1152, 1, 3, 417)).isEmpty())
        }
        assertTrue(id3Lyrics(byteArrayOf(9, 101, 110, 103, 2, 1, 0, 65, 0) + int(10), true, null).isEmpty())
        assertTrue(id3Lyrics(byteArrayOf(3, 101, 110, 103, 2, 1, 0), true, null).isEmpty())
        assertTrue(id3Lyrics(byteArrayOf(3, 101, 110, 103, 2, 1, 0, 65, 0, 0, 0), true, null).isEmpty())
        assertTrue(id3Lyrics(byteArrayOf(3, 101, 110, 103, 0), false).isEmpty())
        assertTrue(id3Lyrics(byteArrayOf(3, 101, 110, 103, 0, 65), false).isEmpty())
    }

    @Test fun id3UnsynchronizedTextHandlesEncodingsAndBrokenDescriptors() {
        val utf8 = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) + "line1\nline2".toByteArray()
        assertEquals("line1\nline2", id3UnsynchronizedText(utf8))
        val described = byteArrayOf(3) + "eng".toByteArray() + "desc".toByteArray() + byteArrayOf(0) + "text".toByteArray()
        assertEquals("text", id3UnsynchronizedText(described))
        val utf16 = byteArrayOf(1) + "eng".toByteArray() + byteArrayOf(0, 0) +
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "歌词".toByteArray(Charsets.UTF_16LE)
        assertEquals("歌词", id3UnsynchronizedText(utf16))
        val utf16Be = byteArrayOf(2) + "eng".toByteArray() + byteArrayOf(0, 0) + "歌".toByteArray(Charsets.UTF_16BE)
        assertEquals("歌", id3UnsynchronizedText(utf16Be))
        assertEquals("", id3UnsynchronizedText(byteArrayOf(3, 101, 110, 103, 0)))
        assertNull(id3UnsynchronizedText(byteArrayOf(9, 101, 110, 103, 0, 65)))
        assertNull(id3UnsynchronizedText(byteArrayOf(3, 101, 110, 103, 65)))
        assertNull(id3UnsynchronizedText(byteArrayOf(1, 101, 110, 103, 0, 65, 0)))
    }

    private fun sylt(format: Int, entries: List<Pair<String, Int>>, encoding: Int = 3): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(encoding)
        out.write("eng".toByteArray())
        out.write(format)
        out.write(1)
        val charset = if (encoding == 1) Charsets.UTF_16LE else Charsets.UTF_8
        val terminator = if (encoding == 1) byteArrayOf(0, 0) else byteArrayOf(0)
        out.write(terminator)
        for ((text, time) in entries) {
            if (encoding == 1) out.write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
            out.write(text.toByteArray(charset))
            out.write(terminator)
            out.write(int(time))
        }
        return out.toByteArray()
    }
}
