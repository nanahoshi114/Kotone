package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleCueEditsTest {
    private fun cue(start: Long, text: String, translation: String? = null, end: Long = start + 100) =
        SubtitleCue(start, end, text, translation)

    private fun record(
        id: Long,
        base: SubtitleCue,
        ordinal: Int,
        revision: String = "rev",
        scope: String = "scope",
        text: String? = null,
        translation: String? = null,
        updated: Long = 1L,
        digest: String = cueTextDigest(base.text),
    ) = SubtitleCueEditEntity(
        id = id,
        editScopeKey = scope,
        baseDisplayRevision = revision,
        cueOrdinal = ordinal,
        origStartMs = base.startMs,
        origEndMs = base.endMs,
        origTextDigest = digest,
        editedText = text,
        editedTranslation = translation,
        updatedAtMs = updated,
    )

    private fun row(
        queueItemId: Long,
        trackId: Long? = null,
        localUri: String? = null,
        source: TrackSource = TrackSource.LOCAL,
    ) = QueuedTrack(
        queueItemId = queueItemId, position = 0, trackId = trackId, source = source,
        title = "track", artist = null, durationMs = 1_000, coverUri = null, localUri = localUri,
        bvid = null, cid = null, page = null, remoteUrl = null, referer = null, workno = null,
        fileKey = null,
    )

    @Test fun generatedScopeIsSharedByNormalizedAudioFingerprint() {
        assertEquals("generated:abc123", generatedEditScopeKey("  ABC123 "))
        assertEquals(generatedEditScopeKey("abc"), generatedEditScopeKey("ABC"))
        assertNotEquals(generatedEditScopeKey("abc"), generatedEditScopeKey("def"))
    }

    @Test fun scopeSeparatesContentAndSourceWhileRevisionIncludesTranslation() {
        val base = listOf(cue(0, "hello"), cue(100, "world"))
        val translated = listOf(cue(0, "hello", "你好"), cue(100, "world"))
        val differentGrapheme = listOf(cue(0, "hello", "您好"), cue(100, "world"))
        assertEquals(subtitleSourceFingerprint(translated), subtitleSourceFingerprint(differentGrapheme))
        assertNotEquals(cueBaseDisplayRevision(translated), cueBaseDisplayRevision(differentGrapheme))
        assertEquals(
            subtitleEditScopeKey("local:/a", translated),
            subtitleEditScopeKey("local:/a", differentGrapheme),
        )
        assertNotEquals(
            subtitleEditScopeKey("local:/a", base),
            subtitleEditScopeKey("local:/b", base),
        )
        assertNotEquals(
            subtitleEditScopeKey("local:/a", base),
            subtitleEditScopeKey("local:/a", listOf(cue(0, "changed"), cue(100, "world"))),
        )
    }

    @Test fun editContentKeyUsesStableIdentityAndFallsBackToQueue() {
        val local = row(1, trackId = 5, localUri = "/audio/a.mp3")
        val duplicate = local.copy(queueItemId = 2, trackId = 9)
        assertEquals("local:/audio/a.mp3", subtitleEditContentKey(local))
        assertEquals(subtitleEditContentKey(local), subtitleEditContentKey(duplicate))
        assertEquals("queue:7", subtitleEditContentKey(row(7)))
    }

    @Test fun temporaryUrlIsNeverAnEditIdentity() {
        assertEquals("queue:8", subtitleEditContentKey(row(8, localUri = "https://example.invalid/audio")))
    }

    @Test fun changingMergeStructureOrphansAnOtherwiseIdenticalCue() {
        val original = cue(500, "same")
        val edit = record(1, original, 0, revision = "previous", text = "mine")
        val merged = original.copy(sourceCount = 2)
        val projection = applyCueEdits(listOf(merged), listOf(edit), "new")
        assertEquals(listOf(merged), projection.cues)
        assertEquals(listOf(edit), projection.unmatched)
    }

    @Test fun indexKeyDoesNotLoseIgnoreCaseOrCompatibilityMatches() {
        for ((text, query) in listOf("ＫＯＴＯＮＥ" to "kotone", "ｶﾞ" to "ガ", "İı" to "ii",
            "Σς" to "σσ", "100%_★" to "%_", "😀🍙" to "🍙")) {
            assertTrue(matchesSubtitleText(text, query))
            assertTrue(subtitleIndexKey(text).contains(subtitleIndexKey(query)))
        }
    }

    @Test fun normalizationKeepsNullUnchangedAndEmptyTranslationClears() {
        val base = cue(0, "orig", "trans")
        assertEquals(
            CueEditNormalization.Ready(null, null),
            normalizeCueEdit(base, null, null),
        )
        assertEquals(
            CueEditNormalization.Ready("new", null),
            normalizeCueEdit(base, "  new  ", null),
        )
        assertEquals(
            CueEditNormalization.Ready(null, null),
            normalizeCueEdit(base, "orig", null),
        )
        assertEquals(CueEditNormalization.EmptyOriginal, normalizeCueEdit(base, "   ", null))
        assertEquals(CueEditNormalization.EmptyOriginal, normalizeCueEdit(base, "", "new"))
        assertEquals(CueEditNormalization.Ready(null, ""), normalizeCueEdit(base, null, "   "))
        assertEquals(CueEditNormalization.Ready(null, null), normalizeCueEdit(base, null, " trans "))
        assertEquals(CueEditNormalization.Ready(null, "new trans"), normalizeCueEdit(base, null, "  new trans "))

        val noTranslation = cue(0, "orig", null)
        assertEquals(CueEditNormalization.Ready(null, null), normalizeCueEdit(noTranslation, null, ""))
        assertEquals(CueEditNormalization.Ready(null, "译文"), normalizeCueEdit(noTranslation, null, "译文"))
    }

    @Test fun normalizationMergesExistingFieldEditsWhenOtherFieldChanges() {
        val base = cue(0, "orig", "trans")
        assertEquals(
            CueEditNormalization.Ready("existing", "new trans"),
            normalizeCueEdit(base, "existing", "new trans", existingText = "old text", existingTranslation = "old trans"),
        )
        assertEquals(
            CueEditNormalization.Ready("existing", "new trans"),
            normalizeCueEdit(base, null, "new trans", existingText = "existing", existingTranslation = null),
        )
        assertEquals(
            CueEditNormalization.Ready("new text", "existing trans"),
            normalizeCueEdit(base, "new text", null, existingText = null, existingTranslation = "existing trans"),
        )
        assertEquals(
            CueEditNormalization.Ready("existing", ""),
            normalizeCueEdit(base, null, "", existingText = "existing", existingTranslation = "old"),
        )
        assertEquals(
            CueEditNormalization.Ready("new text", ""),
            normalizeCueEdit(base, "new text", null, existingText = null, existingTranslation = ""),
        )
        assertEquals(
            CueEditNormalization.EmptyOriginal,
            normalizeCueEdit(base, null, "new trans", existingText = "   ", existingTranslation = null),
        )
    }

    @Test fun exactRevisionAppliesTextAndTranslationWithoutTouchingBase() {
        val base = listOf(cue(0, "one", "uno"), cue(100, "two"), cue(200, "three", "tres"))
        val records = listOf(
            record(11, base[0], 0, text = "ONE"),
            record(12, base[1], 1, translation = "DOS"),
            record(13, base[2], 2, translation = ""),
        )
        val projection = applyCueEdits(base, records, "rev")
        assertEquals(listOf("one", "two", "three"), base.map { it.text })
        assertEquals("ONE", projection.cues[0].text)
        assertEquals("uno", projection.cues[0].translation)
        assertEquals("two", projection.cues[1].text)
        assertEquals("DOS", projection.cues[1].translation)
        assertEquals("three", projection.cues[2].text)
        assertNull(projection.cues[2].translation)
        assertEquals(setOf(0, 1, 2), projection.editedOrdinals)
        assertEquals(mapOf(0 to 11L, 1 to 12L, 2 to 13L), projection.appliedRecordIdByOrdinal)
        assertTrue(projection.unmatched.isEmpty())
    }

    @Test fun exactRevisionRequiresMatchingOriginalTupleAndIgnoresEmptyRecords() {
        val base = listOf(cue(0, "one"), cue(100, "two"))
        val wrongTime = record(1, base[0], 0, text = "X").copy(origStartMs = 5)
        val wrongEnd = record(2, base[0], 0, text = "Y").copy(origEndMs = 500)
        val wrongDigest = record(3, base[0], 0, text = "Z", digest = cueTextDigest("other"))
        val outOfRange = record(4, base[0], 9, text = "O")
        val empty = record(5, base[0], 0)
        val projection = applyCueEdits(base, listOf(wrongTime, wrongEnd, wrongDigest, outOfRange, empty), "rev")
        assertEquals(base, projection.cues)
        assertTrue(projection.editedOrdinals.isEmpty())
        assertEquals(listOf(3L, 2L, 1L, 4L), projection.unmatched.map { it.id })
    }

    @Test fun oldRevisionAppliesOnlyToUniqueBaseMatch() {
        val base = listOf(cue(0, "one"), cue(100, "two"), cue(200, "three"))
        val legacy = record(21, base[1], 0, revision = "old", text = "TWO")
        val projection = applyCueEdits(base, listOf(legacy), "new")
        assertEquals("one", base[0].text)
        assertEquals("two", base[1].text)
        assertEquals("TWO", projection.cues[1].text)
        assertEquals(setOf(1), projection.editedOrdinals)
        assertEquals(mapOf(1 to 21L), projection.appliedRecordIdByOrdinal)
        assertEquals(mapOf(1 to setOf(21L)), projection.recordIdsByOrdinal)
        assertTrue(projection.unmatched.isEmpty())
    }

    @Test fun oldRevisionWithDuplicateBaseStaysUnmatched() {
        val base = listOf(cue(100, "same", end = 200), cue(100, "same", end = 200), cue(100, "same", end = 200))
        val first = record(31, base[0], 0, revision = "old", text = "FIRST")
        val third = record(32, base[0], 2, revision = "old", text = "THIRD")
        val outside = record(33, base[0], 7, revision = "old", text = "OUTSIDE")
        val projection = applyCueEdits(base, listOf(first, third, outside), "new")
        assertEquals(base, projection.cues)
        assertTrue(projection.editedOrdinals.isEmpty())
        assertEquals(listOf(31L, 32L, 33L), projection.unmatched.map { it.id })
        assertTrue(cueEditRecordIdsForOrdinal(base, listOf(first, third, outside), "new", 0).isEmpty())
        assertEquals(emptySet<Long>(), cueEditRecordIdsForOrdinal(base, listOf(first, third, outside), "new", 1))
        assertEquals(emptySet<Long>(), cueEditRecordIdsForOrdinal(base, listOf(first, third, outside), "new", 5))
    }

    @Test fun duplicateLegacyMatchesChooseLatestAndRecordAllNewOldIds() {
        val base = listOf(cue(0, "one"), cue(100, "two"))
        val older = record(40, base[0], 0, revision = "old", text = "OLD", updated = 100)
        val newer = record(41, base[0], 0, revision = "old", text = "NEW", updated = 200)
        val tieLow = record(42, base[0], 0, revision = "old", text = "TIE_LOW", updated = 200)
        val projection = applyCueEdits(base, listOf(older, newer, tieLow), "rev")
        assertEquals("TIE_LOW", projection.cues[0].text)
        assertEquals(42L, projection.appliedRecordIdByOrdinal[0])
        assertEquals(setOf(40L, 41L, 42L), projection.recordIdsByOrdinal[0])
        assertEquals(setOf(40L, 41L, 42L), cueEditRecordIdsForOrdinal(base, listOf(older, newer, tieLow), "rev", 0))
        assertEquals("two", projection.cues[1].text)
    }

    @Test fun exactRevisionWinsOverNewerLegacyAndLegacyRemainsDeleteScoped() {
        val base = listOf(cue(0, "one"), cue(100, "two"))
        val legacy = record(50, base[0], 0, revision = "old", text = "LEGACY", updated = 900)
        val exact = record(51, base[0], 0, revision = "rev", text = "EXACT", updated = 100)
        val projection = applyCueEdits(base, listOf(legacy, exact), "rev")
        assertEquals("EXACT", projection.cues[0].text)
        assertEquals(51L, projection.appliedRecordIdByOrdinal[0])
        assertEquals(setOf(50L, 51L), projection.recordIdsByOrdinal[0])
        assertTrue(projection.unmatched.isEmpty())
        assertEquals(setOf(50L, 51L), cueEditRecordIdsForOrdinal(base, listOf(legacy, exact), "rev", 0))
    }

    @Test fun invalidExactRecordFallsBackToMatchingLegacyAndUnmatchedSortingIsStable() {
        val base = listOf(cue(0, "one"), cue(100, "two"), cue(200, "three"))
        val invalidExact = record(60, base[0], 0, revision = "rev", text = "BAD", digest = cueTextDigest("x"))
        val legacy = record(61, base[0], 0, revision = "old", text = "GOOD")
        val orphanA = record(62, base[2], 1, revision = "old", text = "A", updated = 10, digest = cueTextDigest("missing"))
        val orphanB = record(63, base[2], 0, revision = "old", text = "B", updated = 20, digest = cueTextDigest("missing"))
        val orphanC = record(64, base[2], 0, revision = "old", text = "C", updated = 20, digest = cueTextDigest("missing"))
        val projection = applyCueEdits(base, listOf(invalidExact, legacy, orphanA, orphanB, orphanC), "rev")
        assertEquals("GOOD", projection.cues[0].text)
        assertEquals(setOf(61L), projection.appliedRecordIdByOrdinal.values.toSet())
        assertEquals(1, projection.recordIdsByOrdinal.getValue(0).size)
        assertEquals(listOf(64L, 63L, 60L, 62L), projection.unmatched.map { it.id })
    }

    @Test fun editedOrdinalsReflectsOnlyActualDisplayChanges() {
        val base = listOf(cue(0, "one", null), cue(100, "two", "dos"))
        val records = listOf(
            record(70, base[0], 0, text = "one", translation = ""),
            record(71, base[1], 1, text = "two", translation = "dos"),
        )
        val projection = applyCueEdits(base, records, "rev")
        assertEquals(base, projection.cues)
        assertTrue(projection.editedOrdinals.isEmpty())
        assertEquals(setOf(0, 1), projection.recordIdsByOrdinal.keys)
    }

    @Test fun editProjectionKeepsSourceFingerprintAndAppliesOffsetOnce() {
        val base = listOf(cue(0, "alpha"), cue(100, "beta", "t"), cue(200, "gamma"))
        val loaded = LoadedSubtitles(
            cues = base, generatedEmpty = false, generated = false,
            sourceCues = base,
            unshiftedCues = base,
            offsetKey = SubtitleOffsetKey("local:/a", "generated:fp"),
            appliedOffsetMs = 200,
            editScopeKey = "subtitle:local:/a:fp",
        )
        val records = listOf(record(80, base[1], 1, revision = loaded.baseDisplayRevision, text = "BETA"))
        val edited = loaded.withCueEditRecords(records)
        assertEquals(base, edited.sourceCues)
        assertEquals(base, edited.unshiftedCues)
        assertEquals(base, edited.baseDisplayCues)
        assertEquals(loaded.editScopeKey, edited.editScopeKey)
        assertEquals(loaded.baseDisplayRevision, edited.baseDisplayRevision)
        assertEquals(subtitleSourceFingerprint(base), subtitleSourceFingerprint(edited.sourceCues))
        assertEquals("subtitle:local:/a:fp", edited.editScopeKey)
        assertEquals("BETA", edited.editedCues[1].text)
        assertEquals("t", edited.editedCues[1].translation)
        assertEquals("alpha", edited.editedCues[0].text)
        assertEquals(setOf(1), edited.editedOrdinals)
        assertEquals(listOf(0, 1, 2), edited.displayOrdinals)
        assertEquals(200L, edited.appliedOffsetMs)
        assertEquals(listOf(200L, 300L, 400L), edited.cues.map { it.startMs })
        assertEquals(listOf("alpha", "BETA", "gamma"), edited.cues.map { it.text })
    }

    @Test fun negativeOffsetKeepsOriginalOrdinalMappingAfterEditing() {
        val base = listOf(cue(0, "alpha"), cue(100, "beta"), cue(200, "gamma"))
        val loaded = LoadedSubtitles(
            cues = base, generatedEmpty = false, generated = false,
            sourceCues = base, unshiftedCues = base, appliedOffsetMs = -150,
        )
        val records = listOf(record(90, base[1], 1, revision = loaded.baseDisplayRevision, text = "BETA"))
        val edited = loaded.withCueEditRecords(records)
        assertEquals(listOf("alpha", "BETA", "gamma"), edited.editedCues.map { it.text })
        assertEquals("beta", edited.unshiftedCues[1].text)
        assertEquals(setOf(1), edited.editedOrdinals)
        assertEquals(listOf("BETA", "gamma"), edited.cues.map { it.text })
        assertEquals(listOf(1, 2), edited.displayOrdinals)
        assertEquals(listOf(0L, 50L), edited.cues.map { it.startMs })
        assertEquals(listOf(50L, 150L), edited.cues.map { it.endMs })
        assertEquals(listOf(0, 1, 2), offsetCuesWithOrdinals(base, 100).ordinals)
        assertTrue(offsetCuesWithOrdinals(base, -300).cues.isEmpty())
    }

    @Test fun unmatchedEditsAreRetainedAndExcludedFromDisplay() {
        val base = listOf(cue(0, "one"))
        val unmatched = record(100, base[0], 0, revision = "old", text = "GONE", digest = cueTextDigest("x"))
        val loaded = LoadedSubtitles(base, false, false, sourceCues = base, unshiftedCues = base)
            .withCueEditRecords(listOf(unmatched))
        assertEquals(base, loaded.editedCues)
        assertTrue(loaded.editedOrdinals.isEmpty())
        assertEquals(listOf(unmatched), loaded.unmatchedEdits)
        assertTrue(loaded.displayOrdinals == listOf(0))
    }

    @Test fun searchIndexNormalizesEditedProjectionForLaterUse() {
        val cues = listOf(SubtitleCue(0, 100, "ＮＥＷ text", "译文"), SubtitleCue(100, 200, "plain", null))
        val offset = SubtitleOffsetKey("local:/a", "generated:fp")
        val index = buildSubtitleSearchIndex(
            trackId = 7,
            sourceRevision = "rev-1",
            editScopeKey = "subtitle:local:/a:fp",
            offsetKey = offset,
            localState = "READY",
            cues = cues,
            indexedAtMs = 99L,
        )
        assertEquals(7L, index.track.trackId)
        assertEquals("rev-1", index.track.sourceRevision)
        assertEquals("subtitle:local:/a:fp", index.track.editScopeKey)
        assertEquals("local:/a", index.track.offsetContentKey)
        assertEquals("generated:fp", index.track.offsetSourceKey)
        assertEquals("READY", index.track.localState)
        assertEquals(2, index.track.cueCount)
        assertEquals(99L, index.track.indexedAtMs)
        assertEquals(listOf(0, 1), index.cues.map { it.cueIndex })
        assertEquals(listOf(0L, 100L), index.cues.map { it.startMs })
        assertEquals("ＮＥＷ text", index.cues[0].originalText)
        assertEquals("new text", index.cues[0].normalizedOriginalText)
        assertEquals("译文", index.cues[0].normalizedTranslationText)
        assertNull(index.cues[1].translationText)
        assertNull(index.cues[1].normalizedTranslationText)
        assertEquals(subtitleIndexKey("ＮＥＷ text"), index.cues[0].normalizedOriginalText)
        assertEquals(listOf(0), searchSubtitleCues(cues, "new text").map { it.cueIndex })
        assertFalse(index.cues.any { it.normalizedTranslationText?.contains("new") == true })
    }
}
