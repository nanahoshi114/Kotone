package com.nanahoshi.audioplayer.ui.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DockInsetsAndroidTest {
    @get:Rule val compose = createComposeRule()

    private val bars = WindowInsetsCompat.Builder()
        .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
        .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 32))
        .build()

    @Composable
    private fun Host(
        width: Dp,
        height: Dp,
        onInfo: (AdaptiveLayoutInfo) -> Unit,
        onViewportHeight: (Float) -> Unit,
        dock: @Composable () -> Unit = {},
    ) {
        DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(bars)) {
            CompositionLocalProvider(
                LocalContext provides LocalContext.current.applicationContext,
                LocalDensity provides Density(1f),
            ) {
                MaterialTheme {
                    Box(Modifier.requiredSize(width, height), propagateMinConstraints = true) {
                        AdaptiveShell(showNavigation = false, rail = {}) {
                            Scaffold(
                                modifier = Modifier.fillMaxSize(),
                                bottomBar = {
                                    HingeSafeDock {
                                        Column { dock() }
                                    }
                                },
                            ) { padding ->
                                val host = PaddingValues(bottom = padding.calculateBottomPadding())
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .padding(host)
                                        .consumeWindowInsets(host),
                                ) {
                                    AdaptiveViewport(
                                        AdaptiveRole.Player,
                                        Modifier.fillMaxSize().onGloballyPositioned {
                                            onViewportHeight(it.size.height.toFloat())
                                        },
                                    ) { info ->
                                        SideEffect { onInfo(info) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun emptyDockAt640x320KeepsSystemBarInsetAndSinglePane() {
        lateinit var info: AdaptiveLayoutInfo
        var viewportHeight = -1f
        compose.setContent {
            Host(
                width = 640.dp,
                height = 320.dp,
                onInfo = { info = it },
                onViewportHeight = { viewportHeight = it },
            )
        }
        compose.runOnIdle {
            assertFalse(info.split)
            assertEquals(640.dp, info.width)
            assertEquals(288.dp, info.height)
            assertEquals(288f, viewportHeight, 0f)
        }
    }

    @Test
    fun emptyDockAt800x360KeepsSplitPaneAboveNavigationBar() {
        lateinit var info: AdaptiveLayoutInfo
        var viewportHeight = -1f
        compose.setContent {
            Host(
                width = 800.dp,
                height = 360.dp,
                onInfo = { info = it },
                onViewportHeight = { viewportHeight = it },
            )
        }
        compose.runOnIdle {
            assertTrue(info.split)
            assertEquals(328.dp, info.height)
            // 360 - 32 navigation inset: the viewport stops above the system bar.
            assertEquals(328f, viewportHeight, 0f)
        }
    }

    @Test
    fun visibleDockHeightIsNotDeductedTwice() {
        lateinit var info: AdaptiveLayoutInfo
        var viewportHeight = -1f
        compose.setContent {
            Host(
                width = 640.dp,
                height = 320.dp,
                onInfo = { info = it },
                onViewportHeight = { viewportHeight = it },
                dock = {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .height(48.dp),
                    )
                },
            )
        }
        compose.runOnIdle {
            assertFalse(info.split)
            // The visible dock already contains the 32px navigation inset: 320 - (48 + 32).
            assertEquals(240.dp, info.height)
            assertEquals(240f, viewportHeight, 0f)
        }
    }
}
