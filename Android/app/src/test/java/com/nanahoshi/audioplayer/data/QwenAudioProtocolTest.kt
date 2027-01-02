package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.fakeHttpClient
import com.nanahoshi.audioplayer.textHttpReply
import java.io.File
import java.io.StringReader
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QwenAudioProtocolTest {
    @get:Rule val temp = TemporaryFolder()
    private val omni = "qwen3.8-omni-flash"
    private fun reader(value: String) = StringReader(value).buffered()

    @Test fun contextOnlyUsesRelevantJapaneseAndKeepsLastUtterance() {
        val work = "作品标题：" + "x".repeat(300) + "\n当前音轨：track\n标签：tag\n" +
            "声優：person\nhttps://example.invalid/private\n作品简介：" + "文".repeat(400)
        val last = listOf(GeminiCueItem(10, 20, "おはよう", "早安"))
        val context = requireNotNull(qwenAsrContext(work, last))
        assertTrue(context.length + "はい。".length <= 400)
        assertTrue("track" in context && "tag" in context && "作品简介" in context)
        assertTrue(context.endsWith("おはよう"))
        assertFalse("早安" in context || "person" in context || "private" in context)
        assertNull(qwenAsrContext(null, emptyList()))
        assertNull(safeWorkBackground("当前音轨：/private/path\n标签：C:\\media\\path\n作品简介：content://item"))
        assertTrue(GeminiCueItem(0, 1, "https://example.invalid/file").hasPrivateReference())
        assertTrue(GeminiCueItem(0, 1, "はい", "token=fixture").hasPrivateReference())
        assertFalse(qwenAsrContext(work, emptyList())!!.contains("おはよう"))
        assertTrue(qwenAsrContext(null, last)!!.endsWith("おはよう"))
        fun messages(model: String) = qwenPayload(model, "audio", 1000, false, work, last)
            .getValue("input").jsonObject.getValue("messages").jsonArray
        assertEquals(1, messages("qwen-audio-3.1-asr-flash").size)
        val withContext = messages(QWEN_CONTEXT_ASR)
        assertEquals(listOf("user", "assistant", "user"), withContext.map { it.jsonObject.jsonString("role") })
        assertTrue(withContext.first().toString().contains("input_text"))
        assertTrue(withContext.last().toString().contains("input_audio"))
    }

    @Test fun cumulativeAsrEventsRevisionsAndRepeatedSpeechHaveDifferentSemantics() {
        fun event(id: Int, start: Int, end: Int, text: String) =
            """data: {"sentence":{"sentence_id":$id,"begin_time":$start,"end_time":$end,"text":"$text","sentence_end":true},"usage":{"duration":13}}""" + "\n\n"
        val data = event(1, 1440, 2200, "あ") + event(2, 1440, 7920, "あした") +
            event(3, 1440, 11600, "明日ね。") + event(4, 11700, 12000, "明日ね。")
        val cues = parseQwenAsr(reader(data), true, 12800)
        assertEquals(listOf("明日ね。", "明日ね。"), cues.map { it.text })
        assertEquals(listOf(1440L, 11700L), cues.map { it.startMs })
        val nested = """{"output":{"sentence":{"begin_time":0,"end_time":1300,"text":"はい。はい。",
            "words":[{"begin_time":0,"end_time":300,"text":"はい","punctuation":"。"},
            {"begin_time":900,"end_time":1200,"text":"はい","punctuation":"。"}]}}}"""
        assertEquals(listOf(0L, 900L), parseQwenAsr(reader(nested), false, 1500).map { it.startMs })
    }

    @Test fun unfinishedSpeechCannotBeHiddenByADifferentFinalSentence() {
        val partial = """{"begin_time":0,"end_time":300,"text":"あ","sentence_end":false}"""
        val other = """{"begin_time":500,"end_time":900,"text":"い","sentence_end":true}"""
        val revised = """{"begin_time":0,"end_time":400,"text":"あ。","sentence_end":true}"""
        assertThrows(WhisperException::class.java) {
            parseQwenAsr(reader("""{"sentences":[$partial,$other]}"""), false, 1000)
        }
        fun event(s: String) = "data: {\"output\":{\"sentence\":$s}}\n\n"
        val stream = event(partial) + event(other)
        assertThrows(WhisperException::class.java) { parseQwenAsr(reader(stream), true, 1000) }
        assertEquals(listOf("あ。", "い"), parseQwenAsr(reader(stream + event(revised)), true, 1000).map { it.text })
    }

    @Test fun pointWordsKeepTheirTextWithoutCreatingZeroLengthCues() {
        fun word(start: Int, end: Int, text: String, punctuation: String = "") =
            """{"begin_time":$start,"end_time":$end,"text":"$text","punctuation":"$punctuation"}"""
        fun parse(words: List<String>, text: String, end: Int = 35000): List<GeminiCueItem> {
            val s = """{"sentence_end":true,"begin_time":100,"end_time":$end,"text":"$text","words":[${words.joinToString()}]}"""
            return parseQwenAsr(reader("data: {\"output\":{\"sentence\":$s,\"text\":\"$text\"}}\n\n"), true, 196856)
        }
        val words = listOf(
            word(100, 100, "あ"), word(200, 540, "い"), word(21760, 21760, "う", "。"),
            word(28000, 28500, "え"), word(28500, 28500, "お", "！"),
        )
        val cues = parse(words, "あいう。えお！")
        assertEquals(listOf("あいう。", "えお！"), cues.map { it.text })
        assertEquals(listOf(200L, 28000L), cues.map { it.startMs })
        assertTrue(cues.all { it.startMs < it.endMs })
        val point = listOf(word(21760, 21760, "あ"))
        assertEquals(GeminiCueItem(100, 35000, "あ"), parse(point, "あ").single())
        assertThrows(WhisperException::class.java) { parse(point, "あ", end = 100) }
        assertThrows(WhisperException::class.java) { parse(listOf(word(200, 190, "あ")), "あ") }
    }

    @Test fun pointWordFallsBackWhenOnlyTheSentenceHasPunctuation() {
        val sentence = """{"text":"はい、そう。","sentence_end":true,"begin_time":0,"end_time":900,
            "words":[{"text":"はい","begin_time":0,"end_time":400},{"text":"そう","begin_time":400,"end_time":400}]}"""
        val output = """{"text":"はい、そう。","sentence":$sentence}""".replace("\n", "")
        assertEquals(listOf(GeminiCueItem(0, 900, "はい、そう。")),
            parseQwenAsr(reader("data: $output\n\n"), true, 1000))
    }

    @Test fun onlyConfirmedFileFailuresInvalidateTheRemoteJob() = runBlocking {
        for ((output, ended) in listOf(
            """{"task_status":"FAILED"}""" to true,
            """{"task_status":"SUCCEEDED","results":[{"subtask_status":"FAILED"}]}""" to true,
            """{"task_status":"UNKNOWN"}""" to false,
            """{"task_status":"RUNNING"}""" to false,
            """{"task_status":"SUCCEEDED","results":[]}""" to false,
        )) {
            val calls = InflightCalls()
            val http = fakeHttpClient { request ->
                assertEquals("/api/v1/tasks/task", request.url.encodedPath)
                textHttpReply("""{"output":$output}""")
            }
            val failure = runCatching {
                QwenFileTranscriber(calls, http).transcribe(
                    null, QWEN_BEIJING, calls.prepare("resume"), "fixture", "task", 1L,
                ) { _, _ -> error("must not submit") }
            }.exceptionOrNull()
            assertEquals(ended, (failure as WhisperException).remoteJobEnded)
        }
    }

    @Test fun fixed31WordTimingsAreIndependentOfPendingSentence() {
        val input = """data: {"output":{"text":"はい","sentence":{"text":"はい","begin_time":20,"end_time":null,"sentence_end":false,"words":[{"text":"はい","begin_time":20,"end_time":560,"fixed":true}]}}}"""
        val model = "qwen-audio-3.1-asr-flash"
        assertEquals(560L, parseQwenAsr(reader(input), true, 1000, model).single().endMs)
        assertThrows(WhisperException::class.java) { parseQwenAsr(reader(input), true, 1000, QWEN_CONTEXT_ASR) }
        assertThrows(WhisperException::class.java) {
            parseQwenAsr(reader(input.replace("true", "false")), true, 1000, model)
        }
    }

    @Test fun silenceIsNotAProtocolFailureOrTruncation() {
        assertTrue(parseQwenAsr(reader("""{"output":{"text":"","sentences":[]}}"""), false, 1000).isEmpty())
        for (invalid in listOf("{}", """{"text":"話"}""", """{"error":"network"}""", "not json",
            """{"sentence":{"begin_time":0,"sentence_end":false,"text":"話"}}""",
            """{"text":"話です","sentence":{"begin_time":0,"end_time":600,"text":"話"}}""",
            """{"sentence":{"begin_time":900,"end_time":2000,"text":"話"}}""")) {
            assertThrows(WhisperException::class.java) { parseQwenAsr(reader(invalid), false, 1000) }
        }
    }

    @Test fun omniChecksStreamCompletionTimingAndTranslation() {
        fun streams(content: String, end: Boolean = true): String {
            val part = """data: {"choices":[{"delta":{"reasoning_content":"private","content":${JsonPrimitive(content)}}}]}"""
            val stop = """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}"""
            return part + "\n\n" + if (end) stop + "\n\ndata: [DONE]\n\n" else ""
        }
        val value = """{"cues":[{"start":"00:00.100","end":"00:00.900","japanese":"はい","chinese":"好"}]}"""
        assertEquals("好", parseQwenOmni(reader(streams(value)), true, 1000, true).single().translation)
        val mono = value.replace("japanese", "text")
        assertNull(parseQwenOmni(reader(streams(mono)), true, 1000, false).single().translation)
        for (invalid in listOf(streams(value, false), streams(value.replace("好", "")),
            streams(value.replace("00.900", "01.900")), streams(value.replace("00.100", "00.950")))) {
            assertThrows(WhisperException::class.java) { parseQwenOmni(reader(invalid), true, 1000, true) }
        }
    }

    @Test fun requestSizeIncludesWavBase64AndEnvelopeAndWindowAndTail() {
        for (duration in listOf(299_000L, 300_000L, 301_000L)) {
            assertEquals(duration <= 300_000L, fitsQwenRequest(duration, 700_000, 1000, 300_000))
            assertFalse(fitsQwenRequest(duration, 44 + duration * 32, 1000, 300_000))
        }
        assertFalse(fitsQwenRequest(20_000, 7_500_000, 12, 300_000))
        for (model in listOf(QWEN_CONTEXT_ASR, omni, "qwen3-omni-flash")) {
            val limits = QwenChunkLimits.forModel(model, true)
            val max = limits.targetMs + limits.tailMs + limits.windowMs
            assertTrue(fitsQwenRequest(max, 44 + 32 * max, 128_000, limits.maxMs))
        }
    }

    @Test fun onlyOmniSendsSupportedReasoningAndDisabledHasNoEffort() {
        fun body(id: String, checked: Boolean?, saved: String?): JsonObject {
            val controls = requireNotNull(RuleBook.bundled[ModelService.DASHSCOPE, id]).controls
            val thinking = QwenOmniThinking.resolve(id, controls, checked, saved)
            return qwenPayload(id, "audio", 900, qwenProtocol(id) == AudioProtocol.OMNI,
                null, emptyList(), thinking = thinking)
        }
        for (level in listOf("low", "medium", "xhigh")) {
            val on = body(omni, true, level)
            assertEquals(level, on.jsonString("reasoning_effort"))
            assertEquals(true, on.jsonBool("enable_thinking"))
            assertFalse("thinking_budget" in on)
            assertEquals(true, on.jsonBool("stream"))
        }
        assertEquals("xhigh", body(omni, null, null).jsonString("reasoning_effort"))
        assertEquals("xhigh", body(omni, true, "max").jsonString("reasoning_effort"))
        assertEquals(false, body(omni, false, "low").jsonBool("enable_thinking"))
        assertFalse("reasoning_effort" in body(omni, false, "low"))
        val old = "qwen3-omni-flash"
        assertEquals(false, body(old, null, null).jsonBool("enable_thinking"))
        assertEquals(true, body(old, true, "medium").jsonBool("enable_thinking"))
        assertFalse("reasoning_effort" in body(old, true, "medium"))
        for (id in listOf("qwen3.5-omni-plus", "qwen3.5-omni-flash", QWEN_CONTEXT_ASR)) {
            val plain = body(id, true, "low")
            assertFalse("enable_thinking" in plain || "reasoning_effort" in plain)
        }
        assertEquals(QwenOmniThinking(), QwenOmniThinking.resolve(omni, ModelControls(), true, "high"))
        assertEquals(QwenOmniThinking(true, "low"), QwenOmniThinking.resolve(omni,
            ModelControls(ThinkingMode.SWITCH, listOf("low")), null, "xhigh"))
    }

    @Test fun omniJsonObjectModeAndFormatHintMatchSupportedModels() {
        for (id in listOf(omni, "qwen3.5-omni-plus", "qwen3.5-omni-plus-2026-03-15")) {
            val enabled = qwenPayload(id, "audio", 900, true, null, emptyList(),
                protocol = AudioProtocol.OMNI,
                thinking = if (id == omni) QwenOmniThinking(true, "low") else QwenOmniThinking())
            assertEquals("json_object", enabled.jsonObject("response_format")?.jsonString("type"))
            if (id == omni) {
                val off = qwenPayload(id, "audio", 900, true, null, emptyList(),
                    protocol = AudioProtocol.OMNI, thinking = QwenOmniThinking(false))
                assertEquals("json_object", off.jsonObject("response_format")?.jsonString("type"))
                val vetoed = qwenPayload(id, "audio", 900, true, null, emptyList(),
                    protocol = AudioProtocol.OMNI, jsonObject = false)
                assertFalse("response_format" in vetoed)
            }
        }
        for (id in listOf("qwen3-omni-flash", "qwen3.5-omni-flash", "qwen3.5-omni-flash-2026-03-15", QWEN_CONTEXT_ASR)) {
            val protocol = RuleBook.bundled[ModelService.QWEN, id]!!.audio
            val payload = qwenPayload(id, "audio", 900, protocol == AudioProtocol.OMNI, null, emptyList(), protocol = protocol)
            assertFalse("response_format" in payload)
        }
        fun promptText(bilingual: Boolean) = qwenPayload(omni, "audio", 900, bilingual, null, emptyList())
            .jsonArray("messages")!!.single().jsonObject
            .jsonArray("content")!!.first().jsonObject.jsonString("text")!!
        val bi = promptText(true)
        assertTrue("JSON" in bi && "\"japanese\"" in bi && "\"chinese\"" in bi && "「」" in bi && "\\\"" in bi)
        val mono = promptText(false)
        assertTrue("JSON" in mono && "\"text\"" in mono && "\"chinese\"" !in mono && "\\\"" in mono)
    }

    @Test fun streamBodyAndProtocolDispatchUseOneRequestPerChunk() = runBlocking {
        val calls = InflightCalls()
        val wav = File(temp.root, "input.wav").apply { writeBytes(ByteArray(64044) { it.toByte() }) }
        val chunk = GeminiAudioChunk(0, wav, "audio/wav", 0, 2000, false)
        val expected = Base64.getEncoder().encodeToString(wav.readBytes())
        var posts = 0
        val http = fakeHttpClient { request ->
            posts++
            val body = requireNotNull(request.body)
            assertTrue(body.isOneShot())
            val bytes = Buffer().also { body.writeTo(it) }
            assertEquals(body.contentLength(), bytes.size)
            val json = bytes.readUtf8()
            assertTrue("data:audio/wav;base64,$expected" in json)
            assertFalse("fixture-secret" in json)
            assertEquals("Bearer fixture-secret", request.header("Authorization"))
            assertEquals("cn-beijing.maas.qianwenaiapi.com", request.url.host)
            when (request.url.encodedPath) {
                "/api/v1/services/aigc/multimodal-generation/generation" -> {
                    assertEquals("enable", request.header("X-DashScope-SSE"))
                    assertFalse("enable_thinking" in json || "reasoning_effort" in json)
                    textHttpReply("""{"sentence":{"text":"はい","begin_time":10,"end_time":100}}""")
                }
                "/compatible-mode/v1/chat/completions" -> {
                    assertNull(request.header("X-DashScope-SSE"))
                    assertTrue(omni in json)
                    val parsedBody = Json.parseToJsonElement(json).jsonObject
                    assertEquals("xhigh", parsedBody.jsonString("reasoning_effort"))
                    assertEquals("json_object", parsedBody.jsonObject("response_format")?.jsonString("type"))
                    val content = JsonPrimitive("""{"cues":[{"start":"00:00.000","end":"00:01.000","japanese":"はい","chinese":"好"}]}""")
                    textHttpReply("""{"choices":[{"message":{"content":$content},"finish_reason":"stop"}]}""")
                }
                else -> error("wrong protocol")
            }
        }
        val api = QwenAudioProtocol(calls, http)
        for (id in listOf(QWEN_CONTEXT_ASR, omni)) {
            val route = QwenRoute(QWEN_BEIJING, id)
            val identity = QwenRunIdentity("source", route.endpoint, id == omni, QwenChunkLimits.forModel(id, id == omni), 1)
            val result = api.transcribe(chunk, route, identity, null, emptyList(),
                calls.prepare(id), "fixture-secret")
            assertEquals("はい", result.single().text)
            assertEquals(id == omni, result.single().translation != null)
        }
        assertEquals(2, posts)
    }
}
