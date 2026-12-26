package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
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

    @Test fun lrcKeepsCentisecondsWhenNoCollisionAndConvertsWholeDocumentOnCollision() {
        val plain = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "a"),
            SubtitleCue(1_021, 3_000, "b"),
        ))
        assertEquals("[00:01.00]a\n[00:01.02]b\n", render(LRC, ORIGINAL, plain))

        val colliding = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "a"),
            SubtitleCue(1_005, 3_000, "b"),
            SubtitleCue(2_000, 4_000, "c"),
        ))
        assertEquals(
            "[00:01.000]a\n[00:01.005]b\n[00:02.000]c\n",
            render(LRC, ORIGINAL, colliding),
        )
        val hiddenCollision = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "a"),
            SubtitleCue(1_009, 3_000, "b"),
        ))
        assertEquals("[00:01.000]a\n[00:01.009]b\n", render(LRC, ORIGINAL, hiddenCollision))
        assertEquals("", render(LRC, ORIGINAL, snapshot.copy(unshiftedCues = listOf(SubtitleCue(1_000, 2_000, " ")))))
    }

    @Test fun lrcCollisionOrdersSameTimeCuesByAtLeastOneMillisecondWithoutHittingLaterCue() {
        val sameTime = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "a"),
            SubtitleCue(1_000, 2_000, "b"),
            SubtitleCue(1_000, 2_000, "c"),
            SubtitleCue(1_002, 2_000, "d"),
        ))
        assertEquals(
            "[00:01.000]a\n[00:01.001]b\n[00:01.002]c\n[00:01.003]d\n",
            render(LRC, ORIGINAL, sameTime),
        )
        val sparse = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "a"),
            SubtitleCue(1_000, 2_000, "b"),
            SubtitleCue(1_005, 2_000, "c"),
        ))
        assertEquals(
            "[00:01.000]a\n[00:01.001]b\n[00:01.005]c\n",
            render(LRC, ORIGINAL, sparse),
        )
    }

    @Test fun lrcBilingualSameCueSharesStampAndRoundTripsAdjacentCues() {
        val single = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "one\nline", "uno\r\nline"),
        ))
        assertEquals(
            "[00:01.00]one line\n[00:01.00]uno line\n",
            render(LRC, BILINGUAL, single),
        )
        assertEquals("[00:01.00]one line\n", render(LRC, ORIGINAL, single))
        assertEquals("[00:01.00]uno line\n", render(LRC, TRANSLATED, single))

        val adjacent = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "one", "uno"),
            SubtitleCue(1_000, 2_000, "two", "dos"),
        ))
        val rendered = render(LRC, BILINGUAL, adjacent)
        assertEquals(
            "[00:01.000]one\n[00:01.000]uno\n[00:01.001]two\n[00:01.001]dos\n",
            rendered,
        )
        val parsed = parseSubtitleDocument(rendered)
        assertEquals(listOf(1_000L, 1_001L), parsed.map { it.startMs })
        assertEquals(listOf("one", "two"), parsed.map { it.text })
        assertEquals(listOf("uno", "dos"), parsed.map { it.translation })
        assertEquals("[00:01.00]one\n[00:01.00]uno\n[00:02.00]last\n", render(
            LRC, BILINGUAL,
            snapshot.copy(unshiftedCues = listOf(
                SubtitleCue(1_000, 2_000, "one", "uno"),
                SubtitleCue(2_000, 3_000, "last"),
            )),
        ))
    }

    @Test fun lrcFoldsInternalNewlinesInOriginalAndTranslation() {
        val source = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(1_000, 2_000, "  a\n \r\n\nb  ", "  x\ny  "),
            SubtitleCue(1_500, 2_000, "blank translation", " \n "),
            SubtitleCue(1_500, 2_000, " \n ", " \n "),
            SubtitleCue(1_999, 2_000, " \n ", "only translation"),
        ))
        assertEquals(
            "[00:01.00]a b\n[00:01.00]x y\n[00:01.50]blank translation\n[00:01.99]only translation\n",
            render(LRC, BILINGUAL, source),
        )
        assertEquals(
            "[00:01.00]a b\n[00:01.50]blank translation\n",
            render(LRC, ORIGINAL, source),
        )
        assertEquals(
            "[00:01.00]x y\n[00:01.50]blank translation\n[00:01.99]only translation\n",
            render(LRC, TRANSLATED, source),
        )
    }

    @Test fun lrcLargeNegativeOffsetKeepsOpenEndedSurvivorAndCentisecondRoundTrip() {
        // A finite end behind the negative offset is dropped, but an open-ended cue
        // survives when its start is pushed into range. With no same-centisecond peers,
        // LRC intentionally keeps the two-digit centisecond contract.
        val source = listOf(
            SubtitleCue(36_000_001_427, 36_000_002_000, "in range"),
            SubtitleCue(0, 500, "dropped finite end"),
            cue.copy(startMs = 0, text = "open end"),
        )
        val picture = snapshot.copy(appliedOffsetMs = -36_000_000_000L, unshiftedCues = source)
        val rendered = render(LRC, ORIGINAL, picture, true)
        assertEquals("[00:00.00]open end\n[00:01.42]in range\n", rendered)
        val parsed = parseSubtitleDocument(rendered)
        assertEquals(listOf(0L, 1_420L), parsed.map { it.startMs })
        assertEquals(listOf("open end", "in range"), parsed.map { it.text })
    }

    @Test fun lrcCollisionAtMillisecondCarryKeepsEverySecondInRange() {
        val source = snapshot.copy(unshiftedCues = listOf(
            SubtitleCue(59_998, 61_000, "a"),
            SubtitleCue(59_998, 61_000, "b"),
            SubtitleCue(59_998, 61_000, "c"),
            SubtitleCue(60_000, 61_000, "d"),
        ))
        val rendered = render(LRC, ORIGINAL, source)
        assertEquals("[00:59.998]a\n[00:59.999]b\n[01:00.000]c\n[01:00.001]d\n", rendered)
        assertEquals(listOf(59_998L, 59_999L, 60_000L, 60_001L), parseSubtitleDocument(rendered).map { it.startMs })
    }

    @Test fun lrcUsesEditedProjectionSnapshotAndOffsetOnce() {
        val base = listOf(SubtitleCue(0, 1_000, "raw", "trans"))
        val loaded = LoadedSubtitles(
            base, false, false, sourceCues = base, unshiftedCues = base,
            appliedOffsetMs = 1_500, editScopeKey = "subtitle:local:/a:fp",
        )
        val record = SubtitleCueEditEntity(
            id = 1, editScopeKey = "subtitle:local:/a:fp",
            baseDisplayRevision = loaded.baseDisplayRevision, cueOrdinal = 0,
            origStartMs = 0, origEndMs = 1_000, origTextDigest = cueTextDigest("raw"),
            editedText = "edited", editedTranslation = "edited trans", updatedAtMs = 1,
        )
        val edited = loaded.withCueEditRecords(listOf(record))
        val exported = requireNotNull(edited.exportSnapshot("track", 4_000))
        assertEquals(1_500L, exported.appliedOffsetMs)
        assertEquals(listOf("edited"), exported.unshiftedCues.map { it.text })
        assertEquals(
            "[00:01.50]edited\n[00:01.50]edited trans\n",
            render(LRC, BILINGUAL, exported, true),
        )
        assertEquals("[00:00.00]edited\n", render(LRC, ORIGINAL, exported, false))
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
