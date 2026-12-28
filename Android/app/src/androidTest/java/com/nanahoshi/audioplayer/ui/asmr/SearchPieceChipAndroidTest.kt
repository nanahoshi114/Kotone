package com.nanahoshi.audioplayer.ui.asmr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SearchPieceChipAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun appliedFiltersInLazyRowHaveVisibleGlyphsAndRemoveOnlyTheClickedPiece() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pieces = listOf(SearchPiece(PieceKind.TAG, "ASMR"), SearchPiece(PieceKind.VA, "Alice"))
        val filters = mutableStateOf(pieces)
        compose.setContent {
            MaterialTheme {
                LazyRow(Modifier.width(328.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(filters.value, key = { it.name }) { piece ->
                        SearchPieceChip(
                            label = piece.caption(context),
                            onRemove = { filters.value = filters.value - piece },
                            modifier = Modifier.testTag(piece.name),
                        )
                    }
                }
            }
        }
        pieces.forEach { piece ->
            // The merged node includes the X and can have a non-zero width even when Text has none.
            val label = compose.onNodeWithText(piece.caption(context), useUnmergedTree = true)
            label.assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertTrue(layouts.single().size.width > 0)
            assertTrue(!layouts.single().isLineEllipsized(0))
        }
        compose.onNodeWithTag("ASMR").performClick()
        compose.runOnIdle { assertEquals(listOf(pieces.last()), filters.value) }
        compose.onNodeWithText(pieces.last().caption(context), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun longComposerFilterKeepsSpaceForCloseAtDoubleFontScale() {
        val label = "circle:" + "Kotone".repeat(24)
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MaterialTheme {
                    FlowRow(Modifier.width(240.dp)) {
                        SearchPieceChip(label, { clicks++ }, Modifier.testTag("chip"))
                    }
                }
            }
        }
        val chip = compose.onNodeWithTag("chip")
        val text = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        val rect = text.getUnclippedBoundsInRoot()
        assertTrue(rect.right > rect.left)
        assertTrue(chip.getUnclippedBoundsInRoot().right - rect.right >= 20.dp)
        chip.performClick()
        assertEquals(1, clicks)
    }
}
