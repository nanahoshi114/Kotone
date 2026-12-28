package com.nanahoshi.audioplayer.ui.player

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.playback.ChannelMode
import com.nanahoshi.audioplayer.playback.ChannelStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlayerSheetGestureAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun audioTuningSheetIgnoresTitleSwipeAndClosesFromButton() {
        verifySheet(R.string.player_audio_tuning) { dismiss ->
            AudioTuningSheet(
                repeatMode = 0,
                onRepeatModeChange = {},
                playbackSpeed = 1f,
                onPlaybackSpeedChange = {},
                channelMode = ChannelMode.NORMAL,
                channelStatus = ChannelStatus.BYPASSED,
                onChannelModeChange = {},
                onDismiss = dismiss,
            )
        }
    }

    @Test
    fun bookmarksSheetIgnoresTitleSwipeAndClosesFromButton() {
        verifySheet(R.string.player_bookmarks) { dismiss ->
            BookmarksSheet(
                contentKey = "test-track",
                bookmarks = emptyList(),
                trialActive = false,
                onJump = {},
                onAddBookmark = {},
                onDeleteBookmark = {},
                onDismiss = dismiss,
            )
        }
    }

    private fun verifySheet(titleRes: Int, sheet: @Composable (() -> Unit) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val title = context.getString(titleRes)
        val open = mutableStateOf(true)
        var dismissals = 0
        compose.setContent {
            MaterialTheme {
                if (open.value) {
                    sheet {
                        dismissals++
                        open.value = false
                    }
                }
            }
        }

        // Material 3's default handle remains clickable even when dragging is disabled.
        val handle = context.getString(androidx.compose.material3.R.string.m3c_bottom_sheet_drag_handle_description)
        compose.onNodeWithContentDescription(handle).assertDoesNotExist()
        compose.onNodeWithText(title).assertIsDisplayed().performTouchInput {
            swipe(
                start = Offset(centerX, centerY),
                end = Offset(centerX, centerY + 220.dp.toPx()),
                durationMillis = 430,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText(title).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(0, dismissals)
            assertEquals(true, open.value)
        }

        compose.onNodeWithContentDescription(context.getString(R.string.a11y_close)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, dismissals) }
    }
}
