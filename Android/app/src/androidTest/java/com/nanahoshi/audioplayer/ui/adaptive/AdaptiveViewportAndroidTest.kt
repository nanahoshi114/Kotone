package com.nanahoshi.audioplayer.ui.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AdaptiveViewportAndroidTest {
    @get:Rule val compose = createComposeRule()

    private val bars = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 16))
        .build()

    @Composable
    private fun Window(
        width: Int,
        height: Int,
        role: AdaptiveRole,
        fontScale: Float = 1f,
        probe: @Composable (Boolean, AdaptiveLayoutInfo) -> Unit,
    ) {
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
            // Fixed pixel grid, even when the test activity is narrower than the requested size.
            // Use a non-Activity context to keep physical folding features out of this fixture.
            CompositionLocalProvider(
                LocalContext provides LocalContext.current.applicationContext,
                LocalDensity provides Density(1f, fontScale),
            ) {
                Box(Modifier.requiredSize(width.dp, height.dp), propagateMinConstraints = true) {
                    AdaptiveShell(
                        showNavigation = role == AdaptiveRole.Detail,
                        rail = { Spacer(Modifier.width(80.dp)) },
                    ) { rail ->
                        // Edge-to-edge host keeps the top and applies the bottom exactly once.
                        val host = PaddingValues(bottom = 16.dp)
                        Box(Modifier.fillMaxSize().padding(host).consumeWindowInsets(host)) {
                            AdaptiveViewport(role, Modifier.fillMaxSize()) { info ->
                                probe(rail, info)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun railUsesUnobstructedWidthAndLogicalStartOnFoldedWindows() {
        val origin = mutableStateOf(0.dp)
        val direction = mutableStateOf(LayoutDirection.Ltr)
        val width = mutableStateOf(859.dp)
        val cut = mutableStateOf(Divider(415.dp, 435.dp))
        val spanning = mutableStateOf(true)
        var rail = false
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f, 1f),
                    LocalLayoutDirection provides direction.value,
                ) {
                    Box(
                        Modifier.requiredSize(width.value, 520.dp).onGloballyPositioned {
                            origin.value = it.positionInWindow().x.dp
                        },
                        propagateMinConstraints = true,
                    ) {
                        val bounds = Divider(origin.value + cut.value.start, origin.value + cut.value.end)
                        AdaptiveShell(
                            showNavigation = true,
                            allowPaneSplit = spanning.value,
                            fold = WindowFold(true, bounds),
                            rail = { Spacer(Modifier.width(80.dp)) },
                        ) { visible -> SideEffect { rail = visible } }
                    }
                }
            }
        }
        compose.runOnIdle {
            assertEquals(false, rail) // 839dp
            width.value = 860.dp
        }
        compose.runOnIdle {
            assertEquals(true, rail) // 840dp
            cut.value = Divider(100.dp, 120.dp)
        }
        compose.runOnIdle {
            assertEquals(false, rail) // not enough room before the hinge
            direction.value = LayoutDirection.Rtl
        }
        compose.runOnIdle {
            assertEquals(true, rail)
            spanning.value = false
        }
        compose.runOnIdle {
            assertEquals(false, rail) // contiguous side is only 740dp
            width.value = 960.dp
        }
        compose.runOnIdle { assertEquals(true, rail) } // no second gap deduction
    }

    @Test
    fun resizeAcrossRailBreakpointKeepsViewportStateAndUsesLocalWidth() {
        val width = mutableStateOf(360)
        lateinit var draft: MutableState<String>
        lateinit var info: AdaptiveLayoutInfo
        var rail = false
        compose.setContent {
            Window(width.value, 520, AdaptiveRole.Detail) { useRail, layout ->
                val state = rememberSaveable { mutableStateOf("") }
                SideEffect {
                    rail = useRail
                    info = layout
                    draft = state
                }
            }
        }
        compose.runOnIdle {
            assertEquals(false, rail)
            assertEquals(AdaptiveLayoutInfo(360.dp, 504.dp), info)
            draft.value = "draft"
            width.value = 840
        }
        compose.runOnIdle {
            assertTrue(rail && info.split)
            assertEquals(760.dp, info.width)
            assertEquals(504.dp, info.height)
            assertEquals(304.dp, info.leftWidth)
            assertEquals("draft", draft.value)
            draft.value = "revised"
            width.value = 360
        }
        compose.runOnIdle {
            assertEquals(false, rail)
            assertEquals(AdaptiveLayoutInfo(360.dp, 504.dp), info)
            assertEquals("revised", draft.value)
        }
    }

    @Test
    fun playerKeepsEdgeToEdgeHeightButChecksSafeHeightAtDoubleFontScale() {
        val height = mutableStateOf(319)
        val scale = mutableStateOf(1f)
        lateinit var info: AdaptiveLayoutInfo
        var textHeight = 0
        compose.setContent {
            Window(640, height.value, AdaptiveRole.Player, scale.value) { rail, layout ->
                SideEffect {
                    check(!rail)
                    info = layout
                }
                BasicText(
                    text = "00:00",
                    style = MaterialTheme.typography.bodyLarge,
                    onTextLayout = { textHeight = it.size.height },
                )
            }
        }
        val originalHeight = compose.runOnIdle {
            assertEquals(AdaptiveLayoutInfo(640.dp, 303.dp), info)
            assertTrue(textHeight > 0)
            scale.value = 2f
            textHeight
        }
        compose.runOnIdle {
            assertTrue(textHeight > originalHeight)
            assertEquals(false, info.split)
            height.value = 320
        }
        compose.runOnIdle {
            assertTrue(info.split && info.compact)
            assertEquals(320.dp, info.leftWidth)
            assertEquals(304.dp, info.height)
            height.value = 319
        }
        compose.runOnIdle { assertEquals(false, info.split) }
    }
}
