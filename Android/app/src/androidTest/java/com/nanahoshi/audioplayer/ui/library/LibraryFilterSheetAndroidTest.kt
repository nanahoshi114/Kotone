package com.nanahoshi.audioplayer.ui.library

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryFilterSheetAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun rootFilterSheetIncludesSourceAndActiveSummaryRowRemovesFilters() {
        compose.setContent {
            MaterialTheme {
                var sourceFilter by remember { mutableStateOf(LibrarySourceFilter.ALL) }
                var offlineOnly by remember { mutableStateOf(false) }
                var withSubtitlesOnly by remember { mutableStateOf(false) }
                var completionFilter by remember { mutableStateOf(WorkCompletionFilter.ALL) }
                var activeFacet by remember { mutableStateOf<LibraryFacetFilter?>(null) }
                var sheetOpen by remember { mutableStateOf(false) }
                val activeCount = countActiveLibraryFilters(
                    isRoot = true,
                    sourceFilter = sourceFilter,
                    offlineOnly = offlineOnly,
                    withSubtitlesOnly = withSubtitlesOnly,
                    completionFilter = completionFilter,
                    activeFacet = activeFacet,
                )
                val clearAll = {
                    sourceFilter = LibrarySourceFilter.ALL
                    offlineOnly = false
                    withSubtitlesOnly = false
                    completionFilter = WorkCompletionFilter.ALL
                    activeFacet = null
                }
                Column {
                    LibraryFilterButton(
                        activeCount = activeCount,
                        onClick = { sheetOpen = true },
                    )
                    if (activeCount > 0) {
                        LibraryActiveFiltersRow(
                            isRoot = true,
                            sourceFilter = sourceFilter,
                            offlineOnly = offlineOnly,
                            withSubtitlesOnly = withSubtitlesOnly,
                            completionFilter = completionFilter,
                            activeFacet = activeFacet,
                            activeFilterCount = activeCount,
                            onSelectSource = { sourceFilter = it },
                            onClearOffline = { offlineOnly = false },
                            onClearSubtitlesOnly = { withSubtitlesOnly = false },
                            onSelectCompletion = { completionFilter = it },
                            onClearFacet = { activeFacet = null },
                            onClearAll = clearAll,
                        )
                    }
                    if (sheetOpen) {
                        LibraryFilterBottomSheet(
                            isRoot = true,
                            sourceFilter = sourceFilter,
                            offlineOnly = offlineOnly,
                            withSubtitlesOnly = withSubtitlesOnly,
                            completionFilter = completionFilter,
                            activeFacet = activeFacet,
                            availableFacets = emptyMap(),
                            activeFilterCount = activeCount,
                            onSelectSource = { sourceFilter = it },
                            onToggleOffline = { offlineOnly = !offlineOnly },
                            onToggleSubtitlesOnly = { withSubtitlesOnly = !withSubtitlesOnly },
                            onSelectCompletion = { completionFilter = it },
                            onOpenFacets = {},
                            onClearFacet = { activeFacet = null },
                            onClearAll = clearAll,
                            onDismiss = { sheetOpen = false },
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("清除筛选").assertDoesNotExist()
        compose.onNodeWithContentDescription("筛选").assertIsDisplayed().performClick()
        compose.onNodeWithText("来源").assertIsDisplayed()
        compose.onNodeWithText("显示条件").assertIsDisplayed()
        compose.onNodeWithText("完成态").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("声优 · 社团 · 标签").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("B 站").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("YouTube").assertIsDisplayed()
        compose.onNodeWithText("在线作品").assertIsDisplayed()
        compose.onNodeWithText("本地").assertIsDisplayed()
        compose.onNodeWithText("仅看离线").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("关闭").performClick()

        compose.onNodeWithContentDescription("筛选，已启用 2 项").assertIsDisplayed()
        compose.onNodeWithText("来源：B 站", useUnmergedTree = true).assertIsDisplayed().assertWidthIsAtLeast(24.dp)
        compose.onNodeWithText("仅看离线", useUnmergedTree = true).assertIsDisplayed().assertWidthIsAtLeast(24.dp)
        compose.onNodeWithText("清除筛选").assertIsDisplayed()

        compose.onNodeWithText("来源：B 站").performClick()
        compose.onNodeWithText("来源：B 站").assertDoesNotExist()
        compose.onNodeWithContentDescription("筛选，已启用 1 项").assertIsDisplayed()
    }

    @Test
    fun subtitlePillHasMeasuredTextAtLargeFontAndCanBeRemoved() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                MaterialTheme {
                    var active by remember { mutableStateOf(true) }
                    if (active) {
                        LibraryActiveFiltersRow(
                            isRoot = true, sourceFilter = LibrarySourceFilter.ALL, offlineOnly = false,
                            withSubtitlesOnly = true, completionFilter = WorkCompletionFilter.ALL,
                            activeFacet = null, activeFilterCount = 1, onSelectSource = {}, onClearOffline = {},
                            onClearSubtitlesOnly = { active = false }, onSelectCompletion = {}, onClearFacet = {},
                            onClearAll = {}, modifier = Modifier.width(360.dp),
                        )
                    }
                }
            }
        }
        // Check Text itself, not the merged 48dp click target or its accessibility label.
        compose.onNodeWithText("仅看有字幕", useUnmergedTree = true).assertIsDisplayed().assertWidthIsAtLeast(80.dp)
        compose.onNodeWithText("仅看有字幕").performClick()
        compose.onNodeWithText("仅看有字幕").assertDoesNotExist()
    }

    @Test
    fun subfolderFilterSheetHidesRootOnlySections() {
        compose.setContent {
            MaterialTheme {
                LibraryFilterBottomSheet(
                    isRoot = false,
                    sourceFilter = LibrarySourceFilter.ALL,
                    offlineOnly = false,
                    withSubtitlesOnly = false,
                    completionFilter = WorkCompletionFilter.ALL,
                    activeFacet = null,
                    availableFacets = emptyMap(),
                    activeFilterCount = 0,
                    onSelectSource = {},
                    onToggleOffline = {},
                    onToggleSubtitlesOnly = {},
                    onSelectCompletion = {},
                    onOpenFacets = {},
                    onClearFacet = {},
                    onClearAll = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("显示条件").assertIsDisplayed()
        compose.onNodeWithText("仅看离线").assertIsDisplayed()
        compose.onNodeWithText("仅看有字幕").assertIsDisplayed()
        compose.onNodeWithText("来源").assertDoesNotExist()
        compose.onNodeWithText("完成态").assertDoesNotExist()
        compose.onNodeWithText("声优 · 社团 · 标签").assertDoesNotExist()
    }
}
