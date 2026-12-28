package com.nanahoshi.audioplayer.ui.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.MainNavigationBar
import com.nanahoshi.audioplayer.MainNavigationItem
import com.nanahoshi.audioplayer.MainNavigationRail
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.Routes
import com.nanahoshi.audioplayer.TabGraphs
import com.nanahoshi.audioplayer.mainNavigationItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdaptiveNavigationAndroidTest {
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val labels = listOf(
        R.string.nav_library,
        R.string.nav_playlists,
        R.string.nav_online,
        R.string.nav_mine,
    )

    private val bars = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 16))
        .build()

    private fun label(id: Int) = context.getString(id)

    @Test
    fun doubleFontOnNarrowBarShowsEveryLabelWithoutEllipsis() {
        var active by mutableStateOf(TabGraphs.Playlists)
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                    MaterialTheme {
                        Box(Modifier.requiredSize(360.dp, 120.dp)) {
                            MainNavigationBar(active) { active = it.graph }
                        }
                    }
                }
            }
        }
        fun checkLabels() {
            labels.forEach { id ->
                val results = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label(id), useUnmergedTree = true)
                    .assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                val layout = results.single()
                assertEquals(1, layout.lineCount)
                assertFalse(label(id), layout.isLineEllipsized(0))
                assertEquals(label(id).length, layout.getLineEnd(0, visibleEnd = true))
            }
        }
        checkLabels()
        compose.onNodeWithText(label(R.string.nav_online)).performClick()
        compose.onNodeWithText(label(R.string.nav_online)).assertIsSelected()
        checkLabels()
    }

    @Test
    fun sharedFourDestinationsKeepOriginalLabelsIconsAndRoutes() {
        assertEquals(labels, mainNavigationItems.map { it.labelRes })
        assertEquals(
            listOf(TabGraphs.Library, TabGraphs.Playlists, TabGraphs.Online, TabGraphs.Mine),
            mainNavigationItems.map { it.graph },
        )
        assertEquals(
            listOf(Routes.Library, Routes.Playlists, Routes.Online, Routes.Mine),
            mainNavigationItems.map { it.rootRoute },
        )
        assertEquals(4, mainNavigationItems.map { it.selectedIcon }.toSet().size)
        assertEquals(4, mainNavigationItems.map { it.unselectedIcon }.toSet().size)
        mainNavigationItems.forEach { assertTrue(it.selectedIcon != it.unselectedIcon) }
    }

    @Test
    fun railAndBarBothExposeFourSelectableDestinationsAndInvokeTheSameClickPath() {
        var activeGraph by mutableStateOf(TabGraphs.Library)
        val clicked = mutableListOf<MainNavigationItem>()
        var useRail by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.fillMaxSize()) {
                    if (useRail) {
                        Box(Modifier.width(80.dp).testTag("rail")) {
                            MainNavigationRail(activeGraph, onNavigate = {
                                clicked += it
                                activeGraph = it.graph
                            })
                        }
                    } else {
                        MainNavigationBar(activeGraph, onNavigate = {
                            clicked += it
                            activeGraph = it.graph
                        })
                    }
                }
            }
        }
        labels.forEach { compose.onNodeWithText(label(it)).assertIsDisplayed() }
        compose.onNodeWithText(label(R.string.nav_library)).assertIsSelected()

        compose.onNodeWithText(label(R.string.nav_playlists)).performClick()
        compose.runOnIdle {
            assertEquals(mainNavigationItems[1], clicked.single())
            assertEquals(TabGraphs.Playlists, activeGraph)
        }
        compose.onNodeWithText(label(R.string.nav_playlists)).assertIsSelected()
        compose.onNodeWithText(label(R.string.nav_library)).assertIsNotSelected()

        useRail = true
        labels.forEach { compose.onNodeWithText(label(it)).assertIsDisplayed() }
        compose.onNodeWithTag("rail").assertIsDisplayed()
        compose.onNodeWithText(label(R.string.nav_playlists)).assertIsSelected()
        compose.onNodeWithText(label(R.string.nav_mine)).performClick()
        compose.runOnIdle {
            assertEquals(mainNavigationItems[3], clicked.last())
            assertEquals(TabGraphs.Mine, activeGraph)
        }
        compose.onNodeWithText(label(R.string.nav_mine)).assertIsSelected()
        compose.onNodeWithText(label(R.string.nav_playlists)).assertIsNotSelected()
    }

    @Test
    fun adaptiveShellSwitchesRailAndBarWithoutRecreatingContentAndKeepsMiniPlayerSingleMounted() {
        var width by mutableStateOf(360)
        var activeGraph by mutableStateOf(TabGraphs.Library)
        var useRailValue = false
        var contentMounts = 0
        var miniMounts = 0
        var miniActive = 0
        var navMounts = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    MaterialTheme {
                        Box(Modifier.requiredSize(width.dp, 520.dp), propagateMinConstraints = true) {
                            AdaptiveShell(
                                showNavigation = true,
                                modifier = Modifier.fillMaxSize(),
                                rail = {
                                    MainNavigationRail(activeGraph, onNavigate = { activeGraph = it.graph })
                                },
                            ) { useRail ->
                                useRailValue = useRail
                                Column(Modifier.fillMaxSize()) {
                                    ContentProbe { contentMounts++ }
                                    HingeSafeDock {
                                        Column {
                                            MiniPlayerProbe(
                                                onMount = { miniMounts++; miniActive++ },
                                                onRelease = { miniActive-- },
                                            )
                                            if (!useRail) {
                                                NavigationProbe { navMounts++ }
                                                MainNavigationBar(activeGraph, onNavigate = { activeGraph = it.graph })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(useRailValue)
            assertEquals(1, contentMounts)
            assertEquals(1, miniMounts)
            assertEquals(1, miniActive)
            assertEquals(1, navMounts)
        }
        compose.onNodeWithText(label(R.string.nav_playlists)).performClick()
        compose.runOnIdle { assertEquals(TabGraphs.Playlists, activeGraph) }
        compose.onAllNodesWithText(label(R.string.nav_playlists)).assertCountEquals(1)
        compose.runOnIdle {
            navMounts = 0
            width = 840
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(useRailValue)
            assertEquals(1, contentMounts)
            assertEquals(1, miniMounts)
            assertEquals(1, miniActive)
            assertEquals(0, navMounts)
            assertEquals(TabGraphs.Playlists, activeGraph)
        }
        labels.forEach { compose.onNodeWithText(label(it)).assertIsDisplayed() }
        compose.onNodeWithText(label(R.string.nav_online)).performClick()
        compose.runOnIdle { assertEquals(TabGraphs.Online, activeGraph) }
        compose.runOnIdle {
            width = 360
        }
        compose.waitForIdle()
        compose.runOnIdle {
            assertFalse(useRailValue)
            assertEquals(1, contentMounts)
            assertEquals(1, miniMounts)
            assertEquals(1, miniActive)
            assertEquals(TabGraphs.Online, activeGraph)
        }
    }

    @Test
    fun breakpointUsesSafeWindowHeightInsteadOfUnadjustedHeight() {
        // The override dispatches bars after the initial composition. Start below either
        // breakpoint so an initial frame with zero insets cannot count as a rail mount.
        var height by mutableStateOf(400)
        var useRailValue = false
        var railMounts = 0
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                    MaterialTheme {
                        Box(Modifier.requiredSize(840.dp, height.dp), propagateMinConstraints = true) {
                            AdaptiveShell(
                                showNavigation = true,
                                rail = { NavigationProbe { railMounts++ } },
                            ) { useRail ->
                                useRailValue = useRail
                            }
                        }
                    }
                }
            }
        }
        compose.runOnIdle { height = 519 }
        compose.waitForIdle()
        compose.onNodeWithText("nav-probe").assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(useRailValue)
            assertEquals(0, railMounts)
        }
        compose.runOnIdle { height = 520 }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(useRailValue)
            assertEquals(1, railMounts)
        }
        compose.onNodeWithText("nav-probe").assertIsDisplayed()
        compose.runOnIdle { height = 519 }
        compose.onNodeWithText("nav-probe").assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(useRailValue)
            assertEquals(1, railMounts)
        }
    }
}

@Composable
private fun ContentProbe(onMount: () -> Unit) {
    DisposableEffect(Unit) {
        onMount()
        onDispose { }
    }
}

@Composable
private fun MiniPlayerProbe(onMount: () -> Unit, onRelease: () -> Unit) {
    DisposableEffect(Unit) {
        onMount()
        onDispose { onRelease() }
    }
}

@Composable
private fun NavigationProbe(onMount: () -> Unit) {
    ContentProbe(onMount)
    Text("nav-probe")
}
