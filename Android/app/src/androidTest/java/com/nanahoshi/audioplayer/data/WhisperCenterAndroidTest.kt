package com.nanahoshi.audioplayer.data

import android.Manifest
import com.nanahoshi.audioplayer.data.db.TranslateMark
import com.nanahoshi.audioplayer.playback.parseGeneratedSubtitles
import java.io.RandomAccessFile
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.text.PersistedErrors
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.asmr.AsmrClient
import com.nanahoshi.audioplayer.bilibili.BilibiliClient
import com.nanahoshi.audioplayer.data.db.AppDatabase
import com.nanahoshi.audioplayer.data.db.DownloadEntity
import com.nanahoshi.audioplayer.data.db.DownloadStatus
import com.nanahoshi.audioplayer.data.db.FolderEntity
import com.nanahoshi.audioplayer.data.db.QueueItemEntity
import com.nanahoshi.audioplayer.data.db.QueuedTrack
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
    @Test fun qwenHighRateWavBoundariesTailAndRepeatability() = runBlocking {
        withIsolatedApp { app ->
            val chunker = GeminiAudioChunker(app)
            val limits = QwenChunkLimits.forModel(QWEN_CONTEXT_ASR, false)
            val file = File(app.filesDir, "stereo-48k.wav")
            val second = ByteArray(48_000 * 4) { (it % 251).toByte() }
            val dir = chunker.newWorkDir()
            assertTrue(dir.mkdirs())
            suspend fun split(seconds: Int): List<String> {
                val hashes = mutableListOf<String>()
                var lastEnd = 0L
                val count = chunker.qwenStream(file, dir, limits) { chunk ->
                    try {
                        val duration = chunk.endMs - chunk.startMs
                        assertEquals("wav", chunk.file.extension)
                        assertEquals(hashes.size, chunk.index)
                        assertTrue(chunk.startMs <= lastEnd && chunk.endMs > lastEnd)
                        assertTrue(chunk.file.length() <= 44 + (duration + 1) * 32)
                        val body = qwenRequestBody(chunk, limits.maxMs) {
                            qwenPayload(QWEN_CONTEXT_ASR, it, duration, false, null, emptyList())
                        }
                        assertTrue(body.contentLength() in 1L..10_000_000L)
                        hashes += sha256Hex(chunk.file)
                        lastEnd = chunk.endMs
                    } finally {
                        chunk.file.delete()
                    }
                }
                assertEquals(if (seconds == 218) 1 else 2, count)
                assertTrue(kotlin.math.abs(lastEnd - seconds * 1000L) <= 2L)
                assertTrue(dir.listFiles()?.isEmpty() == true)
                return hashes
            }
            for (seconds in listOf(218, 299, 300, 301)) {
                RandomAccessFile(file, "rw").use {
                    writeWavHeader(it, second.size.toLong() * seconds, sampleRate = 48_000, channels = 2)
                    repeat(seconds) { _ -> it.write(second) }
                }
                val first = split(seconds)
                if (seconds == 301) assertEquals(first, split(seconds))
            }
        }
    }

    private fun Fixture.configureQwen(route: QwenRoute) {
        credentials.catalog.publish(ModelService.BEIJING.scope("fixture"),
            ModelDirectory(listOf(CatalogModel(route.model, route.protocol, false))))
        credentials.saveWhisper(route.base, "fixture", WHISPER_MODEL_QWEN, route.model)
    }

    @Test fun selfHostedAcceptedReceiptSurvivesCancellationAndResumesWithoutAudio() = runBlocking {
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            paths += path
            val body = when (path) {
                "/v1/models" -> """{"data":[]}"""
                "/v1/audio/transcriptions/jobs" -> """{"job_id":"id","status_url":"/status","result_url":"/result"}"""
                "/status" -> """{"status":"succeeded"}"""
                "/result" -> """{"segments":[{"start":0,"end":1,"text":"original"}]}"""
                else -> error("unexpected path")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (path.endsWith("/jobs")) 202 else 200).message("OK").body(body.toResponseBody()).build()
        }.build()
        Fixture(http).use { f ->
            val base = "https://asr.example"
            f.credentials.saveWhisper(base, "fixture", WHISPER_MODEL_QWEN3)
            val file = File(f.app.filesDir, "source.wav").apply { writeBytes(ByteArray(2048) { 7 }) }
            val task = WhisperJobEntity(
                title = "test", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.RUNNING, progress = 0f, error = null,
                awaitRemoteUrl = null, model = WHISPER_MODEL_QWEN3, endpoint = base, skipTranslate = true,
                createdAt = System.currentTimeMillis(),
            )
            val dao = f.db.whisper()
            val id = dao.insert(task)
            val previous = Job()
            f.whisper.runners[id] = previous
            val stale = f.whisper.jobRunner.receiptWriter(task.copy(id = id))
            val owner = Job()
            f.whisper.runners[id] = owner
            previous.cancel()
            assertTrue(runCatching { stale("stale", 1L) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            assertNull(dao.get(id)?.remoteJobId)
            val save = f.whisper.jobRunner.receiptWriter(task.copy(id = id))
            val calls = InflightCalls()
            val failure = runCatching {
                WhisperClient(f.credentials, calls, http).transcribeQwen3(
                    file, "$base/v1", 1000, calls.prepare("submit"),
                ) { receipt, at ->
                    f.whisper.cancel(id)
                    withTimeout(5000) { owner.join() }
                    save(encodeQwen3RemoteJob(receipt), at)
                }
            }.exceptionOrNull()
            assertTrue(failure is kotlinx.coroutines.CancellationException)
            f.whisper.runners.remove(id, owner)
            val failed = checkNotNull(dao.get(id))
            assertEquals(PersistedErrors.CANCELLED, failed.error)
            assertEquals(DownloadStatus.FAILED, failed.status)
            assertEquals("id", decodeQwen3RemoteJob(checkNotNull(failed.remoteJobId))?.jobId)
            assertNotNull(failed.remoteSubmittedAt)
            assertEquals(listOf("/v1/models", "/v1/audio/transcriptions/jobs"), paths)
            file.delete()
            assertFalse(file.exists())
            assertNull(withTimeout(15000) { f.runRetry(id) })
            assertEquals(DownloadStatus.DONE, dao.get(id)?.status)
            assertEquals(listOf("/v1/models", "/v1/audio/transcriptions/jobs", "/status", "/result"), paths)
        }
    }

    @Test fun cancellationAndReceiptInEitherOrderKeepTheOriginalRemoteTask() = runBlocking {
        for (cancelFirst in listOf(false, true)) {
            val paths = mutableListOf<String>()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                paths += path
                val body = when (path) {
                    "/api/v1/tasks/old" -> """{"output":{"task_status":"SUCCEEDED","results":[{"transcription_url":"https://result.example/result"}]}}"""
                    "/result" -> """{"transcripts":[{"sentences":[{"begin_time":10,"end_time":100,"text":"はい"}]}]}"""
                    else -> error("unexpected resubmission")
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(body.toResponseBody()).build()
            }.build()
            Fixture(http).use { f ->
                val route = QwenRoute(QWEN_BEIJING, QWEN_FILE_MODEL)
                f.configureQwen(route)
                val file = File(f.app.filesDir, "source.wav").apply { writeBytes(ByteArray(2048) { 7 }) }
                val task = WhisperJobEntity(
                    title = "test", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                    remoteJobId = null, status = DownloadStatus.RUNNING, progress = 0f,
                    error = null, awaitRemoteUrl = null, model = WHISPER_MODEL_QWEN,
                    endpoint = route.endpoint, skipTranslate = true,
                )
                val dao = f.db.whisper()
                val id = dao.insert(task)
                val at = System.currentTimeMillis()
                val owner = Job()
                f.whisper.runners[id] = owner
                val save = f.whisper.jobRunner.receiptWriter(task.copy(id = id))
                assertEquals(0, dao.setRemoteId(id, "other", at, task.fingerprint, task.model, "other", null))
                if (!cancelFirst) save("old", at)
                f.whisper.cancel(id)
                withTimeout(5000) { owner.join() }
                if (cancelFirst) {
                    val error = runCatching { save("old", at) }.exceptionOrNull()
                    assertTrue(error is kotlinx.coroutines.CancellationException)
                }
                f.whisper.runners.remove(id, owner)
                val failed = checkNotNull(dao.get(id))
                assertEquals(DownloadStatus.FAILED, failed.status)
                assertEquals(PersistedErrors.CANCELLED, failed.error)
                assertEquals("old", failed.remoteJobId)
                assertEquals(at, failed.remoteSubmittedAt)
                assertEquals(0, dao.setRemoteId(id, "other", at, task.fingerprint, task.model, task.endpoint, null))
                assertNull(withTimeout(15000) { f.runRetry(id) })
                assertEquals(DownloadStatus.DONE, dao.get(id)?.status)
                assertEquals(listOf("/api/v1/tasks/old", "/result"), paths)
            }
        }
    }

    @Test fun fileRetryOnlyResubmitsAfterConfirmedFailure() = runBlocking {
        for (terminal in listOf(true, false)) {
            val paths = mutableListOf<String>()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                paths += path
                val body = when (path) {
                    "/api/v1/tasks/old" -> if (terminal) """{"output":{"task_status":"FAILED"}}""" else throw java.io.IOException()
                    "/api/v1/uploads" -> """{"data":{"upload_host":"https://upload.example/upload","upload_dir":"fixture"}}"""
                    "/upload" -> "{}"
                    "/api/v1/services/audio/asr/transcription" -> """{"output":{"task_id":"new"}}"""
                    "/api/v1/tasks/new" -> """{"output":{"task_status":"SUCCEEDED","results":[{"transcription_url":"https://result.example/result"}]}}"""
                    "/result" -> """{"transcripts":[{"sentences":[{"begin_time":10,"end_time":100,"text":"はい"}]}]}"""
                    else -> error("unexpected path")
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(body.toResponseBody()).build()
            }.build()
            Fixture(http).use { f ->
                val route = QwenRoute(QWEN_BEIJING, QWEN_FILE_MODEL)
                f.configureQwen(route)
                val file = File(f.app.filesDir, "source.wav").apply { writeBytes(ByteArray(2048) { 7 }) }
                val task = WhisperJobEntity(
                    title = "test", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                    remoteJobId = "old", remoteSubmittedAt = System.currentTimeMillis(),
                    status = DownloadStatus.QUEUED, progress = 0f, error = null, awaitRemoteUrl = null,
                    model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = true,
                )
                val dao = f.db.whisper()
                val id = dao.insert(task)
                withContext(Dispatchers.IO) {
                    f.whisper.jobRunner.runWork(WhisperCenter.SubtitleWork(task.copy(id = id), false))
                }
                val failed = checkNotNull(dao.get(id))
                assertEquals(DownloadStatus.FAILED, failed.status)
                assertEquals(if (terminal) null else "old", failed.remoteJobId)
                assertEquals(if (terminal) null else task.remoteSubmittedAt, failed.remoteSubmittedAt)
                assertEquals(listOf("/api/v1/tasks/old"), paths)
                val log = File(f.app.noBackupFilesDir, QwenFailureLog.PATH)
                val record = checkNotNull(parseJsonObjectOrNull(log.readLines().single()))
                assertEquals("POLL", record.jsonString("phase"))
                assertEquals("FILE", record.jsonString("protocol"))
                assertEquals(if (terminal) "REMOTE_FAILED" else "CONNECTION", record.jsonString("reason"))
                assertFalse("chunk" in record || "old" in log.readText() || "fixture" in log.readText())
                assertNull(withTimeout(15000) { f.runRetry(id) })
                assertEquals(if (terminal) 1 else 2, log.readLines().size)
                if (terminal) {
                    assertEquals(DownloadStatus.DONE, dao.get(id)?.status)
                    assertEquals(listOf("/api/v1/tasks/old", "/api/v1/uploads", "/upload",
                        "/api/v1/services/audio/asr/transcription", "/api/v1/tasks/new", "/result"), paths)
                } else {
                    assertEquals(listOf("/api/v1/tasks/old", "/api/v1/tasks/old"), paths)
                }
            }
        }
    }

    @Test fun incompatibleMonoRequestPreservesBilingualCheckpointAndOriginalRetry() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { error("saved audio must not be uploaded again") }.build()
        Fixture(http).use { f ->
            val route = QwenRoute(QWEN_BEIJING, "qwen3.8-omni-flash")
            f.configureQwen(route)
            val file = File(f.app.filesDir, "source.wav")
            RandomAccessFile(file, "rw").use {
                writeWavHeader(it, 32_000)
                it.write(ByteArray(32_000) { i -> (i % 251).toByte() })
            }
            val row = storedQueueRow(null, file.path, null)
            val task = WhisperJobEntity(
                title = "original", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.FAILED, progress = 0.8f, error = "interrupted",
                awaitRemoteUrl = null, model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = false,
            )
            val dao = f.db.whisper()
            val id = dao.insert(task)
            val identity = QwenRunIdentity(task.fingerprint, route.endpoint, true, QwenChunkLimits.forModel(route.model, true), 1)
            val store = f.whisper.qwenProgress
            val session = QwenChunkSession.open(store, id, identity) { null }
            val chunker = GeminiAudioChunker(f.app)
            val dir = chunker.newWorkDir().apply { mkdirs() }
            chunker.qwenStream(file, dir, identity.limits) { chunk ->
                session.accept(chunk) { _, _ -> listOf(GeminiCueItem(100, 800, "はい", "好")) }
                chunk.file.delete()
            }
            val saved = checkNotNull(store.read(id, identity))
            assertEquals(1, saved.completed.size)
            val auth = WhisperExecutionAuthorization(
                checkNotNull(row.executionContentKey()), WHISPER_MODEL_QWEN, route.endpoint, route.model, true,
            )
            val result = withTimeout(15000) {
                val start = async { f.whisper.startIfLocal(row, false, WHISPER_MODEL_QWEN, authorization = auth) }
                val request = checkNotNull(f.requests.take(f.starts.receive()))
                request.launchIn(this).start()
                start.await().also { request.result.join() }
            }
            assertTrue(result is WhisperStart.BackgroundUnavailable)
            assertEquals(task.copy(id = id), dao.get(id))
            assertEquals(saved, store.read(id, identity))
            f.credentials.saveQwenOmniEffort(route.model, "low")
            assertNotNull(withTimeout(15000) { f.runRetry(id) })
            assertEquals(task.copy(id = id), dao.get(id))
            assertEquals(saved, store.read(id, identity))
            f.credentials.saveQwenOmniEffort(route.model, "xhigh")
            assertNull(withTimeout(15000) { f.runRetry(id) })
            assertEquals(DownloadStatus.DONE, dao.get(id)?.status)
            assertEquals(TranslateMark.DONE, dao.get(id)?.translateStatus)
            assertFalse(store.exists(id))
        }
    }

    @Test fun omniSecondChunkFailurePersistsWithoutChangingCheckpointOrRetry() = runBlocking {
        var calls = 0
        var secondDuration = 0L
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            val end = if (calls == 2) formatGeminiTimestampMs(secondDuration + 1) else "00:00.800"
            val text = JsonPrimitive("""{"cues":[{"start":"00:00.100","end":"$end","japanese":"PRIVATE_JA","chinese":"PRIVATE_ZH"}]}""")
            val response = """data: {"choices":[{"delta":{"reasoning_content":"PRIVATE_THOUGHT","content":$text},"finish_reason":"stop"}]}""" +
                "\n\ndata: [DONE]\n\n"
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Type", "text/event-stream")
                .body(response.toResponseBody()).build()
        }.build()
        Fixture(http).use { f ->
            val route = QwenRoute(QWEN_BEIJING, "qwen3.8-omni-flash")
            f.configureQwen(route)
            f.credentials.saveQwenOmniEffort(route.model, "low")
            val file = File(f.app.filesDir, "PRIVATE.wav")
            RandomAccessFile(file, "rw").use {
                val second = ByteArray(32_000) { i -> (i % 251).toByte() }
                writeWavHeader(it, second.size * 180L)
                repeat(180) { _ -> it.write(second) }
            }
            val task = WhisperJobEntity(
                title = "PRIVATE_TITLE", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.QUEUED, progress = 0f, error = null,
                awaitRemoteUrl = null, model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = false,
            )
            val identity = f.whisper.qwenRunIdentity(route, task.fingerprint, false)
            val chunker = GeminiAudioChunker(f.app)
            val dir = chunker.newWorkDir().apply { mkdirs() }
            var secondStart = 0L
            val dao = f.db.whisper()
            val id = dao.insert(task)
            withContext(Dispatchers.IO) {
                val count = chunker.qwenStream(file, dir, identity.limits) { chunk ->
                    if (chunk.index == 1) {
                        secondStart = chunk.startMs
                        secondDuration = chunk.endMs - chunk.startMs
                    }
                    chunk.file.delete()
                }
                assertEquals(2, count)
                f.whisper.jobRunner.runWork(WhisperCenter.SubtitleWork(task.copy(id = id), false))
            }
            assertEquals(2, calls)
            val failed = checkNotNull(dao.get(id))
            assertEquals(DownloadStatus.FAILED, failed.status)
            assertEquals(f.app.getString(R.string.qwen_chunk_invalid), failed.error)
            assertEquals(1, f.whisper.qwenProgress.read(id, identity)!!.completed.size)
            assertFalse(f.subtitles.generatedFile(task.fingerprint).exists())
            val log = File(f.app.noBackupFilesDir, QwenFailureLog.PATH)
            val line = log.readLines().single()
            assertFalse(listOf("PRIVATE", "fixture", task.fingerprint, file.path, "https:", "base64").any { it in line })
            val record = checkNotNull(parseJsonObjectOrNull(line))
            assertEquals(id, record.jsonLong("jobId"))
            assertEquals(2, record.jsonInt("chunk"))
            assertEquals(1, record.jsonInt("completed"))
            assertEquals(secondStart, record.jsonLong("startMs"))
            assertEquals(secondDuration, record.jsonLong("durationMs"))
            assertEquals("VALIDATE", record.jsonString("phase"))
            assertEquals("END_AFTER_CHUNK", record.jsonString("reason"))
            assertEquals("low", record.jsonString("effort"))
            assertEquals(1L, record.jsonLong("overByMs"))
            assertEquals("STOP", record.jsonString("finish"))
            assertEquals(200, record.jsonInt("http"))
            assertEquals(true, record.jsonBool("stream"))
            assertNull(withTimeout(30_000) { f.runRetry(id) })
            assertEquals(3, calls) // Only the failed chunk is retried.
            assertEquals(DownloadStatus.DONE, dao.get(id)?.status)
            assertFalse(f.whisper.qwenProgress.exists(id))
            assertEquals(line, log.readLines().single())
        }
    }

    @Test fun shortAsrIncompleteSentenceAndUnwritableLogLeaveTheSameFailure() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val body = """{"sentence":{"begin_time":10,"text":"PRIVATE_PENDING","sentence_end":false}}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        for (blocked in listOf(false, true)) Fixture(http).use { f ->
            val route = QwenRoute(QWEN_BEIJING, QWEN_CONTEXT_ASR)
            f.configureQwen(route)
            val log = File(f.app.noBackupFilesDir, QwenFailureLog.PATH)
            if (blocked) assertTrue(log.mkdirs())
            val file = File(f.app.filesDir, "PRIVATE.wav").also(::writeSample)
            val task = WhisperJobEntity(
                title = "PRIVATE_TITLE", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.QUEUED, progress = 0f, error = null,
                awaitRemoteUrl = null, model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = true,
            )
            val id = f.db.whisper().insert(task)
            withContext(Dispatchers.IO) {
                f.whisper.jobRunner.runWork(WhisperCenter.SubtitleWork(task.copy(id = id), false))
            }
            val failed = checkNotNull(f.db.whisper().get(id))
            assertEquals(DownloadStatus.FAILED, failed.status)
            assertEquals(f.app.getString(R.string.qwen_chunk_invalid), failed.error)
            val identity = f.whisper.qwenRunIdentity(route, task.fingerprint, true)
            assertTrue(f.whisper.qwenProgress.read(id, identity)!!.completed.isEmpty())
            if (blocked) {
                assertTrue(log.isDirectory)
            } else {
                val line = log.readLines().single()
                assertFalse("PRIVATE" in line || "fixture" in line)
                val record = checkNotNull(parseJsonObjectOrNull(line))
                assertEquals("SHORT", record.jsonString("protocol"))
                assertEquals("ASR_UNFINISHED", record.jsonString("reason"))
                assertEquals(1, record.jsonInt("chunk"))
                assertEquals(0, record.jsonInt("completed"))
            }
        }
    }

    @Test fun geminiDirectBilingualPublishesOnceAndCleansUpWithoutTranslationCredentials() = runBlocking {
        val model = GEMINI_DEFAULT_MODEL
        val key = "fixture-gemini"
        val calls = mutableListOf<String>()
        var name = ""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            fun payload() = checkNotNull(parseJsonObjectOrNull(
                okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8(),
            ))
            val call = "${request.method} $path"
            calls += call
            assertTrue(request.url.queryParameter("key") == null)
            if (path != "/fixture-upload") assertTrue(request.header("x-goog-api-key") == key)
            val body = when (call) {
                "POST /upload/v1beta/files" -> {
                    name = checkNotNull(payload().jsonObject("file")?.jsonString("name"))
                    response.header("X-Goog-Upload-URL", "$GEMINI_API_BASE/fixture-upload")
                    "{}"
                }
                "POST /fixture-upload" -> {
                    assertTrue(request.header("x-goog-api-key") == null)
                    assertTrue(request.body!!.contentLength() > 0)
                    """{"file":{"name":"$name","uri":"$GEMINI_API_BASE/v1beta/$name","state":"ACTIVE"}}"""
                }
                "POST /v1beta/models/$model:streamGenerateContent" -> {
                    val schema = payload().jsonObject("generationConfig")?.jsonObject("responseSchema")
                    val fields = schema?.jsonObject("properties")?.jsonObject("cues")?.jsonObject("items")
                    assertEquals(listOf("start", "end", "japanese", "chinese"), fields?.jsonStrings("required"))
                    val text = JsonPrimitive("""{"cues":[{"start":"0.1","end":"0.8","japanese":"はい","chinese":"好"}]}""")
                    """data: {"candidates":[{"content":{"parts":[{"text":$text}]},"finishReason":"STOP"}]}""" + "\n\n"
                }
                "DELETE /v1beta/$name" -> "{}"
                else -> error("Unexpected Gemini fixture request")
            }
            response.body(body.toResponseBody()).build()
        }.build()
        Fixture(http).use { fixture ->
            val store = fixture.credentials
            store.catalog.publish(ModelService.GOOGLE.scope(key),
                ModelDirectory(listOf(CatalogModel(model, AudioProtocol.GEMINI, false))))
            store.saveWhisper("", key, WHISPER_MODEL_GEMINI, model)
            store.saveWhisperGeminiBilingual(true)
            assertFalse(store.hasTranslate())
            val file = File(fixture.app.filesDir, "gemini.wav")
            RandomAccessFile(file, "rw").use {
                writeWavHeader(it, 32_000)
                it.write(ByteArray(32_000) { i -> (i % 251).toByte() })
            }
            val task = WhisperJobEntity(
                title = "test", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.QUEUED, progress = 0f, error = null,
                awaitRemoteUrl = null, model = WHISPER_MODEL_GEMINI, endpoint = geminiWhisperEndpoint(model),
                skipTranslate = false,
            )
            val id = fixture.db.whisper().insert(task)
            withContext(Dispatchers.IO) {
                fixture.whisper.jobRunner.runWork(WhisperCenter.SubtitleWork(task.copy(id = id), false))
            }
            assertEquals(listOf("POST /upload/v1beta/files", "POST /fixture-upload",
                "POST /v1beta/models/$model:streamGenerateContent", "DELETE /v1beta/$name"), calls)
            val done = checkNotNull(fixture.db.whisper().get(id))
            assertEquals(DownloadStatus.DONE, done.status)
            assertEquals(TranslateMark.DONE, done.translateStatus)
            val document = checkNotNull(parseGeneratedSubtitles(fixture.subtitles.generatedFile(task.fingerprint).readText()))
            assertEquals("はい", document.cues.single().text)
            assertEquals("好", document.revisedCues?.single()?.translation)
            assertEquals(task.endpoint, document.origin?.endpoint)
            assertTrue(file.exists())
        }
    }

    @Test fun omniDirectBilingualPublishesOnceWithoutATranslationKey() = runBlocking {
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            paths += chain.request().url.encodedPath
            val payload = okio.Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            val json = checkNotNull(parseJsonObjectOrNull(payload))
            assertEquals(true, json.jsonBool("enable_thinking"))
            assertEquals("medium", json.jsonString("reasoning_effort"))
            assertFalse("thinking_budget" in json)
            val result = JsonPrimitive("""{"cues":[{"start":"00:00.100","end":"00:00.800","japanese":"はい","chinese":"好"}]}""")
            val body = """{"choices":[{"message":{"content":$result},"finish_reason":"stop"}]}"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        Fixture(http).use { fixture ->
            val key = "fixture"
            val route = QwenRoute(QWEN_BEIJING, "qwen3.8-omni-flash")
            fixture.credentials.catalog.publish(ModelService.BEIJING.scope(key),
                ModelDirectory(listOf(CatalogModel(route.model, AudioProtocol.OMNI, false))))
            fixture.credentials.saveWhisper(route.base, key, WHISPER_MODEL_QWEN, route.model)
            fixture.credentials.saveQwenOmniEffort(route.model, "medium")
            fixture.credentials.saveTranslateAutoPolish(true)
            assertFalse(fixture.credentials.hasTranslate())
            val file = File(fixture.app.filesDir, "synthetic.wav")
            RandomAccessFile(file, "rw").use {
                writeWavHeader(it, 32_000)
                it.write(ByteArray(32_000) { i -> (i % 251).toByte() })
            }
            val task = WhisperJobEntity(
                title = "test", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.QUEUED, progress = 0f, error = null,
                awaitRemoteUrl = null, model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = false,
            )
            val id = fixture.db.whisper().insert(task)
            withContext(Dispatchers.IO) {
                fixture.whisper.jobRunner.runWork(WhisperCenter.SubtitleWork(task.copy(id = id), false))
            }
            val done = checkNotNull(fixture.db.whisper().get(id))
            assertEquals(DownloadStatus.DONE, done.status)
            assertEquals(TranslateMark.DONE, done.translateStatus)
            val document = checkNotNull(parseGeneratedSubtitles(fixture.subtitles.generatedFile(task.fingerprint).readText()))
            assertEquals("はい", document.cues.single().text)
            assertEquals("好", document.revisedCues?.single()?.translation)
            assertEquals(route.endpoint, document.origin?.endpoint)
            assertFalse(fixture.whisper.qwenProgress.exists(id))
            assertFalse(File(fixture.app.noBackupFilesDir, QwenFailureLog.PATH).exists())
            assertEquals(listOf("/compatible-mode/v1/chat/completions"), paths)
            assertTrue(file.exists())
        }
    }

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

    @Test fun retryNeverGuessesAnUnspecifiedEngine() = runBlocking {
        Fixture().use { fixture ->
            val file = File(fixture.app.filesDir, "unspecified.bin").apply { writeText("original") }
            val task = WhisperJobEntity(
                title = "voice", fingerprint = sha256Hex(file), trackId = null, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.FAILED, progress = 0f, error = "failed",
                awaitRemoteUrl = null, skipTranslate = true, model = null,
            )
            val dao = fixture.db.whisper()
            val id = dao.insert(task)
            file.writeText("replaced")
            assertNotNull(withTimeout(15000) { fixture.runRetry(id) })
            assertEquals(task.copy(id = id), dao.get(id))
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
                        awaitRemoteUrl = null, skipTranslate = true, model = WHISPER_MODEL_QWEN3,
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

    private fun writeSample(file: File) {
        RandomAccessFile(file, "rw").use {
            writeWavHeader(it, 32_000)
            it.write(ByteArray(32_000) { i -> (i % 251).toByte() })
        }
    }

    private suspend fun Fixture.libraryAudio(file: File): QueuedTrack {
        whisper.downloads.awaitStartup()
        val root = db.folders().insert(FolderEntity(name = "work", position = 0,
            asmrWorkId = 42L, asmrSourceId = "RJ01234567"))
        val track = db.tracks().insert(TrackEntity(
            source = TrackSource.ASMR, title = "track", artist = null, durationMs = 1000L,
            coverUri = null, localUri = file.path, bvid = null, cid = null, page = null, addedAt = 1L,
            folderId = root, asmrWorkId = 42L, fileHash = "asmr:sample",
        ))
        db.queue().insert(QueueItemEntity(position = 0, trackId = track, workno = "42", fileKey = "sample"))
        return db.queue().snapshot().single()
    }

    // Drive the real foreground preparation and subtitle queues. Only audio delivery is controlled.
    private suspend fun Fixture.withDownload(
        prepare: suspend () -> Unit,
        deliver: suspend (DownloadEntity) -> Unit,
    ) = withTimeout(15_000) {
        val preparing = async { prepare() }
        val audio = checkNotNull(whisper.downloads.requests.take(audioStarts.receive()))
        audio.launchIn(this).start()
        val request = checkNotNull(requests.take(starts.receive()))
        request.launchIn(this).start()
        preparing.await()
        val waiting = db.whisper().waitingForFile().single()
        db.withTransaction {
            deliver(checkNotNull(db.downloads().get(checkNotNull(waiting.awaitDownloadId))))
        }
        whisper.kick.trySend(Unit)
        request.result.await()
        Unit
    }

    @Test fun ordinaryRedownloadResumesTheOriginalFileTask() = runBlocking {
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            paths += path
            if (paths.size == 1) throw java.io.IOException("offline")
            val body = when (path) {
                "/api/v1/tasks/old" -> """{"output":{"task_status":"SUCCEEDED","results":[{"transcription_url":"https://result.example/result"}]}}"""
                "/result" -> """{"transcripts":[{"sentences":[{"begin_time":10,"end_time":100,"text":"はい"}]}]}"""
                else -> throw java.io.IOException("unexpected upload")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        Fixture(http, driveDownloads = true).use { f ->
            val route = QwenRoute(QWEN_BEIJING, QWEN_FILE_MODEL)
            f.configureQwen(route)
            val file = File(f.app.filesDir, "track.wav").also(::writeSample)
            val row = f.libraryAudio(file)
            val task = WhisperJobEntity(
                title = row.title, fingerprint = sha256Hex(file), trackId = row.trackId, localPath = file.path,
                remoteJobId = "old", remoteSubmittedAt = System.currentTimeMillis() - 5000,
                status = DownloadStatus.QUEUED, progress = 0f, error = null, awaitRemoteUrl = row.whisperRemoteIdentity(),
                model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = true,
            )
            val dao = f.db.whisper()
            val id = dao.insert(task)
            withContext(Dispatchers.IO) {
                f.whisper.jobRunner.runWork(WhisperCenter.SubtitleWork(task.copy(id = id), false))
            }
            assertEquals(DownloadStatus.FAILED, dao.get(id)?.status)
            f.whisper.downloads.deleteDownloaded(listOf(row.toTrack()), deleteSubtitles = false)
            assertFalse(file.exists())
            assertEquals("old", dao.get(id)?.remoteJobId)
            val noFile = f.db.queue().snapshot().single()
            val auth = WhisperExecutionAuthorization(checkNotNull(noFile.executionContentKey()),
                WHISPER_MODEL_QWEN, route.endpoint, route.model, true)
            f.withDownload({
                assertEquals(WhisperStart.Started, f.whisper.startAfterDownload(noFile, false,
                    WHISPER_MODEL_QWEN, DlsiteDownloadMode.PARTIAL, authorization = auth))
            }) { download ->
                val copy = File(f.app.filesDir, "restored.wav").also(::writeSample)
                f.whisper.downloads.targetResolver.finishTrackDownload(download, copy)
            }
            val jobs = dao.observe().first()
            assertEquals(jobs.map { it.status }.toString(),
                listOf("/api/v1/tasks/old", "/api/v1/tasks/old", "/result"), paths)
            val finished = jobs.single()
            assertEquals(id, finished.id)
            assertEquals("old", finished.remoteJobId)
            assertEquals(File(f.app.filesDir, "restored.wav").path, finished.localPath)
            assertEquals(DownloadStatus.DONE, finished.status)
            assertEquals(task.remoteSubmittedAt, finished.remoteSubmittedAt)
            assertEquals(task.fingerprint, finished.fingerprint)
        }
    }

    @Test fun downloadHandoffRejectsConflictsAndRespectsExplicitRegeneration() = runBlocking {
        Fixture().use { f ->
            val file = File(f.app.filesDir, "track.wav").also(::writeSample)
            val row = f.libraryAudio(file)
            val fingerprint = sha256Hex(file)
            val route = QwenRoute(QWEN_BEIJING, QWEN_FILE_MODEL)
            val dao = f.db.whisper()
            val download = f.db.downloads().insert(DownloadEntity(
                trackId = checkNotNull(row.trackId), title = row.title, bytesDone = file.length(),
                bytesTotal = file.length(), status = DownloadStatus.DONE, localPath = file.path, error = null,
            ))
            val original = WhisperJobEntity(
                title = row.title, fingerprint = fingerprint, trackId = row.trackId, localPath = null,
                remoteJobId = "old", remoteSubmittedAt = System.currentTimeMillis() - 5000,
                status = DownloadStatus.FAILED, progress = 0f, error = "offline", awaitRemoteUrl = row.whisperRemoteIdentity(),
                model = WHISPER_MODEL_QWEN, endpoint = route.endpoint, skipTranslate = true,
            )
            val old = dao.insert(original)
            val waiting = original.copy(fingerprint = "", remoteJobId = null, remoteSubmittedAt = null,
                status = DownloadStatus.QUEUED, error = null, awaitDownloadId = download)

            suspend fun adopt(job: WhisperJobEntity): WhisperJobEntity {
                val id = dao.insert(job)
                f.whisper.matcher.adoptFinishedDownloads()
                assertEquals(original.copy(id = old), dao.get(old))
                return checkNotNull(dao.get(id))
            }
            for (other in listOf(
                waiting.copy(forceRegenerate = true),
                waiting.copy(endpoint = QwenRoute(QWEN_WHISPER_BASE, QWEN_FILE_MODEL).endpoint),
                waiting.copy(awaitRemoteUrl = "asmr:RJ00000001:key:sample"),
            )) {
                val queued = adopt(other)
                assertEquals(DownloadStatus.QUEUED, queued.status)
                assertEquals(fingerprint, queued.fingerprint)
                assertNull(queued.remoteJobId)
                dao.failWaiting(queued.id, "test completed")
            }
            val mismatched = adopt(waiting.copy(skipTranslate = false))
            assertEquals(DownloadStatus.FAILED, mismatched.status)
            assertEquals(f.app.getString(R.string.qwen_resume_mismatch), mismatched.error)
            file.appendBytes(byteArrayOf(1))
            val changed = adopt(waiting)
            assertEquals(sha256Hex(file), changed.fingerprint)
            assertNull(changed.remoteJobId)
        }
    }

    @Test fun interruptedRedownloadKeepsBilingualCheckpointRetryable() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { error("checkpoint must not be uploaded") }.build()
        Fixture(http, driveDownloads = true).use { f ->
            val route = QwenRoute(QWEN_BEIJING, "qwen3.8-omni-flash")
            f.configureQwen(route)
            val file = File(f.app.filesDir, "track.wav").also(::writeSample)
            val row = f.libraryAudio(file)
            val task = WhisperJobEntity(
                title = row.title, fingerprint = sha256Hex(file), trackId = row.trackId, localPath = file.path,
                remoteJobId = null, status = DownloadStatus.FAILED, progress = .6f, error = "interrupted",
                awaitRemoteUrl = row.whisperRemoteIdentity(), model = WHISPER_MODEL_QWEN,
                endpoint = route.endpoint, skipTranslate = false,
            )
            val dao = f.db.whisper()
            val id = dao.insert(task)
            val identity = f.whisper.qwenRunIdentity(route, task.fingerprint, false)
            val store = f.whisper.qwenProgress
            val session = QwenChunkSession.open(store, id, identity) { null }
            val chunker = GeminiAudioChunker(f.app)
            val dir = chunker.newWorkDir().apply { mkdirs() }
            chunker.qwenStream(file, dir, identity.limits) { chunk ->
                session.accept(chunk) { _, _ -> listOf(GeminiCueItem(100, 800, "はい", "好")) }
                chunk.file.delete()
            }
            val saved = checkNotNull(store.read(id, identity))
            f.whisper.downloads.deleteDownloaded(listOf(row.toTrack()), deleteSubtitles = false)
            assertFalse(file.exists())
            suspend fun retry() {
                assertNull(f.whisper.retry(id, DlsiteDownloadMode.PARTIAL))
            }
            f.withDownload(::retry) { download ->
                assertEquals(1, f.db.downloads().stopActive(download.id, "stopped"))
            }
            assertEquals(DownloadStatus.FAILED, dao.get(id)?.status)
            assertEquals(saved, store.read(id, identity))
            f.withDownload(::retry) { download ->
                file.writeText("different audio")
                f.whisper.downloads.targetResolver.finishTrackDownload(download, file)
            }
            assertEquals(DownloadStatus.FAILED, dao.get(id)?.status)
            assertEquals(f.app.getString(R.string.qwen_resume_mismatch), dao.get(id)?.error)
            assertEquals(saved, store.read(id, identity))
            f.whisper.downloads.deleteDownloaded(listOf(row.toTrack()), deleteSubtitles = false)
            f.withDownload(::retry) { download ->
                writeSample(file)
                f.whisper.downloads.targetResolver.finishTrackDownload(download, file)
            }
            assertEquals(DownloadStatus.DONE, dao.get(id)?.status)
            assertEquals(TranslateMark.DONE, dao.get(id)?.translateStatus)
            assertFalse(store.exists(id))
        }
    }

    @Test fun temporaryAsmrIncludesBackgroundByStableIdentity() = runBlocking {
        val sent = mutableListOf<Boolean>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = when {
                req.url.encodedPath.endsWith("/generation") -> {
                    val payload = okio.Buffer().also { req.body!!.writeTo(it) }.readUtf8()
                    sent += "input_text" in payload && "fixture-intro" in payload && "Tr01" in payload
                    """{"sentences":[{"begin_time":10,"end_time":100,"text":"はい","sentence_end":true}]}"""
                }
                "/RJ01234567.html" in req.url.encodedPath ->
                    """<html><head><meta name="description" content="fixture-intro"></head></html>"""
                else -> "[]"
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        Fixture(http, temporary = true).use { f ->
            val route = QwenRoute(QWEN_BEIJING, QWEN_CONTEXT_ASR)
            f.configureQwen(route)
            f.db.queue().insert(QueueItemEntity(position = 0, source = TrackSource.ASMR.name, title = "Tr01.wav",
                workSourceId = "RJ01234567", workno = "42", fileKey = "sample", remoteUrl = ASMR_LOOKUP))
            val row = f.db.queue().snapshot().single()
            val key = checkNotNull(row.executionContentKey())
            assertEquals("asmr:RJ01234567:key:sample", key)
            val auth = WhisperExecutionAuthorization(key, WHISPER_MODEL_QWEN, route.endpoint, route.model, true)
            withTimeout(15_000) {
                val result = async { f.whisper.startWithTempMedia(row, false, WHISPER_MODEL_QWEN, authorization = auth) }
                val request = checkNotNull(f.requests.take(f.starts.receive()))
                request.launchIn(this).start()
                assertEquals(WhisperStart.Started, result.await())
                request.result.await()
            }
            val job = f.db.whisper().observe().first().single()
            assertNull(job.trackId)
            assertEquals(key, job.awaitRemoteUrl)
            assertEquals(DownloadStatus.DONE, job.status)
            assertEquals(listOf(true), sent)
            // The job may have to recover after the user replaces the playback queue.
            f.db.queue().clear()
            val resolver = checkNotNull(f.whisper.workContextResolver)
            assertTrue(resolver.resolveForWhisperJob(job).orEmpty().contains("fixture-intro"))
            assertNull(resolver.resolveForWhisperJob(job.copy(awaitRemoteUrl = "asmr:42:key:sample")))
        }
    }

    private inner class Fixture(
        http: OkHttpClient = HttpRoots.shared,
        driveDownloads: Boolean = false,
        temporary: Boolean = false,
    ) : AutoCloseable {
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
        private val translator = TranslateCenter(isolated, db, credentials, subtitles, requests, recovery, http = http)
        val audioStarts = Channel<Long>(Channel.UNLIMITED)
        private val downloads = DownloadCenter(
            isolated, db, asmr, dlsite, bili,
            YouTubeClient({ null }, { _, _, _ -> error("unexpected YouTube request") }),
            LibraryRepository(isolated, db, bili, asmr, dlsite), subtitles,
            startService = { _, id -> driveDownloads && audioStarts.trySend(id).isSuccess },
        )
        val whisper = WhisperCenter(
            isolated, db, credentials, downloads, translator, subtitles, emptyMap(), requests, recovery, http = http,
            workContextResolver = if (temporary) WorkContextResolver(db, DlsiteClient(credentials, http)) else null,
            tempMedia = if (!temporary) null else TempMediaStore(app.cacheDir, { TEMP_MEDIA_MAX_BYTES }, {}, {}) {
                _, part, _, _ -> writeSample(part)
            },
        )

        override fun close() {
            runBlocking {
                withContext(NonCancellable) {
                    // Stop Room collectors before closing their in-memory database.
                    whisper.scope.coroutineContext[Job]?.cancelAndJoin()
                    starts.close()
                    audioStarts.close()
                    downloads.close()
                    translator.close()
                    db.close()
                }
            }
            isolated.cleanup()
        }
    }
}
