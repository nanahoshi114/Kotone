package com.nanahoshi.audioplayer.ui.adaptive

import android.view.View
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.player.CueEditDialog
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CueDialogFoldAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editorAndButtonsStayOnOneSideOfWindowFeature() {
        val fold = mutableStateOf<WindowFold?>(null)
        lateinit var root: View
        lateinit var density: Density
        compose.setContent {
            root = LocalView.current.rootView
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowFold provides fold.value) {
                MaterialTheme {
                    CueEditDialog(0, "original", "draft", null, 0L, false, {}, { _, _, _ -> }, {})
                }
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val field = compose.onNode(hasSetTextAction())
        fun action(label: Int, icon: Int) = compose.onNode(
            hasText(context.getString(label)) or hasContentDescription(context.getString(icon)),
        )
        val save = action(R.string.common_save, R.string.a11y_save_cue_edit)
        val cancel = action(R.string.common_cancel, R.string.a11y_cancel_cue_edit)
        field.assertIsDisplayed()
        for (vertical in listOf(true, false)) {
            // Leave the larger side at least 70% of the window, even on a phone.
            val extent = compose.runOnIdle {
                with(density) { (if (vertical) root.width else root.height).toDp() }
            }
            assertTrue(extent > 0.dp)
            val edge = extent * 0.30f
            compose.runOnIdle { fold.value = WindowFold(vertical, Divider(edge - 16.dp, edge)) }
            compose.waitForIdle()
            field.assertTextContains("draft")
            for (node in listOf(field, save, cancel)) {
                val bounds = node.assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("fold at $edge, bounds $bounds", (if (vertical) bounds.left else bounds.top) >= edge - 1.dp)
            }
        }
    }
}
