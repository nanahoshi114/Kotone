package com.nanahoshi.audioplayer.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.*
import com.nanahoshi.audioplayer.ui.settings.CatalogRequests
import com.nanahoshi.audioplayer.ui.settings.CloudModelPicker
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CloudModelPickerAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowWhisperFieldEllipsizesButDialogShowsTheFullId() {
        val service = ModelService.BEIJING
        val key = "picker-fixture"
        val id = "vendor/omni-very-long-model-name-for-narrow-settings-2026-12-14"
        val prefs = mutableMapOf<String, String>()
        val catalog = ModelCatalog({ prefs[it] }, { k, v -> prefs[k] = v })
        catalog.publish(service.scope(key), ModelDirectory(listOf(CatalogModel(id, AudioProtocol.OMNI, false))))
        compose.setContent {
            val scope = rememberCoroutineScope()
            val requests = remember { CatalogRequests(catalog, scope) { _, _ -> error("Cached directory expected") } }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme {
                    Box(Modifier.width(220.dp)) {
                        CloudModelPicker(requests, service, key, id, whisper = true) {}
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(id, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        assertTrue(layouts.single().isLineEllipsized(0))
        compose.onNodeWithText(id)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
            .performClick()
        layouts.clear()
        compose.onNode(hasText(id) and hasAnyAncestor(isDialog()), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val full = layouts.single()
        assertEquals(id, full.layoutInput.text.text)
        assertEquals(id.length, full.getLineEnd(full.lineCount - 1, visibleEnd = true))
        assertFalse(full.isLineEllipsized(full.lineCount - 1))
    }

    @Test fun recommendedRowComesFirstAndClickReturnsRawId() {
        val strings = InstrumentationRegistry.getInstrumentation().targetContext
        val service = ModelService.BEIJING
        val key = "picker-fixture"
        val normal = "deepseek-v4.1-flash"
        val promoted = "deepseek-v4.1-flash-1214"
        val label = strings.getString(R.string.catalog_recommended_model, promoted)
        val source = Json.decodeFromString<RuleFile>(RuleBook.bundled.source)
        val next = source.copy(
            version = source.version + 1,
            recommendations = mapOf(ModelService.QWEN to ModelRecommendations(translation = listOf(promoted))),
        )
        val raw = Json.encodeToString(next)
        val prefs = mutableMapOf<String, String>()
        val catalog = ModelCatalog({ prefs[it] }, { id, value -> prefs[id] = value }, ModelRules(read = { raw }))
        catalog.publish(service.scope(key), ModelDirectory(listOf(normal, promoted).map { CatalogModel(it, null, true) }))
        val selected = mutableStateOf("")
        compose.setContent {
            val scope = rememberCoroutineScope()
            val requests = remember { CatalogRequests(catalog, scope) { _, _ -> error("Cached directory expected") } }
            MaterialTheme {
                CloudModelPicker(requests, service, key, selected.value, whisper = false) { selected.value = it }
            }
        }
        compose.onNodeWithText(strings.getString(R.string.catalog_choose)).performClick()
        val first = compose.onNodeWithText(label)
        val second = compose.onNodeWithText(normal)
        assertTrue(first.getUnclippedBoundsInRoot().top < second.getUnclippedBoundsInRoot().top)
        compose.runOnIdle { assertEquals("", selected.value) }
        first.performScrollTo().performClick()
        compose.runOnIdle { assertEquals(promoted, selected.value) }
        compose.onNodeWithText(label).assertIsDisplayed()
    }
}
