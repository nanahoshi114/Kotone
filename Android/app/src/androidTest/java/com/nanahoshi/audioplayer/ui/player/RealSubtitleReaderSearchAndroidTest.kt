package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.playback.SubtitleCue
import com.nanahoshi.audioplayer.playback.SubtitleDisplayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RealSubtitleReaderSearchAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun remountKeepsManuallyReadPositionOffsetAndCursorAndNextStillLocates() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val cues = (0 until 90).map { index ->
            SubtitleCue(index * 1000L, index * 1000L + 900L, "line $index" + if (index % 25 == 2) " needle" else "")
        }
        var mounted by mutableStateOf(true)
        lateinit var reader: SubtitleReaderState
        compose.setContent {
            MaterialTheme {
                val state = rememberSubtitleReaderState(41L)
                SideEffect { reader = state }
                Box(Modifier.requiredSize(320.dp, 320.dp)) {
                    if (mounted) {
                        SubtitleReader(
                            mediaId = 41L, cues = cues, positionMs = 0L,
                            displayMode = SubtitleDisplayMode.ORIGINAL, translating = false, canDelete = false,
                            onDisplayMode = {}, onTranslate = {}, onStop = {}, polishing = false,
                            onPolish = {}, onStopPolish = {}, onDelete = {}, onSeek = {}, onBack = {},
                            canTranslate = false, handleBack = false, state = state,
                        )
                    }
                }
            }
        }
        compose.onNodeWithContentDescription(context.getString(R.string.a11y_subtitle_search_open)).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("needle")
        compose.waitForIdle()
        compose.onNodeWithContentDescription(context.getString(R.string.a11y_subtitle_search_next)).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, reader.matchCursor.intValue)
            assertFalse(reader.follow.following)
            assertTrue(reader.listState.layoutInfo.visibleItemsInfo.any { it.index == 2 })
        }
        val list = compose.onNode(hasScrollToIndexAction())
        // Start well away from the active hit irrespective of screen density or fling speed.
        list.performScrollToIndex(34)
        compose.waitForIdle()
        list.performTouchInput { swipeUp(durationMillis = 650) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue("first index: ${reader.listState.firstVisibleItemIndex}", reader.listState.firstVisibleItemIndex >= 34)
            assertFalse(reader.follow.following)
        }
        val visibleIndex = reader.listState.firstVisibleItemIndex
        val visibleOffset = reader.listState.firstVisibleItemScrollOffset
        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        compose.runOnIdle { mounted = true }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(visibleIndex, reader.listState.firstVisibleItemIndex)
            assertEquals(visibleOffset, reader.listState.firstVisibleItemScrollOffset)
            assertEquals(0, reader.matchCursor.intValue)
            assertFalse(reader.follow.following)
        }
        compose.onNodeWithContentDescription(context.getString(R.string.a11y_subtitle_search_next)).performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1, reader.matchCursor.intValue)
            assertTrue(reader.listState.layoutInfo.visibleItemsInfo.any { it.index == 27 })
        }
        compose.onNodeWithContentDescription(context.getString(R.string.a11y_subtitle_search_next)).performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(2, reader.matchCursor.intValue)
            assertTrue(reader.listState.layoutInfo.visibleItemsInfo.any { it.index == 52 })
        }
    }
}
