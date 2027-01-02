package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.text.TextRef
import java.io.BufferedReader
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import okio.buffer
import okio.source

internal fun qwenFail(res: Int = R.string.qwen_chunk_invalid): Nothing =
    throw WhisperException(TextRef.Res(res))

private val unsafeContext = Regex(
    """(?i)(?:[a-z][a-z0-9+.-]*://|www\.|(?:^|[\s:：=（(])(?:[a-z]:)?[/\\]|sk-|bearer\s|api[_ -]?key|cookie|token\s*[:=])\S*""",
)
private val sensitiveResult = Regex(
    """(?i)(?:[a-z][a-z0-9+.-]*://|(?:^|\s)(?:sk-[a-z0-9_-]{12,}|bearer\s+\S+)|(?:api[_ -]?key|token|cookie)\s*[:=]\s*\S+)""",
)

internal fun GeminiCueItem.hasPrivateReference(): Boolean =
    sensitiveResult.containsMatchIn(text) || sensitiveResult.containsMatchIn(translation.orEmpty())

private val credits = Regex("""(?i)(?:声优|声優|出演|キャスト|\bCV\b|スタッフ|イラスト|シナリオ)\s*[:：／/ ]""")

internal fun safeWorkBackground(raw: String?): String? = raw.orEmpty().lineSequence()
    .filterNot { credits.containsMatchIn(it) || unsafeContext.containsMatchIn(it) }
    .joinToString("\n").trim().ifBlank { null }

private fun String.prefix(limit: Int) = take(limit).dropLastWhile { it.isHighSurrogate() }

/** One user/assistant pair including the reply is limited to 400 characters. */
internal fun qwenAsrContext(work: String?, previous: List<GeminiCueItem>): String? {
    val recent = previous.takeLast(4).joinToString(" ") { it.text.trim() }
        .replace(unsafeContext, "").takeLast(150).dropWhile { it.isLowSurrogate() }.trim()
    val tail = if (recent.isBlank()) "" else "直前の台詞：$recent"
    val background = safeWorkBackground(work).orEmpty().lines().joinToString("\n") { line ->
        when {
            line.startsWith("作品标题：") -> line.prefix(64)
            line.startsWith("当前音轨：") -> line.prefix(64)
            line.startsWith("标签：") -> line.prefix(52)
            else -> line
        }
    }.prefix(396 - tail.length).trim()
    return listOf(background, tail).filter(String::isNotBlank).joinToString("\n").ifBlank { null }
}

/** The effective wire settings, never the last UI selection on an unrelated model. */
@Serializable
internal data class QwenOmniThinking(val enabled: Boolean? = null, val effort: String? = null) {
    companion object {
        // Pre-control checkpoints omitted both fields. Keep their original provider defaults.
        fun legacy(model: String?) = RuleBook.bundled.legacy.thinking[model] ?: QwenOmniThinking()

        fun resolve(
            model: String, controls: ModelControls, checked: Boolean?, saved: String?,
            rules: RuleBook = RuleBook.bundled,
        ): QwenOmniThinking {
            val defaults = rules.defaults(ModelService.QWEN)
            val profile = rules[ModelService.QWEN, model]?.controls
            val enabled = when (controls.thinking) {
                ThinkingMode.NONE, ThinkingMode.AUTO -> return QwenOmniThinking()
                ThinkingMode.ALWAYS -> null // Never send an enable/disable directive.
                ThinkingMode.SWITCH -> checked ?: controls.defaultThinking ?: profile?.defaultThinking ?: defaults.thinking
            }
            val level = if (enabled == false || controls.efforts.isEmpty()) null
                else controls.effortOrDefault(TranslatePlatform.QWEN, saved, defaults.effort)
            return QwenOmniThinking(enabled, level)
        }
    }
}

internal fun qwenPayload(
    model: String,
    dataUri: String,
    durationMs: Long,
    bilingual: Boolean,
    work: String?,
    previous: List<GeminiCueItem>,
    protocol: AudioProtocol? = qwenProtocol(model),
    thinking: QwenOmniThinking = QwenOmniThinking(),
    contextAsr: Boolean = RuleBook.bundled[ModelService.QWEN, model]?.contextAsr == true,
    jsonObject: Boolean = RuleBook.bundled[ModelService.QWEN, model]?.controls?.jsonObject == true,
): JsonObject = buildJsonObject {
    put("model", model)
    when (protocol) {
        AudioProtocol.SHORT -> {
            require(!bilingual)
            putJsonObject("input") {
                putJsonArray("messages") {
                    val reference = if (contextAsr) qwenAsrContext(work, previous) else null
                    if (reference != null) {
                        addJsonObject {
                            put("role", "user")
                            putJsonArray("content") {
                                addJsonObject { put("type", "input_text"); put("text", reference) }
                            }
                        }
                        addJsonObject {
                            put("role", "assistant")
                            putJsonArray("content") {
                                addJsonObject { put("type", "text"); put("text", "はい。") }
                            }
                        }
                    }
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("content") {
                            addJsonObject {
                                put("type", "input_audio")
                                putJsonObject("input_audio") { put("data", dataUri) }
                            }
                        }
                    }
                }
            }
            putJsonObject("parameters") {
                put("format", "wav")
                put("sample_rate", "16000")
                putJsonArray("language_hints") { add("ja") }
            }
        }
        AudioProtocol.OMNI -> {
            thinking.enabled?.let { put("enable_thinking", it) }
            thinking.effort?.let { put("reasoning_effort", it) }
            if (jsonObject) putJsonObject("response_format") { put("type", "json_object") }
            put("stream", true)
            putJsonArray("modalities") { add("text") }
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject {
                            put("type", "text")
                            val formatHint = if (bilingual) {
                                "\n严格返回合法 JSON 对象，禁止输出说明文字或 Markdown 代码块；格式示例：{\"cues\":[{\"start\":\"00:01.200\",\"end\":\"00:03.500\",\"japanese\":\"...\",\"chinese\":\"...\"}]}。译文引号统一使用「」，字符串内若出现半角双引号 \" 必须转义为 \\\"，禁止出现未转义换行。"
                            } else {
                                "\n严格返回合法 JSON 对象，禁止输出说明文字或 Markdown 代码块；格式示例：{\"cues\":[{\"start\":\"00:01.200\",\"end\":\"00:03.500\",\"text\":\"...\"}]}。字符串内若出现半角双引号 \" 必须转义为 \\\"，禁止出现未转义换行。"
                            }
                            put("text", buildGeminiSystemInstruction(bilingual, !work.isNullOrBlank()) + "\n" +
                                buildGeminiChunkPrompt(durationMs, bilingual, work, previous) + formatHint)
                        }
                        addJsonObject {
                            put("type", "input_audio")
                            putJsonObject("input_audio") { put("data", dataUri); put("format", "wav") }
                        }
                    }
                }
            }
        }
        else -> error("Unsupported audio protocol")
    }
}

internal const val QWEN_REQUEST_CEILING = 10_000_000L

internal fun fitsQwenRequest(
    durationMs: Long, fileBytes: Long, envelopeBytes: Long, maxMs: Long, maxBytes: Long = QWEN_REQUEST_CEILING,
): Boolean = maxBytes in 1..QWEN_REQUEST_CEILING && durationMs in 1..maxMs &&
    fileBytes in 1..maxBytes && envelopeBytes in 1..maxBytes && (fileBytes + 2) / 3 * 4 + envelopeBytes <= maxBytes

/** Stream 3-byte-aligned blocks instead of retaining PCM, Base64 and JSON copies at the same time. */
internal fun qwenRequestBody(
    chunk: GeminiAudioChunk,
    maxMs: Long,
    maxBytes: Long = QWEN_REQUEST_CEILING,
    payload: (String) -> JsonObject,
): RequestBody {
    val marker = UUID.randomUUID().toString()
    val envelope = payload("data:audio/wav;base64,$marker").toString()
    val prefix = envelope.substringBefore(marker).toByteArray()
    val suffix = envelope.substringAfter(marker).toByteArray()
    val bytes = chunk.file.length()
    val overhead = prefix.size.toLong() + suffix.size
    val duration = chunk.endMs - chunk.startMs
    if (!fitsQwenRequest(duration, bytes, overhead, maxMs, maxBytes) ||
        bytes <= 44 || (bytes - 44) > 32L * maxMs || chunk.file.extension != "wav"
    ) qwenFail(R.string.qwen_chunk_limit)
    return object : RequestBody() {
        override fun contentType() = "application/json".toMediaType()
        override fun isOneShot() = true
        override fun contentLength() = overhead + (bytes + 2) / 3 * 4
        override fun writeTo(sink: BufferedSink) {
            sink.write(prefix)
            chunk.file.source().buffer().use { source ->
                var remaining = bytes
                while (remaining > 0) {
                    val n = minOf(remaining, 3L * 16_384)
                    sink.writeUtf8(source.readByteString(n).base64())
                    remaining -= n
                }
                if (!source.exhausted()) throw IOException()
            }
            sink.write(suffix)
        }
    }
}

private fun qwenEvents(
    reader: BufferedReader, stream: Boolean, diagnostics: QwenDiagnostics, accept: (JsonObject) -> Unit,
) {
    diagnostics.phase = QwenPhase.RESPONSE
    diagnostics.streaming = stream
    fun parse(raw: String) {
        diagnostics.events++
        accept(parseJsonObjectOrNull(raw) ?: qwenReject(QwenReason.BAD_JSON))
    }
    if (!stream) {
        parse(reader.readText())
        return
    }
    val data = StringBuilder()
    fun emit() {
        if (data.isEmpty()) return
        val event = data.toString().trim()
        data.clear()
        if (event != "[DONE]") parse(event)
    }
    reader.forEachLine { line ->
        when {
            line.isBlank() -> emit()
            line.startsWith("event:") && line.substringAfter(':').trim() == "error" -> qwenReject(QwenReason.STREAM_ERROR)
            line.startsWith("data:") -> data.appendLine(line.substringAfter(':').trimStart())
        }
    }
    emit()
}

private fun JsonObject.timed(duration: Long, number: Int, word: Int? = null): WhisperCue {
    val start = jsonLong("begin_time") ?: rejectCue(CueIssue(CueProblem.INVALID_START, number, word = word))
    val end = jsonLong("end_time") ?: rejectCue(CueIssue(CueProblem.INVALID_END, number, start, word = word))
    val text = jsonString("text")?.trim() ?: rejectCue(CueIssue(CueProblem.MISSING_TEXT, number, word = word))
    if (word != null && start == end && start in 0..duration) return WhisperCue(start, end, text)
    val reason = when {
        start < 0 -> CueProblem.NEGATIVE_START
        start >= duration -> CueProblem.INVALID_START
        end <= start -> CueProblem.EMPTY_INTERVAL
        end > duration + 100 -> CueProblem.END_AFTER_CHUNK
        else -> null
    }
    if (reason != null) rejectCue(CueIssue(reason, number, start, end, word = word))
    return WhisperCue(start, minOf(end, duration), text)
}

// A point word has text but no display interval. Attach it to the preceding word,
// or the first timed word for a leading run. No timed words => use the whole sentence.
private fun List<WhisperCue>.mergePointWords(): List<WhisperCue> {
    if (none { it.startMs == it.endMs }) return this
    val result = mutableListOf<WhisperCue>()
    val text = StringBuilder()
    var anchor: WhisperCue? = null
    for (word in this) {
        if (word.endMs > word.startMs) {
            anchor?.let {
                result += it.copy(text = text.toString())
                text.clear()
            }
            anchor = word
        }
        text.append(word.text)
    }
    anchor?.let { result += it.copy(text = text.toString()) }
    return result
}

private fun JsonObject.sentenceCues(duration: Long, number: Int): List<GeminiCueItem> {
    val sentence = timed(duration, number)
    val pieces = jsonArray("words").orEmpty().mapIndexed { index, word ->
        val item = word as? JsonObject ?: rejectCue(CueIssue(CueProblem.INVALID_CUE, number, word = index + 1))
        val cue = item.timed(duration, number, word = index + 1)
        cue.copy(text = cue.text + item.jsonStringOrEmpty("punctuation"))
    }
    // Word timestamps are preferable, but a provider may omit words or revise only the sentence text.
    val grouped = if (pieces.isNotEmpty() && pieces.zipWithNext().all { (a, b) -> a.startMs <= b.startMs }) {
        groupQwen3TimedPieces(pieces.mergePointWords(), sentence.text)
    } else emptyList()
    fun letters(s: String) = s.filter(Char::isLetterOrDigit)
    val combined = grouped.joinToString("") { it.text }
    // Merging a point word can hide a punctuation boundary inside a single token.
    // Formatting then falls back to the raw tokens, even if the sentence had punctuation.
    val checkFormatting = pieces.any { it.startMs == it.endMs } &&
        sentence.text.any { !it.isLetterOrDigit() && !it.isWhitespace() }
    val reliable = grouped.isNotEmpty() && if (checkFormatting) {
        combined.filterNot(Char::isWhitespace) == sentence.text.filterNot(Char::isWhitespace)
    } else letters(combined) == letters(sentence.text)
    return (if (reliable) grouped else listOf(sentence)).map { GeminiCueItem(it.startMs, it.endMs, it.text) }
}

internal fun parseQwenAsr(
    reader: BufferedReader, stream: Boolean, duration: Long, model: String = QWEN_CONTEXT_ASR,
    diagnostics: QwenDiagnostics = QwenDiagnostics(),
    timestampMode: TimestampMode = RuleBook.bundled[ModelService.QWEN, model]?.timestampMode ?: TimestampMode.SENTENCE,
): List<GeminiCueItem> {
    val sentences = sortedMapOf<Long, JsonObject>()
    var transcript: String? = null
    var explicitSilence = false
    val pendingStarts = mutableSetOf<Long>()
    qwenEvents(reader, stream, diagnostics) { root ->
        if ("error" in root || !root.jsonString("code").isNullOrEmpty()) qwenReject(QwenReason.PROVIDER_ERROR)
        val output = root.jsonObject("output") ?: root
        val events = output.jsonArray("sentences") ?: output.jsonObject("sentence")?.let { JsonArray(listOf(it)) }
        val text = output.jsonString("text")
        if (!text.isNullOrBlank()) transcript = text
        if (events == null || events.isEmpty()) {
            if (text != null && text.isBlank()) explicitSilence = true
            else if (events == null && "usage" !in root) qwenReject(QwenReason.ASR_STRUCTURE)
        }
        events.orEmpty().forEachIndexed { index, event ->
            val number = index + 1
            var sentence = event as? JsonObject ?: rejectCue(CueIssue(CueProblem.INVALID_CUE, number))
            val words = sentence.jsonArray("words")
            val fixed = !words.isNullOrEmpty() && words.all { (it as? JsonObject)?.jsonBool("fixed") == true }
            // Without diarization 3.1 finalizes word timings independently of sentence_end.
            val wordMode = timestampMode == TimestampMode.FIXED_WORDS && !words.isNullOrEmpty()
            val complete = if (wordMode) fixed else sentence.jsonBool("sentence_end") ?: (!stream || fixed)
            if (!complete) {
                if (!sentence.jsonString("text").isNullOrBlank() || !words.isNullOrEmpty()) {
                    pendingStarts += sentence.jsonLong("begin_time") ?: rejectCue(CueIssue(CueProblem.INVALID_START, number))
                }
                return@forEachIndexed
            }
            if (wordMode && sentence.jsonBool("sentence_end") != true) {
                val end = words?.lastOrNull()?.jsonObject?.jsonLong("end_time")
                    ?: rejectCue(CueIssue(CueProblem.INVALID_END, number, word = words?.size))
                sentence = JsonObject(sentence + ("end_time" to JsonPrimitive(end)))
            }
            val line = sentence.jsonString("text") ?: rejectCue(CueIssue(CueProblem.MISSING_TEXT, number))
            if (line.isBlank()) {
                if (!words.isNullOrEmpty()) rejectCue(CueIssue(CueProblem.MISSING_TEXT, number))
                explicitSilence = true
                return@forEachIndexed
            }
            val range = sentence.timed(duration, number)
            // Qwen 4 can change sentence_id on each cumulative revision. Only replace a fully
            // covered interval at the same origin. Equal dialogue later is independent.
            pendingStarts.remove(range.startMs)
            val old = sentences[range.startMs]
            if (old == null || range.endMs >= old.timed(duration, number).endMs) sentences[range.startMs] = sentence
        }
    }
    diagnostics.phase = QwenPhase.VALIDATE
    if (pendingStarts.isNotEmpty()) qwenReject(QwenReason.ASR_UNFINISHED)
    if (sentences.isEmpty() && explicitSilence && transcript == null) return emptyList()
    if (sentences.isEmpty()) qwenReject(QwenReason.ASR_EMPTY)
    val cues = sentences.values.flatMapIndexed { index, sentence -> sentence.sentenceCues(duration, index + 1) }
    // A final text without the corresponding timed events is not a complete chunk.
    transcript?.let { expected ->
        val actual = cues.joinToString("") { it.text }.filter(Char::isLetterOrDigit)
        if (expected.filter(Char::isLetterOrDigit) != actual) qwenReject(QwenReason.ASR_TRANSCRIPT_MISMATCH)
    }
    return cues
}

internal fun parseQwenOmni(
    reader: BufferedReader, stream: Boolean, duration: Long, bilingual: Boolean,
    diagnostics: QwenDiagnostics = QwenDiagnostics(),
): List<GeminiCueItem> {
    val text = StringBuilder()
    var stopped = false
    qwenEvents(reader, stream, diagnostics) { event ->
        if ("error" in event) qwenReject(QwenReason.PROVIDER_ERROR)
        val choices = event.jsonArray("choices") ?: qwenReject(QwenReason.INVALID_CHOICES)
        if (choices.isEmpty() && "usage" in event) return@qwenEvents
        val choice = choices.singleOrNull() as? JsonObject ?: qwenReject(QwenReason.INVALID_CHOICES)
        if (stopped) qwenReject(QwenReason.DATA_AFTER_STOP)
        val part = choice.jsonObject(if (stream) "delta" else "message")
        text.append(part?.jsonString("content").orEmpty()) // Never include reasoning_content.
        if (text.length > 2_000_000) qwenReject(QwenReason.OUTPUT_LIMIT)
        when (choice.jsonString("finish_reason")) {
            null, "" -> Unit
            "stop" -> {
                stopped = true
                diagnostics.finish = QwenFinish.STOP
            }
            else -> {
                diagnostics.finish = when (choice.jsonString("finish_reason")) {
                    "length" -> QwenFinish.LENGTH
                    "content_filter" -> QwenFinish.CONTENT_FILTER
                    else -> QwenFinish.OTHER
                }
                qwenReject(QwenReason.ABNORMAL_FINISH)
            }
        }
    }
    if (!stopped) qwenReject(QwenReason.MISSING_STOP)
    diagnostics.phase = QwenPhase.VALIDATE
    diagnostics.contentChars = text.length
    val json = extractJsonObject(text.toString()) ?: rejectCue(CueIssue(CueProblem.INVALID_JSON))
    var issue: CueIssue? = null
    val parsed = parseGeminiChunkCues(json, duration, bilingual, strictTiming = true) { issue = it }
    if (parsed is GeminiChunkParse.Success) return parsed.cues
    val fallback = if (parsed == GeminiChunkParse.MissingTranslation) CueProblem.MISSING_TRANSLATION else CueProblem.INVALID_CUE
    rejectCue(issue ?: CueIssue(fallback))
}

internal class QwenAudioProtocol(private val calls: InflightCalls, http: OkHttpClient) {
    private val client = http.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS).writeTimeout(3, TimeUnit.MINUTES)
        .readTimeout(5, TimeUnit.MINUTES).callTimeout(12, TimeUnit.MINUTES).build()

    suspend fun transcribe(
        chunk: GeminiAudioChunk,
        route: QwenRoute,
        identity: QwenRunIdentity,
        background: String?,
        previous: List<GeminiCueItem>,
        ticket: InflightCalls.Ticket,
        token: String,
        diagnostics: QwenDiagnostics = QwenDiagnostics(),
        jsonObject: Boolean = RuleBook.bundled[ModelService.QWEN, route.model]?.controls?.jsonObject == true,
    ): List<GeminiCueItem> {
        diagnostics.phase = QwenPhase.REQUEST
        require(qwenRoute(identity.endpoint) == route)
        val bilingual = identity.bilingual
        if (!token.isValidHttpHeaderValue()) qwenFail(R.string.whisper_error_auth_failed)
        val duration = chunk.endMs - chunk.startMs
        val body = qwenRequestBody(chunk, identity.limits.maxMs, identity.limits.maxRequestBytes) { uri ->
            qwenPayload(route.model, uri, duration, bilingual, background, previous, route.protocol, identity.thinking, route.contextAsr, jsonObject)
        }
        val asr = route.protocol == AudioProtocol.SHORT
        val path = if (asr) "/api/v1/services/aigc/multimodal-generation/generation"
            else "/compatible-mode/v1/chat/completions"
        val request = Request.Builder().url(route.base + path).post(body)
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .apply { if (asr) header("X-DashScope-SSE", "enable") }.build()
        val call = client.newCall(request)
        if (!calls.begin(ticket, call)) throw CancellationException()
        try {
            return call.withResponse { response ->
                diagnostics.http = response.code
                if (response.code == 401 || response.code == 403) qwenFail(R.string.whisper_error_auth_failed)
                if (!response.isSuccessful) qwenReject(QwenReason.HTTP, R.string.qwen_failed)
                val stream = response.header("Content-Type")?.startsWith("text/event-stream", true) == true
                diagnostics.phase = QwenPhase.RESPONSE
                val reader = response.body?.charStream()?.buffered() ?: qwenReject(QwenReason.BAD_JSON)
                if (asr) parseQwenAsr(reader, stream, duration, route.model, diagnostics, identity.timestampMode)
                else parseQwenOmni(reader, stream, duration, bilingual, diagnostics)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: WhisperException) {
            throw failure
        } catch (error: Exception) {
            if (call.isCanceled()) throw CancellationException()
            qwenReject(qwenTransportReason(error), R.string.qwen_failed)
        } finally {
            calls.end(ticket, call)
        }
    }
}
