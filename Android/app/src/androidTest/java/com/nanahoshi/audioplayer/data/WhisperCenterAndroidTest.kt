package com.nanahoshi.audioplayer.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.TrackEntity
import com.nanahoshi.audioplayer.data.db.TrackSubtitleKind
import com.nanahoshi.audioplayer.data.db.WhisperJobEntity
import com.nanahoshi.audioplayer.dlsite.DlsiteClient
import com.nanahoshi.audioplayer.playback.SubtitleSource
import com.nanahoshi.audioplayer.playback.storedQueueRow
import com.nanahoshi.audioplayer.withIsolatedApp
import com.nanahoshi.audioplayer.youtube.YouTubeClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WhisperCenterAndroidTest {
    @Test
    @SdkSuppress(minSdkVersion = 37)
    fun queuedAndResumedQwen3JobsFailWhenLocalNetworkPermissionIsMissing() = runBlocking {
        Fixture().use { fixture ->
            assertEquals(
                "Start this denial test with ACCESS_LOCAL_NETWORK revoked on the isolated device",
                PackageManager.PERMISSION_DENIED,
                fixture.app.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK),
            )
            val audio = File(fixture.app.filesDir, "local-network.wav").apply { writeText("audio") }
            val remote = encodeQwen3RemoteJob(Qwen3RemoteJob(
                "job", "/v1/audio/transcriptions/jobs/job", "/v1/audio/transcriptions/jobs/job/result",
            ))
            for (remoteId in listOf(null, remote)) {
                val job = WhisperJobEntity(
                    title = "audio", fingerprint = "fixture", trackId = null,
                    localPath = audio.path.takeIf { remoteId == null }, remoteJobId = remoteId,
                    status = if (remoteId == null) DownloadStatus.QUEUED else DownloadStatus.RUNNING,
                    progress = 0f, error = null, awaitRemoteUrl = null,
                    model = WHISPER_MODEL_QWEN3, endpoint = "http://127.0.0.1:18001",
                )
                val id = fixture.db.whisper().insert(job)
                WhisperJobRunner(fixture.whisper).runWork(WhisperCenter.SubtitleWork(job.copy(id = id), translate = false))
                val failed = fixture.db.whisper().get(id)
                assertEquals(DownloadStatus.FAILED, failed?.status)
                assertEquals(fixture.app.getString(R.string.whisper_error_local_network), failed?.error)
            }
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 37)
    fun retryAfterLocalNetworkPermissionFailureReusesSameQwen3Job() = runBlocking {
        Fixture().use { fixture ->
            assertTrue(
                "该测试要求真实 ACCESS_LOCAL_NETWORK 初始未授予",
                fixture.app.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) !=
                    PackageManager.PERMISSION_GRANTED,
            )
            withTimeout(30_000) {
                val text = "合成の聞き取り"
                val paths = mutableListOf<String>()
                val server = LocalProgressHttp(this) { input ->
                    synchronized(paths) { paths += input.path }
                    when (input.path) {
                        "/v1/models" -> LocalProgressHttp.Reply(
                            bytes = """{"data":[{"id":"$QWEN3_ASR_MODEL"}]}""".toByteArray(),
                        )
                        "/v1/audio/transcriptions/jobs" -> LocalProgressHttp.Reply(
                            code = 202,
                            bytes = """{"job_id":"job","status_url":"/v1/audio/transcriptions/jobs/job","result_url":"/v1/audio/transcriptions/jobs/job/result"}""".toByteArray(),
                        )
                        "/v1/audio/transcriptions/jobs/job" -> LocalProgressHttp.Reply(
                            bytes = """{"status":"succeeded"}""".toByteArray(),
                        )
                        "/v1/audio/transcriptions/jobs/job/result" -> LocalProgressHttp.Reply(
                            bytes = """{"segments":[{"start":0.0,"end":1.25,"text":"$text"}]}""".toByteArray(),
                        )
                        else -> LocalProgressHttp.Reply(code = 404)
                    }
                }
                try {
                    val base = server.url("")
                    fixture.credentials.saveWhisper(base, "fixture-token", WHISPER_MODEL_QWEN3)
                    val audio = File(fixture.app.filesDir, "retry-local-network-${UUID.randomUUID()}.wav").apply {
                        writeText("fixture audio for retry")
                    }
                    val fingerprint = sha256(audio.readBytes())
                    val queued = WhisperJobEntity(
                        title = "audio", fingerprint = fingerprint, trackId = null,
                        localPath = audio.absolutePath, remoteJobId = null,
                        status = DownloadStatus.QUEUED, progress = 0f, error = null, awaitRemoteUrl = null,
                        model = WHISPER_MODEL_QWEN3, endpoint = base, skipTranslate = true,
                    )
                    val jobId = fixture.db.whisper().insert(queued)

                    // 真实权限未授予时，实际 WhisperJobRunner 必须让这条 Qwen3 排队任务失败。
                    WhisperJobRunner(fixture.whisper).runWork(
                        WhisperCenter.SubtitleWork(queued.copy(id = jobId), translate = false),
                    )
                    val failed = checkNotNull(fixture.db.whisper().get(jobId))
                    assertEquals("未授予本地网络权限时排队 Qwen3 任务应失败", DownloadStatus.FAILED, failed.status)
                    assertEquals(
                        fixture.app.getString(R.string.whisper_error_local_network),
                        failed.error,
                    )
                    assertNull("权限门槛失败前不得写入远端任务 ID", failed.remoteJobId)
                    assertTrue("权限门槛失败时不得触达回环服务", synchronized(paths) { paths.isEmpty() })

                    // 与下载页一致：调用 retry(jobId, PARTIAL)，由启动的请求执行真实队列。
                    val retryResult = withLanPermission {
                        val preparing = async { fixture.whisper.retry(jobId, DlsiteDownloadMode.PARTIAL) }
                        val request = withTimeout(5_000) {
                            val requestId = fixture.starts.receive()
                            checkNotNull(fixture.requests.take(requestId))
                        }
                        request.launchIn(this).start()
                        val prepared = preparing.await()
                        request.result.await()
                        prepared
                    }
                    assertNull("临时授权后重试应成功准备同一条任务", retryResult)

                    val done = checkNotNull(fixture.db.whisper().get(jobId))
                    assertEquals("重试后同一任务应完成", DownloadStatus.DONE, done.status)
                    assertNull("重试成功后不应留下错误", done.error)
                    assertEquals("重试必须沿用原任务 id", jobId, done.id)
                    assertEquals(
                        "重试后不得产生其他听写任务",
                        listOf(jobId),
                        fixture.db.whisper().observe().first().map { it.id },
                    )
                    assertEquals("重试完成后队列应清空", emptyList<Long>(), fixture.db.whisper().pendingWork().map { it.id })
                    assertEquals("重试应保留同一音频的指纹", fingerprint, done.fingerprint)
                    val submitted = checkNotNull(decodeQwen3RemoteJob(done.remoteJobId))
                    assertEquals("提交后应保存新的远端任务 ID", "job", submitted.jobId)

                    val recorded = synchronized(paths) { paths.toList() }
                    assertEquals(
                        "排队重试应只对回环服务完成一次提交、轮询与取结果",
                        listOf(
                            "/v1/models",
                            "/v1/audio/transcriptions/jobs",
                            "/v1/audio/transcriptions/jobs/job",
                            "/v1/audio/transcriptions/jobs/job/result",
                        ),
                        recorded,
                    )
                    val cues = File(File(fixture.app.filesDir, "subtitles"), "$fingerprint.json")
                    assertTrue(
                        "重试完成后应发布结果字幕",
                        cues.isFile && cues.readText().contains(text),
                    )
                } finally {
                    withContext(NonCancellable) { server.close() }
                }
            }
        }
    }

    private suspend fun Fixture.runRetry(id: Long) = kotlinx.coroutines.coroutineScope {
        val preparing = async { whisper.retry(id, DlsiteDownloadMode.PARTIAL) }
        val request = checkNotNull(requests.take(starts.receive()))
        request.launchIn(this).start()
        val result = preparing.await()
        // retry() converts preparation errors into a TextRef; only queued work must finish successfully.
        if (result == null) request.result.await() else request.result.join()
        result
    }

    @Test
    @SdkSuppress(minSdkVersion = 37)
    fun retrySubmittedJobAfterLanDenialWithoutAudioKeepsIdentity() = runBlocking {
        Fixture().use { fixture ->
            withTimeout(20_000) {
                val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
                val server = LocalProgressHttp(this) { input ->
                    paths.add(input.path)
                    when (input.path) {
                        "/status" -> LocalProgressHttp.Reply(bytes = """{"status":"succeeded"}""".toByteArray())
                        "/result" -> LocalProgressHttp.Reply(
                            bytes = """{"segments":[{"start":0,"end":1,"text":"original"}]}""".toByteArray(),
                        )
                        else -> LocalProgressHttp.Reply(400)
                    }
                }
                try {
                    val base = server.url("")
                    fixture.credentials.saveWhisper(base, UUID.randomUUID().toString(), WHISPER_MODEL_QWEN3)
                    val remote = encodeQwen3RemoteJob(Qwen3RemoteJob("saved", "/status", "/result"))
                    val submitted = System.currentTimeMillis()
                    val job = WhisperJobEntity(
                        title = "saved", fingerprint = sha256("saved".toByteArray()), trackId = null,
                        localPath = null, remoteJobId = remote, remoteSubmittedAt = submitted,
                        status = DownloadStatus.RUNNING, progress = 0f, error = null, awaitRemoteUrl = null,
                        endpoint = base, model = WHISPER_MODEL_QWEN3, skipTranslate = true,
                    )
                    val dao = fixture.db.whisper()
                    val id = dao.insert(job)
                    WhisperJobRunner(fixture.whisper).runWork(WhisperCenter.SubtitleWork(job.copy(id = id), false))
                    assertEquals(DownloadStatus.FAILED, dao.get(id)?.status)
                    assertEquals(fixture.app.getString(R.string.whisper_error_local_network), dao.get(id)?.error)
                    assertTrue(paths.isEmpty())
                    withLanPermission {
                        val results = List(2) { async { fixture.runRetry(id) } }.map { it.await() }
                        assertEquals(1, results.count { it == null })
                    }
                    val done = checkNotNull(dao.get(id))
                    assertEquals(DownloadStatus.DONE, done.status)
                    assertEquals(remote, done.remoteJobId)
                    assertEquals(submitted, done.remoteSubmittedAt)
                    assertEquals(listOf(id), dao.forFingerprint(job.fingerprint).map { it.id })
                    assertEquals(listOf("/status", "/result"), paths)
                    assertTrue(File(fixture.app.filesDir, "subtitles/${job.fingerprint}.json").readText().contains("original"))
                } finally {
                    withContext(NonCancellable) { server.close() }
                }
            }
        }
    }

    @Test
    fun refusesRemoteRetryOnReplacedAudioChangedEndpointOrBadHandle() = runBlocking {
        Fixture().use { fixture ->
            withTimeout(20_000) {
                val base = "http://127.0.0.1:18001"
                fixture.credentials.saveWhisper(base, UUID.randomUUID().toString(), WHISPER_MODEL_QWEN3)
                val file = File(fixture.app.filesDir, "replacement.wav").apply { writeText("different") }
                val saved = WhisperJobEntity(
                    title = "saved", fingerprint = sha256("saved".toByteArray()), trackId = null,
                    localPath = null, remoteJobId = encodeQwen3RemoteJob(Qwen3RemoteJob("id", "/s", "/r")),
                    remoteSubmittedAt = System.currentTimeMillis(), status = DownloadStatus.FAILED,
                    progress = 0f, error = "fixture", awaitRemoteUrl = null, endpoint = base,
                    model = WHISPER_MODEL_QWEN3, skipTranslate = true,
                )
                val dao = fixture.db.whisper()
                val changedTrack = fixture.db.tracks().insert(
                    TrackEntity(
                        source = TrackSource.BILIBILI, title = "changed", artist = null, durationMs = 1000,
                        coverUri = null, localUri = null, bvid = "BVfixture", cid = 2L, page = 1, addedAt = 0,
                    ),
                )
                for (job in listOf(
                    saved.copy(trackId = changedTrack, awaitRemoteUrl = "bili:BVfixture:cid:1"),
                    saved.copy(localPath = file.path),
                    saved.copy(endpoint = "$base/other"),
                    saved.copy(remoteJobId = "invalid"),
                    saved.copy(remoteSubmittedAt = null),
                )) {
                    val id = dao.insert(job)
                    val error = fixture.runRetry(id)
                    assertNotNull(error)
                    if (job.endpoint != base) {
                        assertEquals(com.nanahoshi.audioplayer.text.TextRef.Res(R.string.whisper_error_endpoint_changed), error)
                    }
                    assertEquals(job.copy(id = id), dao.get(id))
                }
            }
        }
    }

    @Test
    fun definiteRemoteEndFailsWithoutUploadingAndRetiresTheHandle() = runBlocking {
        Fixture().use { fixture ->
            withTimeout(20_000) {
                withLanPermission {
                    val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
                    val server = LocalProgressHttp(this) { input ->
                        paths.add(input.path)
                        when (input.path) {
                            "/gone" -> LocalProgressHttp.Reply(410)
                            "/failed" -> LocalProgressHttp.Reply(bytes = """{"status":"failed"}""".toByteArray())
                            "/complete" -> LocalProgressHttp.Reply(bytes = """{"status":"succeeded"}""".toByteArray())
                            else -> LocalProgressHttp.Reply(404)
                        }
                    }
                    try {
                        val base = server.url("")
                        fixture.credentials.saveWhisper(base, UUID.randomUUID().toString(), WHISPER_MODEL_QWEN3)
                        val dao = fixture.db.whisper()
                        for (path in listOf("/gone", "/failed", "/complete")) {
                            val job = WhisperJobEntity(
                                title = "terminal", fingerprint = sha256(path.toByteArray()), trackId = null,
                                localPath = null, remoteJobId = encodeQwen3RemoteJob(Qwen3RemoteJob("id", path, "/result")),
                                remoteSubmittedAt = System.currentTimeMillis(), status = DownloadStatus.RUNNING,
                                progress = 0f, error = null, awaitRemoteUrl = null, endpoint = base,
                                model = WHISPER_MODEL_QWEN3, skipTranslate = true,
                            )
                            val id = dao.insert(job)
                            WhisperJobRunner(fixture.whisper).runWork(WhisperCenter.SubtitleWork(job.copy(id = id), false))
                            val failed = checkNotNull(dao.get(id))
                            assertEquals(DownloadStatus.FAILED, failed.status)
                            assertNull(failed.remoteJobId)
                            assertNull(failed.remoteSubmittedAt)
                        }
                        assertEquals(listOf("/gone", "/failed", "/complete", "/result"), paths)
                    } finally {
                        withContext(NonCancellable) { server.close() }
                    }
                }
            }
        }
    }

    @Test
    fun retryRehashesAReplacedLocalAudioFile() = runBlocking {
        Fixture().use { fixture ->
            withTimeout(20_000) {
                val audio = File(fixture.app.filesDir, "voice-${UUID.randomUUID()}.bin").apply { writeText("old bytes") }
                val oldHash = sha256(audio.readBytes())
                val jobId = fixture.db.whisper().insert(
                    WhisperJobEntity(
                        title = "voice", fingerprint = oldHash, trackId = null, localPath = audio.absolutePath,
                        remoteJobId = null, status = DownloadStatus.FAILED, progress = 0f, error = "failed",
                        awaitRemoteUrl = null, skipTranslate = true,
                    ),
                )
                audio.writeText("new bytes after replacement")
                val newHash = sha256(audio.readBytes())

                val preparing = async { fixture.whisper.retry(jobId, DlsiteDownloadMode.PARTIAL) }
                val request = withTimeout(5_000) {
                    val id = fixture.starts.receive()
                    checkNotNull(fixture.requests.take(id))
                }
                val worker = request.launchIn(this).also { it.start() }
                assertNull(preparing.await())

                val requeued = checkNotNull(fixture.db.whisper().get(jobId))
                assertEquals("重试必须重新计算替换后文件的指纹", newHash, requeued.fingerprint)
                request.cancel()
                worker.cancelAndJoin()
            }
        }
    }

    @Test
    fun concurrentStagingProducesOneCompleteFile() = runBlocking {
        Fixture().use { fixture ->
            val payload = ByteArray(1_500_000) { index -> (index % 251).toByte() }
            val source = File(exposedCache(fixture.base), "whisper-stage-${UUID.randomUUID()}.bin").apply {
                writeBytes(payload)
            }
            try {
                val uri = FileProvider.getUriForFile(
                    fixture.base, "${fixture.base.packageName}.files", source,
                ).toString()
                val destination = File(fixture.whisper.stagedFilePath(uri))
                val first = async { fixture.whisper.stageContent(uri) }
                val second = async { fixture.whisper.stageContent(uri) }
                val staged = listOf(first.await(), second.await()).filterNotNull()
                assertEquals(2, staged.size)
                assertEquals(destination.canonicalPath, staged.first().canonicalPath)
                assertEquals(destination.canonicalPath, staged.last().canonicalPath)
                assertTrue("并发暂存不能留下被截断的文件", destination.readBytes().contentEquals(payload))
            } finally {
                source.delete()
            }
        }
    }

    @Test
    fun requestedAtKeepsAManualSelectionMadeWhileStaging() = runBlocking {
        Fixture().use { fixture ->
            withTimeout(20_000) {
                val payload = ByteArray(512_000) { index -> (index % 251).toByte() }
                val source = File(exposedCache(fixture.base), "whisper-manual-${UUID.randomUUID()}.bin").apply {
                    writeBytes(payload)
                }
                try {
                    val uri = FileProvider.getUriForFile(
                        fixture.base, "${fixture.base.packageName}.files", source,
                    ).toString()
                    val trackId = fixture.db.tracks().insert(
                        TrackEntity(
                            source = TrackSource.LOCAL, title = "voice", artist = null, durationMs = 1000,
                            coverUri = null, localUri = uri, bvid = null, cid = null, page = null, addedAt = 0,
                        ),
                    )
                    val row = storedQueueRow(trackId, uri, null).copy(title = "voice")
                    val requestedAt = 1_000L
                    fixture.credentials.saveWhisper("http://127.0.0.1:18001", "fixture-token", WHISPER_MODEL_QWEN3)
                    val preparing = async {
                        fixture.whisper.startIfLocal(
                            row, translate = false, model = WHISPER_MODEL_QWEN3, requestedAt = requestedAt,
                        )
                    }
                    val request = withTimeout(5_000) {
                        val id = fixture.starts.receive()
                        checkNotNull(fixture.requests.take(id))
                    }
                    val worker = request.launchIn(this).also { it.start() }
                    assertEquals(WhisperStart.Started, preparing.await())
                    val job = fixture.db.whisper().forFingerprint(sha256(payload))
                        .single { it.createdAt == requestedAt }
                    assertEquals(requestedAt, job.createdAt)

                    // 暂存/开始识别期间用户手动关闭字幕（updatedAt 晚于请求时间）。
                    fixture.bindings.bindNone(trackId)
                    val binding = checkNotNull(fixture.db.trackSubtitles().getForTrack(trackId))
                    assertTrue(binding.updatedAt > requestedAt)
                    assertFalse(
                        "晚于请求时间的手动选择不能被自动绑定覆盖",
                        fixture.bindings.bindGeneratedIfOlder(trackId, job.createdAt),
                    )
                    assertEquals(TrackSubtitleKind.NONE, fixture.db.trackSubtitles().getForTrack(trackId)?.kind)

                    fixture.whisper.cancel(job.id)
                    request.cancel()
                    worker.cancelAndJoin()
                } finally {
                    source.delete()
                }
            }
        }
    }

    // Use the real leases returned by staging, never extra holds that mask a missing lease.
    private suspend fun WhisperStaging.duringSweeps(copy: suspend () -> File?): Pair<File, File> =
        withTimeout(20_000) {
            val start = CompletableDeferred<Unit>()
            val copies = List(2) { async(Dispatchers.IO) { start.await(); copy() } }
            val cleanup = async(Dispatchers.IO) {
                start.await()
                repeat(8) {
                    sweepStaged()
                    yield()
                }
            }
            start.complete(Unit)
            val files = copies.map { it.await() }
            cleanup.await()
            checkNotNull(files[0]) to checkNotNull(files[1])
        }

    @Test
    fun concurrentStagingSurvivesInterleavedSweepsAndCleansUpEveryRound() = runBlocking {
        Fixture().use { fixture ->
            val ops = fixture.whisper.stagingOps
            repeat(40) { round ->
                val payload = ByteArray(400_000) { ((it * 31 + round * 17) % 251).toByte() }
                val source = File(exposedCache(fixture.base), "stage-${UUID.randomUUID()}.bin")
                try {
                    source.writeBytes(payload)
                    val uri = FileProvider.getUriForFile(
                        fixture.base, "${fixture.base.packageName}.files", source,
                    ).toString()
                    val dest = File(ops.stagedFilePath(uri))
                    val (first, second) = ops.duringSweeps { ops.stageContent(uri) }
                    try {
                        try {
                            ops.sweepStaged()
                            assertEquals(dest.canonicalPath, first.canonicalPath)
                            assertEquals(dest.canonicalPath, second.canonicalPath)
                            assertTrue("incomplete copy at $round", dest.readBytes().contentEquals(payload))
                        } finally {
                            ops.releaseStaged(first.absolutePath)
                        }
                        ops.sweepStaged()
                        assertTrue("lost second lease at $round", dest.readBytes().contentEquals(payload))
                    } finally {
                        ops.releaseStaged(second.absolutePath)
                    }
                    ops.sweepStaged()
                    assertFalse(dest.exists())
                    assertTrue(dest.parentFile!!.listFiles()!!.isEmpty())
                } finally {
                    source.delete()
                }
            }
        }
    }

    @Test
    fun concurrentRetrySnapshotsSurviveInterleavedSweepsAndCleanUp() = runBlocking {
        Fixture().use { fixture ->
            val ops = fixture.whisper.stagingOps
            val payload = ByteArray(200_000) { ((it * 29 + 7) % 251).toByte() }
            val source = File(exposedCache(fixture.base), "retry-${UUID.randomUUID()}.bin")
            try {
                source.writeBytes(payload)
                repeat(30) { round ->
                    val (first, second) = ops.duringSweeps { ops.snapshotForRetry(source, 1_000L + round) }
                    try {
                        try {
                            assertTrue(first.canonicalPath != second.canonicalPath)
                            ops.sweepStaged()
                            assertTrue(first.readBytes().contentEquals(payload))
                            assertTrue(second.readBytes().contentEquals(payload))
                        } finally {
                            ops.releaseStaged(first.absolutePath)
                        }
                        ops.sweepStaged()
                        assertFalse(first.exists())
                        assertTrue(second.readBytes().contentEquals(payload))
                    } finally {
                        ops.releaseStaged(second.absolutePath)
                    }
                    ops.sweepStaged()
                    assertFalse(second.exists())
                    assertTrue(source.readBytes().contentEquals(payload))
                }
            } finally {
                source.delete()
            }
        }
    }

    private fun exposedCache(app: Context): File =
        File(app.cacheDir, "external-open").apply { mkdirs() }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private inner class Fixture : AutoCloseable {
        val base: Context = InstrumentationRegistry.getInstrumentation().targetContext
        private val isolated = com.nanahoshi.audioplayer.IsolatedTestApp.create(base)
        val app: com.nanahoshi.audioplayer.IsolatedTestApp get() = isolated
        val db: AppDatabase = isolated.inMemoryDatabase()
        val credentials = CredentialStore(isolated)
        private val asmr = AsmrClient()
        private val bili = BilibiliClient(credentials)
        private val dlsite = DlsiteClient(credentials)
        val subtitles = SubtitleSource(isolated, db, bili, asmr, dlsite)
        val bindings = SubtitleBindingStore(isolated, db, subtitles)
        val starts = Channel<Long>(Channel.UNLIMITED)
        val requests = SubtitleTaskRequests { starts.trySend(it).isSuccess }
        private val recovery = Job().apply { complete() }
        private val translator = TranslateCenter(isolated, db, credentials, subtitles, requests, recovery)
        private val downloads = DownloadCenter(
            isolated, db, asmr, dlsite, bili,
            YouTubeClient({ null }, { _, _, _ -> error("unexpected YouTube request") }),
            LibraryRepository(isolated, db, bili, asmr, dlsite), subtitles,
            startService = { _, _ -> false },
        )
        val whisper = WhisperCenter(
            isolated, db, credentials, downloads, translator, subtitles, emptyMap(), requests, recovery,
        )

        override fun close() {
            runBlocking {
                withContext(NonCancellable) {
                    // Stop Room collectors before closing their in-memory database.
                    whisper.scope.coroutineContext[Job]?.cancelAndJoin()
                    starts.close()
                    downloads.close()
                    translator.close()
                    db.close()
                }
            }
            isolated.cleanup()
        }
    }
}
