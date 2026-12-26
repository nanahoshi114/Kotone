package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.data.ContentIdentity
import com.nanahoshi.audioplayer.data.localLocator
import com.nanahoshi.audioplayer.data.sha256Hex
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity

internal fun cueTextDigest(text: String, sourceCount: Int = 1): String =
    sha256Hex("$sourceCount:$text")

internal fun generatedEditScopeKey(fingerprint: String): String =
    "generated:${fingerprint.trim().lowercase()}"

internal fun subtitleEditContentKey(row: QueuedTrack): String =
    ContentIdentity.resolve(row)?.contentKey
        ?: row.trackId?.takeIf { it > 0L }?.let { "track:$it" }
        ?: row.localUri?.let(::localLocator)?.let { "local:$it" }
        ?: "queue:${row.queueItemId}"

internal fun subtitleEditScopeKey(contentKey: String, sourceCues: List<SubtitleCue>): String =
    "subtitle:$contentKey:${subtitleSourceFingerprint(sourceCues)}"

internal fun cueBaseDisplayRevision(cues: List<SubtitleCue>): String =
    subtitleSourceFingerprint(cues, includeTranslation = true)

internal data class CueEditProjection(
    val cues: List<SubtitleCue>,
    val editedOrdinals: Set<Int>,
    val appliedRecordIdByOrdinal: Map<Int, Long>,
    val recordIdsByOrdinal: Map<Int, Set<Long>>,
    val unmatched: List<SubtitleCueEditEntity>,
)

private fun matchesCueBase(cue: SubtitleCue, edit: SubtitleCueEditEntity): Boolean =
    cue.startMs == edit.origStartMs &&
        cue.endMs == edit.origEndMs &&
        cueTextDigest(cue.text, cue.sourceCount) == edit.origTextDigest

private fun legacyTargetOrdinal(base: List<SubtitleCue>, edit: SubtitleCueEditEntity): Int? {
    val matches = base.indices.filter { matchesCueBase(base[it], edit) }
    return matches.singleOrNull()
}

private fun SubtitleCueEditEntity.hasEdits(): Boolean =
    editedText != null || editedTranslation != null

internal fun applyCueEdits(
    base: List<SubtitleCue>,
    records: List<SubtitleCueEditEntity>,
    revision: String,
): CueEditProjection {
    val active = records.filter { it.hasEdits() }
    val exactByOrdinal = mutableMapOf<Int, SubtitleCueEditEntity>()
    val legacyByOrdinal = mutableMapOf<Int, MutableList<SubtitleCueEditEntity>>()
    val unmatched = mutableListOf<SubtitleCueEditEntity>()

    for (edit in active) {
        if (edit.baseDisplayRevision == revision) {
            val ordinal = edit.cueOrdinal
            val cue = base.getOrNull(ordinal)
            if (cue != null && matchesCueBase(cue, edit)) {
                exactByOrdinal[ordinal] = edit
            } else {
                unmatched += edit
            }
        } else {
            val ordinal = legacyTargetOrdinal(base, edit)
            if (ordinal != null) {
                legacyByOrdinal.getOrPut(ordinal) { mutableListOf() } += edit
            } else {
                unmatched += edit
            }
        }
    }

    val cues = base.toMutableList()
    val editedOrdinals = linkedSetOf<Int>()
    val appliedIds = linkedMapOf<Int, Long>()
    val recordIds = linkedMapOf<Int, Set<Long>>()
    for (ordinal in base.indices) {
        val exact = exactByOrdinal[ordinal]
        val legacy = legacyByOrdinal[ordinal].orEmpty()
        val chosen = exact ?: legacy.maxWithOrNull(
            compareBy<SubtitleCueEditEntity> { it.updatedAtMs }.thenBy { it.id },
        )
        if (chosen == null) continue
        recordIds[ordinal] = buildSet {
            if (exact != null) add(exact.id)
            legacy.forEach { add(it.id) }
        }
        appliedIds[ordinal] = chosen.id
        val original = base[ordinal]
        var text = original.text
        if (chosen.editedText != null) {
            chosen.editedText.takeIf { it.isNotEmpty() }?.let { text = it }
        }
        var translation = original.translation
        if (chosen.editedTranslation != null) {
            translation = chosen.editedTranslation.takeIf { it.isNotEmpty() }
        }
        val updated = original.copy(text = text, translation = translation)
        cues[ordinal] = updated
        if (updated.text != original.text || updated.translation != original.translation) {
            editedOrdinals += ordinal
        }
    }
    return CueEditProjection(
        cues = cues,
        editedOrdinals = editedOrdinals,
        appliedRecordIdByOrdinal = appliedIds,
        recordIdsByOrdinal = recordIds,
        unmatched = unmatched.sortedWith(compareBy({ it.cueOrdinal }, { -it.updatedAtMs }, { -it.id })),
    )
}

/** 删除目标句的所有新旧修订记录，避免删掉当前编辑后旧修订重新生效。 */
internal fun cueEditRecordIdsForOrdinal(
    base: List<SubtitleCue>,
    records: List<SubtitleCueEditEntity>,
    revision: String,
    ordinal: Int,
): Set<Long> {
    if (ordinal !in base.indices) return emptySet()
    val ids = linkedSetOf<Long>()
    for (edit in records) {
        if (!edit.hasEdits()) continue
        if (edit.baseDisplayRevision == revision) {
            if (edit.cueOrdinal == ordinal) ids += edit.id
        } else if (legacyTargetOrdinal(base, edit) == ordinal) {
            ids += edit.id
        }
    }
    return ids
}

internal sealed interface CueEditNormalization {
    data object EmptyOriginal : CueEditNormalization
    data class Ready(
        val editedText: String?,
        val editedTranslation: String?,
    ) : CueEditNormalization
}

/** null 表示该字段不变；译文空串表示清空基线译文。传入现有记录时未编辑字段沿用其修改。 */
internal fun normalizeCueEdit(
    base: SubtitleCue,
    editedText: String?,
    editedTranslation: String?,
    existingText: String? = null,
    existingTranslation: String? = null,
): CueEditNormalization {
    val requestedText = editedText ?: existingText
    val textEdit = if (requestedText == null) {
        null
    } else {
        val trimmed = requestedText.trim()
        if (trimmed.isEmpty()) return CueEditNormalization.EmptyOriginal
        trimmed.takeIf { it != base.text }
    }
    val requestedTranslation = if (editedTranslation == null) existingTranslation else editedTranslation
    val translationEdit = if (requestedTranslation == null) {
        null
    } else {
        val trimmed = requestedTranslation.trim()
        when {
            trimmed.isEmpty() -> if (base.translation.isNullOrEmpty()) null else ""
            base.translation != null && trimmed == base.translation.trim() -> null
            else -> trimmed
        }
    }
    return CueEditNormalization.Ready(textEdit, translationEdit)
}

internal fun LoadedSubtitles.withCueEditRecords(records: List<SubtitleCueEditEntity>): LoadedSubtitles {
    val revision = baseDisplayRevision
    val projection = applyCueEdits(unshiftedCues, records, revision)
    return copy(
        editedCues = projection.cues,
        editedOrdinals = projection.editedOrdinals,
        unmatchedEdits = projection.unmatched,
        displayOrdinals = projection.cues.indices.toList(),
    ).withOffset(appliedOffsetMs)
}

internal data class CueEditTarget(
    val queueItemId: Long,
    val trackId: Long?,
    val contentKey: String,
    val sourceKind: SubtitleSourceKind,
    val sourceCuesFingerprint: String,
    val editScopeKey: String,
    val baseDisplayRevision: String,
    val ordinal: Int,
    val origStartMs: Long,
    val origEndMs: Long,
    val origTextDigest: String,
    val baseText: String,
    val baseTranslation: String?,
    val generated: Boolean,
    val generatedFingerprint: String?,
    val bindingId: Long?,
    val bindingVersion: Long?,
    val offsetKey: SubtitleOffsetKey?,
)

internal fun LoadedSubtitles.cueEditTarget(row: QueuedTrack, ordinal: Int): CueEditTarget? {
    val scope = editScopeKey ?: return null
    val base = baseDisplayCues
    val cue = base.getOrNull(ordinal) ?: return null
    return CueEditTarget(
        queueItemId = row.queueItemId,
        trackId = row.trackId?.takeIf { it > 0L },
        contentKey = subtitleEditContentKey(row),
        sourceKind = sourceKind,
        sourceCuesFingerprint = subtitleSourceFingerprint(sourceCues),
        editScopeKey = scope,
        baseDisplayRevision = baseDisplayRevision,
        ordinal = ordinal,
        origStartMs = cue.startMs,
        origEndMs = cue.endMs,
        origTextDigest = cueTextDigest(cue.text, cue.sourceCount),
        baseText = cue.text,
        baseTranslation = cue.translation,
        generated = generated || generatedFingerprint != null,
        generatedFingerprint = generatedFingerprint,
        bindingId = offsetKey?.bindingId,
        bindingVersion = offsetKey?.bindingVersion,
        offsetKey = offsetKey,
    )
}

internal enum class CueEditFailure {
    EMPTY_ORIGINAL,
    STALE_SOURCE,
    TARGET_NOT_FOUND,
    SAVE_FAILED,
}

internal sealed interface CueEditResult {
    data class Success(val loaded: LoadedSubtitles) : CueEditResult
    data class Failure(val reason: CueEditFailure) : CueEditResult
}
