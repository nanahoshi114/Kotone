package com.nanahoshi.audioplayer.playback

import androidx.media3.extractor.metadata.id3.Id3Decoder
import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import java.io.File
import java.nio.channels.FileChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedContainerTest {
    private fun <T> read(name: String, block: (FileChannel) -> T): T {
        val file = File.createTempFile("kotone-embedded", name)
        return try {
            requireNotNull(javaClass.getResourceAsStream("/embedded/$name")).use { stream ->
                file.outputStream().use { stream.copyTo(it) }
            }
            file.inputStream().use { block(it.channel) }
        } finally {
            file.delete()
        }
    }

    @Test fun quickTimeWithoutNeroChapters() {
        val tags = read("book.m4b", ::readMp4Tags)
        assertEquals("Quiet verse", tags.lyrics)
        val lyrics = EmbeddedTagCollector().apply { lyrics(requireNotNull(tags.lyrics)) }.result()
        assertTrue(lyrics.cues.isEmpty())
        assertEquals("Quiet verse", lyrics.plainLyrics)
        assertEquals(listOf(JaChapter(0, "Intro"), JaChapter(735, "星空"), JaChapter(1299, "Finale")), tags.chapters)
    }

    @Test fun chapterEndUsesNextBoundaryThenDuration() {
        val chapters = read("book.m4b", ::readMp4Tags).chapters
        assertEquals(735L, nextChapterBoundary(chapters, 734, 2000))
        assertEquals(1299L, nextChapterBoundary(chapters, 735, 2000))
        assertEquals(2000L, nextChapterBoundary(chapters, 1299, 2000))
        assertEquals(Long.MAX_VALUE, nextChapterBoundary(chapters, 1300, 0))
    }

    @Test fun id3FrameClockOnEncodedAudio() {
        for ((rate, starts) in listOf(24000 to listOf(48L, 240L), 44100 to listOf(52L, 261L))) {
            val name = "sylt-$rate.mp3"
            val bytes = requireNotNull(javaClass.getResourceAsStream("/embedded/$name")).use { it.readBytes() }
            val metadata = requireNotNull(Id3Decoder().decode(bytes, bytes.size))
            assertEquals(2, metadata.length())
            val info = requireNotNull(read(name, ::readMp3FrameInfo))
            assertEquals(rate, info.sampleRate)
            val tags = EmbeddedTagCollector { info }
            repeat(metadata.length()) { tags.add(metadata[it]) }
            val result = tags.result()
            assertEquals("Plain first\nPlain second", result.plainLyrics)
            assertEquals(starts, result.cues.map { it.startMs })
            assertEquals(listOf("one", "two"), result.cues.map { it.text })
        }
    }
}
