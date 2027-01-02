package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.fakeHttpClient
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.textHttpReply
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QwenDiagnosticsTest {
    @get:Rule val temp = TemporaryFolder()
    private val log get() = File(temp.root, QwenFailureLog.PATH)
    private val omni = QwenRoute(QWEN_BEIJING, "qwen3.8-omni-flash")
    private val cue = """{"start":"0.100","end":"1.000","japanese":"PRIVATE_TEXT","chinese":"PRIVATE_TRANSLATION"}"""

    private fun event(text: String, finish: String = "stop") =
        """data: {"choices":[{"delta":{"reasoning_content":"PRIVATE_THOUGHT","content":${JsonPrimitive(text)}},"finish_reason":"$finish"}]}""" + "\n\n"

    private fun failOmni(raw: String, res: Int = R.string.qwen_chunk_invalid): JsonObject {
        val d = QwenDiagnostics().apply {
            route = omni
            bilingual = true
            beginChunk(GeminiAudioChunk(1, File(temp.root, "PRIVATE_AUDIO.wav"), "audio/wav", 980, 1980, false))
        }
        val failure = assertThrows(WhisperException::class.java) {
            parseQwenOmni(raw.reader().buffered(), true, 1000, true, d)
        }
        assertEquals(TextRef.Res(res), failure.userText)
        QwenFailureLog.append(temp.root, 92, d, failure)
        assertFalse(log.readText().contains("PRIVATE"))
        return checkNotNull(parseJsonObjectOrNull(log.readLines().last()))
    }

    @Test fun sameVisibleErrorSeparateStreamAndValidationReasons() {
        val valid = """{"cues":[$cue]}"""
        val cases = listOf(
            event(valid, "") + "data: [DONE]\n\n" to "MISSING_STOP",
            "event: error\ndata: PRIVATE\n\n" to "STREAM_ERROR",
            "data: PRIVATE\n\n" to "BAD_JSON",
            "data: {\"error\":\"PRIVATE\"}\n\n" to "PROVIDER_ERROR",
            "data: {\"choices\":[]}\n\n" to "INVALID_CHOICES",
            event(valid) + event(valid) to "DATA_AFTER_STOP",
            event("PRIVATE") to "INVALID_JSON",
            event("{}") to "MISSING_CUES",
            event("""{"cues":[false]}""") to "INVALID_CUE",
            event(valid.replace("PRIVATE_TEXT", "")) to "MISSING_TEXT",
        )
        for ((wire, code) in cases) assertEquals(code, failOmni(wire).jsonString("reason"))
        assertEquals(7, failOmni(event("PRIVATE")).jsonInt("contentChars"))
        assertEquals(0, failOmni(event("")).jsonInt("contentChars"))
        for ((wire, finish) in listOf("length" to "LENGTH", "content_filter" to "CONTENT_FILTER", "PRIVATE" to "OTHER")) {
            val record = failOmni(event(valid, wire))
            assertEquals("ABNORMAL_FINISH", record.jsonString("reason"))
            assertEquals(finish, record.jsonString("finish"))
        }
        val missing = failOmni(event(valid.replace("PRIVATE_TRANSLATION", "")), R.string.whisper_error_missing_translation)
        assertEquals("MISSING_TRANSLATION", missing.jsonString("reason"))
        assertEquals(1, missing.jsonInt("cue"))
    }

    @Test fun strictBoundaryOneMillisecondAndOrderAreNotRepaired() {
        fun body(line: String) = """{"cues":[$line]}"""
        assertEquals(1000L, parseQwenOmni(event(body(cue)).reader().buffered(), true, 1000, true).single().endMs)
        val over = body(cue.replace("1.000", "1.001"))
        val record = failOmni(event(over))
        assertEquals("VALIDATE", record.jsonString("phase"))
        assertEquals("END_AFTER_CHUNK", record.jsonString("reason"))
        assertEquals("STOP", record.jsonString("finish"))
        assertEquals(1001L, record.jsonLong("cueEndMs"))
        assertEquals(1L, record.jsonLong("overByMs"))
        assertEquals(2, record.jsonInt("chunk"))
        assertEquals(980L, record.jsonLong("startMs"))
        assertEquals(1980L, record.jsonLong("endMs"))
        assertEquals(1000L, (parseGeminiChunkCues(over, 1000, true) as GeminiChunkParse.Success).cues.single().endMs)
        assertEquals(GeminiChunkParse.Malformed, parseGeminiChunkCues(over, 1000, true, strictTiming = true))
        for ((line, reason) in listOf(
            cue.replace("0.100", "-0.001") to "NEGATIVE_START",
            cue.replace("0.100", "bad") to "INVALID_START",
            cue.replace("1.000", "bad") to "INVALID_END",
            cue.replace("1.000", "0.100") to "EMPTY_INTERVAL",
        )) assertEquals(reason, failOmni(event(body(line))).jsonString("reason"))
        val reversed = failOmni(event(body(cue + "," + cue.replace("0.100", "0.099"))))
        assertEquals("START_OUT_OF_ORDER", reversed.jsonString("reason"))
        assertEquals(2, reversed.jsonInt("cue"))
        assertEquals(100L, reversed.jsonLong("previousStartMs"))
        assertEquals(99L, reversed.jsonLong("cueStartMs"))
    }

    @Test fun repetitionAndPrivateReferencesNeverRetainText() = runBlocking {
        val repeated = List(6) { cue }.joinToString(",")
        val record = failOmni(event("""{"cues":[$repeated]}"""))
        assertEquals("REPETITION_STREAK", record.jsonString("reason"))
        assertEquals(6, record.jsonInt("repeats"))
        val scattered = (1..8).flatMap { listOf(cue, cue.replace("PRIVATE_TEXT", "other$it")) }.joinToString(",")
        val distributed = failOmni(event("""{"cues":[$scattered]}"""))
        assertEquals("REPETITION_DISTRIBUTED", distributed.jsonString("reason"))
        assertEquals(15, distributed.jsonInt("cue"))
        val store = QwenCheckpoints(temp.newFolder())
        val id = QwenRunIdentity("PRIVATE_HASH", omni.endpoint, true, QwenChunkLimits.forModel(omni.model, true), 1)
        val session = QwenChunkSession.open(store, 2, id) { "PRIVATE_BACKGROUND" }
        val chunk = GeminiAudioChunk(0, temp.newFile(), "audio/wav", 0, 1000, false)
        val failure = runCatching {
            session.accept(chunk) { _, _ -> listOf(GeminiCueItem(1, 99, "PRIVATE_TEXT", "https://example.invalid/PRIVATE")) }
        }.exceptionOrNull() as WhisperException
        val d = QwenDiagnostics().apply { beginChunk(chunk) }
        QwenFailureLog.append(temp.root, 2, d, failure)
        assertTrue(log.readText().contains("PRIVATE_REFERENCE"))
        assertFalse(log.readText().contains("PRIVATE_TEXT"))
        assertFalse(log.readText().contains("https://"))
        assertTrue(store.read(2, id)!!.completed.isEmpty())
    }

    @Test fun shortAsrKeepsItsExistingToleranceAndReportsTheWord() {
        fun sentence(end: Int) = """{"sentence":{"text":"PRIVATE","begin_time":0,"end_time":1000,"words":[{"begin_time":0,"end_time":$end,"text":"PRIVATE"}]}}"""
        assertEquals(1000L, parseQwenAsr(sentence(1100).reader().buffered(), false, 1000).single().endMs)
        fun failed(raw: String): JsonObject {
            val d = QwenDiagnostics().apply { route = QwenRoute(QWEN_BEIJING, QWEN_CONTEXT_ASR) }
            val failure = assertThrows(WhisperException::class.java) {
                parseQwenAsr(raw.reader().buffered(), false, 1000, diagnostics = d)
            }
            return d.record(5, failure)
        }
        val word = failed(sentence(1101))
        assertEquals("SHORT", word.jsonString("protocol"))
        assertEquals("END_AFTER_CHUNK", word.jsonString("reason"))
        assertEquals(1, word.jsonInt("word"))
        assertEquals(1, word.jsonInt("cue"))
        assertFalse(word.toString().contains("PRIVATE"))
        val pending = """{"sentence":{"text":"PRIVATE","begin_time":0,"sentence_end":false}}"""
        assertEquals("ASR_UNFINISHED", failed(pending).jsonString("reason"))
        val mismatch = """{"text":"X","sentence":{"text":"Y","begin_time":0,"end_time":1}}"""
        assertEquals("ASR_TRANSCRIPT_MISMATCH", failed(mismatch).jsonString("reason"))
    }

    @Test fun transportDiagnosticsKeepOnlyStatusAndNeverReusePreviousChunkState() = runBlocking {
        val calls = InflightCalls()
        val identity = QwenRunIdentity("PRIVATE", omni.endpoint, true, QwenChunkLimits.forModel(omni.model, true), 1)
        val file = temp.newFile("PRIVATE.wav").apply { writeBytes(ByteArray(32044)) }
        val chunk = GeminiAudioChunk(1, file, "audio/wav", 900, 1900, false)
        for ((status, reason) in listOf(401 to "AUTH", 429 to "HTTP", 0 to "TIMEOUT")) {
            val api = QwenAudioProtocol(calls, fakeHttpClient {
                if (status == 0) throw SocketTimeoutException("PRIVATE")
                textHttpReply("PRIVATE", status)
            })
            val d = QwenDiagnostics().apply {
                route = omni
                beginChunk(chunk.copy(index = 0))
                http = 200
                finish = QwenFinish.STOP
                events = 20
                completeChunk()
                beginChunk(chunk)
            }
            val failure = runCatching {
                api.transcribe(chunk, omni, identity, "PRIVATE", emptyList(), calls.prepare("x"), "PRIVATE", d)
            }.exceptionOrNull() as WhisperException
            val record = d.record(92, failure)
            assertEquals(reason, record.jsonString("reason"))
            assertEquals(status.takeIf { it != 0 }, record.jsonInt("http"))
            assertEquals(1, record.jsonInt("completed"))
            assertFalse("events" in record || "finish" in record || "PRIVATE" in record.toString())
        }
    }

    @Test fun boundedAcrossAttemptsAndBestEffortEvenIfStorageIsUnavailable() {
        val d = QwenDiagnostics().apply {
            route = QwenRoute(QWEN_BEIJING, "PRIVATE_MODEL", AudioProtocol.OMNI)
            thinking = QwenOmniThinking(true, "PRIVATE_EFFORT")
        }
        QwenFailureLog.append(temp.root, 1, d, CancellationException("PRIVATE"))
        assertFalse(log.exists())
        val error = IOException("PRIVATE_PATH")
        for (id in 1..QwenFailureLog.LIMIT + 2) QwenFailureLog.append(temp.root, id.toLong(), d, error)
        assertFalse("PRIVATE" in log.readText())
        val ids = log.readLines().map { parseJsonObjectOrNull(it)!!.jsonInt("jobId") }
        assertEquals((3..QwenFailureLog.LIMIT + 2).toList(), ids)
        val blocked = temp.newFile()
        QwenFailureLog.append(blocked, 1, d, error)
        assertEquals(0L, blocked.length())
    }
}
