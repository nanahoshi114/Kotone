package com.nanahoshi.audioplayer.data

import androidx.room.withTransaction
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.TranslateMark
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.text.PersistedErrors
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.text.UserFacingException
import com.nanahoshi.audioplayer.text.persistedErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** 听写任务的入队、重试与去重准备。 */
internal class WhisperPipeline(private val center: WhisperCenter) {
    private val db get() = center.db
    private val downloads get() = center.downloads
    private val subtitles get() = center.subtitles

    internal fun verify(
        row: QueuedTrack, model: String, authorization: WhisperExecutionAuthorization?,
    ): String? {
        val live = requestEndpoint(model)
        if (isCloudWhisperModel(model) && !center.credentials.hasWhisper(model)) {
            throw UserFacingException(TextRef.Res(R.string.catalog_reselect))
        }
        if (authorization == null) {
            if (!isOnDeviceWhisperModel(model) && (isCloudWhisperModel(model) || !isLocalNetworkAddress(live))) {
                throw UserFacingException(TextRef.Res(R.string.whisper_error_endpoint_changed))
            }
            return live
        }
        val effective = effectiveWhisperId(model, live)
        if (model != center.credentials.resolvedWhisperModel() ||
            !authorization.permits(row.executionContentKey(), model, live, effective) ||
            (!isOnDeviceWhisperModel(model) && !center.credentials.hasWhisper(model))
        ) throw UserFacingException(TextRef.Res(R.string.whisper_error_endpoint_changed))
        return authorization.confirmedEndpoint
    }

    internal suspend fun startWithFile(
        row: QueuedTrack,
        file: File,
        translate: Boolean,
        model: String,
        submission: WhisperCenter.Submission,
        forceRegenerate: Boolean,
        requestedAt: Long,
        authorization: WhisperExecutionAuthorization?,
    ): WhisperStart {
        val store = center.tempMedia?.takeIf { it.isTempMediaPath(file.absolutePath) }
        if (store != null) store.acquireLease(requireNotNull(file.parentFile))
        try {
            if (!file.isFile) return WhisperStart.Unavailable
            val fingerprint = sha256(file)
            return center.taskLock.withLock {
                if (store == null && ContentIdentity.resolve(row)?.contentKey?.let(center::isTempPreparationActive) == true)
                    return@withLock WhisperStart.AlreadyRunning
                startLocked(
                    row, authorization,
                    title = row.title.ifBlank { center.appContext.getString(R.string.whisper_audio_label) },
                    file = file,
                    trackId = row.trackId?.takeIf { it > 0L },
                    remoteUrl = row.whisperRemoteIdentity(),
                    skipTranslate = !translate,
                    fingerprint = fingerprint,
                    model = model,
                    submission = submission,
                    forceRegenerate = forceRegenerate,
                    requestedAt = requestedAt,
                )
            }
        } finally {
            if (store != null) {
                try {
                    center.syncTempMedia()
                } finally {
                    store.releaseLease(requireNotNull(file.parentFile))
                }
            } else {
                center.stagingOps.releaseStaged(file.absolutePath)
                withContext(NonCancellable) { center.stagingOps.sweepStaged() }
            }
        }
    }

    internal suspend fun startAfterDownload(
        row: QueuedTrack,
        translate: Boolean,
        model: String,
        dlsiteMode: DlsiteDownloadMode,
        forceRegenerate: Boolean = false,
        requestedAt: Long = System.currentTimeMillis(),
        authorization: WhisperExecutionAuthorization?,
    ): WhisperStart = center.submitStart(audio = !row.remoteUrl.isJaSplitIdentity()) { submission ->
        val endpoint = verify(row, model, authorization)
        requireTranslation(model, endpoint, translate)
        submission.verifyAuthorization = {
            verify(row, model, authorization)
            requireTranslation(model, endpoint, translate)
        }
        val libraryTrack = downloads.libraryTrack(row)
        val split = row.remoteUrl?.takeIf { it.isJaSplitIdentity() }
            ?: libraryTrack?.remoteUrl?.takeIf { it.isJaSplitIdentity() }
        if (split != null) {
            val savedRow = row.copy(trackId = libraryTrack?.id, remoteUrl = split)
            val file = center.matcher.existingFile(savedRow, includeTempMedia = false)
                ?: return@submitStart WhisperStart.BackgroundUnavailable(TextRef.Res(R.string.ja_error_split_file_missing))
            return@submitStart startWithFile(savedRow, file, translate, model, submission, forceRegenerate, requestedAt, authorization)
        }
        val track = libraryTrack ?: (if (authorization == null) downloads.prepareJapaneseTrack(row) else null)
            ?: return@submitStart WhisperStart.BackgroundUnavailable(TextRef.Res(R.string.download_error_library_required))
        val savedRow = row.copy(trackId = track.id)
        if (track.source == TrackSource.DLSITE && !supportsDownloadMode(dlsiteMode, track.fileHash)) {
            return@submitStart WhisperStart.BackgroundUnavailable(TextRef.Res(R.string.player_error_dlsite_original_missing))
        }
        val archive = track.source == TrackSource.DLSITE && dlsiteMode == DlsiteDownloadMode.ARCHIVE
        val ready = if (archive) {
            center.stagingOps.materialize(downloads.originalPathForTrack(track.id))
        } else center.matcher.existingFile(savedRow, includeTempMedia = false)
        if (ready != null) {
            return@submitStart startWithFile(savedRow, ready, translate, model, submission, forceRegenerate, requestedAt, authorization)
        }
        if (row.remoteUrl?.startsWith("japaneseasmr://file?") == true) {
            return@submitStart WhisperStart.BackgroundUnavailable(TextRef.Res(R.string.ja_error_work_file_missing))
        }
        center.taskLock.withLock {
            val contentKey = ContentIdentity.resolve(savedRow)?.contentKey
            if (contentKey != null && (center.isTempPreparationActive(contentKey) ||
                    db.whisper().activeForUrl(contentKey) != null)) return@withLock WhisperStart.AlreadyRunning
            center.missingOfflineModel(model)?.let { return@withLock WhisperStart.NeedModelDownload(it) }
            if (db.whisper().activeForTrack(track.id) != null) return@withLock WhisperStart.AlreadyRunning
            val download = checkNotNull(submission.audio).run {
                verify(savedRow, model, authorization)
                if (archive) {
                    val workno = downloads.requestWorkno(track) ?: error(DOWNLOAD_LIBRARY_REQUIRED)
                    downloads.enqueueDlsiteArchive(workno, row.title).id
                } else downloads.enqueueTrack(track.id, allowArchiveFallback = false).id
            }
            if (download == null) {
                val file = center.matcher.existingFile(savedRow, includeTempMedia = false) ?: return@withLock WhisperStart.Unavailable
                try {
                    return@withLock startLocked(savedRow, authorization, row.title, file, track.id, savedRow.whisperRemoteIdentity(),
                        !translate, sha256(file), model, submission, forceRegenerate, requestedAt)
                } finally {
                    center.stagingOps.releaseStaged(file.absolutePath)
                    center.stagingOps.sweepStaged()
                }
            }
            submission.enqueueTranscription {
                db.whisper().insert(waiting(row.title, track.id, savedRow.whisperRemoteIdentity(), !translate, model, endpoint, requestedAt).copy(
                    awaitDownloadId = download, awaitFileKey = if (archive) rawFileKey(track.fileHash) else null,
                    forceRegenerate = true.takeIf { forceRegenerate },
                ))
            }
            WhisperStart.Started
        }
    }

    internal suspend fun needsDlsiteDownloadChoice(job: WhisperJobEntity): Boolean = withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (isResumableQwen3Remote(job)) return@withContext false
        if (!job.localPath.isNullOrBlank() && File(job.localPath).isFile) return@withContext false
        val track = job.trackId?.let { db.tracks().getById(it) }
        if (track != null && LocalAudio.hasStoredCopy(center.appContext, track.localUri)) return@withContext false
        if (track?.source == TrackSource.DLSITE) return@withContext true
        job.awaitDownloadId?.let { db.downloads().get(it) }?.let {
            return@withContext it.source == TrackSource.DLSITE.name
        }
        val url = job.awaitRemoteUrl ?: return@withContext false
        db.downloads().latestForUrl(url)?.let { it.source == TrackSource.DLSITE.name && !it.fileKey.isNullOrBlank() } ?: false
    }

    internal suspend fun retry(id: Long, dlsiteMode: DlsiteDownloadMode): TextRef? = try {
        // Snapshot before service handoff: a second tap must not retry a different attempt.
        val requested = db.whisper().get(id)
        center.submit(
            audio = true,
            prepare = { submission ->
                center.taskLock.withLock {
                    val job = db.whisper().get(id)?.takeIf {
                        it.status == DownloadStatus.FAILED &&
                            (it.model !in setOf(WHISPER_MODEL_QWEN3, WHISPER_MODEL_QWEN, WHISPER_MODEL_GEMINI) || (requested?.status == DownloadStatus.FAILED &&
                                requested.remoteJobId == it.remoteJobId && requested.createdAt == it.createdAt))
                    }
                        ?: return@withLock TextRef.Res(R.string.whisper_prepare_failed)
                    if (center.runners.containsKey(id) || center.translationRunners.containsKey(id)) return@withLock stoppingRetry()
                    center.missingOfflineModel(job.model)?.let { return@withLock missingOfflineWhisperModelMessage(it) }
                    if (retryLocked(job, dlsiteMode, submission)) null
                    else TextRef.Res(R.string.whisper_prepare_failed)
                }
            },
            queued = { it == null },
        )
    } catch (stopped: SubtitleTaskStopped) {
        stopped.userText
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: UserFacingException) {
        error.userText
    } catch (error: Exception) {
        preparationErrorText(error)
    }

    internal suspend fun retryTranslation(id: Long): TextRef? = try {
        center.submit(
            audio = false,
            prepare = { submission ->
                subtitles.generatedWriteLock.withLock {
                    if (center.translationRunners.containsKey(id)) return@withLock stoppingRetry()
                    currentCoroutineContext().ensureActive()
                    withContext(NonCancellable) {
                        when (center.translator.requeueGeneratedTranslation(id, System.currentTimeMillis())) {
                            GeneratedRetryResult.Queued -> {
                                submission.register(id, isTranslation = true)
                                null
                            }
                            GeneratedRetryResult.Duplicate -> TextRef.Res(R.string.translate_duplicate_notice)
                            GeneratedRetryResult.MissingConfig -> TextRef.Res(R.string.translate_config_required)
                            GeneratedRetryResult.MissingSource -> TextRef.Res(R.string.translate_source_missing)
                            GeneratedRetryResult.AlreadyTranslated -> TextRef.Res(R.string.translate_nothing)
                            GeneratedRetryResult.Unavailable -> TextRef.Res(R.string.whisper_translate_failed)
                        }
                    }
                }
            },
            queued = { it == null },
        )
    } catch (stopped: SubtitleTaskStopped) {
        stopped.userText
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        preparationErrorText(error)
    }

    private fun stoppingRetry() = TextRef.Res(R.string.subtitle_stopping_retry)

    internal fun preparationErrorText(error: Exception): TextRef = when (val persisted = error.message) {
        DOWNLOAD_LIBRARY_REQUIRED, AUDIO_DOWNLOAD_START_FAILED, AUDIO_DOWNLOAD_TIMEOUT,
        PersistedErrors.JA_WORK_FILE_MISSING -> requireNotNull(persistedErrorText(persisted))
        else -> TextRef.Res(R.string.whisper_prepare_failed)
    }

    private suspend fun retryLocked(job: WhisperJobEntity, dlsiteMode: DlsiteDownloadMode, submission: WhisperCenter.Submission): Boolean {
        requireRetryAvailable(job)
        if (isResumableRemoteWhisper(job)) return retryRemoteLocked(job, submission)
        val engine = knownWhisperModel(job.model) ?: return false
        submission.verifyAuthorization = {
            if (isCloudWhisperModel(engine)) {
                if (center.credentials.resolvedWhisperModel() != engine ||
                    !sameWhisperEndpoint(job.endpoint, requestEndpoint(engine), engine)
                ) throw UserFacingException(TextRef.Res(R.string.whisper_error_endpoint_changed))
                if (!center.credentials.hasWhisper(engine)) throw UserFacingException(TextRef.Res(R.string.catalog_reselect))
            }
            requireTranslation(engine, job.endpoint, job.skipTranslate == false)
        }
        submission.verifyAuthorization()
        val path = job.localPath
        val store = center.tempMedia
        if (store != null && path != null && store.isTempMediaPath(path)) {
            val key = job.awaitRemoteUrl ?: return false
            val dir = store.entryDir(key)
            if (dir != File(path).parentFile) return false
            return store.withLease(dir) {
                val file = store.existingReadyFile(key) ?: return@withLease false
                val fingerprint = sha256(file)
                if (job.fingerprint.isNotBlank() && fingerprint != job.fingerprint) return@withLease false
                requireRetryAvailable(job, fingerprint)
                try {
                    requeueWithFile(job, fingerprint, path, submission, retry = true)
                } finally {
                    center.syncTempMedia()
                }
            }
        }
        if (dlsiteMode != DlsiteDownloadMode.ARCHIVE && !path.isNullOrBlank() && File(path).isFile) {
            if (center.stagingOps.isStagedPath(path)) {
                val retried = center.stagingOps.stagingLock(path).withLock {
                    center.stagingOps.holdStaged(path)
                    try {
                        // A sweep may have won before the lease, while the path mutex was busy.
                        val file = File(path)
                        if (!file.isFile) return@withLock null
                        val fingerprint = sha256(file)
                        requireRetryAvailable(job, fingerprint)
                        requeueWithFile(job, fingerprint, path, submission, retry = true)
                    } finally {
                        center.stagingOps.releaseStaged(path)
                    }
                }
                if (retried != null) return retried
            } else {
                val snapshot = center.stagingOps.snapshotForRetry(File(path), job.id)
                if (snapshot != null) {
                    val snapshotPath = snapshot.absolutePath
                    return try {
                        val fingerprint = sha256(snapshot)
                        requireRetryAvailable(job, fingerprint)
                        requeueWithFile(job, fingerprint, snapshotPath, submission, retry = true)
                    } finally {
                        center.stagingOps.releaseStaged(snapshotPath)
                        withContext(NonCancellable) { center.stagingOps.sweepStaged() }
                    }
                }
            }
        }
        val restored = if (dlsiteMode == DlsiteDownloadMode.ARCHIVE) null else center.stagingOps.restoreLocalCopy(job)
        if (restored != null) {
            return try {
                requeueWithFile(job, sha256(restored), restored.absolutePath, submission, retry = true)
            } finally {
                center.stagingOps.releaseStaged(restored.absolutePath)
                center.stagingOps.sweepStaged()
            }
        }
        verifyCheckpoint(job, job.fingerprint, beforeDownload = true)
        val oldDownload = job.awaitDownloadId?.let { db.downloads().get(it) } ?: center.matcher.relatedDownload(job)
        val selectedTrack = job.trackId?.let { db.tracks().getById(it) }
            ?: db.dlsiteOriginals().let { originals ->
                val workno = oldDownload?.workKey
                val key = job.awaitFileKey?.let(::rawFileKey)
                if (oldDownload?.kind == "DLSITE_ARCHIVE" && workno != null && key != null) {
                    originals.entryForPlay(workno, key)?.trackId?.let { db.tracks().getById(it) }
                } else null
            }
        val track = selectedTrack ?: oldDownload?.let { downloads.retryTrack(it) } ?: error(DOWNLOAD_LIBRARY_REQUIRED)
        if (track.id != job.trackId) requireRetryAvailable(job, resolvedTrackId = track.id)
        val id = checkNotNull(submission.audio).run {
            if (track.source == TrackSource.DLSITE && !supportsDownloadMode(dlsiteMode, track.fileHash)) {
                throw UserFacingException(TextRef.Res(R.string.player_error_dlsite_original_missing))
            }
            if (track.source == TrackSource.DLSITE && dlsiteMode == DlsiteDownloadMode.ARCHIVE) {
                downloads.enqueueDlsiteArchive(downloads.requestWorkno(track) ?: error(DOWNLOAD_LIBRARY_REQUIRED), job.title).id
            } else if (oldDownload?.status == DownloadStatus.FAILED && oldDownload.kind != "DLSITE_ARCHIVE") {
                downloads.retry(oldDownload.id)
            } else downloads.enqueueTrack(track.id, allowArchiveFallback = false).id
        }
        if (id == null) throw UserFacingException(TextRef.Res(R.string.whisper_audio_missing_playback))
        return submission.enqueueTranscription {
            requireRetryAvailable(job, resolvedTrackId = track.id)
            val queued = db.withTransaction {
                if (db.whisper().requeueForDownload(job.id) == 0) false
                else {
                    db.whisper().setAwaitDownload(job.id, id, job.awaitFileKey ?: selectedTrack?.fileHash?.let(::rawFileKey))
                    true
                }
            }
            if (!queued) return@enqueueTranscription null
            center.progress.reset(TaskKey(TaskKind.WHISPER, job.id))
            job.id
        }
    }

    private suspend fun retryRemoteLocked(
        job: WhisperJobEntity,
        submission: WhisperCenter.Submission,
    ): Boolean {
        val remoteId = job.remoteJobId?.takeIf { it.isNotBlank() } ?: return false
        val engine = job.model ?: return false
        if (engine == WHISPER_MODEL_QWEN3 && decodeQwen3RemoteJob(remoteId) == null) return false
        val fingerprint = job.fingerprint.takeIf { it.isNotBlank() } ?: return false
        val now = System.currentTimeMillis()
        val submittedAt = job.remoteSubmittedAt?.takeIf { it in 1L..now } ?: return false
        val endpoint = job.endpoint?.takeIf { it.isNotBlank() } ?: return false
        val (configuredEndpoint, token) = center.credentials.whisperCredentials(engine)
        val matches = if (engine == WHISPER_MODEL_QWEN) {
            val route = qwenRoute(endpoint)
            route?.protocol == AudioProtocol.FILE && route.base == qwenRoute(configuredEndpoint)?.base
        } else configuredEndpoint != null && configuredEndpoint == canonicalWhisperEndpoint(endpoint, engine)
        if (!matches) throw UserFacingException(TextRef.Res(R.string.whisper_error_endpoint_changed))
        if (token.isNullOrBlank()) throw UserFacingException(TextRef.Res(R.string.whisper_error_missing_key))
        val local = job.localPath?.takeIf { it.isNotBlank() }?.let(::File)
        if (local != null && local.isFile && sha256(local) != fingerprint) return false

        // 缺少本地副本不妨碍查询。保留原提交时间，由轮询端计算剩余预算。
        return submission.enqueueTranscription {
            requireRetryAvailable(job, fingerprint)
            val changed = db.withTransaction {
                val current = db.whisper().get(job.id) ?: return@withTransaction 0
                if (current.trackId != job.trackId || current.awaitRemoteUrl != job.awaitRemoteUrl ||
                    current.localPath != job.localPath || current.createdAt != job.createdAt
                ) return@withTransaction 0
                if (!matchesRemoteTrack(job)) return@withTransaction 0
                db.whisper().requeueRemote(
                    id = job.id,
                    fingerprint = fingerprint,
                    remoteJobId = remoteId,
                    remoteSubmittedAt = submittedAt,
                    model = engine,
                    endpoint = endpoint,
                )
            }
            if (changed == 0) return@enqueueTranscription null
            center.progress.reset(TaskKey(TaskKind.WHISPER, job.id))
            job.id
        }
    }

    private suspend fun matchesRemoteTrack(job: WhisperJobEntity): Boolean {
        val key = job.awaitRemoteUrl
        if (job.trackId == null || key?.isQualifiedAudioKey() != true) return true
        val track = db.tracks().getById(job.trackId) ?: return false
        val identity = ContentIdentityResolver(center.appContext, db).resolveTracks(listOf(track))[track.id]
        return identity?.contentKey == key
    }

    // Called under taskLock. A player request without a local copy could not look up
    // the failed task by digest until now. Do not turn a lost poll into a new upload.
    internal suspend fun attachDownloadedFile(job: WhisperJobEntity, fingerprint: String, path: String) {
        val dao = db.whisper()
        verifyCheckpoint(job, fingerprint)
        if (job.model != WHISPER_MODEL_QWEN || job.forceRegenerate == true ||
            qwenRoute(job.endpoint)?.protocol != AudioProtocol.FILE || job.awaitDownloadId == null
        ) {
            dao.attachFile(job.id, fingerprint, path)
            return
        }
        center.subtitles.generatedWriteLock.withLock {
            val resumedId = db.withTransaction {
                val waiting = dao.get(job.id) ?: return@withTransaction null
                if (waiting.status != DownloadStatus.QUEUED || waiting.fingerprint.isNotEmpty() ||
                    waiting.awaitDownloadId != job.awaitDownloadId
                ) return@withTransaction null
                val prior = dao.forFingerprint(fingerprint).lastOrNull {
                    it.status == DownloadStatus.FAILED && it.model == job.model && it.forceRegenerate != true &&
                        it.trackId == job.trackId && it.awaitRemoteUrl == job.awaitRemoteUrl &&
                        sameWhisperEndpoint(it.endpoint, job.endpoint, job.model) && isResumableRemoteWhisper(it)
                }
                if (prior == null) {
                    dao.attachFile(job.id, fingerprint, path)
                    return@withTransaction null
                }
                val at = prior.remoteSubmittedAt
                if (prior.skipTranslate != job.skipTranslate || at == null || at !in 1L..System.currentTimeMillis() ||
                    !matchesRemoteTrack(prior) || center.runners.containsKey(prior.id) ||
                    center.translationRunners.containsKey(prior.id)
                ) throw UserFacingException(TextRef.Res(R.string.qwen_resume_mismatch))

                // Roll back both changes if either row has been claimed or cancelled.
                if (dao.discardWaitingPlaceholder(job.id) != 1 || dao.requeueRemote(
                        prior.id, fingerprint, checkNotNull(prior.remoteJobId), at,
                        WHISPER_MODEL_QWEN, checkNotNull(prior.endpoint), job.createdAt ?: System.currentTimeMillis(),
                    ) != 1
                ) throw UserFacingException(TextRef.Res(R.string.qwen_resume_mismatch))
                dao.setAwaitDownload(prior.id, job.awaitDownloadId, job.awaitFileKey)
                dao.attachFile(prior.id, fingerprint, path)
                prior.id
            }
            if (resumedId != null) center.progress.reset(TaskKey(TaskKind.WHISPER, resumedId))
        }
    }

    private suspend fun requireRetryAvailable(
        job: WhisperJobEntity,
        fingerprint: String = job.fingerprint,
        resolvedTrackId: Long? = job.trackId,
    ) {
        val targets = WhisperMatchTargets(
            trackIds = listOfNotNull(job.trackId, resolvedTrackId).toSet(),
            remoteIdentity = job.awaitRemoteUrl?.takeIf { it.isNotBlank() },
            localPaths = emptySet(),
            generatedFingerprint = fingerprint.takeIf { it.isNotBlank() },
        )
        if (db.whisper().active().any { it.id != job.id && targets.matches(it) } ||
            (fingerprint.isNotBlank() && center.translator.hasActiveGenerated(fingerprint))
        ) {
            throw UserFacingException(TextRef.Res(R.string.player_subtitle_already_running))
        }
    }

    // Validate the proposed parameters before changing the failed row. A mismatched
    // player request must not destroy the original task's ability to resume.
    private fun verifyCheckpoint(job: WhisperJobEntity, fingerprint: String, beforeDownload: Boolean = false) {
        if (job.model != WHISPER_MODEL_QWEN || !center.qwenProgress.exists(job.id)) return
        val route = qwenRoute(job.endpoint)
        if (route == null || route.protocol == AudioProtocol.FILE) {
            throw UserFacingException(TextRef.Res(R.string.qwen_resume_mismatch))
        }
        try {
            val expected = center.qwenRunIdentity(route, fingerprint, job.skipTranslate)
            if (beforeDownload) center.qwenProgress.verifyBeforeDownload(job.id, expected)
            else center.qwenProgress.read(job.id, expected)
        } catch (error: WhisperException) {
            throw UserFacingException(error.userText)
        }
    }

    private suspend fun requeueWithFile(
        job: WhisperJobEntity,
        fingerprint: String,
        path: String,
        submission: WhisperCenter.Submission,
        retry: Boolean = false,
        createdAt: Long = System.currentTimeMillis(),
    ): Boolean = submission.enqueueTranscription {
        if (retry) requireRetryAvailable(job, fingerprint)
        if (job.model == WHISPER_MODEL_QWEN && job.fingerprint.isNotEmpty() && job.fingerprint != fingerprint) {
            throw UserFacingException(TextRef.Res(R.string.qwen_resume_mismatch))
        }
        verifyCheckpoint(job, fingerprint)
        val changed = db.whisper().requeueWithFile(
            job.id, job.title, fingerprint, job.trackId, path,
            job.awaitRemoteUrl, job.endpoint, job.skipTranslate, job.model, createdAt,
        )
        if (changed == 0) return@enqueueTranscription null
        center.progress.reset(TaskKey(TaskKind.WHISPER, job.id))
        job.id
    }

    private suspend fun startLocked(
        row: QueuedTrack,
        authorization: WhisperExecutionAuthorization?,
        title: String,
        file: File,
        trackId: Long?,
        remoteUrl: String?,
        skipTranslate: Boolean,
        fingerprint: String,
        model: String,
        submission: WhisperCenter.Submission,
        forceRegenerate: Boolean,
        requestedAt: Long,
    ): WhisperStart {
        val endpoint = verify(row, model, authorization)
        requireTranslation(model, endpoint, !skipTranslate)
        submission.verifyAuthorization = {
            verify(row, model, authorization)
            requireTranslation(model, endpoint, !skipTranslate)
        }
        if (!file.isFile) return WhisperStart.Unavailable
        center.missingOfflineModel(model)?.let { return WhisperStart.NeedModelDownload(it) }
        if (trackId != null && db.whisper().activeForTrack(trackId) != null) return WhisperStart.AlreadyRunning
        if (remoteUrl != null && (trackId == null || remoteUrl.isQualifiedAudioKey()) && db.whisper().activeForUrl(remoteUrl) != null) {
            return WhisperStart.AlreadyRunning
        }
        if (center.translator.hasActiveGenerated(fingerprint)) return WhisperStart.AlreadyRunning
        val prior = db.whisper().forFingerprint(fingerprint)
        val busy = prior.filter {
            (it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING) &&
                sameWhisperEndpoint(it.endpoint, endpoint, model) &&
                whisperModelsMatch(it.model, model)
        }
        val latestDone = prior.lastOrNull { it.status == DownloadStatus.DONE }
        if (!forceRegenerate && latestDone != null) {
            val requireBilingual = !skipTranslate && center.credentials.directBilingual(model, endpoint)
            val reuseResult = subtitles.generatedWriteLock.withLock {
                val refreshed = db.whisper().forFingerprint(fingerprint).lastOrNull { it.status == DownloadStatus.DONE }
                    ?: return@withLock null
                val reusedTranslation = center.jobRunner.reusableTranslationState(
                    fingerprint, model, endpoint, refreshed, requireBilingual,
                ) ?: return@withLock null
                if (TranslateMark.isActive(refreshed.translateStatus)) return@withLock WhisperStart.AlreadyRunning
                if (!skipTranslate && center.translator.readyToTranslate(fingerprint) && busy.isNotEmpty()) {
                    return@withLock WhisperStart.AlreadyRunning
                }
                rememberDone(title, fingerprint, file, trackId, remoteUrl, refreshed, endpoint, model, reusedTranslation)
                WhisperStart.AlreadyDone
            }
            if (reuseResult != null) return reuseResult
        }
        if (busy.isNotEmpty()) {
            if (forceRegenerate) return WhisperStart.AlreadyRunning
            return if (rememberPending(title, fingerprint, file, trackId, remoteUrl, busy, endpoint, skipTranslate, model, submission, requestedAt)) {
                WhisperStart.Started
            } else {
                WhisperStart.AlreadyRunning
            }
        }
        val failed = prior.lastOrNull {
            it.status == DownloadStatus.FAILED && sameWhisperEndpoint(it.endpoint, endpoint, model) &&
                whisperModelsMatch(it.model, model) &&
                (trackId == null || it.trackId == trackId) &&
                (center.tempMedia?.isTempMediaPath(file.absolutePath) != true ||
                    (it.trackId == null && it.awaitRemoteUrl == remoteUrl))
        }
        if (failed != null && !forceRegenerate && failed.forceRegenerate != true) {
            if (center.runners.containsKey(failed.id) || center.translationRunners.containsKey(failed.id)) return WhisperStart.AlreadyRunning
            if (failed.model == WHISPER_MODEL_QWEN && isResumableRemoteWhisper(failed)) {
                if (failed.skipTranslate != skipTranslate) return WhisperStart.BackgroundUnavailable(TextRef.Res(R.string.qwen_resume_mismatch))
                return if (retryRemoteLocked(failed, submission)) WhisperStart.Started else WhisperStart.Unavailable
            }
            val requeued = requeueWithFile(
                failed.copy(title = title, trackId = trackId ?: failed.trackId, awaitRemoteUrl = remoteUrl ?: failed.awaitRemoteUrl,
                    endpoint = endpoint, skipTranslate = skipTranslate, model = model),
                fingerprint, file.absolutePath, submission, createdAt = requestedAt,
            )
            return if (requeued) WhisperStart.Started else WhisperStart.AlreadyRunning
        }
        submission.enqueueTranscription {
            db.whisper().insert(uploadJob(title, fingerprint, trackId, file.absolutePath, remoteUrl, endpoint, skipTranslate, model, requestedAt)
                .copy(forceRegenerate = true.takeIf { forceRegenerate }))
        }
        return WhisperStart.Started
    }

    private suspend fun rememberDone(
        title: String,
        fingerprint: String,
        file: File,
        trackId: Long?,
        remoteUrl: String?,
        latestDone: WhisperJobEntity,
        endpoint: String?,
        model: String,
        alreadyTranslated: Boolean,
    ) {
        if (covers(latestDone, trackId, remoteUrl, file.absolutePath)) return
        val now = System.currentTimeMillis()
        db.whisper().insert(
            WhisperJobEntity(
                title = title,
                fingerprint = fingerprint,
                trackId = trackId,
                localPath = file.absolutePath,
                remoteJobId = null,
                status = DownloadStatus.DONE,
                progress = 1f,
                error = null,
                awaitRemoteUrl = remoteUrl,
                endpoint = endpoint,
                model = model,
                translateStatus = TranslateMark.DONE.takeIf { alreadyTranslated },
                translatedAt = now.takeIf { alreadyTranslated },
                createdAt = now,
            ),
        )
    }

    private suspend fun rememberPending(
        title: String,
        fingerprint: String,
        file: File,
        trackId: Long?,
        remoteUrl: String?,
        prior: List<WhisperJobEntity>,
        endpoint: String?,
        skipTranslate: Boolean,
        model: String,
        submission: WhisperCenter.Submission,
        requestedAt: Long,
    ): Boolean {
        val covered = prior.any {
            it.status != DownloadStatus.FAILED && covers(it, trackId, remoteUrl, file.absolutePath)
        }
        if (covered) return false
        submission.enqueueTranscription {
            db.whisper().insert(uploadJob(title, fingerprint, trackId, file.absolutePath, remoteUrl, endpoint, skipTranslate, model, requestedAt))
        }
        return true
    }

    private fun covers(job: WhisperJobEntity, trackId: Long?, remoteUrl: String?, path: String): Boolean {
        if (trackId != null && job.trackId == trackId) return true
        if (trackId == null && remoteUrl != null && job.awaitRemoteUrl == remoteUrl) return true
        return job.localPath == path
    }

    private fun requestEndpoint(model: String): String? = center.credentials.whisperEndpoint(model)

    private fun requireTranslation(engine: String, endpoint: String?, translate: Boolean) {
        if (translate && !center.credentials.directBilingual(engine, endpoint) && !center.credentials.hasTranslate()) {
            throw UserFacingException(TextRef.Res(R.string.translate_config_required))
        }
    }

    private fun waiting(
        title: String,
        trackId: Long?,
        url: String?,
        skipTranslate: Boolean,
        model: String,
        endpoint: String?,
        createdAt: Long = System.currentTimeMillis(),
    ): WhisperJobEntity =
        WhisperJobEntity(
            title = title,
            fingerprint = "",
            trackId = trackId,
            localPath = null,
            remoteJobId = null,
            status = DownloadStatus.QUEUED,
            progress = 0f,
            error = null,
            awaitRemoteUrl = url,
            endpoint = endpoint,
            skipTranslate = skipTranslate,
            model = model,
            createdAt = createdAt,
        )

    private fun uploadJob(
        title: String,
        fingerprint: String,
        trackId: Long?,
        path: String,
        url: String?,
        endpoint: String?,
        skipTranslate: Boolean,
        model: String,
        createdAt: Long = System.currentTimeMillis(),
    ) = WhisperJobEntity(
        title = title,
        fingerprint = fingerprint,
        trackId = trackId,
        localPath = path,
        remoteJobId = null,
        status = DownloadStatus.QUEUED,
        progress = 0f,
        error = null,
        awaitRemoteUrl = url,
        endpoint = endpoint,
        skipTranslate = skipTranslate,
        model = model,
        createdAt = createdAt,
    )

    internal suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().toHex()
    }
}
