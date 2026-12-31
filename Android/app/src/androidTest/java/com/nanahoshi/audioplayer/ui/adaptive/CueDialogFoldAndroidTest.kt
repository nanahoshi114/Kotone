package com.nanahoshi.audioplayer.ui.adaptive

import android.os.SystemClock
import android.view.View
import android.view.inputmethod.InputMethodManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
        val dialog = field.fetchSemanticsNode().root as View
        val ime = WindowInsetsCompat.Type.ime()
        val safeTypes = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or ime
        val minTouch = with(density) { 48.dp.roundToPx() }

        // Root insets can report the target before the dialog finishes its IME animation.
        // Wait for both insets and layout, never for the expected side to match.
        fun awaitLayout(shown: Boolean): Insets {
            var previous: Pair<Insets, Rect>? = null
            var since = 0L
            compose.waitUntil(7_000) {
                val safe = compose.runOnUiThread {
                    val insets = ViewCompat.getRootWindowInsets(dialog) ?: return@runOnUiThread null
                    if (insets.isVisible(ime) == shown && (insets.getInsets(ime).bottom > 0) == shown) {
                        insets.getInsets(safeTypes)
                    } else null
                }
                val current = safe?.let { it to field.fetchSemanticsNode().boundsInWindow }
                val now = SystemClock.uptimeMillis()
                if (current != previous) {
                    previous = current
                    since = now
                }
                current != null && now - since >= 300
            }
            return checkNotNull(previous).first
        }

        field.performClick()
        for (shown in listOf(true, false)) {
            if (!shown) {
                compose.runOnIdle {
                    checkNotNull(dialog.context.getSystemService(InputMethodManager::class.java))
                        .hideSoftInputFromWindow(dialog.windowToken, 0)
                }
            }
            for (vertical in listOf(true, false)) {
                val extent = compose.runOnIdle { if (vertical) root.width else root.height }
                assertTrue(extent > 0)
                val edge = with(density) { extent.toDp() * 0.30f }
                val divider = Divider(edge - 16.dp, edge)
                compose.runOnIdle { fold.value = WindowFold(vertical, divider) }
                val padding = awaitLayout(shown)
                field.assertTextContains("draft")

                // The feature is in host-window coordinates; controls and insets belong to the dialog.
                val safe = compose.runOnIdle {
                    android.graphics.Rect(padding.left, padding.top,
                        dialog.rootView.width - padding.right, dialog.rootView.height - padding.bottom)
                }
                val offset = compose.runOnIdle {
                    val axis = if (vertical) 0 else 1
                    fun origin(view: View) = IntArray(2).also(view::getLocationOnScreen)[axis]
                    origin(root) - origin(dialog.rootView)
                }
                val start = with(density) { divider.start.roundToPx() } + offset
                val end = with(density) { divider.end.roundToPx() } + offset
                val before = start - if (vertical) safe.left else safe.top
                val after = (if (vertical) safe.right else safe.bottom) - end
                val trailing = after > before
                val info = "ime=$shown vertical=$vertical safe=$safe fold=$start..$end before=$before after=$after"
                if (!shown) assertTrue(info, trailing)
                for (node in listOf(field, save, cancel)) {
                    val semantics = node.assertIsDisplayed().fetchSemanticsNode()
                    val bounds = semantics.boundsInWindow
                    // The multi-line field can extend inside its own scrolling body, unlike actions.
                    val scrollableField = node === field && hasAnyAncestor(hasScrollAction()).matches(semantics)
                    assertTrue("$info clipped=$bounds size=${semantics.size}",
                        bounds.width >= semantics.size.width - 1 &&
                            (scrollableField || bounds.height >= semantics.size.height - 1))
                    val message = "$info bounds=$bounds"
                    assertTrue(message, bounds.width >= minTouch && bounds.height >= minTouch)
                    assertTrue(message, bounds.left >= safe.left - 1 && bounds.top >= safe.top - 1 &&
                        bounds.right <= safe.right + 1 && bounds.bottom <= safe.bottom + 1)
                    val origin = semantics.positionInWindow
                    val fits = if (trailing) {
                        (if (vertical) origin.x else origin.y) >= end - 1
                    } else {
                        (if (vertical) origin.x + semantics.size.width else origin.y + semantics.size.height) <= start + 1
                    }
                    assertTrue(message, fits)
                }
            }
        }
    }
}
