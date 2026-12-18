package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode.*
import com.nanahoshi.audioplayer.playback.SubtitleExportFormat.*
import com.nanahoshi.audioplayer.ui.player.exportSnapshot
import org.junit.Assert.*
import org.junit.Test

class SubtitleExporterTest {
    private val cue = SubtitleCue(1230, Long.MAX_VALUE, "one", "uno")
    private val snapshot = SubtitleExportSnapshot("track", listOf(cue), 500, 4000)

    private fun render(
        format: SubtitleExportFormat,
        mode: SubtitleDisplayMode = BILINGUAL,
        source: SubtitleExportSnapshot = snapshot,
        offset: Boolean = false,
    ) = formatSubtitlesForExport(source, format, mode, offset)

    @Test fun activeItemCanExportEvenWhenOffsetHidesEveryCue() {
        val source = mutableListOf(cue.copy(endMs = 2000))
        val loaded = LoadedSubtitles(emptyList(), false, false, appliedOffsetMs = -2500, unshiftedCues = source)
        val state = CurrentSubtitleState(7, loaded)
        assertNull(state.forItem(8)?.exportSnapshot("other", 4000))
        val frozen = requireNotNull(state.forItem(7)?.exportSnapshot("track", 4000))
        source.clear()
        assertNull(loaded.exportSnapshot("track", 4000))
        assertEquals(-2500L, frozen.appliedOffsetMs)
        assertEquals("[00:01.23]one\n", render(LRC, ORIGINAL, frozen))
        assertEquals("", render(LRC, ORIGINAL, frozen, true))
    }

    @Test fun bothFormatsRespectModeAndRoundTripBilingualLrc() {
        val header = "1\r\n00:00:01,230 --> 00:00:04,000\r\n"
        assertEquals(header + "one\r\n\r\n", render(SRT, ORIGINAL))
        assertEquals(header + "uno\r\n\r\n", render(SRT, TRANSLATED))
        assertEquals(header + "one\r\nuno\r\n\r\n", render(SRT))
        assertEquals("[00:01.23]one\n", render(LRC, ORIGINAL))
        assertEquals("[00:01.23]uno\n", render(LRC, TRANSLATED))
        assertEquals("[00:01.23]one\n[00:01.23]uno\n", render(LRC))
        assertEquals(snapshot.unshiftedCues, parseSubtitleDocument(render(LRC)))
    }

    @Test fun explicitThenNextThenDurationPreservesDialogue() {
        val source = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(100, 900, "a/b"),
            cue,
            SubtitleCue(2000, Long.MAX_VALUE, "end"),
        ))
        val text = render(SRT, ORIGINAL, source)
        assertTrue(text.contains("00:00:00,100 --> 00:00:00,900\r\na/b"))
        assertTrue(text.contains("00:00:01,230 --> 00:00:02,000"))
        assertTrue(text.contains("00:00:02,000 --> 00:00:04,000"))
    }

    @Test fun blankLinesSortingAndOpenEnds() {
        val source = snapshot.copy(trackDurationMs = 0, unshiftedCues = listOf(
            SubtitleCue(5000, Long.MAX_VALUE, "last"),
            SubtitleCue(-100, 200, " "),
            SubtitleCue(1000, Long.MAX_VALUE, "a\n \r\n\nb"),
        ))
        assertEquals(
            "1\r\n00:00:01,000 --> 00:00:05,000\r\na\r\nb\r\n\r\n" +
                "2\r\n00:00:05,000 --> 00:00:10,000\r\nlast\r\n\r\n",
            render(SRT, TRANSLATED, source),
        )
        assertEquals("[00:01.00]a b\n[00:05.00]last\n", render(LRC, TRANSLATED, source))
    }

    @Test fun truncatesCentisecondsAndSkipsRepeatedTranslation() {
        val source = snapshot.copy(unshiftedCues = listOf(SubtitleCue(3_600_999, Long.MAX_VALUE, "a", " a ")))
        assertEquals("[60:00.99]a\n", render(LRC, source = source))
    }

    @Test fun offsetAppliedOnceAndDropsFullyNegativeCues() {
        assertEquals("[00:01.73]one\n", render(LRC, ORIGINAL, offset = true))
        assertTrue(render(SRT, offset = true).contains("00:00:01,730"))
        val source = snapshot.copy(appliedOffsetMs = -1500, unshiftedCues = listOf(SubtitleCue(0, 900, "drop"), cue))
        assertEquals("[00:00.00]one\n", render(LRC, ORIGINAL, source, true))
        assertFalse(render(SRT, ORIGINAL, source, true).contains("drop"))
        assertTrue(render(SRT, ORIGINAL, source, false).contains("drop"))
    }

    @Test fun safeNamesAndNoMetadataInOutput() {
        assertEquals("a_b.srt", suggestedSubtitleExportFileName("a:b", SRT))
        assertEquals("clean.lrc", suggestedSubtitleExportFileName("clean\nAuthorization: redacted", LRC))
        assertEquals("subtitle.srt", suggestedSubtitleExportFileName("a:b/c", SRT))
        for (title in listOf("https://example.invalid/private", "/storage/private/track")) {
            assertEquals("subtitle.lrc", suggestedSubtitleExportFileName(title, LRC))
            for (format in SubtitleExportFormat.entries) {
                assertEquals(render(format), render(format, source = snapshot.copy(trackTitle = title)))
            }
        }
    }
}
