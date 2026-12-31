package com.nanahoshi.audioplayer.bilibili

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.data.BiliImportRequests
import com.nanahoshi.audioplayer.ui.bilibili.BiliImportDialog
import com.nanahoshi.audioplayer.ui.components.revealDialogAction
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BiliImportDialogAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val video = BiliVideoHit("BV1234567890", "video", "UP", "", 2000)
    private val parts = listOf(BiliPart(video.bvid, 41, 1, "one", "UP", 1000, ""),
        BiliPart(video.bvid, 42, 2, "two", "UP", 1000, ""))

    private fun SemanticsNodeInteraction.assertVisibleClickable() =
        assertIsDisplayed().assertIsEnabled().assertHasClickAction()

    private fun checkConfirmDisabled() {
        val scrolls = compose.revealDialogAction("按此方式导入")
        compose.onNodeWithText("按此方式导入").assertIsDisplayed().assertIsNotEnabled()
        if (scrolls) compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
    }

    @Test fun mixedBatchShowsOnlyMultiPartVideoAndStillImportsSinglePart() {
        val requests = BiliImportRequests({ null })
        val singleVideo = video.copy(bvid = "BV0987654321", title = "single-part video", durationMs = 1000)
        val singlePart = parts.first().copy(bvid = singleVideo.bvid, cid = 51)
        var imported: List<BiliImportRequest>? = null
        compose.setContent { MaterialTheme {
            LaunchedEffect(Unit) {
                imported = requests.choose(listOf(BiliVideoDetails(singleVideo, listOf(singlePart)), BiliVideoDetails(video, parts)))
            }
            BiliImportDialog(requests)
        } }
        compose.onNodeWithText(video.title).assertIsDisplayed()
        compose.onNodeWithText(singleVideo.title).assertDoesNotExist()
        val split = compose.onNodeWithText("分开导入")
        val grouped = compose.onNodeWithText("统一导入")
        split.assertVisibleClickable()
        grouped.assertVisibleClickable()
        checkConfirmDisabled()
        compose.runOnIdle { assertNull(imported) }

        split.performTouchInput { click() }
        compose.runOnIdle {
            assertNull(imported)
            val option = requests.prompt.value!!.options.single { it.details.video.bvid == video.bvid }
            assertEquals(BiliImportMode.SPLIT, option.mode)
            assertEquals(parts.map { it.cid }.toSet(), option.selected)
            assertFalse(requests.prompt.value!!.confirming)
        }

        val selectedAll = compose.onNodeWithText("已选", substring = true)
        selectedAll.assertVisibleClickable()
        selectedAll.performTouchInput { click() }
        checkConfirmDisabled()
        compose.runOnIdle {
            assertNull(imported)
            assertTrue(requests.prompt.value!!.options.single { it.details.video.bvid == video.bvid }.selected.isEmpty())
        }

        // In landscape the second part may not have been composed yet.
        val secondPart = hasText("P2 · two")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(secondPart)
        compose.onNode(secondPart).assertIsDisplayed().performClick()
        compose.runOnIdle { assertNull(imported) }
        compose.revealDialogAction("按此方式导入")
        compose.onNodeWithText("按此方式导入").assertVisibleClickable().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf(listOf(singlePart), listOf(parts[1])), imported!!.map { it.parts })
        }
    }

    @Test fun groupedModeRequiresExplicitConversionConfirmationAndIncludesAllParts() {
        val requests = BiliImportRequests({ BiliImportMode.SPLIT })
        var imported: List<BiliImportRequest>? = null
        compose.setContent { MaterialTheme {
            LaunchedEffect(Unit) { imported = requests.choose(listOf(BiliVideoDetails(video, parts))) }
            BiliImportDialog(requests)
        } }
        val split = compose.onNodeWithText("分开导入")
        val grouped = compose.onNodeWithText("统一导入")
        split.assertVisibleClickable()
        grouped.assertVisibleClickable()
        compose.runOnIdle { assertNull(imported) }
        grouped.performTouchInput { click() }
        compose.runOnIdle {
            assertNull(imported)
            val option = requests.prompt.value!!.options.single()
            assertEquals(BiliImportMode.GROUPED, option.mode)
            assertTrue(option.converts)
        }
        compose.revealDialogAction("按此方式导入")
        compose.onNodeWithText("按此方式导入").assertVisibleClickable().performTouchInput { click() }
        compose.onNodeWithText("更改导入方式？").assertIsDisplayed()
        compose.runOnIdle {
            assertNull(imported)
            assertTrue(requests.prompt.value!!.confirming)
        }
        compose.revealDialogAction("确认更改并继续")
        compose.onNodeWithText("确认更改并继续").assertVisibleClickable().performTouchInput { click() }
        compose.runOnIdle {
            assertTrue(imported!!.single().conversionConfirmed)
            assertEquals(parts, imported!!.single().parts)
        }
    }
}
