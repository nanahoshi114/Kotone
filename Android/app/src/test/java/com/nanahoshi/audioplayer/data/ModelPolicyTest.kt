package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.fakeHttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelPolicyTest {
    @get:Rule val temp = TemporaryFolder()
    private val base = Json.decodeFromString<RuleFile>(RuleBook.bundled.source)
    private val qwen = ModelService.QWEN
    private val google = ModelService.GOOGLE

    private fun update(file: RuleFile) = RuleBook.update(Json.encodeToString(file.copy(version = base.version + 1)))

    @Test fun independentChannelsAndStableLegacyRoutes() {
        val old = requireNotNull(javaClass.getResourceAsStream("/kotone/model-rules-v1.json"))
            .bufferedReader().use { it.readText() }
        assertTrue(RULES_URL.endsWith("/kotone/model-rules-v2.json"))
        assertEquals("model_rules_v2", RULES_PREF)
        assertThrows(IllegalArgumentException::class.java) { RuleBook.update(old) }
        assertEquals(RuleBook.bundled.version, ModelRules(read = { old }).current().version)
        val legacy = base.legacy
        assertEquals(9, legacy.routes.values.sumOf { it.size })
        for ((protocol, ids) in legacy.routes) for (id in ids) {
            val route = requireNotNull(qwenRoute("$QWEN_BEIJING/models/$id"))
            assertEquals(protocol, route.protocol)
            assertEquals("$QWEN_BEIJING/models/$id", route.endpoint)
        }
        assertEquals("qwen-audio-3.1-asr-flash-filetrans", qwenRoute(QWEN_WHISPER_BASE)?.model)
        assertThrows(IllegalArgumentException::class.java) {
            update(base.copy(legacy = legacy.copy(context = legacy.fixedWords)))
        }
    }

    @Test fun thresholdsReclassifyTheSameEvidenceAndDoNotOverrideAnExplicitVeto() = runBlocking {
        val id = "vendor/new"
        val directory = fetchDirectory(qwen, "fixture") {
            """{"output":{"page_no":1,"page_size":100,"total":1,"models":[
                {"model":"$id","capabilities":["TG"],"model_info":{"max_output_tokens":6000,"reasoning_max_output_tokens":5000}}
            ]}}"""
        }
        val controls = ModelControls(ThinkingMode.SWITCH, listOf("low", "high"),
            defaultThinking = true, defaultEffort = "high", thinkingProtocol = ThinkingProtocol.ADAPTIVE_SPLIT)
        val rule = ModelRule(qwen, listOf(id), language = true, controls = controls,
            minOutputTokens = 4096, minReasoningTokens = 4096)
        val defaults = base.defaults.getValue(qwen).copy(translation = id, aliases = mapOf("old" to id))
        val book = update(base.copy(models = base.models + rule, defaults = base.defaults + (qwen to defaults)))
        assertTrue(directory.models.isEmpty())
        val profile = directory.resolved(book).models.single()
        assertEquals(5000, profile.outputLimit)
        assertEquals(controls, profile.controls)
        assertEquals(id, book.defaults(ModelService.BEIJING).translation)
        assertEquals(id, book.defaults(ModelService.DASHSCOPE).aliases["old"])
        val config = TranslateConfig(TranslatePlatform.QWEN, QWEN_BEIJING, null, id, true, "high", controls = profile.controls)
        val fields = translationThinkingFields(config)
        assertEquals(mapOf("type" to "adaptive"), fields["thinking"])
        assertEquals(true, fields["reasoning_split"])
        val facts = directory.evidence!!.single()
        assertNull(facts.copy(textOut = false).classify(qwen, book))
        assertEquals(ThinkingMode.NONE, facts.copy(reasoning = false).classify(qwen, book)?.controls?.thinking)
        assertNull(facts.copy(id = "old", textIn = true, textOut = true, budget = 50000,
            reasoningBudget = null).classify(qwen, book))
    }

    @Test fun newAsrContextRequiresDistinctAuthorizationAndUsesConfiguredTimestamps() {
        val id = "next-asr"
        val model = ModelRule(qwen, listOf(id), audio = AudioProtocol.SHORT, contextAsr = true,
            timestampMode = TimestampMode.FIXED_WORDS)
        val book = update(base.copy(models = base.models + model))
        val rule = requireNotNull(book[qwen, id])
        val old = QwenRoute(QWEN_BEIJING, id, AudioProtocol.SHORT)
        val route = old.copy(contextAsr = rule.contextAsr)
        assertEquals(route, qwenRoute(route.endpoint))
        assertFalse(sameWhisperEndpoint(old.endpoint, route.endpoint, WHISPER_MODEL_QWEN))
        val plain = QwenRoute(QWEN_BEIJING, QWEN_CONTEXT_ASR, contextAsr = false)
        assertEquals(plain, qwenRoute(plain.endpoint))
        assertNull(qwenRoute("$QWEN_BEIJING/protocol/FILE/context/models/other"))
        fun messages(r: QwenRoute) = qwenPayload(id, "audio", 1000, false, null,
            listOf(GeminiCueItem(0, 1, "previous")), r.protocol, contextAsr = r.contextAsr)
            .jsonObject("input")?.jsonArray("messages")?.size
        assertEquals(1, messages(old))
        assertEquals(3, messages(route))
        val body = """data: {"output":{"text":"a","sentence":{"text":"a","begin_time":20,"sentence_end":false,"words":[{"text":"a","begin_time":20,"end_time":560,"fixed":true}]}}}"""
        val cues = parseQwenAsr(body.reader().buffered(), true, 1000, id, timestampMode = rule.timestampMode)
        assertEquals(560L, cues.single().endMs)
        val identity = QwenRunIdentity("source", route.endpoint, false,
            QwenChunkLimits.forModel(id, false, route.protocol, book), 1, timestampMode = rule.timestampMode)
        val checkpoints = QwenCheckpoints(temp.root)
        checkpoints.save(1, QwenCheckpoint(identity, null))
        assertThrows(WhisperException::class.java) { checkpoints.read(1, identity.copy(timestampMode = TimestampMode.SENTENCE)) }
    }

    @Test fun newFileModelUsesConfiguredCapBeforeRequestingUploadCredentials() = runBlocking {
        val id = "asr-new-filetrans"
        val rule = ModelRule(qwen, listOf(id), audio = AudioProtocol.FILE, maxFileBytes = 2)
        val defaults = base.defaults.getValue(qwen).copy(whisper = id)
        val book = update(base.copy(models = base.models + rule, defaults = base.defaults + (qwen to defaults)))
        val route = QwenRoute(QWEN_BEIJING, book.whisperDefault(ModelService.BEIJING), book[qwen, id]?.audio)
        assertEquals(route, qwenRoute(route.endpoint))
        val file = temp.newFile().apply { writeBytes(ByteArray(3)) }
        val calls = InflightCalls()
        val transcriber = QwenFileTranscriber(calls, fakeHttpClient { error("must not upload") })
        val failure = runCatching {
            transcriber.transcribe(file, route.base, calls.prepare("file"), "fixture", null, null,
                id, route, maxFileBytes = book.fileLimit(id)) { _, _ -> error("unexpected submit") }
        }.exceptionOrNull()
        assertTrue(failure is WhisperException)
    }

    @Test fun dynamicOmniAndGeminiUseProfileOverrides() {
        val id = "next-omni"
        val controls = ModelControls(ThinkingMode.SWITCH, listOf("low", "medium"), defaultThinking = true, defaultEffort = "low")
        val omni = ModelRule(qwen, listOf(id), audio = AudioProtocol.OMNI, controls = controls,
            chunkLimits = ChunkPolicy(150000, 100000, 80000, 6000000, 12000, 12000))
        val gemini = ModelRule(google, listOf("future"), audio = AudioProtocol.GEMINI,
            minWhisperTokens = 4096, geminiLimits = GeminiLimits(200000, 180000, 500000, 0, 30000, 60000))
        val book = update(base.copy(models = base.models + omni + gemini))
        val limits = QwenChunkLimits.forModel(id, true, AudioProtocol.OMNI, book)
        assertEquals(80000L, limits.targetMs)
        assertEquals(6000000L, limits.maxRequestBytes)
        assertFalse(fitsQwenRequest(1000, 4800000, 1, limits.maxMs, limits.maxRequestBytes))
        assertEquals(QwenOmniThinking(true, "low"), QwenOmniThinking.resolve(id, controls, null, null, book))
        assertEquals(QwenOmniThinking(false), QwenOmniThinking.resolve(id, controls, false, "medium", book))
        val profile = ModelFacts("future", generate = true, budget = 5000).classify(google, book)
        assertEquals(AudioProtocol.GEMINI, profile?.audio)
        assertEquals(2, estimateGeminiChunkCount(300000, false, book.geminiLimits("future")))
        val policy = book.geminiThinking.copy(budgetPrefixes = mapOf("future" to 0, "future-pro" to 500))
        assertEquals(500, geminiThinkingConfig("future-pro", false, "low", policy)["thinkingBudget"])
        assertEquals(1024, geminiThinkingConfig("future", true, "low", policy)["thinkingBudget"])
    }

    @Test fun malformedPoliciesRejectTheWholeUpdate() {
        val defaults = base.defaults.getValue(qwen)
        for (bad in listOf(defaults.copy(whisper = defaults.translation), defaults.copy(minReasoningTokens = 0),
            defaults.copy(aliases = mapOf("a" to "b", "b" to "a")), defaults.copy(effort = "invented"),
            defaults.copy(geminiThinking = RuleBook.bundled.geminiThinking))) {
            assertThrows(IllegalArgumentException::class.java) { update(base.copy(defaults = base.defaults + (qwen to bad))) }
        }
        val rule = ModelRule(qwen, listOf("extra"), audio = AudioProtocol.OMNI)
        for (bad in listOf(rule.copy(contextAsr = true), rule.copy(maxFileBytes = 1),
            rule.copy(timestampMode = TimestampMode.FIXED_WORDS),
            rule.copy(chunkLimits = ChunkPolicy(100000, 99000, null, 9000000, 12000, 12000)),
            rule.copy(chunkLimits = ChunkPolicy(200000, 100000, null, Long.MAX_VALUE, 12000, 12000)),
            rule.copy(controls = ModelControls(defaultThinking = true)),
            rule.copy(controls = ModelControls(ThinkingMode.SWITCH, defaultEffort = "high")))) {
            assertThrows(IllegalArgumentException::class.java) { update(base.copy(models = base.models + bad)) }
        }
    }
}
