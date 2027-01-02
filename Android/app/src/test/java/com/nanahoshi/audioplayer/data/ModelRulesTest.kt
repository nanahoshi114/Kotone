package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.fakeHttpClient
import com.nanahoshi.audioplayer.textHttpReply
import com.nanahoshi.audioplayer.ui.settings.CatalogRequests
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ModelRulesTest {
    private val bundled = RuleBook.bundled
    private val base = Json.decodeFromString<RuleFile>(bundled.source)
    private val candidate = ModelRule(ModelService.GOOGLE, listOf("gemini-fixture"), true, AudioProtocol.GEMINI)
    private fun update(extra: ModelRule = candidate, step: Long = 1) = Json.encodeToString(
        base.copy(version = base.version + step, models = base.models + extra),
    )

    private suspend fun google(vararg ids: String) = fetchDirectory(ModelService.GOOGLE, "fake") {
        val rows = ids.joinToString(",") { id ->
            """{"name":"models/$id","supportedGenerationMethods":["generateContent"],"outputTokenLimit":65536}"""
        }
        """{"models":[$rows]}"""
    }

    private suspend fun qwen(rows: List<String>) = fetchDirectory(ModelService.QWEN, "fake") {
        val items = rows.joinToString(",")
        val count = rows.size
        """{"output":{"page_no":1,"page_size":100,"total":$count,"models":[$items]}}"""
    }

    @Test fun bothGeminiModelsArePresentButMetadataCanStillRuleThemOut() = runBlocking {
        val ids = listOf("gemini-4-hydrogen", "gemini-helium")
        val d = google(*ids.toTypedArray(), "gemini-fixture")
        assertEquals(ids, d.options(true))
        assertEquals(ids, d.options(false))
        assertTrue("minimal" in d.models.last().efforts.orEmpty())
        assertEquals("xhigh", geminiThinkingConfig(ids.first(), true, "xhigh")["thinkingLevel"])
        val item = ModelFacts(ids.first(), textIn = true, audioIn = false, generate = true)
        assertNull(item.classify(ModelService.GOOGLE, bundled)?.audio)
        val next = item.copy(id = "gemini-future", audioIn = true, textOut = true, stream = true, structured = true)
        assertEquals(AudioProtocol.GEMINI, next.classify(ModelService.GOOGLE, bundled)?.audio)
        assertNull(next.copy(structured = false).classify(ModelService.GOOGLE, bundled)?.audio)
        assertThrows(IllegalArgumentException::class.java) {
            RuleBook.parse(update(candidate.copy(controls = ModelControls(jsonObject = true))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RuleBook.parse(update(ModelRule(ModelService.QWEN, listOf("short-json"), audio = AudioProtocol.SHORT,
                controls = ModelControls(jsonObject = true))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            RuleBook.parse(update(ModelRule(ModelService.QWEN, listOf("lang-json"), language = true,
                controls = ModelControls(jsonObject = true))))
        }
        val omniFacts = ModelFacts("qwen3.8-omni-flash", textIn = true, audioIn = true, textOut = true,
            omni = true, stream = true)
        assertEquals(true, omniFacts.classify(ModelService.QWEN, bundled)?.controls?.jsonObject)
        assertEquals(true, omniFacts.copy(structured = true).classify(ModelService.QWEN, bundled)?.controls?.jsonObject)
        assertEquals(false, omniFacts.copy(structured = false).classify(ModelService.QWEN, bundled)?.controls?.jsonObject)
    }

    @Test fun thirdPartyNamesPreserveExactCaseAndPrefixAndNoMissingIdIsInvented() = runBlocking {
        val ids = listOf("qwen4-max", "qwen3.7-plus", "MiniMax/MiniMax-M4", "MiniMax-M4", "glm-5.4",
            "ZHIPU/GLM-5.4", "deepseek-v4.1-flash", "deepseek-v4.1-flash-1214", "kimi-k3.1-pro",
            "kimi/kimi-k3.1-pro", "stepfun/step-5")
        val directory = qwen(ids.map { """{"model":"$it"}""" })
        assertEquals(ids.sorted(), directory.options(false))
        assertTrue(directory.options(true).isEmpty())
        assertFalse("qwen-max" in directory.options(false))
    }

    @Test fun completeMetadataOpensNewLanguageModelsButNotSpecialists() = runBlocking {
        val text = """"capabilities":["TG"],"inference_metadata":{"request_modality":["Text","Image"],"response_modality":["Text"]}"""
        val ids = listOf("other/New-LLM", "qwen-mt-plus", "future-tts", "c/f-realtime", "text-embedding-4",
            "x-translate", "x-reranker", "x-live", "x-translation", "x/../a", "model?auth=xxx", "https://host")
        val d = qwen(ids.map { """{"model":"$it",$text}""" } + listOf(
            """{"model":"too-small",$text,"max_output_tokens":8191}""",
            """{"model":"unavailable",$text,"available":false}""",
            """{"model":"other","capabilities":["TG"]}""",
            """{"model":"special",$text,"translation_only":true}""",
            """{"model":"qwen4-max","capabilities":["ASR"]}""",
            """{"model":"qwen3.8-max","inference_metadata":{"response_modality":["Audio"]}}""",
            """{"model":"future",$text,"input_modalities":["Audio"]}""",
        ))
        val profile = d.models.single()
        assertEquals(ids.first(), profile.id)
        assertEquals(ModelControls(), profile.controls)
        assertNull(profile.audio)
        assertTrue(ModelFacts("deepseek-new", textIn = true, textOut = true)
            .classify(ModelService.DEEPSEEK, bundled)?.language == true)
    }

    @Test fun dynamicOmniAndExplicitAsrKeepTheirOwnProtocolInTheQueuedRoute() = runBlocking {
        val info = """"inference_metadata":{"request_modality":["Text","Audio"],"response_modality":["Text"]}"""
        val d = qwen(listOf(
            """{"model":"vendor/omni-next",$info,"capabilities":["Multimodal-Omni"]}""",
            """{"model":"asr-next",$info,"capabilities":["ASR"]}""",
        ))
        assertEquals(listOf("vendor/omni-next"), d.options(true))
        val rules = RuleBook.update(update(ModelRule(ModelService.QWEN, listOf("asr-next"), audio = AudioProtocol.SHORT)))
        val live = d.resolved(rules)
        assertEquals(2, live.options(true).size)
        for (entry in live.models) {
            val route = QwenRoute(QWEN_BEIJING, entry.id, entry.audio)
            assertEquals(route, qwenRoute(route.endpoint))
            assertEquals(entry.audio == AudioProtocol.OMNI, supportsDirectBilingual(WHISPER_MODEL_QWEN, route.endpoint))
            val payload = qwenPayload(route.model, "data", 500, false, null, emptyList(), route.protocol)
            assertEquals(route.model, payload.jsonString("model"))
            assertEquals(entry.audio == AudioProtocol.SHORT, "input" in payload)
        }
        assertNull(qwenRoute("$QWEN_BEIJING/protocol/GEMINI/models/test"))
        assertNull(qwenRoute("$QWEN_BEIJING/protocol/FILE/models/$QWEN_CONTEXT_ASR"))
        assertNull(qwenRoute("https://other/protocol/OMNI/models/other"))
    }

    @Test fun remoteBookIsAnonymousBoundedAndStrict() = runBlocking {
        lateinit var request: Request
        val fresh = downloadRuleBook(fakeHttpClient {
            request = it
            textHttpReply(update())
        })
        assertEquals("GET", request.method)
        assertEquals(RULES_URL, request.url.toString())
        assertEquals("raw.githubusercontent.com", request.url.host)
        assertNull(request.url.query)
        assertEquals(0, request.headers.size)
        assertNull(request.body)
        assertEquals(base.version + 1, fresh.version)
        for (status in listOf(206, 302, 404, 500)) {
            val client = fakeHttpClient { textHttpReply(update(), code = status) }
            assertTrue(runCatching { downloadRuleBook(client) }.exceptionOrNull() is IOException)
        }
        for (invalid in listOf(
            update().replaceFirst("{", """{"url":"https://untrusted","prompt":"bad","""),
            update().replaceFirst("{", """{"headers":{},"""),
            Json.encodeToString(base.copy(schema = 7)), Json.encodeToString(base.copy(models = listOf(candidate))),
            update(candidate.copy(ids = listOf("gemini-helium"))),
            update(candidate.copy(ids = listOf("../path"))), update(candidate.copy(audio = AudioProtocol.SHORT)),
            update(candidate.copy(controls = ModelControls(ThinkingMode.SWITCH, listOf("invented")))),
            update(candidate.copy(service = ModelService.BEIJING)), " ".repeat(131073), "{bad",
        )) assertTrue(runCatching { downloadRuleBook(fakeHttpClient { textHttpReply(invalid) }) }.isFailure)
    }

    @Test fun updateReclassifiesStoredFactsWithoutRequeryingAndCannotRollBack() = runBlocking {
        val prefs = mutableMapOf<String, String>()
        fun store() = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value }, ModelRules(
            { prefs[RULES_PREF] }, { prefs[RULES_PREF] = it },
        ))
        val initial = store()
        val scope = ModelService.GOOGLE.scope("opaque-fake-secret")
        initial.publish(scope, google("gemini-fixture", "gemini-helium"))
        assertEquals(listOf("gemini-helium"), initial.stored(scope, ModelService.GOOGLE)?.options(true))
        assertFalse(prefs.toString().contains("opaque-fake-secret"))
        assertTrue(store().rules.install(RuleBook.update(update())))
        assertEquals(listOf("gemini-fixture", "gemini-helium"), initial.stored(scope, ModelService.GOOGLE)?.options(true))
        assertFalse(store().rules.install(bundled))
        assertEquals(2, store().stored(scope, ModelService.GOOGLE)?.models?.size)
        val disabled = candidate.copy(language = false, audio = null, disabled = true)
        assertTrue(initial.rules.install(RuleBook.update(update(disabled, 2))))
        assertEquals(listOf("gemini-helium"), store().stored(scope, ModelService.GOOGLE)?.options(true))
        assertNull(store().stored(ModelService.GOOGLE.scope("other"), ModelService.GOOGLE))
        prefs[RULES_PREF] = "corrupt"
        assertEquals(base.version, store().rules.current().version)
    }

    @Test fun commonRulesReclassifyBothQwenOriginsButCannotAddUnlistedModels() = runBlocking {
        val prefs = mutableMapOf<String, String>()
        val rules = ModelRules({ prefs[RULES_PREF] }, { prefs[RULES_PREF] = it })
        val cache = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value }, rules)
        val pending = "org/llm-fixture"
        val services = listOf(ModelService.QWEN, ModelService.BEIJING)
        for (service in services) {
            val directory = fetchDirectory(service, "fake") {
                """{"output":{"total":1,"page_no":1,"page_size":100,"models":[{"model":"$pending"}]}}"""
            }
            cache.publish(service.scope("fake"), directory)
            assertTrue(cache.stored(service.scope("fake"), service)!!.options(false).isEmpty())
        }
        val rule = ModelRule(ModelService.QWEN, listOf(pending, "not-in-catalog"), language = true)
        assertTrue(rules.install(RuleBook.update(update(rule))))
        for (service in services) {
            val directory = cache.stored(service.scope("fake"), service)!!
            assertEquals(listOf(pending), directory.options(false))
            assertTrue(directory.options(true).isEmpty())
            assertNull(cache.stored(service.scope("other"), service))
        }
    }

    @Test fun firstOpenAndRefreshOnlyAndFailedProviderDoesNotCommitCandidate() = runBlocking {
        val prefs = mutableMapOf<String, String>()
        var checks = 0
        var fetches = 0
        val rules = ModelRules({ prefs[RULES_PREF] }, { prefs[RULES_PREF] = it }) {
            when (++checks) {
                1 -> throw IOException()
                2 -> RuleBook.update(update())
                3 -> RuleBook.update(update(step = 2))
                else -> throw IOException()
            }
        }
        val cache = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value }, rules)
        val picker = CatalogRequests(cache, this) { _, _ ->
            if (++fetches == 3) throw IOException()
            google("gemini-fixture", "gemini-helium")
        }
        val id = ModelService.GOOGLE.scope("fake")
        suspend fun open(refresh: Boolean) {
            picker.open(true, ModelService.GOOGLE, "fake", refresh)
            withTimeout(5000) { while (picker.loading(id)) delay(5) }
        }
        open(false)
        assertTrue(picker.usingFallback(id))
        open(false)
        assertEquals(1, checks)
        assertEquals(1, fetches)
        open(true)
        assertFalse(picker.usingFallback(id))
        assertEquals(2, picker.options(id, ModelService.GOOGLE, true)?.size)
        open(true)
        assertNotNull(picker.failure(id))
        assertEquals(base.version + 1, rules.current().version)
        open(true)
        assertTrue(picker.usingFallback(id))
        assertEquals(2, picker.options(id, ModelService.GOOGLE, true)?.size)
        assertEquals(4, checks)
        assertEquals(4, fetches)
    }

    @Test fun openAiRequestsRespectPerModelKnobsWithoutRerouting() {
        val sent = mutableListOf<JsonObject>()
        val calls = InflightCalls()
        val client = TranslateClient({ error("explicit config expected") }, calls, fakeHttpClient { request ->
            assertEquals(TranslatePlatform.QWEN.baseUrl + "/chat/completions", request.url.toString())
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            sent += Json.parseToJsonElement(body).jsonObject
            textHttpReply("""{"choices":[{"message":{"reasoning_content":"hidden","content":"1|好"}}]}""")
        })
        fun body(id: String, enable: Boolean, effort: String): JsonObject {
            val cfg = TranslateConfig(TranslatePlatform.QWEN, TranslatePlatform.QWEN.baseUrl, "fake", id, enable, effort)
            val reply = client.translate(listOf("はい"), calls.prepare(id), cfg)
            assertEquals(listOf("好"), reply.lines)
            return sent.last().also { assertEquals(id, it.jsonString("model")) }
        }
        for (id in listOf("glm-5.4", "MiniMax/MiniMax-M4")) {
            val b = body(id, false, "high")
            assertFalse("enable_thinking" in b || "temperature" in b)
            assertEquals("high", b.jsonString("reasoning_effort"))
        }
        assertEquals(false, body("deepseek-v4.1-flash", false, "high").jsonBool("enable_thinking"))
        assertEquals("xhigh", body("qwen4-max", true, "xhigh").jsonString("reasoning_effort"))
        val unknown = body("org/next", false, "low")
        assertTrue(unknown.keys.none { it in setOf("temperature", "response_format", "enable_thinking", "reasoning_effort") })
    }
}
