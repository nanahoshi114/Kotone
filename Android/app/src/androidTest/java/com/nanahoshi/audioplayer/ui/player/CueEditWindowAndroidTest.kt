package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class CueEditWindowAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun landscapeKeyboardLeavesFieldAndActionsOnOneRowWithoutLosingFocus() {
        val height = mutableStateOf(360)
        val draft = mutableStateOf("test")
        var saved = ""
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MaterialTheme {
                    // Match the dialog host: only the editor shrinks, not the focused Compose root.
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CueEditContent(
                            true, draft.value, null, 0L, false,
                            onChange = { draft.value = it },
                            onSave = { saved = draft.value },
                            onDismiss = {},
                            modifier = Modifier.requiredSize(660.dp, height.value.dp),
                        )
                    }
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        compose.runOnIdle { height.value = 97 }
        field.assertIsFocused().assertIsDisplayed().performTextReplacement("edited")
        val save = compose.onNodeWithText(context.getString(R.string.common_save))
        val cancel = compose.onNodeWithText(context.getString(R.string.common_cancel))
        val rects = listOf(field, cancel, save).map { it.assertIsDisplayed().getUnclippedBoundsInRoot() }
        assertTrue(rects.all { it.bottom - it.top >= 48.dp && it.right - it.left >= 48.dp })
        assertTrue(rects.zipWithNext().all { (a, b) -> a.right <= b.left })
        save.performClick()
        compose.runOnIdle {
            assertEquals("edited", saved)
            height.value = 360
        }
        field.assertIsFocused().assertTextContains("edited")
    }

    @Test fun obstructingImeCannotExposeTinyActionsOrDiscardDraft() {
        val height = mutableStateOf(97)
        val draft = mutableStateOf("before")
        var saves = 0
        var dismissals = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CueEditContent(
                            true, draft.value, null, 0L, false,
                            onChange = { draft.value = it },
                            onSave = { saves++ },
                            onDismiss = { dismissals++ },
                            modifier = Modifier.requiredSize(660.dp, height.value.dp).testTag("ime-space"),
                        )
                    }
                }
            }
        }
        val field = compose.onNode(hasSetTextAction())
        val cancel = compose.onNodeWithText(context.getString(R.string.common_cancel))
        val save = compose.onNodeWithText(context.getString(R.string.common_save))
        field.performClick().performTextReplacement("draft")
        for (obstructed in listOf(10, 47)) {
            compose.runOnIdle { height.value = obstructed }
            // Density is fixed to 1 above. Only the visible clip can be shorter, not the field.
            field.assertIsFocused()
            assertTrue(field.fetchSemanticsNode().size.height >= 48)
            save.assertDoesNotExist()
            cancel.assertDoesNotExist()
            compose.onNodeWithTag("ime-space").performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(0, saves)
                assertEquals(0, dismissals)
                assertEquals("draft", draft.value)
                height.value = 97
            }
            field.assertIsDisplayed().assertIsFocused().assertTextContains("draft")
            for (node in listOf(field, cancel, save)) {
                val bounds = node.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.height >= 48f && bounds.width >= 48f)
            }
        }
        save.performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, saves)
            assertEquals(0, dismissals)
        }
    }

    @Test fun narrowShortWindowRetainsAccessibleActionsAndValidation() {
        var cancelled = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MaterialTheme {
                    CueEditContent(
                        true, "", null, 0L, false,
                        onChange = {}, onSave = {}, onDismiss = { cancelled = true },
                        modifier = Modifier.requiredSize(300.dp, 96.dp).testTag("short-window"),
                    )
                }
            }
        }
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.subtitle_edit_original_required)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.a11y_save_cue_edit))
            .assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithContentDescription(context.getString(R.string.a11y_cancel_cue_edit))
            .assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(cancelled) }
    }

    // Both 2x font cases must keep the whole key hint on screen:
    // a truncated hint would hide that saving an empty translation clears the cue.
    private fun assertNarrowShortHintWhole(editingOriginal: Boolean, hintRes: Int, width: Int = 300) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MaterialTheme {
                    CueEditContent(
                        editingOriginal, "", null, 0L, false,
                        onChange = {}, onSave = {}, onDismiss = {},
                        modifier = Modifier.requiredSize(width.dp, 96.dp).testTag("short-window"),
                    )
                }
            }
        }
        val field = compose.onNode(hasSetTextAction()).assertIsDisplayed()
        val hint = compose.onNodeWithText(context.getString(hintRes)).assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        hint.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        compose.runOnIdle {
            assertEquals(1, layouts.size)
            val layout = layouts.single()
            assertFalse("hint overflow: ${layout.size}", layout.hasVisualOverflow)
            assertEquals("hint wraps", 1, layout.lineCount)
            assertFalse("hint ellipsized", layout.isLineEllipsized(0))
            val hintText = context.getString(hintRes)
            assertEquals(hintText, layout.layoutInput.text.text)
            // The visible end must reach the full string, not an ellipsized prefix.
            assertEquals(hintText.length, layout.getLineEnd(0, visibleEnd = true))
        }
        val texts = listOf(
            compose.onNodeWithContentDescription(context.getString(R.string.a11y_cancel_cue_edit)),
            compose.onNodeWithContentDescription(context.getString(R.string.a11y_save_cue_edit)),
        )
        val fieldRect = field.getUnclippedBoundsInRoot()
        val hintRect = hint.getUnclippedBoundsInRoot()
        val actionRects = texts.map { it.assertIsDisplayed().getUnclippedBoundsInRoot() }
        val window = compose.onNodeWithTag("short-window").getUnclippedBoundsInRoot()
        assertTrue((listOf(fieldRect, hintRect) + actionRects).all {
            it.left >= window.left && it.right <= window.right && it.top >= window.top && it.bottom <= window.bottom
        })
        assertTrue((listOf(hintRect) + actionRects).all { it.left >= fieldRect.right })
        assertTrue(actionRects.all { it.bottom - it.top >= 48.dp && it.right - it.left >= 48.dp })
        assertTrue(actionRects[0].right <= actionRects[1].left)
        // Field and trailing column stack without touching the actions' rows.
        assertTrue(hintRect.bottom <= actionRects[0].top)
        assertTrue(fieldRect.right - fieldRect.left >= if (width >= 300) 96.dp else 64.dp)
    }

    @Test fun narrowPhoneRetainsClearHintAfterDialogMargins() {
        // A 300 dp window loses 16 dp on both sides before the surface is measured.
        assertNarrowShortHintWhole(false, R.string.subtitle_edit_translation_clear_hint, width = 268)
    }

    @Test fun narrowShortTranslationEditKeepsWholeClearHintAtDoubleFontScale() {
        assertNarrowShortHintWhole(false, R.string.subtitle_edit_translation_clear_hint)
    }

    @Test fun narrowShortOriginalEditKeepsWholeRequiredHintAtDoubleFontScale() {
        assertNarrowShortHintWhole(true, R.string.subtitle_edit_original_required)
    }
}
