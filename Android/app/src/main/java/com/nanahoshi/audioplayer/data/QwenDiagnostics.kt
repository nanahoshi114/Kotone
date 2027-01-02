package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.playback.writeTextAtomically
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.text.resIdOrNull
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class QwenPhase {
    CONFIG, PREPARE, SPLIT, CHECKPOINT, REQUEST, RESPONSE, VALIDATE, MERGE, PUBLISH,
    POLICY, UPLOAD, SUBMIT, POLL, FETCH,
}

internal enum class QwenReason {
    INVALID_BASE, MISSING_KEY, AUTH, ENDPOINT_CHANGED, MISSING_AUDIO, SIZE_LIMIT, RESUME_MISMATCH,
    CHECKPOINT_WRITE, CHUNK_BOUNDARY, CHUNK_MISMATCH, CHUNK_COUNT, HTTP, TIMEOUT, CONNECTION, IO,
    REMOTE_FAILED, FILE_RESPONSE, MISSING_TASK_ID, UNKNOWN_STATUS, MISSING_RESULT, INVALID_RESULT_URL,
    NO_TIMING, BAD_JSON, STREAM_ERROR, PROVIDER_ERROR,
    INVALID_CHOICES, DATA_AFTER_STOP, OUTPUT_LIMIT, MISSING_STOP, ABNORMAL_FINISH,
    ASR_STRUCTURE, ASR_UNFINISHED, ASR_EMPTY, ASR_TRANSCRIPT_MISMATCH,
    AUDIO_FORMAT, AUDIO_DECODE, VOICE_DETECTION, INVALID_CUE, UNEXPECTED,
}

// Structured cause only. Do not wrap the original exception or server-supplied messages.
internal class QwenRejection(
    val reason: QwenReason,
    val cue: CueIssue? = null,
    val http: Int? = null,
) : Exception(null, null, false, false)

internal fun qwenReject(
    reason: QwenReason,
    res: Int = R.string.qwen_chunk_invalid,
    cue: CueIssue? = null,
    http: Int? = null,
): Nothing = throw WhisperException(TextRef.Res(res), QwenRejection(reason, cue, http))

internal fun rejectCue(issue: CueIssue): Nothing = qwenReject(
    QwenReason.INVALID_CUE,
    if (issue.reason == CueProblem.MISSING_TRANSLATION) R.string.whisper_error_missing_translation
    else R.string.qwen_chunk_invalid,
    cue = issue,
)

internal fun qwenTransportReason(error: Exception): QwenReason = when (error) {
    is InterruptedIOException -> QwenReason.TIMEOUT
    is IOException -> QwenReason.CONNECTION
    else -> QwenReason.UNEXPECTED
}

private fun classify(error: Exception): QwenReason {
    if (error is IOException) return QwenReason.IO
    if (error !is WhisperException) return QwenReason.UNEXPECTED
    if (error.remoteJobEnded) return QwenReason.REMOTE_FAILED
    return when (error.userText.resIdOrNull()) {
        R.string.whisper_error_invalid_base -> QwenReason.INVALID_BASE
        R.string.whisper_error_missing_key -> QwenReason.MISSING_KEY
        R.string.whisper_error_auth_failed -> QwenReason.AUTH
        R.string.whisper_error_endpoint_changed -> QwenReason.ENDPOINT_CHANGED
        R.string.whisper_audio_missing_download -> QwenReason.MISSING_AUDIO
        R.string.whisper_error_unsupported_audio_format -> QwenReason.AUDIO_FORMAT
        R.string.whisper_error_audio_decode -> QwenReason.AUDIO_DECODE
        R.string.whisper_error_voice_detection -> QwenReason.VOICE_DETECTION
        R.string.qwen_chunk_limit, R.string.whisper_error_model_size, R.string.whisper_error_too_large -> QwenReason.SIZE_LIMIT
        R.string.qwen_resume_mismatch -> QwenReason.RESUME_MISMATCH
        R.string.qwen_resume_storage -> QwenReason.CHECKPOINT_WRITE
        R.string.whisper_error_timeout -> QwenReason.TIMEOUT
        R.string.whisper_error_connection -> QwenReason.CONNECTION
        R.string.whisper_error_no_timing -> QwenReason.NO_TIMING
        R.string.whisper_error_failed, R.string.qwen_failed -> QwenReason.FILE_RESPONSE
        else -> QwenReason.UNEXPECTED
    }
}

internal enum class QwenFinish { STOP, LENGTH, CONTENT_FILTER, OTHER }

/** One instance per running attempt, never shared between jobs or kept with the resume state. */
internal class QwenDiagnostics {
    var phase = QwenPhase.CONFIG
    var route: QwenRoute? = null
    var bilingual: Boolean? = null
    var thinking: QwenOmniThinking? = null
    var completed = 0
        private set
    private var chunk: Chunk? = null
    private data class Chunk(val number: Int, val start: Long, val end: Long)
    var http: Int? = null
    var streaming: Boolean? = null
    var events = 0
    var finish: QwenFinish? = null
    var contentChars: Int? = null

    fun beginChunk(input: GeminiAudioChunk) {
        phase = QwenPhase.CHECKPOINT
        chunk = Chunk(input.index + 1, input.startMs, input.endMs)
    }

    fun completeChunk() {
        completed++
        phase = QwenPhase.SPLIT
        chunk = null
        http = null
        streaming = null
        events = 0
        finish = null
        contentChars = null
    }

    // Only local numeric values, typed codes and exact legacy model IDs can reach disk.
    fun record(jobId: Long, error: Exception) = buildJsonObject {
        val rejection = error.cause as? QwenRejection
        val issue = rejection?.cue
        put("atMs", System.currentTimeMillis())
        put("jobId", jobId)
        val protocol = route?.protocol
        protocol?.let { put("protocol", it.name) }
        route?.model?.takeIf { qwenProtocol(it) != null }?.let { put("model", it) }
        val reason = rejection?.reason ?: classify(error)
        put("phase", if (reason == QwenReason.CHECKPOINT_WRITE) QwenPhase.CHECKPOINT.name else phase.name)
        put("reason", issue?.reason?.name ?: reason.name)
        bilingual?.let { put("bilingual", it) }
        thinking?.enabled?.let { put("thinking", it) }
        thinking?.effort?.takeIf { it in setOf("low", "medium", "high", "xhigh") }?.let { put("effort", it) }
        if (protocol == AudioProtocol.OMNI || protocol == AudioProtocol.SHORT) put("completed", completed)
        chunk?.let {
            put("chunk", it.number)
            put("startMs", it.start)
            put("endMs", it.end)
            put("durationMs", it.end - it.start)
        }
        (rejection?.http ?: http)?.let { put("http", it) }
        streaming?.let { put("stream", it) }
        if (events > 0) put("events", events)
        finish?.let { put("finish", it.name) }
        contentChars?.let { put("contentChars", it) }
        issue?.repeats?.let { put("repeats", it) }
        issue?.number?.let { put("cue", it) }
        issue?.word?.let { put("word", it) }
        issue?.startMs?.let { put("cueStartMs", it) }
        issue?.endMs?.let { end ->
            put("cueEndMs", end)
            chunk?.let {
                val duration = it.end - it.start
                if (end > duration) put("overByMs", end - duration)
            }
        }
        issue?.previousStartMs?.let { put("previousStartMs", it) }
    }
}

internal object QwenFailureLog {
    const val PATH = "qwen-diagnostics/failures.jsonl"
    const val LIMIT = 64

    // The job has already failed. A full disk must not replace its error or change retry behavior.
    @Synchronized
    fun append(noBackup: File, id: Long, diagnostics: QwenDiagnostics, error: Exception) {
        if (error is CancellationException) return
        try {
            val file = File(noBackup, PATH)
            val records = if (file.isFile && file.length() <= 128 * 1024) {
                file.readLines().takeLast(LIMIT - 1)
            } else emptyList()
            val latest = diagnostics.record(id, error).toString()
            file.writeTextAtomically((records + latest).joinToString("\n", postfix = "\n"))
        } catch (_: Exception) {
            // Best effort only. Never log the exception, its cause or the path.
        }
    }
}
