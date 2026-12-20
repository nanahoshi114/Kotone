package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.japaneseasmr.JaChapter
import androidx.media3.extractor.metadata.id3.ChapterFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class EmbeddedMediaMetadataTest {
    private fun int(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun box(tag: String, body: ByteArray) = int(body.size + 8) + tag.toByteArray(Charsets.ISO_8859_1) + body
    private fun movie(data: ByteArray) = box("moov", box("udta", data))
    private fun read(bytes: ByteArray): Mp4Tags {
        val file = File.createTempFile("chapter", ".m4b")
        try {
            file.writeBytes(bytes)
            return file.inputStream().use { readMp4Tags(it.channel) }
        } finally {
            file.delete()
        }
    }

    @Test fun boundedAtomTraversalAndInvalidLengths() {
        val payload = int(1 shl 24) + int(0) + byteArrayOf(1) + int(0) + int(12500000) + byteArrayOf(1, 65)
        val valid = movie(box("chpl", payload))
        assertEquals(listOf(JaChapter(1250, "A")), read(valid).chapters)
        for (bytes in listOf(
            valid.copyOf(valid.size - 1), movie(box("chpl", payload.dropLast(1).toByteArray())),
            movie(int(-1) + "chpl".toByteArray()), movie(int(4) + "chpl".toByteArray()),
            movie(box("chpl", ByteArray(70000))), movie(box("chpl", int(0) + byteArrayOf(-1))),
            ByteBuffer.allocate(4096 * 8).apply { repeat(4096) { putInt(8).putInt(0) } }.array() + valid,
        )) assertTrue(read(bytes).chapters.isEmpty())
        val lyric = box("©lyr", box("data", int(1) + int(0) + "[00:01]hi".toByteArray()))
        assertEquals("[00:01]hi", read(movie(box("meta", int(0) + box("ilst", lyric)))).lyrics)
    }

    @Test fun normalizedBoundsAndTitles() {
        val raw = listOf(4L, -1L, 0L, 4L, 5L).map { JaChapter(it, " A ") } + JaChapter(3, " ")
        assertEquals(listOf(JaChapter(0, "A"), JaChapter(4, "A")), normalizeChapters(raw, 5))
    }

    @Test fun id3AndVorbisEntries() {
        val tags = EmbeddedTagCollector()
        tags.add(VorbisComment("chapter001name", "First"))
        tags.add(VorbisComment("CHAPTER001", "00:00:00.125"))
        tags.add(VorbisComment("LYRICS", "[00:01.10]line"))
        val title = TextInformationFrame("TIT2", null, listOf("Second"))
        tags.add(ChapterFrame("id", 2000, 5000, -1, -1, arrayOf(title)))
        val result = tags.result()
        assertEquals(listOf(JaChapter(125, "First"), JaChapter(2000, "Second")), result.chapters)
        assertEquals(1100L, result.cues.single().startMs)
    }

    @Test fun timedLyricsOnly() {
        assertTrue(embeddedLyrics("[00:99]invalid").isEmpty())
        val header = byteArrayOf(3) + "eng".toByteArray()
        assertTrue(id3Lyrics(header + byteArrayOf(0) + "verse\nchorus".toByteArray(), false).isEmpty())
        val lrc = id3Lyrics(header + byteArrayOf(0) + "[01:02.34]line".toByteArray(), false)
        assertEquals(62340L, lrc.single().startMs)
        val sylt = header + byteArrayOf(2, 1, 0, 65, 0) + int(120) + byteArrayOf(66, 0) + int(500)
        assertEquals(SubtitleCue(120, 500, "A"), id3Lyrics(sylt, true).first())
    }

    @Test fun explicitNoneManualAndAutomaticSourcesPrecedeEmbedded() {
        val empty = TrackSubtitles(emptyList())
        val cues = embeddedLyrics("[00:02.01]ok")
        assertSame(empty, empty.withEmbeddedFallback(true, { "" }) { error("NONE") })
        for (kind in SubtitleSourceKind.entries - SubtitleSourceKind.EMBEDDED) {
            val found = TrackSubtitles(cues, sourceKind = kind)
            assertSame(found, found.withEmbeddedFallback(false, { "" }) { error("preferred") })
        }
        assertEquals(SubtitleSourceKind.EMBEDDED, empty.withEmbeddedFallback(false, { "" }) { cues }.sourceKind)
        assertSame(empty, empty.withEmbeddedFallback(false, { "" }) { emptyList() })
    }
}
