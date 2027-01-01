package com.nanahoshi.audioplayer.data

import com.nanahoshi.audioplayer.ui.settings.CatalogRequests
import java.io.IOException
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class CloudModelCatalogTest {
    private val key = "catalog-fixture"
    private val google = ModelService.GOOGLE
    private fun gemini(id: String, extra: String = "") =
        """{"name":"models/$id","supportedGenerationMethods":["generateContent"]$extra}"""

    @Test fun googlePaginatesAndRejectsUnknownModelsAndContradictions() = runBlocking {
        var count = 0
        val result = fetchDirectory(google, key) { request ->
            assertNull(request.body)
            assertEquals("GET", request.method)
            assertEquals(key, request.header("x-goog-api-key"))
            assertNull(request.header("Authorization"))
            assertFalse(key in request.url.toString())
            when (++count) {
                1 -> """{"models":[${gemini(GEMINI_DEFAULT_MODEL)},${gemini("gemini-4-neon")},
                    ${gemini("gemini-3.8-flash-test")},${gemini("gemini-2.5-flash")},
                    {"name":"models/gemini-2.5-flash-lite","supportedGenerationMethods":["embedContent"]}],
                    "nextPageToken":"a+b?&"}"""
                else -> {
                    assertEquals("a+b?&", request.url.queryParameter("pageToken"))
                    """{"models":[${gemini(GEMINI_DEFAULT_MODEL)},
                        ${gemini("gemini-4-carbon", ""","inputModalities":["TEXT"]""")},
                        ${gemini("gemini-4-neon", ""","outputModalities":["IMAGE"]""")}]}"""
                }
            }
        }
        assertEquals(2, count)
        assertEquals(listOf(GEMINI_DEFAULT_MODEL), result.options(true))
        assertEquals(setOf(GEMINI_DEFAULT_MODEL, "gemini-4-carbon"), result.options(false).toSet())
    }

    @Test fun qwenSeparatesThreeAudioProtocolsFromInstructionModels() = runBlocking {
        val ids = listOf(
            QWEN_FILE_MODEL, QWEN_CONTEXT_ASR, "qwen3.8-omni-flash", "qwen3.8-flash",
            "qwen-mt-plus", "qwen3.8-omni-flash-realtime", "text-embedding-v4", "qwen-audio-tts",
            "qwen-audio-4-asr-2026-12-01", "qwen3.5-omni-plus", "qwen3.5-flash",
        )
        val result = fetchDirectory(ModelService.BEIJING, key) { request ->
            assertEquals("Bearer $key", request.header("Authorization"))
            assertEquals("/api/v1/models", request.url.encodedPath)
            val page = request.url.queryParameter("page_no")!!.toInt()
            val rows = ids.chunked(6)[page - 1].joinToString(",") {
                when (it) {
                    "qwen3.5-omni-plus" -> """{"model":"$it","inference_metadata":{"request_modality":["Text"]}}"""
                    "qwen3.5-flash" -> """{"model":"$it","capabilities":["TTS"]}"""
                    QWEN_CONTEXT_ASR -> """{"model":"$it","capabilities":["ASR"]}"""
                    else -> """{"model":"$it"}"""
                }
            }
            """{"output":{"total":${ids.size},"page_no":$page,"page_size":6,"models":[$rows]}}"""
        }
        assertEquals(ids.take(3).toSet(), result.options(true).toSet())
        assertEquals(listOf("qwen3.8-flash"), result.options(false))
        assertEquals(setOf(AudioProtocol.OMNI, AudioProtocol.FILE, AudioProtocol.SHORT),
            result.models.mapNotNull { it.audio }.toSet())
    }

    @Test fun deepSeekHonorsModalitiesEffortsAndBudget() = runBlocking {
        val directory = fetchDirectory(ModelService.DEEPSEEK, key) {
            assertEquals("https://api.deepseek.com/models", it.url.toString())
            """{"data":[{"id":"deepseek-flash","input_modalities":["text","image"],"output_modalities":["text"],
                "max_output_tokens":9000,"effort":{"supported_levels":["high"]}},
                {"id":"deepseek-v4-pro","input_modalities":["image"]},{"id":"deepseek-unknown"}]}"""
        }
        assertTrue(directory.options(true).isEmpty())
        val model = directory.models.single()
        assertEquals("deepseek-flash", model.id)
        assertEquals(listOf("high"), model.efforts)
        assertEquals(9000, model.outputLimit)
    }

    @Test fun nativeOutputLimitsAndBadPagesCannotWidenTheList() = runBlocking {
        val service = ModelService.BEIJING
        val result = fetchDirectory(service, key) {
            """{"success":true,"code":null,"output":{"page_no":1,"page_size":3,"total":3,"models":[
                {"model":"qwen3.8-flash","model_info":{"max_output_tokens":4096}},
                {"model":"qwen3.8-max","model_info":{"max_output_tokens":12345,"reasoning_max_output_tokens":null}},
                {"model":"unrelated","inference_metadata":"unknown schema"}]}}"""
        }
        assertEquals("qwen3.8-max", result.models.single().id)
        assertEquals(12345, result.models.single().outputLimit)
        val err = runCatching {
            fetchDirectory(service, key) { request ->
                val page = request.url.queryParameter("page_no")
                """{"output":{"page_no":$page,"page_size":1,"total":2,"models":[{"model":"qwen3.8-max"}]}}"""
            }
        }.exceptionOrNull()
        assertTrue(err is DirectoryFormatFailure)
    }

    @Test fun malformedOrIncompleteListsDoNotBecomeEmptySuccess() = runBlocking {
        for ((service, response) in listOf(
            google to """{"data":[]}""", google to """{"models":[{}]}""",
            google to """{"models":[${gemini(GEMINI_DEFAULT_MODEL)}],"nextPageToken":"loop"}""",
            ModelService.BEIJING to """{"output":{"models":[],"page_no":1,"page_size":10,"total":2}}""",
            ModelService.BEIJING to """{"success":false,"output":{"models":[],"page_no":1,"page_size":1,"total":0}}""",
            ModelService.DEEPSEEK to """{"data":[{"id":"deepseek-flash","max_output_tokens":"bad"}]}""",
            ModelService.DEEPSEEK to """{"data":[],"has_more":true}""",
        )) {
            assertTrue(runCatching { fetchDirectory(service, key) { response } }.exceptionOrNull() is DirectoryFormatFailure)
        }
        assertTrue(fetchDirectory(google, key) { """{"models":[]}""" }.models.isEmpty())
    }

    @Test fun legacyRowsCannotRestoreDisabledModelsOrExpandOldUses() {
        val prefs = mutableMapOf<String, String>()
        val catalog = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value })
        val service = ModelService.BEIJING
        val blocked = "qwen3.5-27b"
        val old = ModelDirectory(listOf(
            CatalogModel(blocked, null, true),
            CatalogModel(QWEN_FILE_MODEL, AudioProtocol.FILE, true),
            CatalogModel("qwen4-max", null, true),
        ))
        catalog.publish(service.scope(key), old)
        val raw = prefs.toMap()
        assertNull(catalog.find(service, key, blocked))
        assertEquals(listOf("qwen4-max"), catalog.stored(service.scope(key), service)?.options(false))
        val file = requireNotNull(catalog.find(service, key, QWEN_FILE_MODEL))
        assertEquals(AudioProtocol.FILE, file.audio)
        assertFalse(file.language)
        assertTrue(catalog.find(service, key, "qwen4-max")!!.language)
        assertEquals(raw, prefs)
    }

    @Test fun catalogSurvivesReopenFailedPageAndEmptyRefreshWithoutLeakingKey() = runBlocking {
        val prefs = mutableMapOf<String, String>()
        fun store() = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value })
        var count = 0
        val owner = CatalogRequests(store(), this) { _, _ ->
            count++
            ModelDirectory(listOf(CatalogModel(GEMINI_DEFAULT_MODEL, AudioProtocol.GEMINI, true)))
        }
        val id = google.scope(key)
        owner.open(true, google, key, false)
        owner.open(true, google, key, true)
        yield()
        owner.open(true, google, key, false)
        owner.open(false, google, key, false)
        assertEquals(1, count)
        val restarted = CatalogRequests(store(), this) { service, value ->
            fetchDirectory(service, value) {
                if (it.url.queryParameter("pageToken") != null) throw IOException()
                """{"models":[${gemini("gemini-4-carbon")}],"nextPageToken":"2"}"""
            }
        }
        restarted.open(true, google, key, false)
        assertFalse(restarted.loading(id))
        restarted.open(true, google, key, true)
        withTimeout(4000) { while (restarted.loading(id)) delay(5) }
        assertNotNull(restarted.failure(id))
        assertEquals(listOf(GEMINI_DEFAULT_MODEL), restarted.options(id, google, true))
        assertEquals(listOf(GEMINI_DEFAULT_MODEL), restarted.options(id, google, false))
        assertNull(store().stored(google.scope("another"), google))
        assertNull(store().stored(ModelService.BEIJING.scope(key), ModelService.BEIJING))
        assertFalse(prefs.toString().contains(key))
        assertNotEquals(ModelService.BEIJING.scope(key), ModelService.DASHSCOPE.scope(key))
        val empty = CatalogRequests(store(), this) { _, _ -> ModelDirectory(emptyList()) }
        empty.open(true, google, key, true)
        yield()
        assertEquals(emptyList<String>(), empty.options(id, google, true))
        assertNull(store().find(google, key, GEMINI_DEFAULT_MODEL))
    }

    @Test fun staleResponseAfterSwitchCannotPublish() = runBlocking {
        val writes = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val picker = CatalogRequests(ModelCatalog({ null }, { id, _ -> writes += id }), this) { _, _ ->
            withContext(NonCancellable) { release.await() }
            ModelDirectory(emptyList())
        }
        picker.open(true, google, key, false)
        yield()
        picker.detach(true)
        picker.open(true, ModelService.BEIJING, "other", false)
        release.complete(Unit)
        val jobs = coroutineContext.job.children.toList()
        withTimeout(4000) { jobs.joinAll() }
        assertEquals(listOf(ModelService.BEIJING.scope("other")), writes)
    }
}
