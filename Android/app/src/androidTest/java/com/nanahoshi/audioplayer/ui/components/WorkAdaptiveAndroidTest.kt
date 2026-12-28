package com.nanahoshi.audioplayer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorkAdaptiveAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test fun splitHeaderAndLargeControlsScrollWithoutMovingFilesAcrossResize() {
        val width = mutableStateOf(800)
        val selecting = mutableStateOf(false)
        val list = LazyListState(12)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                // Anchor the 800 px fixture at the origin even on a 720 px test device.
                Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(width.value.dp, 640.dp), propagateMinConstraints = true) {
                    ImmersiveWorkScaffold(
                        listState = list,
                        topBar = { BasicText("work", Modifier.testTag("title")) },
                        selectionBar = if (selecting.value) {
                            { BasicText("selected", Modifier.testTag("selected")) }
                        } else null,
                        header = { _, measure ->
                            BasicText("info", measure.height(1200.dp).testTag("hero"))
                            BasicText("end", Modifier.testTag("end"))
                        },
                        controls = {
                            repeat(10) { BasicText("filter", Modifier.height(48.dp).testTag("filter-$it")) }
                        },
                    ) {
                        items(80) { BasicText("file", Modifier.height(56.dp).testTag("file-$it")) }
                    }
                }
            }
        }
        val file = compose.onNodeWithTag("file-12")
        file.assertIsDisplayed()
        assertTrue("file bounds: ${file.getUnclippedBoundsInRoot()}", file.getUnclippedBoundsInRoot().left >= 320.dp)
        compose.onNodeWithTag("end").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("filter-9").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(12, list.firstVisibleItemIndex)
            selecting.value = true
        }
        compose.onNodeWithTag("selected").assertIsDisplayed()
        compose.onNodeWithTag("title").assertDoesNotExist()
        compose.runOnIdle { width.value = 360 }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(12, list.firstVisibleItemIndex)
            width.value = 800
        }
        compose.onNodeWithTag("end").assertIsDisplayed()
        file.assertIsDisplayed()
        assertEquals(12, list.firstVisibleItemIndex)
    }

    @Test fun latestInformationAnchorSurvivesReflowClampingAndMoreReading() {
        val width = mutableStateOf(360)
        val page = ScrollState(0)
        val list = LazyListState(12)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                // Anchor the 800 px fixture at the origin even on a 720 px test device.
                Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(width.value.dp, 600.dp), propagateMinConstraints = true) {
                    ImmersiveWorkScaffold(
                        listState = list,
                        pageState = page,
                        topBar = { BasicText("work", Modifier.height(60.dp)) },
                        selectionBar = { BasicText("selected", Modifier.height(60.dp).testTag("selected")) },
                        header = { _, measure ->
                            // The same ten sections reflow when the information pane narrows.
                            val section = if (width.value == 360) 120.dp else 150.dp
                            repeat(10) { index ->
                                BasicText("part $index", (if (index == 0) measure else Modifier)
                                    .height(section).testTag("part-$index"))
                            }
                        },
                        controls = {},
                    ) { items(80) { BasicText("file", Modifier.height(56.dp)) } }
                }
            }
        }
        fun read(offset: Int) {
            compose.waitForIdle()
            runBlocking { page.scrollTo(offset) }
            compose.waitForIdle()
        }
        fun resize(to: Int, expected: Int) {
            compose.runOnIdle { width.value = to }
            compose.onNodeWithTag("selected").assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(expected, page.value)
                assertEquals(12, list.firstVisibleItemIndex)
            }
        }
        read(360)
        resize(800, 450)
        compose.onNodeWithTag("part-4").assertIsDisplayed()
        read(900)
        resize(360, 720)
        read(240)
        resize(800, 300)
        resize(360, 240)
        read(1080)
        resize(800, 900)
        resize(360, 1080)
    }
}
