package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.ui.adaptive.AdaptiveRole
import com.nanahoshi.audioplayer.ui.adaptive.layoutFor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class AdaptivePlayerAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun rightPanelSwitchAndSwipeDoNotDismissOrDuplicateTheCover() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val panel = mutableStateOf(PlayerRightPane.Subtitles)
        val width = mutableStateOf(640.dp)
        var dismissals = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                MaterialTheme {
                    val layout = layoutFor(AdaptiveRole.Player, width.value, 360.dp)
                    Box(Modifier.requiredSize(width.value, 360.dp), propagateMinConstraints = true) {
                        AdaptivePlayerLayout(
                            layout = layout,
                            showSubtitles = false,
                            panel = panel.value,
                            onPanel = { panel.value = it },
                            controls = { BasicText("controls", Modifier.testTag("actions")) },
                            cover = {
                                PlayerCoverPane(true, true, layout.split, { dismissals++ }, {}) {
                                    BasicText("cover", Modifier.testTag("cover"))
                                }
                            },
                            subtitles = { Box(Modifier.fillMaxSize().testTag("reader")) },
                            queue = { Box(Modifier.fillMaxSize().testTag("queue")) },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("reader").assertIsDisplayed().performTouchInput { swipeDown() }
        compose.onNodeWithText(context.getString(R.string.player_queue)).performClick()
        compose.onNodeWithTag("reader").assertDoesNotExist()
        compose.onNodeWithTag("queue").assertIsDisplayed().performTouchInput { swipeDown() }
        compose.onAllNodesWithTag("cover").assertCountEquals(1)
        compose.runOnIdle {
            assertEquals(0, dismissals)
            width.value = 360.dp
        }
        compose.onNodeWithTag("queue").assertDoesNotExist()
        compose.onNodeWithTag("actions").assertIsDisplayed()
        compose.onAllNodesWithTag("cover").assertCountEquals(1)
    }

    @Test fun panelFollowsQueueOccurrenceNotTrackOrCueArrival() {
        val restore = StateRestorationTester(compose)
        val occurrence = mutableStateOf(10L)
        val cues = mutableStateOf(true)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        restore.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                MaterialTheme {
                    val panels = rememberPlayerPanelState(occurrence.value)
                    val layout = layoutFor(AdaptiveRole.Player, 640.dp, 360.dp)
                    Box(Modifier.requiredSize(640.dp, 360.dp), propagateMinConstraints = true) {
                        AdaptivePlayerLayout(
                            layout = layout,
                            showSubtitles = panels.showSubtitles,
                            panel = panels.panel(cues.value),
                            onPanel = panels::select,
                            controls = {},
                            cover = {},
                            subtitles = { Box(Modifier.fillMaxSize().testTag("reader")) },
                            queue = { Box(Modifier.fillMaxSize().testTag("queue")) },
                        )
                    }
                }
            }
        }
        fun select(label: Int) = compose.onNodeWithText(context.getString(label)).performClick()
        compose.onNodeWithTag("reader").assertIsDisplayed()
        select(R.string.player_queue)
        select(R.string.player_subtitles)
        compose.runOnIdle { cues.value = false }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("reader").assertIsDisplayed()
        compose.runOnIdle { occurrence.value = 11L }
        compose.onNodeWithTag("queue").assertIsDisplayed()
        select(R.string.player_subtitles)
        select(R.string.player_queue)
        compose.runOnIdle { cues.value = true }
        compose.onNodeWithTag("queue").assertIsDisplayed()
        // Another occurrence of the same track has a distinct queue ID.
        compose.runOnIdle { occurrence.value = 12L }
        compose.onNodeWithTag("reader").assertIsDisplayed()
        compose.runOnIdle {
            occurrence.value = 13L
            cues.value = false
        }
        compose.onNodeWithTag("queue").assertIsDisplayed()
        compose.runOnIdle { cues.value = true }
        compose.onNodeWithTag("reader").assertIsDisplayed()
    }

    @Test fun singleStageAndTemporaryQueueSurviveSkipsButNotEmptyPlayback() {
        val restore = StateRestorationTester(compose)
        val occurrence = mutableStateOf<Long?>(10L)
        lateinit var panels: PlayerPanelState
        restore.setContent {
            panels = rememberPlayerPanelState(occurrence.value)
        }
        compose.runOnIdle {
            panels.select(PlayerRightPane.Subtitles)
            occurrence.value = 11L
        }
        compose.runOnIdle {
            assertEquals(true, panels.showSubtitles)
            assertEquals(PlayerRightPane.Queue, panels.panel(hasCues = false))
            panels.requestQueue(true)
            occurrence.value = 12L
        }
        compose.runOnIdle {
            assertEquals(true, panels.sheetVisible(split = false))
            assertEquals(false, panels.sheetVisible(split = true))
            assertEquals(PlayerRightPane.Queue, panels.panel(hasCues = true))
            panels.syncSplitStage(hasCues = true)
            occurrence.value = 13L
        }
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle {
            panels.syncSplitStage(hasCues = false)
            assertEquals(true, panels.sheetVisible(split = false))
            panels.requestQueue(false)
            assertEquals(true, panels.showSubtitles)
            assertEquals(PlayerRightPane.Subtitles, panels.panel(hasCues = true))
            assertEquals(PlayerRightPane.Queue, panels.panel(hasCues = false))
            panels.requestQueue(true)
            occurrence.value = null
        }
        compose.runOnIdle { occurrence.value = 13L }
        compose.runOnIdle {
            assertEquals(false, panels.showSubtitles)
            assertEquals(false, panels.sheetVisible(split = false))
        }
    }

    @Test fun queueRowDismissalCanFinishAfterOccurrenceChanges() {
        val occurrence = mutableStateOf(10L)
        lateinit var panels: PlayerPanelState
        compose.setContent { panels = rememberPlayerPanelState(occurrence.value) }
        val beforeSkip = compose.runOnIdle {
            panels.requestQueue(true)
            occurrence.value = 11L
            panels
        }
        compose.runOnIdle {
            assertEquals(true, panels.sheetVisible(split = false))
            beforeSkip.requestQueue(false)
            assertEquals(false, panels.sheetVisible(split = false))
            assertEquals(false, panels.showSubtitles)
        }
    }
}
