package com.nanahoshi.audioplayer.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExternalSubtitleDialogAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val actions = listOf(
        R.string.subtitle_picker_link_original,
        R.string.subtitle_picker_import_copy_to_app,
        R.string.common_cancel,
    )
    private val events = mutableListOf<Int>()

    private fun show(scale: Float, busy: Boolean = false) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                MaterialTheme {
                    ExternalSubtitleChoiceDialog(
                        displayName = if (scale == 1f) "binding.lrc" else "long-name-".repeat(20) + ".lrc",
                        busy = busy,
                        onLink = { events += 0 },
                        onCopy = { events += 1 },
                        onDismiss = { events += 2 },
                    )
                }
            }
        }
    }

    private fun button(id: Int) = compose.onNodeWithText(
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id),
    )

    private fun verifyActions(scale: Float) {
        show(scale)
        val bounds = actions.map { button(it).getUnclippedBoundsInRoot() }
        bounds.zipWithNext().forEach { (above, below) ->
            assertTrue("Actions must be distinct rows: $bounds", below.top - above.bottom >= 7.5.dp)
        }
        actions.forEachIndexed { index, id ->
            button(id).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .performTouchInput { click() }
            compose.runOnIdle { assertEquals((0..index).toList(), events) }
        }
    }

    @Test fun linkCopyAndCancelAreSeparateTouchTargets() = verifyActions(1f)

    @Test fun largeFontAndLongNameKeepAllActionsReachable() = verifyActions(2f)

    @Test fun busyDisablesAllThreeActions() {
        show(1f, busy = true)
        actions.forEach { button(it).assertIsNotEnabled() }
    }
}
