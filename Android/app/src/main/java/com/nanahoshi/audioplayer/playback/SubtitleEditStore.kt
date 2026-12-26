package com.nanahoshi.audioplayer.playback

import androidx.room.withTransaction
import com.nanahoshi.audioplayer.data.TrackSource
import com.nanahoshi.audioplayer.data.biliSubtitleLanguage
import com.nanahoshi.audioplayer.data.loadWorkSubtitleCatalog
import com.nanahoshi.audioplayer.data.resolveLibraryFileSource
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.SubtitleCueEditEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleBindingEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.data.db.TranslationJobEntity
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.readBiliSubtitle
import com.nanahoshi.audioplayer.data.readLocalTextFull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal suspend fun SubtitleSource.saveCueEdit(
    row: QueuedTrack,
    loaded: LoadedSubtitles,
    ordinal: Int,
    editedText: String?,
    editedTranslation: String?,
): CueEditResult = withContext(Dispatchers.IO) {
    runCatching {
        generatedWriteLock.withLock {
            val target = loaded.cueEditTarget(row, ordinal)
                ?: return@withLock CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND)
            if (editedText != null && editedText.trim().isEmpty()) {
                return@withLock CueEditResult.Failure(CueEditFailure.EMPTY_ORIGINAL)
            }
            val now = System.currentTimeMillis()
            val result = db.withTransaction {
                if (!validatesCurrentEditBase(row, target, loaded)) {
                    return@withTransaction CueEditResult.Failure(CueEditFailure.STALE_SOURCE)
                }
                val edits = db.subtitleEdits()
                val scopeRows = edits.forScope(target.editScopeKey)
                val projection = applyCueEdits(loaded.baseDisplayCues, scopeRows, target.baseDisplayRevision)
                val chosen = projection.appliedRecordIdByOrdinal[ordinal]?.let { id ->
                    scopeRows.firstOrNull { it.id == id }
                }
                val baseCue = loaded.baseDisplayCues[ordinal]
                when (val normalized = normalizeCueEdit(
                    baseCue, editedText, editedTranslation, chosen?.editedText, chosen?.editedTranslation,
                )) {
                    CueEditNormalization.EmptyOriginal ->
                        CueEditResult.Failure(CueEditFailure.EMPTY_ORIGINAL)
                    is CueEditNormalization.Ready -> {
                        val existing = edits.find(target.editScopeKey, target.baseDisplayRevision, target.ordinal)
                        val matchingIds = cueEditRecordIdsForOrdinal(
                            loaded.baseDisplayCues, scopeRows, target.baseDisplayRevision, target.ordinal,
                        )
                        if (normalized.editedText == null && normalized.editedTranslation == null) {
                            if (matchingIds.isNotEmpty()) edits.deleteByIds(matchingIds.toList())
                            existing?.let { edits.deleteById(it.id) }
                            edits.delete(target.editScopeKey, target.baseDisplayRevision, target.ordinal)
                            edits.deleteEmpty(target.editScopeKey)
                        } else {
                            val superseded = matchingIds.filter { it != existing?.id }
                            if (superseded.isNotEmpty()) edits.deleteByIds(superseded)
                            edits.upsert(
                                SubtitleCueEditEntity(
                                    id = existing?.id ?: 0L,
                                    editScopeKey = target.editScopeKey,
                                    baseDisplayRevision = target.baseDisplayRevision,
                                    cueOrdinal = target.ordinal,
                                    origStartMs = target.origStartMs,
                                    origEndMs = target.origEndMs,
                                    origTextDigest = target.origTextDigest,
                                    editedText = normalized.editedText,
                                    editedTranslation = normalized.editedTranslation,
                                    updatedAtMs = now,
                                ),
                            )
                        }
                        db.invalidateSubtitleSearchForEdit(target.editScopeKey, target.trackId)
                        CueEditResult.Success(loaded.withCueEditRecords(edits.forScope(target.editScopeKey)))
                    }
                }
            }
            result
        }
    }.getOrElse { error ->
        if (error is CancellationException) throw error
        CueEditResult.Failure(CueEditFailure.SAVE_FAILED)
    }
}

internal suspend fun SubtitleSource.resetCueEdit(
    row: QueuedTrack,
    loaded: LoadedSubtitles,
    ordinal: Int,
): CueEditResult = withContext(Dispatchers.IO) {
    runCatching {
        generatedWriteLock.withLock {
            val target = loaded.cueEditTarget(row, ordinal)
                ?: return@withLock CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND)
            val result = db.withTransaction {
                if (!validatesCurrentEditBase(row, target, loaded)) {
                    return@withTransaction CueEditResult.Failure(CueEditFailure.STALE_SOURCE)
                }
                val edits = db.subtitleEdits()
                val existing = edits.forScope(target.editScopeKey)
                val ids = cueEditRecordIdsForOrdinal(
                    loaded.baseDisplayCues,
                    existing,
                    target.baseDisplayRevision,
                    target.ordinal,
                )
                if (ids.isNotEmpty()) edits.deleteByIds(ids.toList())
                edits.delete(target.editScopeKey, target.baseDisplayRevision, target.ordinal)
                edits.deleteEmpty(target.editScopeKey)
                db.invalidateSubtitleSearchForEdit(target.editScopeKey, target.trackId)
                CueEditResult.Success(loaded.withCueEditRecords(edits.forScope(target.editScopeKey)))
            }
            result
        }
    }.getOrElse { error ->
        if (error is CancellationException) throw error
        CueEditResult.Failure(CueEditFailure.SAVE_FAILED)
    }
}

internal suspend fun SubtitleSource.deleteUnmatchedCueEdit(
    row: QueuedTrack,
    loaded: LoadedSubtitles,
    editId: Long,
): CueEditResult = withContext(Dispatchers.IO) {
    runCatching {
        generatedWriteLock.withLock {
            val scope = loaded.editScopeKey
                ?: return@withLock CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND)
            if (loaded.unmatchedEdits.none { it.id == editId }) {
                return@withLock CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND)
            }
            val records = db.withTransaction {
                val edits = db.subtitleEdits()
                val record = edits.get(editId)
                    ?: return@withTransaction null
                if (record.editScopeKey != scope || record !in loaded.unmatchedEdits) return@withTransaction null
                val target = loaded.cueEditTarget(row, 0) ?: return@withTransaction null
                if (!validatesCurrentEditBase(row, target, loaded)) return@withTransaction null
                edits.deleteById(editId)
                edits.deleteEmpty(scope)
                db.invalidateSubtitleSearchForEdit(scope, row.trackId?.takeIf { it > 0L })
                edits.forScope(scope)
            } ?: return@withLock CueEditResult.Failure(CueEditFailure.TARGET_NOT_FOUND)
            CueEditResult.Success(loaded.withCueEditRecords(records))
        }
    }.getOrElse { error ->
        if (error is CancellationException) throw error
        CueEditResult.Failure(CueEditFailure.SAVE_FAILED)
    }
}

private fun cueMatchesEditTarget(cue: SubtitleCue, target: CueEditTarget): Boolean =
    cue.startMs == target.origStartMs &&
        cue.endMs == target.origEndMs &&
        cueTextDigest(cue.text, cue.sourceCount) == target.origTextDigest &&
        cue.text == target.baseText &&
        cue.translation == target.baseTranslation

/** Remote-only sources cannot re-read their text offline, but local overlays can still have changed. */
private fun SubtitleSource.verifyRemoteOverlayBase(
    queueRow: QueuedTrack,
    target: CueEditTarget,
    loaded: LoadedSubtitles,
    allowLegacyOverlay: Boolean,
): Boolean {
    if (loaded.sourceCues.isEmpty()) return false
    val (baseCues, _) = withOverlay(queueRow, loaded.sourceCues, allowLegacyOverlay)
    return verifyEditBase(target, loaded, target.contentKey, loaded.sourceCues, baseCues, target.sourceKind)
}

private suspend fun SubtitleSource.remoteLibraryAllowsLegacyOverlay(
    track: TrackEntity?,
    loaded: LoadedSubtitles,
): Boolean {
    if (track == null) return false
    val label = loaded.sourceLabel ?: return false
    val catalog = loadWorkSubtitleCatalog(db, track.folderId) ?: return false
    val historyName = if (track.source == TrackSource.ASMR) {
        pickSubtitleName(
            track.title,
            catalog.files.filter {
                it.folderId == track.folderId && resolveLibraryFileSource(it, catalog.jaFileIds) == TrackSource.ASMR
            }.map { it.name },
        )
    } else null
    if (label != historyName) return false
    val candidates = WorkSubtitleMatcher.automaticCandidates(
        catalog.match(track, allowsCrossSourceFallback()), track, catalog.folders,
    )
    return candidates.any { it.file.name == label && it.scope == WorkSubtitleScope.SAME_FOLDER }
}

private fun verifyEditBase(
    target: CueEditTarget,
    loaded: LoadedSubtitles,
    contentKey: String,
    sourceCues: List<SubtitleCue>,
    baseCues: List<SubtitleCue>,
    sourceKind: SubtitleSourceKind,
): Boolean {
    if (target.sourceKind != sourceKind) return false
    if (subtitleSourceFingerprint(sourceCues) != target.sourceCuesFingerprint) return false
    if (cueBaseDisplayRevision(baseCues) != target.baseDisplayRevision) return false
    val expectedScope = target.generatedFingerprint?.let(::generatedEditScopeKey)
        ?: subtitleEditScopeKey(contentKey, sourceCues)
    if (target.editScopeKey != expectedScope) return false
    if (loaded.editScopeKey != target.editScopeKey || loaded.baseDisplayRevision != target.baseDisplayRevision) return false
    if (loaded.unshiftedCues != baseCues) return false
    if (subtitleSourceFingerprint(loaded.sourceCues) != target.sourceCuesFingerprint) return false
    val cue = baseCues.getOrNull(target.ordinal) ?: return false
    return cueMatchesEditTarget(cue, target)
}

private suspend fun SubtitleSource.validatesCurrentEditBase(
    row: QueuedTrack,
    target: CueEditTarget,
    loaded: LoadedSubtitles,
): Boolean {
    val queueRow = db.queue().snapshot().firstOrNull { it.queueItemId == target.queueItemId } ?: return false
    if (subtitleEditContentKey(queueRow) != target.contentKey) return false
    if (queueRow.trackId?.takeIf { it > 0L } != target.trackId) return false
    val track = target.trackId?.let { db.tracks().getById(it) }
    val binding = target.trackId?.let { db.trackSubtitles().getForTrack(it) }
    if (target.generated) {
        if (binding != null && binding.kind != TrackSubtitleKind.GENERATED) return false
        if (target.bindingId != null &&
            (binding?.id != target.bindingId || binding?.updatedAt != target.bindingVersion)
        ) return false
        val fingerprint = target.generatedFingerprint ?: return false
        val state = generatedState(queueRow)
        if (state !is GeneratedState.Ready || state.fingerprint != fingerprint) return false
        if (target.editScopeKey != generatedEditScopeKey(fingerprint)) return false
        return verifyEditBase(
            target = target,
            loaded = loaded,
            contentKey = target.contentKey,
            sourceCues = state.document.cues,
            baseCues = state.document.displayCues,
            sourceKind = SubtitleSourceKind.GENERATED,
        )
    }
    if (binding != null && binding.kind == TrackSubtitleKind.NONE) return false
    if (binding != null && binding.kind != TrackSubtitleKind.GENERATED) {
        if (target.sourceKind.name != binding.kind) return false
        if (target.bindingId != binding.id || target.bindingVersion != binding.updatedAt) return false
        return when (binding.kind) {
            TrackSubtitleKind.LIBRARY_FILE -> {
                val file = binding.fileId?.let { db.files().get(it) }
                val localText = file?.localUri?.let { uri ->
                    runCatching { readLocalTextFull(context, uri) }.getOrNull()
                }
                if (localText.isNullOrBlank()) {
                    if (file != null && file.remoteUrl.isNotBlank()) {
                        verifyRemoteOverlayBase(queueRow, target, loaded, allowLegacyOverlay = false)
                    } else false
                } else {
                    val cues = parseSubtitleDocument(localText)
                    if (cues.isEmpty()) return false
                    val (baseCues, _) = withOverlay(queueRow, cues, false)
                    verifyEditBase(target, loaded, target.contentKey, cues, baseCues, target.sourceKind)
                }
            }
            TrackSubtitleKind.APP_FILE, TrackSubtitleKind.EXTERNAL_URI -> {
                val (cues, _) = boundCues(binding)
                if (cues.isEmpty()) return false
                val (baseCues, _) = withOverlay(queueRow, cues, false)
                verifyEditBase(target, loaded, target.contentKey, cues, baseCues, target.sourceKind)
            }
            else -> false
        }
    }
    if (binding?.kind == TrackSubtitleKind.GENERATED && target.bindingId != null &&
        (binding.id != target.bindingId || binding.updatedAt != target.bindingVersion)
    ) return false
    if (binding == null && target.sourceKind in setOf(
            SubtitleSourceKind.APP_FILE, SubtitleSourceKind.EXTERNAL_URI,
        )
    ) return false
    val state = generatedState(queueRow)
    if (state is GeneratedState.Ready) return false
    if (state is GeneratedState.Corrupt && binding == null) return false
    return when (target.sourceKind) {
        SubtitleSourceKind.BILIBILI -> {
            val biliTrack = track?.takeIf {
                it.source == TrackSource.BILIBILI && it.bvid != null && it.cid != null
            } ?: bilibiliRowTrack(queueRow)
            val cached = biliTrack?.bvid?.let { bvid ->
                biliTrack.cid?.let { cid -> readBiliSubtitle(context.filesDir, bvid, cid) }
            }
            if (cached != null) {
                val cues = parseSubtitleDocument(cached)
                if (cues.isNotEmpty()) {
                    val (baseCues, _) = withOverlay(queueRow, cues, binding == null)
                    return verifyEditBase(target, loaded, target.contentKey, cues, baseCues, target.sourceKind)
                }
            }
            verifyRemoteOverlayBase(queueRow, target, loaded, allowLegacyOverlay = binding == null)
        }
        SubtitleSourceKind.LOCAL_FILE -> {
            val attachment = when {
                track != null -> localCues(track)
                queueRow.localUri != null -> localCues(queueRow.localUri, queueRow.title)
                else -> TrackSubtitles(emptyList())
            }
            if (attachment.cues.isEmpty()) return false
            val (baseCues, _) = withOverlay(queueRow, attachment.cues, binding == null && attachment.allowLegacyOverlay)
            verifyEditBase(target, loaded, target.contentKey, attachment.cues, baseCues, target.sourceKind)
        }
        SubtitleSourceKind.LIBRARY_FILE -> {
            val attachment = track?.let { localWorkCuesForSearch(it) } ?: TrackSubtitles(emptyList())
            if (attachment.cues.isEmpty()) {
                val allowLegacyOverlay = binding == null && remoteLibraryAllowsLegacyOverlay(track, loaded)
                verifyRemoteOverlayBase(queueRow, target, loaded, allowLegacyOverlay)
            } else {
                val (baseCues, _) = withOverlay(queueRow, attachment.cues, binding == null && attachment.allowLegacyOverlay)
                verifyEditBase(target, loaded, target.contentKey, attachment.cues, baseCues, target.sourceKind)
            }
        }
        SubtitleSourceKind.EMBEDDED -> {
            val path = track?.localUri ?: queueRow.embeddedPath(context) ?: return false
            val cues = runCatching { EmbeddedTags.load(context, path).cues }.getOrDefault(emptyList())
            if (cues.isEmpty()) return false
            val (baseCues, _) = withOverlay(queueRow, cues, false)
            verifyEditBase(target, loaded, target.contentKey, cues, baseCues, target.sourceKind)
        }
        else -> false
    }
}

internal suspend fun AppDatabase.invalidateSubtitleSearchForTrack(trackId: Long?) {
    if (trackId == null || trackId <= 0L) return
    val search = subtitleSearch()
    search.deleteCues(trackId)
    search.deleteTrack(trackId)
}

internal suspend fun AppDatabase.invalidateSubtitleSearchForScope(scopeKey: String) {
    val search = subtitleSearch()
    search.tracksForScope(scopeKey).forEach { row ->
        search.deleteCues(row.trackId)
        search.deleteTrack(row.trackId)
    }
}

internal suspend fun AppDatabase.invalidateSubtitleSearchForContentKey(contentKey: String) {
    val prefix = "subtitle:$contentKey"
    val search = subtitleSearch()
    search.allTracks().filter {
        it.offsetContentKey == contentKey || it.editScopeKey?.substringBeforeLast(':') == prefix
    }.forEach { row ->
        search.deleteCues(row.trackId)
        search.deleteTrack(row.trackId)
    }
}

internal suspend fun AppDatabase.invalidateSubtitleSearchForEdit(scopeKey: String, trackId: Long?) {
    invalidateSubtitleSearchForScope(scopeKey)
    invalidateSubtitleSearchForTrack(trackId)
}

internal suspend fun AppDatabase.deleteSubtitleCueEditScope(scopeKey: String) {
    subtitleEdits().deleteForScope(scopeKey)
    invalidateSubtitleSearchForScope(scopeKey)
}

internal suspend fun AppDatabase.retireSubtitleTranslationEditsForScope(scopeKey: String, now: Long) {
    val edits = subtitleEdits()
    edits.clearTranslationEdits(scopeKey, now)
    edits.deleteEmpty(scopeKey)
    invalidateSubtitleSearchForScope(scopeKey)
}

internal suspend fun SubtitleSource.subtitleEditContentKeyFor(row: QueuedTrack): String {
    val trackId = row.trackId?.takeIf { it > 0L }
    val track = trackId?.let { db.tracks().getById(it) }
    val resolved = if (track != null) {
        val base = subtitleQueueRow(track)
        base.copy(
            localUri = row.localUri ?: base.localUri,
            remoteUrl = row.remoteUrl ?: base.remoteUrl,
            bvid = row.bvid ?: base.bvid,
            cid = row.cid ?: base.cid,
            workno = row.workno ?: base.workno,
            fileKey = row.fileKey ?: base.fileKey,
            workSourceId = row.workSourceId ?: base.workSourceId,
            youtubeVideoId = row.youtubeVideoId ?: base.youtubeVideoId,
        )
    } else row
    return subtitleEditContentKey(resolved)
}

internal suspend fun SubtitleSource.subtitleEditContentKeyForJob(job: TranslationJobEntity): String? {
    val queued = job.queueItemId?.let { id ->
        db.queue().snapshot().firstOrNull { it.queueItemId == id }
    }
    val row = queued ?: translationOverlayRow(job).copy(
        source = if (job.bvid != null && job.cid != null) TrackSource.BILIBILI else TrackSource.LOCAL,
        bvid = job.bvid,
        cid = job.cid,
    )
    return subtitleEditContentKeyFor(row)
}
