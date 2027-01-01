package com.nanahoshi.audioplayer.data

import android.net.Uri
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.db.DownloadEntity
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.QueuedTrack
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.playback.LoadedSubtitles
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.text.UserFacingException
import com.nanahoshi.audioplayer.text.resolveNoUrl
import com.nanahoshi.audioplayer.youtube.readyYouTubeAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

// A previously resolved local path can itself point into temp_media.
internal fun File.allowedWhisperInput(store: TempMediaStore?, includeTempMedia: Boolean): Boolean =
    includeTempMedia || store?.isTempMediaPath(absolutePath) != true

/** 听写输入音频、字幕目标与下载依赖的解析。 */
internal class WhisperSubtitleMatcher(private val center: WhisperCenter) {
    private val db get() = center.db
    private val downloads get() = center.downloads

    internal suspend fun resolveReadOnlyMatchTargets(
        row: QueuedTrack,
        loaded: LoadedSubtitles?,
        loadedQueueItemId: Long?,
    ): WhisperMatchTargets = withContext(Dispatchers.IO) {
        val track = downloads.libraryTrack(row)
        val byUrl = if (row.source == TrackSource.JAPANESE_ASMR || row.detachedOriginal()) null
            else completedAudioPath(row.downloadLookupUrl())
        com.nanahoshi.audioplayer.data.resolveReadOnlyMatchTargets(
            row, loaded, loadedQueueItemId, center.appContext.filesDir, track,
            savedPaths = listOfNotNull(byUrl, savedWorkAudioPath(row)),
        )
    }

    private suspend fun completedAudioPath(url: String?): String? =
        url?.takeIf { it.isNotBlank() }?.let { db.downloads().latestForUrl(it) }
            ?.takeIf { it.status == DownloadStatus.DONE }?.localPath

    private fun QueuedTrack.detachedOriginal() = source == TrackSource.DLSITE && trackId == null &&
        rawFileKey(fileKey ?: fileHash)?.startsWith("original:") == true

    internal suspend fun savedWorkAudioPath(row: QueuedTrack): String? {
        if (row.remoteUrl.isJaSplitIdentity()) {
            return db.jaSplitFile(center.appContext.filesDir, row.remoteUrl)?.path
        }
        val work = if (row.source == TrackSource.ASMR || row.source == TrackSource.DLSITE) {
            row.workSourceId ?: row.workno ?: return null
        } else row.workno ?: return null
        return when (row.source) {
            TrackSource.JAPANESE_ASMR -> {
                if (row.remoteUrl?.startsWith("japaneseasmr://file?") == true) {
                    val path = row.fileKey ?: return null
                    db.jaDownloads().entry(work, path)?.localPath
                } else downloads.savedRemotePath(row.source, work, row.fileKey)
            }
            TrackSource.ASMR, TrackSource.DLSITE ->
                if (work.isNotBlank()) downloads.savedRemotePath(row.source, work, row.fileKey ?: row.fileHash) else null
            else -> null
        }
    }

    internal suspend fun existingFile(row: QueuedTrack, includeTempMedia: Boolean = true): File? = withContext(Dispatchers.IO) {
        suspend fun materialize(path: String?) = center.stagingOps.materialize(path)
            ?.takeIf { it.allowedWhisperInput(center.tempMedia, includeTempMedia) }

        if (row.remoteUrl.isJaSplitIdentity()) {
            return@withContext db.jaSplitFile(center.appContext.filesDir, row.remoteUrl)
        }
        if (row.detachedOriginal()) {
            return@withContext materialize(savedWorkAudioPath(row))
        }
        val track = downloads.libraryTrack(row)
        if (track?.remoteUrl.isJaSplitIdentity()) {
            return@withContext db.jaSplitFile(center.appContext.filesDir, track?.remoteUrl)
        }
        materialize(track?.localUri)?.let { return@withContext it }
        materialize(row.localUri)?.let { return@withContext it }
        // 从下载管理播放的 B 站下载音轨没有 trackId，本地路径放在 remoteUrl。
        materialize(row.remoteUrl?.takeIf { it.startsWith("/") })?.let { return@withContext it }
        if (row.source == TrackSource.BILIBILI) {
            readyBiliAudio(center.appContext.filesDir, row.bvid ?: row.workno, row.cid ?: row.fileKey?.toLongOrNull())
                ?.let { return@withContext it }
        }
        if (row.source == TrackSource.YOUTUBE) {
            readyYouTubeAudio(center.appContext.filesDir, row.youtubeVideoId ?: row.workno)?.let { return@withContext it }
        }
        if (row.source == TrackSource.JAPANESE_ASMR) {
            return@withContext materialize(savedWorkAudioPath(row))
        }
        materialize(completedAudioPath(row.downloadLookupUrl()))?.let { return@withContext it }
        materialize(savedWorkAudioPath(row))?.let { return@withContext it }
        if (!includeTempMedia) return@withContext null
        ContentIdentity.resolve(row)?.let { center.tempMedia?.existingReadyFile(it.contentKey) }
    }

    internal suspend fun adoptFinishedDownloads() {
        center.taskLock.withLock {
            for (job in db.whisper().waitingForFile()) {
                // The download can finish between two DAO reads. Decide readiness and
                // failure from one snapshot; a later status change wakes the queue again.
                val download = if (job.awaitDownloadId != null) db.downloads().get(job.awaitDownloadId)
                    else relatedDownload(job)
                val path = waitingPath(job, download)
                if (path != null) {
                    val fingerprint = try {
                        center.pipeline.sha256(File(path))
                    } catch (_: java.io.IOException) {
                        db.whisper().failWaiting(job.id, center.appContext.getString(R.string.whisper_download_audio_missing))
                        continue
                    }
                    try {
                        center.pipeline.attachDownloadedFile(job, fingerprint, path)
                    } catch (error: UserFacingException) {
                        db.whisper().failWaiting(job.id, center.appContext.resolveNoUrl(error.userText, R.string.whisper_prepare_failed))
                    }
                } else if (downloadGaveUp(job, download)) {
                    val error = downloadError(job, download) ?: center.appContext.getString(R.string.whisper_download_missing)
                    db.whisper().failWaiting(job.id, error)
                }
            }
        }
    }

    private suspend fun waitingPath(job: WhisperJobEntity, download: DownloadEntity?): String? {
        if (job.awaitDownloadId != null) {
            if (download?.status != DownloadStatus.DONE) return null
            if (download.kind != "DLSITE_ARCHIVE") {
                return download.localPath?.takeIf(center.stagingOps::isFile)
                    ?: db.tracks().getById(download.trackId)?.localUri?.takeIf(center.stagingOps::isFile)
            }
            job.trackId?.let { downloads.originalPathForTrack(it) }?.let { return it }
            val workno = download.workKey ?: return null
            val key = job.awaitFileKey ?: return null
            val rawKey = rawFileKey(key)
            if (rawKey?.startsWith("original:") == true) {
                val expectedWork = WorkIds.parts(workno)?.let { it.prefix + it.digits } ?: workno
                originalAudioPath(workno, rawKey, db.dlsiteOriginals().entries(expectedWork)) {
                    File(it).isFile && File(it).length() > 0L
                }?.let { return it }
            }
            return db.dlsiteOriginals().entryForPlay(
                com.nanahoshi.audioplayer.dlsite.DlsiteClient.canonicalWorkno(workno), rawKey ?: key,
            )?.localPath?.takeIf { File(it).isFile }
        }
        val trackId = job.trackId
        if (trackId != null && trackId > 0L) {
            val track = db.tracks().getById(trackId)
            if (center.stagingOps.isFile(track?.localUri)) return track?.localUri
        }
        if (download?.status == DownloadStatus.DONE && center.stagingOps.isFile(download.localPath)) return download.localPath
        return null
    }

    internal suspend fun progressDependency(job: WhisperJobEntity): Long? =
        job.awaitDownloadId ?: relatedDownload(job)?.takeIf {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING
        }?.id

    internal suspend fun relatedDownload(job: WhisperJobEntity): DownloadEntity? {
        val trackId = job.trackId?.takeIf { it > 0L }
        val url = job.awaitRemoteUrl
        val byTrack = trackId?.let { db.downloads().latestForTrack(it) }
        if (url?.startsWith("japaneseasmr://audio?") == true) {
            val uri = Uri.parse(url)
            val post = uri.getQueryParameter("post") ?: return null
            val key = uri.getQueryParameter("media") ?: return null
            return db.downloads().latestForSourceFile(TrackSource.JAPANESE_ASMR.name, post, key)
        }
        val byUrl = url?.takeIf { it.isNotBlank() }?.let { db.downloads().latestForUrl(it) }
        return when {
            byTrack == null -> byUrl
            byUrl == null || byTrack.id >= byUrl.id -> byTrack
            else -> byUrl
        }
    }

    private suspend fun downloadGaveUp(job: WhisperJobEntity, download: DownloadEntity?): Boolean {
        if (job.awaitDownloadId == null) {
            if (job.trackId?.takeIf { it > 0L }?.let { db.downloads().activeForTrack(it) } != null) return false
            if (job.awaitRemoteUrl?.let { db.downloads().activeForUrl(it) } != null) return false
        }
        return download == null || download.status == DownloadStatus.FAILED || download.status == DownloadStatus.DONE
    }

    private fun downloadError(job: WhisperJobEntity, row: DownloadEntity?): String? {
        val error = if (job.awaitDownloadId != null) {
            if (row?.status == DownloadStatus.DONE) {
                return center.appContext.getString(
                    if (row.kind == "DLSITE_ARCHIVE") R.string.whisper_archive_track_missing
                    else R.string.whisper_audio_unavailable,
                )
            }
            row?.error ?: return center.appContext.getString(R.string.whisper_download_gone)
        } else row?.error
        return error?.let { center.appContext.resolveNoUrl(TextRef.Raw(it), R.string.whisper_download_missing) }
    }
}