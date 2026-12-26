package com.nanahoshi.audioplayer.playback

import com.nanahoshi.audioplayer.data.db.SubtitleSearchCueEntity
import com.nanahoshi.audioplayer.data.db.SubtitleSearchTrackEntity

// Same simple case mapping as contains(ignoreCase = true). Locale lowercasing
// would expand İ and miss e.g. a final sigma. Highlight the original text only.
internal fun subtitleIndexKey(text: String): String = buildString {
    val normalized = normalizeSubtitleSearchText(text)
    var pos = 0
    while (pos < normalized.length) {
        val cp = normalized.codePointAt(pos)
        appendCodePoint(Character.toLowerCase(Character.toUpperCase(cp)))
        pos += Character.charCount(cp)
    }
}

internal data class SubtitleSearchIndex(
    val track: SubtitleSearchTrackEntity,
    val cues: List<SubtitleSearchCueEntity>,
)

/** Builds unshifted edit-projected rows for the local subtitle search projection. */
internal fun buildSubtitleSearchIndex(
    trackId: Long,
    sourceRevision: String,
    editScopeKey: String?,
    offsetKey: SubtitleOffsetKey?,
    localState: String,
    cues: List<SubtitleCue>,
    indexedAtMs: Long,
): SubtitleSearchIndex {
    val rows = cues.mapIndexed { index, cue ->
        SubtitleSearchCueEntity(
            trackId = trackId,
            cueIndex = index,
            startMs = cue.startMs,
            endMs = cue.endMs,
            originalText = cue.text,
            translationText = cue.translation,
            normalizedOriginalText = subtitleIndexKey(cue.text),
            normalizedTranslationText = cue.translation?.let(::subtitleIndexKey),
        )
    }
    return SubtitleSearchIndex(
        track = SubtitleSearchTrackEntity(
            trackId = trackId,
            sourceRevision = sourceRevision,
            editScopeKey = editScopeKey,
            offsetContentKey = offsetKey?.contentKey,
            offsetSourceKey = offsetKey?.subtitleSourceKey,
            localState = localState,
            cueCount = rows.size,
            indexedAtMs = indexedAtMs,
        ),
        cues = rows,
    )
}
