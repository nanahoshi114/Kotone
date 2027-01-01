package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.fakeHttpClient
import com.nanahoshi.audioplayer.textHttpReply
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class QwenThinkingTest {
    private val qwen = TranslatePlatform.QWEN
    private val flash = "deepseek-v4.1-flash-1214"
    private val omni = "qwen3.8-omni-flash"

    private fun checkRules(mode: ThinkingMode, levels: String, vararg ids: String) {
        val expected = levels.split(' ').filter(String::isNotEmpty)
        for (id in ids) {
            val rule = requireNotNull(RuleBook.bundled[ModelService.BEIJING, id]) { id }
            assertTrue(id, rule.language)
            assertEquals(id, mode, rule.controls.thinking)
            assertEquals(id, expected, rule.controls.efforts)
            assertEquals(id, expected, rule.controls.options().map { it.value })
        }
    }

    @Test fun deepSeekSnapshotsAreNotInterchangeableWithProOrTheIndependentService() {
        checkRules(ThinkingMode.SWITCH, "low high max", flash, "deepseek-v4.1-flash",
            "deepseek-v4.1-flash-1017", "deepseek-v4-pro-0813", "deepseek-v4-flash-0731",
            "vanchin/deepseek-v4.1-flash-1214")
        checkRules(ThinkingMode.SWITCH, "high max", "deepseek-v4-pro", "vanchin/deepseek-v4-pro")
        assertNull(RuleBook.bundled[ModelService.DEEPSEEK, flash])
        assertEquals(listOf("high", "max"), RuleBook.bundled[ModelService.DEEPSEEK, "deepseek-flash"]?.controls?.efforts)
    }

    @Test fun qwenModesDistinguishSwitchBudgetOnlyAndMandatoryReasoning() {
        checkRules(ThinkingMode.SWITCH, "low high xhigh", "qwen4-max")
        checkRules(ThinkingMode.SWITCH, "low medium xhigh", "qwen3.8-flash", "qwen3.8-max",
            "qwen3.8-max-0902", "qwen3.6-flash")
        checkRules(ThinkingMode.ALWAYS, "", "qwen3.7-max-preview", "qwen3.7-max-2026-05-17")
        checkRules(ThinkingMode.SWITCH, "", "qwen3.7-plus", "qwen3.7-max", "qwen3.7-plus-2026-05-26",
            "qwen3.5-plus", "qwen3.5-flash", "qwen-plus", "qwen-flash", "qwen3.6-plus")
        checkRules(ThinkingMode.NONE, "", "qwen-max", "qwen-plus-2025-01-25")
    }

    @Test fun thirdPartyDeploymentsHaveDistinctSwitchAndEffortContracts() {
        checkRules(ThinkingMode.SWITCH, "low medium high max", "kimi-k3.1-pro")
        checkRules(ThinkingMode.SWITCH, "", "kimi-k3.1-pro-prime")
        checkRules(ThinkingMode.SWITCH, "low high max", "kimi-k3")
        checkRules(ThinkingMode.ALWAYS, "max", "kimi/kimi-k3", "kimi/kimi-k3.1-pro", "kimi/kimi-k3.1-pro-highspeed")
        checkRules(ThinkingMode.ALWAYS, "low medium high", "stepfun/step-5", "stepfun/step-5-preview", "stepfun/step-3.7-flash")
        checkRules(ThinkingMode.ALWAYS, "low high max", "glm-5.3", "glm-5.4", "glm-5.3-prime", "ZHIPU/GLM-5.4",
            "ZHIPU/GLM-5.3-FlashX")
        checkRules(ThinkingMode.ALWAYS, "low medium high xhigh max", "MiniMax/MiniMax-M4", "MiniMax-M4", "MiniMax/MiniMax-M3.1-Flash")
        checkRules(ThinkingMode.SWITCH, "minimal low medium high xhigh max", "glm-5.2", "glm-5.2-fast-preview")
        checkRules(ThinkingMode.SWITCH, "minimal low medium high xhigh", "glm-5.1", "glm-5")
        checkRules(ThinkingMode.SWITCH, "low high max", "ZHIPU/GLM-5.2")
        checkRules(ThinkingMode.SWITCH, "", "ZHIPU/GLM-5.1", "ZHIPU/GLM-5", "antdigital/ling-3.2-air",
            "xiaomi/mimo-v2.6-pro-ultraspeed", "Xing/Xing4.1-Preview")
    }

    @Test fun excludedOpenAndSpecializedIdsCannotReenterFromCachedTextCapabilities() {
        val excluded = listOf(
            "decision-model", "qwen-deep-research", "qwen-deep-research-2025-12-15", "qwen-doc-turbo",
            "qwen3.5-27b", "qwen3.5-35b-a3b", "qwen3.5-122b-a10b", "qwen3.5-397b-a17b",
            "qwen3.6-27b", "qwen3.6-35b-a3b", "qwen3.8-27b", "qwen3.8-2.4t-a95b",
            "qwen4-35b-a3b", "deepseek-r1-distill-qwen-1.5b",
        )
        val normal = listOf("qwen-plus", "qwen4-max", "vendor/qwen-doc-turbo", "qwen-doc-turbo-new",
            "other/new", "vendor/qwen3.5-27b", "qwen3.5-27b-new", "deepseek-v4.1-flash-1214")
        for (service in listOf(ModelService.QWEN, ModelService.BEIJING)) {
            val facts = (excluded + normal).map {
                ModelFacts(it, textIn = true, textOut = true, generate = true, reasoning = true)
            } + ModelFacts(omni, audioIn = true, textOut = true, omni = true)
            val cache = mutableMapOf<String, String>()
            fun catalog() = ModelCatalog({ cache[it] }, { id, value -> cache[id] = value })
            catalog().publish("test", ModelDirectory(emptyList(), service, facts))
            val restored = checkNotNull(catalog().stored("test", service))
            assertEquals(normal.sorted(), restored.options(whisper = false))
            assertEquals(listOf(omni), restored.options(whisper = true))
            for (id in excluded) assertNull(RuleBook.bundled[ModelService.DEEPSEEK, id])
        }
    }

    @Test fun missingReasoningTagIsNotDenialButExplicitLimitsStillWin() = runBlocking {
        val rows = listOf(
            """{"model":"$omni","capabilities":["Multimodal-Omni"]}""",
            """{"model":"qwen3-omni-flash","capabilities":["Multimodal-Omni"]}""",
            """{"model":"qwen3.5-omni-plus","capabilities":["Multimodal-Omni","Reasoning"]}""",
            """{"model":"qwen3.5-omni-flash-2026-03-15","capabilities":["Multimodal-Omni"]}""",
            """{"model":"$flash","capabilities":["TG","Reasoning"],"effort":{"supported_levels":["low","medium","high"]}}""",
            """{"model":"glm-5.2-fast-preview","capabilities":["TG"]}""",
            """{"model":"qwen4-max","capabilities":["TG"],"thinking":false}""",
            """{"model":"glm-5.4","capabilities":["TG"],"thinking":false}""",
            """{"model":"kimi-k3","capabilities":["TG"],"effort":{"supported_levels":[]}}""",
            """{"model":"qwen3.7-max","capabilities":["TG"],"model_info":{"reasoning_max_output_tokens":100}}""",
            """{"model":"other/new","capabilities":["TG"],"input_modalities":["text"],"output_modalities":["text"]}""",
        )
        val service = ModelService.BEIJING
        val dir = fetchDirectory(service, "fixture") {
            """{"output":{"total":${rows.size},"page_size":100,"page_no":1,"models":[${rows.joinToString()}]}}"""
        }
        val data = mutableMapOf<String, String>()
        fun cache() = ModelCatalog({ data[it] }, { id, value -> data[id] = value })
        cache().publish("test", dir)
        val restored = checkNotNull(cache().stored("test", service))
        fun controls(id: String) = restored.models.single { it.id == id }.parameters(service)
        assertEquals(listOf("low", "medium", "xhigh"), controls(omni).efforts)
        assertEquals(ModelControls(ThinkingMode.SWITCH), controls("qwen3-omni-flash"))
        assertEquals(4, restored.options(true).size)
        assertTrue(restored.options(true).intersect(restored.options(false).toSet()).isEmpty())
        assertEquals(listOf("low", "high"), controls(flash).efforts)
        assertTrue(controls("glm-5.2-fast-preview").efforts.isNotEmpty())
        for (id in listOf("qwen3.5-omni-plus", "qwen3.5-omni-flash-2026-03-15", "qwen4-max", "kimi-k3", "qwen3.7-max")) {
            assertEquals(id, ThinkingMode.NONE, controls(id).thinking)
            assertTrue(controls(id).efforts.isEmpty())
        }
        assertEquals(ModelControls(ThinkingMode.ALWAYS), controls("glm-5.4"))
        assertEquals(ModelControls(), controls("other/new"))
    }

    @Test fun realChatBodyHonorsTheResolvedModeAndDoesNotSendMappedAliases() {
        val calls = InflightCalls()
        lateinit var last: JsonObject
        val client = TranslateClient({ error("explicit config") }, calls, fakeHttpClient { req ->
            last = Json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).jsonObject
            textHttpReply("""{"choices":[{"message":{"content":"1|OK","reasoning_content":"private"}}]}""")
        })
        fun fields(id: String, on: Boolean, level: String): JsonObject {
            val config = TranslateConfig(qwen, qwen.baseUrl, "fixture", id, on, level)
            assertEquals(listOf("OK"), client.translate(listOf("test"), calls.prepare(id), config).lines)
            assertEquals(id, last.jsonString("model"))
            assertFalse("stream" in last)
            assertFalse("thinking_budget" in last)
            if (id == "MiniMax/MiniMax-M3" && on) assertEquals(true, last.jsonBool("reasoning_split"))
            else assertFalse("reasoning_split" in last)
            return JsonObject(last.filterKeys { it in setOf("enable_thinking", "thinking", "reasoning_effort") })
        }
        for (level in listOf("low", "high", "max")) {
            val sent = fields(flash, true, level)
            assertEquals(true, sent.jsonBool("enable_thinking"))
            assertEquals(level, sent.jsonString("reasoning_effort"))
        }
        assertEquals("""{"enable_thinking":false}""", fields(flash, false, "max").toString())
        assertEquals("""{"enable_thinking":true}""", fields(flash, true, "medium").toString())
        assertEquals("""{"reasoning_effort":"high"}""", fields("glm-5.3", false, "high").toString())
        assertEquals("""{"reasoning_effort":"medium"}""", fields("stepfun/step-5", false, "medium").toString())
        assertEquals("""{"enable_thinking":true}""", fields("qwen3.7-plus", true, "high").toString())
        assertTrue(fields("qwen-max", true, "high").isEmpty())
        for (id in listOf("kimi/kimi-k3.2-flash", "kimi/kimi-k2.8-preview")) {
            assertTrue(fields(id, true, "max").isEmpty())
        }
        for ((id, mode) in listOf("MiniMax/MiniMax-M3" to "adaptive", "unisound/unisound-u2" to "enabled")) {
            assertEquals("""{"thinking":{"type":"$mode"}}""", fields(id, true, "high").toString())
            assertEquals("""{"thinking":{"type":"disabled"}}""", fields(id, false, "low").toString())
        }
    }
}
