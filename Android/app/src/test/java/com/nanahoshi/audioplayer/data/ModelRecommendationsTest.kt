package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.ui.settings.CatalogRequests
import com.nanahoshi.audioplayer.ui.settings.pickerChoices
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ModelRecommendationsTest {
    private val base = Json.decodeFromString<RuleFile>(RuleBook.bundled.source)
    private val google = ModelService.GOOGLE
    private val qwen = ModelService.QWEN
    private val hydrogen = "gemini-4-hydrogen"
    private val helium = "gemini-helium"
    private val asr = "qwen-audio-4-asr"
    private val file = "qwen-audio-3.1-asr-flash-filetrans"
    private val max = "qwen4-max"
    private val flash = "deepseek-v4.1-flash-1214"

    private fun release(service: ModelService, choices: ModelRecommendations, step: Long = 1) =
        Json.encodeToString(base.copy(version = base.version + step, recommendations = mapOf(service to choices)))

    @Test fun recommendationsAreOrderedByUseWithoutChangingTheEffectiveModelId() {
        val book = RuleBook.update(release(google, ModelRecommendations(listOf(helium, hydrogen), listOf(hydrogen))))
        val ids = listOf("gemini-3.8-flash", "gemini-4-carbon", hydrogen, helium)
        val directory = ModelDirectory(ids.map { CatalogModel(it, AudioProtocol.GEMINI, true) })
        val audio = directory.pickerChoices(true, book.recommendedIds(google, true))
        assertEquals(listOf(helium, hydrogen) + ids.take(2), audio.map { it.model.id })
        assertEquals(listOf(true, true, false, false), audio.map { it.recommended })
        val text = directory.pickerChoices(false, book.recommendedIds(google, false))
        assertEquals(listOf(hydrogen) + ids.filter { it != hydrogen }, text.map { it.model.id })
        assertEquals(listOf(hydrogen), text.filter { it.recommended }.map { it.model.id })
        assertEquals(ids, directory.options(false))
        assertTrue(book.recommendedIds(qwen, false).isEmpty())
    }

    @Test fun matchingRemoteReleaseKeepsBundledQwenRecommendationsAndDefault() {
        val registry = ModelRules(write = { fail("Same-version refresh must not rewrite the cache") })
        assertTrue(registry.install(RuleBook.update(RuleBook.bundled.source)))
        val book = registry.current()
        assertSame(RuleBook.bundled, book)
        val omni = "qwen3.8-omni-flash"
        for (service in listOf(qwen, ModelService.BEIJING, ModelService.DASHSCOPE)) {
            assertEquals(listOf(asr, file, omni), book.recommendedIds(service, whisper = true))
            assertEquals(AudioProtocol.OMNI, book[service, omni]?.audio)
            assertEquals(file, book.whisperDefault(service))
            assertEquals(listOf(max, flash), book.recommendedIds(service, whisper = false))
        }
    }

    @Test fun onlyEligibleExactIdsCanBePromotedAcrossQwenOrigins() = runBlocking {
        val book = RuleBook.update(release(qwen, ModelRecommendations(listOf(asr, file), listOf(max, flash))))
        for (service in listOf(qwen, ModelService.BEIJING, ModelService.DASHSCOPE)) {
            val directory = fetchDirectory(service, "fixture") {
                """{"output":{"total":7,"page_no":1,"page_size":100,"models":[
                    {"model":"$file"},{"model":"$asr"},{"model":"qwen3.5-omni-plus"},
                    {"model":"$max"},{"model":"deepseek-v4.1-flash"},{"model":"$flash"},{"model":"glm-5.4"}
                ]}}"""
            }.resolved(book)
            val audio = directory.pickerChoices(true, book.recommendedIds(service, true))
            assertEquals(listOf(asr, file, "qwen3.5-omni-plus"), audio.map { it.model.id })
            assertEquals(listOf(AudioProtocol.SHORT, AudioProtocol.FILE, AudioProtocol.OMNI), audio.map { it.model.audio })
            val text = directory.pickerChoices(false, book.recommendedIds(service, false))
            assertEquals(listOf(max, flash, "deepseek-v4.1-flash", "glm-5.4"), text.map { it.model.id })
            assertEquals(listOf(true, true, false, false), text.map { it.recommended })
        }
        assertTrue(book.recommendedIds(ModelService.DEEPSEEK, false).isEmpty())
    }

    @Test fun missingBlockedOrIncompatibleRecommendationsNeverCreateChoices() = runBlocking {
        val book = RuleBook.update(release(google, ModelRecommendations(listOf(helium, hydrogen), listOf(helium))))
        val directory = fetchDirectory(google, "fixture") {
            """{"models":[
                {"name":"models/$helium","supportedGenerationMethods":["generateContent"],"inputModalities":["TEXT"]},
                {"name":"models/gemini-3.8-flash","supportedGenerationMethods":["generateContent"]}
            ]}"""
        }.resolved(book)
        val audio = directory.pickerChoices(true, book.recommendedIds(google, true))
        assertEquals("gemini-3.8-flash", audio.single().model.id)
        assertFalse(audio.single().recommended)
        val text = directory.pickerChoices(false, book.recommendedIds(google, false))
        assertEquals(helium, text.first().model.id)
        assertTrue(text.first().recommended)
        assertFalse(text.any { it.model.id == hydrogen })
        assertTrue(ModelDirectory(emptyList()).pickerChoices(true, listOf(helium)).isEmpty())
    }

    @Test fun oldRulesAndInvalidOrConflictingRecommendations() {
        val legacy = Json.encodeToString(base.copy(version = 1, recommendations = emptyMap()))
        assertFalse(legacy.contains("recommendations"))
        val old = RuleBook.update(legacy)
        assertTrue(old.recommendedIds(google, true).isEmpty())
        val registry = ModelRules()
        assertFalse(registry.install(old))
        assertEquals(RuleBook.bundled.version, registry.current().version)
        for (raw in listOf(
            release(google, ModelRecommendations(listOf(helium, helium))),
            release(google, ModelRecommendations(translation = listOf(helium, helium))),
            release(google, ModelRecommendations(listOf("unlisted"))),
            release(google, ModelRecommendations(listOf(asr))),
            release(qwen, ModelRecommendations(listOf(max))),
            release(qwen, ModelRecommendations(translation = listOf(file))),
            release(ModelService.BEIJING, ModelRecommendations()),
            release(qwen, ModelRecommendations(listOf(asr))).replace("\"whisper\"", "\"notAUse\""),
        )) assertTrue(runCatching { RuleBook.update(raw) }.isFailure)
    }

    @Test fun manualRefreshAndRestartChangePresentationOnly() = runBlocking {
        val prefs = mutableMapOf<String, String>()
        val scope = google.scope("fixture")
        var checks = 0
        var fetches = 0
        fun store() = ModelCatalog({ prefs[it] }, { key, value -> prefs[key] = value },
            ModelRules({ prefs[RULES_PREF] }, { prefs[RULES_PREF] = it }) {
                val ids = if (++checks == 1) listOf(helium) else listOf(hydrogen)
                RuleBook.update(release(google, ModelRecommendations(ids), checks.toLong()))
            })
        fun picker() = CatalogRequests(store(), this) { service, token ->
            fetches++
            fetchDirectory(service, token) {
                """{"models":[
                    {"name":"models/$hydrogen","supportedGenerationMethods":["generateContent"]},
                    {"name":"models/$helium","supportedGenerationMethods":["generateContent"]}
                ]}"""
            }
        }
        suspend fun top(requests: CatalogRequests, refresh: Boolean): String {
            requests.open(true, google, "fixture", refresh)
            withTimeout(5_000) { while (requests.loading(scope)) delay(5) }
            val rows = requests.directory(scope, google)!!.pickerChoices(true, requests.recommendedIds(google, true))
            assertEquals(listOf(true, false), rows.map { it.recommended })
            return rows.first().model.id
        }
        val first = picker()
        assertEquals(helium, top(first, false))
        val original = prefs.getValue(scope)
        assertEquals(helium, top(picker(), false))
        assertEquals(hydrogen, top(first, true))
        assertEquals(hydrogen, top(picker(), false))
        assertEquals(2, checks)
        assertEquals(2, fetches)
        assertEquals(original, prefs.getValue(scope))
    }
}
