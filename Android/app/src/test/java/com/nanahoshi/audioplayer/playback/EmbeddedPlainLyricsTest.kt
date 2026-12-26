package com.nanahoshi.audioplayer.playback

import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedPlainLyricsTest {
    private fun int(n: Int): ByteArray = ByteBuffer.allocate(4).putInt(n).array()
    private fun box(type: String, body: ByteArray): ByteArray =
        int(body.size + 8) + type.toByteArray(Charsets.ISO_8859_1) + body
    private fun uslt(text: String): ByteArray =
        byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(0) + text.toByteArray()

    private fun readMp4(bytes: ByteArray): Mp4Tags {
        val file = File.createTempFile("lyrics", ".m4a")
        try {
            file.writeBytes(bytes)
            return file.inputStream().use { readMp4Tags(it.channel) }
        } finally {
            file.delete()
        }
    }

    @Test fun collectsUntimedLyricsFromMp4Id3AndVorbis() {
        val mp4 = EmbeddedTagCollector()
        mp4.add(BinaryFrame("©lyr", "first line\nsecond line".toByteArray()))
        assertEquals("first line\nsecond line", mp4.result().plainLyrics)
        assertTrue(mp4.result().cues.isEmpty())

        val id3 = EmbeddedTagCollector()
        id3.add(BinaryFrame("USLT", uslt("id3 lyrics")))
        assertEquals("id3 lyrics", id3.result().plainLyrics)
        assertTrue(id3.result().cues.isEmpty())

        val textFrame = EmbeddedTagCollector()
        textFrame.add(TextInformationFrame("USLT", null, listOf("frame lyrics")))
        assertEquals("frame lyrics", textFrame.result().plainLyrics)

        val vorbis = EmbeddedTagCollector()
        vorbis.add(VorbisComment("LYRICIST", "ignored credit"))
        vorbis.add(VorbisComment("LYRICS", "vorbis lyrics"))
        vorbis.add(VorbisComment("UNSYNCEDLYRICS", "ignored second"))
        assertEquals("vorbis lyrics", vorbis.result().plainLyrics)
    }

    @Test fun unrelatedTagsNeverOverrideLyricsOrTriggerFrameProbe() {
        val collector = EmbeddedTagCollector { error("no frame timestamps") }
        collector.add(TextInformationFrame("TXXX", "REPLAYGAIN_TRACK_GAIN", listOf("-5 dB")))
        collector.add(VorbisComment("LYRICIST", "credit"))
        collector.add(VorbisComment("LYRICS_URL", "ignored"))
        collector.add(BinaryFrame("SYLT", byteArrayOf(3, 0, 0, 0, 2, 1, 0)))
        collector.lyrics("\uFFFD")
        assertNull(collector.result().plainLyrics)
        collector.add(TextInformationFrame("TXXX", "Lyrics", listOf("first", "second")))
        assertEquals("first\nsecond", collector.result().plainLyrics)
    }

    @Test fun mp4LyricsBoxIsExtractedAndNormalizedByCollector() {
        val text = "静かな夜\r\n\uFEFF歌う"
        val lyric = box("©lyr", box("data", int(1) + int(0) + text.toByteArray()))
        val moov = box("moov", box("udta", box("meta", int(0) + box("ilst", lyric))))
        val tags = readMp4(moov)
        assertEquals(text, tags.lyrics)
        val collector = EmbeddedTagCollector()
        tags.lyrics?.let(collector::lyrics)
        assertEquals("静かな夜\n\uFEFF歌う", collector.result().plainLyrics)

        val utf16 = box("©lyr", box("data", int(2) + int(0) + "歌词".toByteArray(Charsets.UTF_16BE)))
        val utf16Moov = box("moov", box("udta", box("meta", int(0) + box("ilst", utf16))))
        assertEquals("歌词", readMp4(utf16Moov).lyrics)
    }

    @Test fun timedAndLrcLikeLyricsNeverBecomePlain() {
        val timed = EmbeddedTagCollector()
        timed.add(BinaryFrame("©lyr", "[00:01.50]hello".toByteArray()))
        val timedResult = timed.result()
        assertNull(timedResult.plainLyrics)
        assertEquals(1500L, timedResult.cues.single().startMs)

        val malformed = EmbeddedTagCollector()
        malformed.add(VorbisComment("LYRICS", "[00:99]invalid"))
        assertNull(malformed.result().plainLyrics)
        assertTrue(malformed.result().cues.isEmpty())

        val blankStamp = EmbeddedTagCollector()
        blankStamp.add(BinaryFrame("USLT", uslt("[01:02]")))
        assertNull(blankStamp.result().plainLyrics)

        val normalText = EmbeddedTagCollector()
        normalText.add(BinaryFrame("©lyr", "[Chorus]\nstill plain".toByteArray()))
        assertEquals("[Chorus]\nstill plain", normalText.result().plainLyrics)

        val both = EmbeddedTagCollector()
        both.add(VorbisComment("LYRICS", "plain intro"))
        both.add(VorbisComment("LYRICS", "[00:02]timed"))
        val bothResult = both.result()
        assertEquals("plain intro", bothResult.plainLyrics)
        assertEquals(2000L, bothResult.cues.single().startMs)
    }

    @Test fun syltRemainsTimedCueSourceNotPlainLyrics() {
        val bytes = byteArrayOf(3) + "eng".toByteArray() + byteArrayOf(2, 1, 0, 65, 0) + int(120)
        val collector = EmbeddedTagCollector()
        collector.add(BinaryFrame("SYLT", bytes))
        val result = collector.result()
        assertNull(result.plainLyrics)
        assertEquals(120L, result.cues.single().startMs)
        assertEquals("A", result.cues.single().text)
    }

    @Test fun blankOversizedAndInvalidEncodingLyricsAreIgnored() {
        for (blank in listOf("", "  \n\t", "\uFEFF", "\u0000\uFEFF \n")) {
            val collector = EmbeddedTagCollector()
            collector.add(BinaryFrame("©lyr", blank.toByteArray()))
            assertNull(collector.result().plainLyrics)
        }
        val tooLong = "a".repeat(262145)
        val large = EmbeddedTagCollector()
        large.add(BinaryFrame("©lyr", tooLong.toByteArray()))
        large.add(TextInformationFrame("USLT", null, listOf(tooLong)))
        assertNull(large.result().plainLyrics)

        val badUslt = EmbeddedTagCollector()
        badUslt.add(BinaryFrame("USLT", byteArrayOf(9, 101, 110, 103, 0, 65)))
        badUslt.add(BinaryFrame("USLT", byteArrayOf(3, 101, 110, 103, 65)))
        assertNull(badUslt.result().plainLyrics)

        val normalized = EmbeddedTagCollector()
        normalized.add(BinaryFrame("©lyr", "\uFEFFline1\r\nline2\rline3\u0000tail".toByteArray()))
        assertEquals("line1\nline2\nline3 tail", normalized.result().plainLyrics)
    }

    @Test fun plainLyricsStayOutsideSubtitleCuesAndFallback() {
        val metadata = EmbeddedMediaMetadata(plainLyrics = "untimed")
        assertTrue(metadata.cues.isEmpty())
        val empty = TrackSubtitles(emptyList())
        assertTrue(empty.withEmbeddedFallback(false, { "" }) { metadata.cues }.cues.isEmpty())
        assertNull(displayedEmbeddedLyrics(null))
        assertNull(displayedEmbeddedLyrics("   \n"))
        assertEquals("text", displayedEmbeddedLyrics("  text \n"))
    }
}
