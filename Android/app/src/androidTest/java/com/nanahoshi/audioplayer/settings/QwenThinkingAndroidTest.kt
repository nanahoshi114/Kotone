package com.nanahoshi.audioplayer.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.*
import com.nanahoshi.audioplayer.ui.settings.CatalogRequests
import com.nanahoshi.audioplayer.ui.settings.CloudModelPicker
import com.nanahoshi.audioplayer.ui.settings.ModelThinkingSettings
import com.nanahoshi.audioplayer.withIsolatedApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QwenThinkingAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val service = ModelService.BEIJING
    private val key = "catalog-test"
    private fun text(id: Int) =
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext.getString(id))

    @Test fun excludedSelectionRequiresReselectAndCannotReappearInTheCachedPicker() {
        val blocked = listOf(
            "decision-model", "qwen-deep-research", "qwen-deep-research-2025-12-15", "qwen-doc-turbo",
            "qwen3.5-27b", "qwen3.5-35b-a3b", "qwen3.5-122b-a10b", "qwen3.5-397b-a17b",
            "qwen3.6-27b", "qwen3.6-35b-a3b", "qwen3.8-27b", "qwen3.8-2.4t-a95b",
            "qwen4-35b-a3b", "deepseek-r1-distill-qwen-1.5b",
        )
        val facts = (blocked + listOf("qwen4-max", "qwen3.5-plus")).map {
            ModelFacts(it, textIn = true, textOut = true, generate = true, reasoning = true)
        }
        val prefs = mutableMapOf<String, String>()
        val catalog = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value })
        catalog.publish(service.scope(key), ModelDirectory(emptyList(), service, facts))
        val selected = mutableStateOf("qwen3.5-122b-a10b")
        compose.setContent {
            val scope = rememberCoroutineScope()
            val requests = remember { CatalogRequests(catalog, scope) { _, _ -> error("Unexpected refresh") } }
            MaterialTheme {
                CloudModelPicker(requests, service, key, selected.value, whisper = false) { selected.value = it }
            }
        }
        text(R.string.catalog_reselect).assertIsDisplayed()
        compose.onNodeWithText(selected.value).performClick()
        for (id in blocked) {
            compose.onNode(hasText(id) and hasAnyAncestor(isDialog())).assertDoesNotExist()
        }
        compose.runOnIdle { assertEquals("qwen3.5-122b-a10b", selected.value) }
        compose.onNodeWithText("qwen3.5-plus").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("qwen3.5-plus", selected.value) }
        text(R.string.catalog_reselect).assertDoesNotExist()
    }

    @Test fun translationSwitchShowsOnlyRealFlashLevelsAndSelectionsSurviveReload() = runBlocking {
        withIsolatedApp { app ->
            val store = CredentialStore(app)
            val platform = TranslatePlatform.QWEN
            val flash = "deepseek-v4.1-flash-1214"
            val directory = fetchDirectory(service, key) {
                """{"output":{"total":2,"page_no":1,"page_size":100,"models":[
                    {"model":"$flash","capabilities":["TG","Reasoning"]},{"model":"glm-5.3","capabilities":["TG"]}]}}"""
            }
            store.catalog.publish(service.scope(key), directory)
            store.saveTranslate(platform, key, flash, service)
            val config = mutableStateOf(store.translateConfig())
            compose.setContent {
                MaterialTheme {
                    Column {
                        val saved = config.value
                        ModelThinkingSettings(saved.controls, platform, saved.thinking, saved.effort,
                            { store.saveTranslateThinking(it); config.value = store.translateConfig() },
                            { store.saveTranslateEffort(platform, it); config.value = store.translateConfig() })
                    }
                }
            }
            text(R.string.settings_thinking_effort).assertDoesNotExist()
            text(R.string.settings_deep_thinking).assertIsOff().performClick()
            text(R.string.settings_effort_medium).assertDoesNotExist()
            text(R.string.settings_effort_xhigh).assertDoesNotExist()
            text(R.string.settings_effort_high).assertIsSelected()
            for ((res, effort) in listOf(R.string.settings_effort_low to "low",
                R.string.settings_effort_high to "high", R.string.settings_effort_max to "max")) {
                text(res).assertIsDisplayed().performClick().assertIsSelected()
                val reloaded = CredentialStore(app).translateConfig()
                assertEquals(flash, reloaded.model)
                assertEquals(effort, translationThinkingFields(reloaded)["reasoning_effort"])
            }
            text(R.string.settings_deep_thinking).performClick()
            text(R.string.settings_thinking_effort).assertDoesNotExist()
            assertEquals(mapOf("enable_thinking" to false), translationThinkingFields(store.translateConfig()))
            store.saveTranslate(platform, key, "glm-5.3", service)
            config.value = store.translateConfig()
            text(R.string.settings_deep_thinking).assertDoesNotExist()
            text(R.string.catalog_thinking_always).assertIsDisplayed()
            text(R.string.settings_effort_low).performClick().assertIsSelected()
            assertEquals(mapOf("reasoning_effort" to "low"), translationThinkingFields(store.translateConfig()))
        }
    }

    @Test fun omniModesSurviveReopenAndQueuedModelDoesNotBorrowAnotherModelsSettings() = runBlocking {
        withIsolatedApp { app ->
            val store = CredentialStore(app)
            val modern = "qwen3.8-omni-flash"
            val old = "qwen3-omni-flash"
            val plain = "qwen3.5-omni-plus"
            val directory = fetchDirectory(service, key) {
                val items = listOf(modern, old, plain).joinToString {
                    """{"model":"$it","capabilities":["Multimodal-Omni"]}"""
                }
                """{"output":{"total":3,"page_no":1,"page_size":100,"models":[$items]}}"""
            }
            store.catalog.publish(service.scope(key), directory)
            val selected = mutableStateOf(modern)
            fun select(model: String) {
                store.saveWhisper(service.origin, key, WHISPER_MODEL_QWEN, model)
                selected.value = model
            }
            select(modern)
            val version = mutableStateOf(0)
            compose.setContent {
                MaterialTheme {
                    Column {
                        val model = selected.value
                        val controls = directory.models.single { it.id == model }.parameters(service)
                        version.value
                        val current = store.qwenOmniThinking(model, controls)
                        ModelThinkingSettings(controls, TranslatePlatform.QWEN, current.enabled == true, current.effort.orEmpty(),
                            { store.saveQwenOmniThinking(model, it); version.value++ },
                            { store.saveQwenOmniEffort(model, it); version.value++ })
                    }
                }
            }
            text(R.string.settings_deep_thinking).assertIsOn()
            text(R.string.settings_effort_xhigh).assertIsSelected()
            text(R.string.settings_effort_high).assertDoesNotExist()
            text(R.string.settings_effort_medium).performClick().assertIsSelected()
            text(R.string.settings_effort_low).performClick().assertIsSelected()
            text(R.string.settings_deep_thinking).performClick()
            text(R.string.settings_thinking_effort).assertDoesNotExist()
            val route = QwenRoute(service.origin, modern)
            assertEquals(QwenOmniThinking(false), CredentialStore(app).qwenOmniThinking(route))
            text(R.string.settings_deep_thinking).performClick()
            text(R.string.settings_effort_low).assertIsSelected()
            select(old)
            text(R.string.settings_deep_thinking).assertIsOff().performClick()
            text(R.string.settings_thinking_effort).assertDoesNotExist()
            select(plain)
            text(R.string.settings_deep_thinking).assertDoesNotExist()
            text(R.string.settings_thinking_effort).assertDoesNotExist()
            val reloaded = CredentialStore(app)
            assertEquals(QwenOmniThinking(true, "low"), reloaded.qwenOmniThinking(route))
            assertEquals(QwenOmniThinking(true), reloaded.qwenOmniThinking(QwenRoute(service.origin, old)))
            assertEquals(QwenOmniThinking(), reloaded.qwenOmniThinking(QwenRoute(service.origin, plain)))
            assertFalse(reloaded.translateThinking())
            assertFalse(reloaded.whisperGeminiThinking())
        }
    }
}
