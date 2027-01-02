package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.text.TextRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class QwenFileTranscriber(
    private val calls: InflightCalls,
    root: OkHttpClient = HttpRoots.shared,
) {
    private val http = root.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .eventListenerFactory(ProgressNetworkEvents.factory)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.MINUTES)
        .writeTimeout(30, TimeUnit.MINUTES)
        .build()

    suspend fun transcribe(
        file: File?,
        base: String,
        ticket: InflightCalls.Ticket,
        token: String,
        remoteId: String?,
        submittedAt: Long?,
        model: String = QWEN_FILE_MODEL,
        route: QwenRoute = QwenRoute(base, model),
        diagnostics: QwenDiagnostics = QwenDiagnostics(),
        maxFileBytes: Long = RuleBook.bundled.fileLimit(model),
        onSubmitted: suspend (String, Long) -> Unit,
    ): List<WhisperCue> {
        if (qwenRoute(route.endpoint) != route || route.protocol != AudioProtocol.FILE ||
            base != route.base || model != route.model || !token.isValidHttpHeaderValue()
        ) throw WhisperException(TextRef.Res(R.string.whisper_error_invalid_base))
        val origin = qwenHttpOrigin(base)?.toHttpUrlOrNull() ?: throw WhisperException(TextRef.Res(R.string.whisper_error_invalid_base))
        val taskId = remoteId ?: run {
            if (file == null) throw WhisperException(TextRef.Res(R.string.whisper_audio_missing_download))
            if (file.length() > minOf(maxFileBytes, QWEN_TEMP_BYTES)) {
                qwenFail(if (maxFileBytes < QWEN_TEMP_BYTES) R.string.whisper_error_model_size else R.string.whisper_error_too_large)
            }
            ticket.progress?.phase(ProgressPhase.UPLOAD_POLICY)
            diagnostics.phase = QwenPhase.POLICY
            val policy = policy(origin, ticket, token, model)
            diagnostics.phase = QwenPhase.UPLOAD
            val key = upload(policy, file, ticket)
            diagnostics.phase = QwenPhase.SUBMIT
            ticket.progress?.phase(ProgressPhase.SUBMITTING)
            submit(origin, "oss://$key", ticket, token, model).also { id ->
                onSubmitted(id, System.currentTimeMillis())
            }
        }
        if (remoteId != null) ticket.progress?.phase(ProgressPhase.RESTORING_REMOTE)
        diagnostics.phase = QwenPhase.POLL
        val now = System.currentTimeMillis()
        val remaining = QWEN_POLL_TIMEOUT_MS - (now - (submittedAt ?: now)).coerceAtLeast(0L)
        val resultUrl = if (remaining > 0) {
            withTimeoutOrNull(remaining) { poll(origin, taskId, ticket, token, singleQuery = false) }
        } else {
            withTimeoutOrNull(15_000L) { poll(origin, taskId, ticket, token, singleQuery = true) }
        } ?: throw WhisperException(TextRef.Res(R.string.whisper_error_timeout))
        ticket.progress?.phase(ProgressPhase.FETCHING_RESULT)
        diagnostics.phase = QwenPhase.FETCH
        val payload = download(resultUrl, ticket)
        diagnostics.phase = QwenPhase.VALIDATE
        return cuesFromQwenPayload(payload)
    }

    private suspend fun policy(origin: HttpUrl, ticket: InflightCalls.Ticket, token: String, model: String): JsonObject {
        val url = origin.newBuilder()
            .addPathSegment("api")
            .addPathSegment("v1")
            .addPathSegment("uploads")
            .addQueryParameter("action", "getPolicy")
            .addQueryParameter("model", model)
            .build()
        val json = get(url, ticket, token)
        return json.jsonObject("data") ?: throw WhisperException(TextRef.Res(R.string.whisper_error_failed))
    }

    private fun upload(policy: JsonObject, file: File, ticket: InflightCalls.Ticket): String {
        val host = policy.jsonStringOrEmpty("upload_host").toHttpUrlOrNull() ?: throw WhisperException(TextRef.Res(R.string.whisper_error_failed))
        if (!host.isHttps) qwenFail(R.string.qwen_failed)
        val dir = policy.jsonStringOrEmpty("upload_dir").trim().trim('/')
        if (dir.isEmpty()) throw WhisperException(TextRef.Res(R.string.whisper_error_failed))
        val header = file.inputStream().use { input ->
            val buffer = ByteArray(16)
            val count = input.read(buffer)
            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
        }
        val name = audioUploadName(file.name, header).replace("/", "_")
        val key = "$dir/$name"
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("OSSAccessKeyId", policy.jsonStringOrEmpty("oss_access_key_id"))
            .addFormDataPart("Signature", policy.jsonStringOrEmpty("signature"))
            .addFormDataPart("policy", policy.jsonStringOrEmpty("policy"))
            .addFormDataPart("x-oss-object-acl", policy.jsonStringOrEmpty("x_oss_object_acl"))
            .addFormDataPart("x-oss-forbid-overwrite", policy.jsonStringOrEmpty("x_oss_forbid_overwrite"))
            .addFormDataPart("key", key)
            .addFormDataPart("success_action_status", "200")
            .addFormDataPart("file", name, file.asRequestBody(AUDIO.toMediaType()).withUploadProgress(ticket.progress))
            .build()
        execute(Request.Builder().url(host).post(body), ticket, authorize = false) { response ->
            if (!response.isSuccessful) qwenReject(QwenReason.HTTP, R.string.whisper_error_failed, http = response.code)
        }
        return key
    }

    private fun submit(origin: HttpUrl, ossUrl: String, ticket: InflightCalls.Ticket, token: String, model: String): String {
        val url = origin.newBuilder()
            .addPathSegment("api")
            .addPathSegment("v1")
            .addPathSegment("services")
            .addPathSegment("audio")
            .addPathSegment("asr")
            .addPathSegment("transcription")
            .build()
        val payload = buildJsonObject {
            put("model", model)
            putJsonObject("input") {
                putJsonArray("file_urls") { add(JsonPrimitive(ossUrl)) }
            }
            putJsonObject("parameters") {
                putJsonArray("language_hints") { add(JsonPrimitive("ja")) }
            }
        }.toString()
        val json = execute(
            Request.Builder()
                .url(url)
                .header("Content-Type", "application/json")
                .header("X-DashScope-Async", "enable")
                .header("X-DashScope-OssResourceResolve", "enable")
                // A 503 with Retry-After: 0 can replay a POST even when connection retries are off.
                .post(payload.toRequestBody(JSON.toMediaType()).asOneShot()),
            ticket,
            authorize = true,
            token = token,
        ) { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) rejectApiStatus(response.code)
            parseObject(text)
        }
        val output = json.jsonObject("output") ?: qwenFail(R.string.qwen_failed)
        val id = output.jsonStringOrEmpty("task_id")
        if (id.isBlank()) qwenReject(QwenReason.MISSING_TASK_ID, R.string.whisper_error_failed)
        return id
    }

    private suspend fun poll(
        origin: HttpUrl, taskId: String, ticket: InflightCalls.Ticket, token: String, singleQuery: Boolean,
    ): String? {
        val url = origin.newBuilder()
            .addPathSegment("api")
            .addPathSegment("v1")
            .addPathSegment("tasks")
            .addPathSegment(taskId)
            .build()
        while (true) {
            val json = get(url, ticket, token)
            val output = json.jsonObject("output") ?: qwenFail(R.string.qwen_failed)
            val status = output.jsonStringOrEmpty("task_status")
            ticket.progress?.phase(when (status) {
                "PENDING" -> ProgressPhase.REMOTE_PENDING
                "RUNNING" -> ProgressPhase.REMOTE_RUNNING
                "UNKNOWN" -> ProgressPhase.REMOTE_UNKNOWN
                "SUCCEEDED" -> ProgressPhase.FETCHING_RESULT
                "FAILED" -> ProgressPhase.REMOTE_FAILED
                else -> ProgressPhase.REMOTE_UNKNOWN
            })
            when (status) {
                "PENDING", "RUNNING", "UNKNOWN" -> {
                    if (singleQuery) return null
                    delay(2_000)
                }
                "FAILED" -> fileTaskFailed()
                "SUCCEEDED" -> {
                    val result = (output.jsonArray("results")?.getOrNull(0) as? JsonObject)
                        ?: qwenReject(QwenReason.MISSING_RESULT, R.string.whisper_error_failed)
                    if (result.jsonString("subtask_status") == "FAILED") fileTaskFailed()
                    return result.jsonString("transcription_url")?.takeIf { it.isNotBlank() }
                        ?: qwenReject(QwenReason.INVALID_RESULT_URL, R.string.whisper_error_failed)
                }
                else -> qwenReject(QwenReason.UNKNOWN_STATUS, R.string.qwen_failed)
            }
        }
    }

    private fun fileTaskFailed(): Nothing =
        throw WhisperException(TextRef.Res(R.string.qwen_failed), remoteJobEnded = true)

    private fun download(url: String, ticket: InflightCalls.Ticket): String {
        val parsed = url.toHttpUrlOrNull() ?: qwenReject(QwenReason.INVALID_RESULT_URL, R.string.whisper_error_failed)
        if (!parsed.isHttps) qwenReject(QwenReason.INVALID_RESULT_URL, R.string.qwen_failed)
        return execute(Request.Builder().url(parsed).get(), ticket, authorize = false) { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) qwenReject(QwenReason.HTTP, R.string.whisper_error_failed, http = response.code)
            text
        }
    }

    private suspend fun get(url: HttpUrl, ticket: InflightCalls.Ticket, token: String): JsonObject {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        val call = http.newCall(request)
        if (!calls.begin(ticket, call)) throw CancellationException()
        try {
            return call.withResponse { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) rejectApiStatus(response.code)
                parseObject(text)
            }
        } catch (error: IOException) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            qwenReject(qwenTransportReason(error), R.string.whisper_error_connection)
        } finally {
            calls.end(ticket, call)
        }
    }

    private fun <T> execute(
        builder: Request.Builder,
        ticket: InflightCalls.Ticket,
        authorize: Boolean,
        token: String? = null,
        read: (Response) -> T,
    ): T {
        if (authorize) {
            if (token.isNullOrBlank()) throw WhisperException(TextRef.Res(R.string.whisper_error_missing_key))
            builder.header("Authorization", "Bearer $token")
        }
        val call = http.newCall(builder.taskProgress(ticket.progress, false).build())
        if (!calls.begin(ticket, call)) throw CancellationException()
        try {
            return call.execute().use(read)
        } catch (error: WhisperException) {
            throw error
        } catch (error: IOException) {
            if (call.isCanceled()) throw CancellationException()
            qwenReject(qwenTransportReason(error), R.string.whisper_error_connection)
        } finally {
            calls.end(ticket, call)
        }
    }

    private fun rejectApiStatus(code: Int): Nothing {
        if (code == 401 || code == 403) qwenReject(QwenReason.AUTH, R.string.whisper_error_auth_failed, http = code)
        qwenReject(QwenReason.HTTP, R.string.qwen_failed, http = code)
    }

    private fun parseObject(text: String): JsonObject =
        parseJsonObjectOrNull(text) ?: qwenReject(QwenReason.BAD_JSON, R.string.whisper_error_failed)

    private companion object {
        const val AUDIO = "application/octet-stream"
        const val JSON = "application/json"
    }
}
