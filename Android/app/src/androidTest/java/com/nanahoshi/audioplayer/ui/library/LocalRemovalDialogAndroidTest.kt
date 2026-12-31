package com.nanahoshi.audioplayer.ui.library

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nanahoshi.audioplayer.ui.components.DeleteAudioDialog
import com.nanahoshi.audioplayer.ui.components.revealDialogAction
import com.nanahoshi.audioplayer.ui.theme.AudioPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalRemovalDialogAndroidTest {
    @get:Rule val compose = createComposeRule()

    private fun SemanticsNodeInteraction.assertActionTarget(name: String): Rect {
        assertIsDisplayed()
            .assertIsEnabled()
            .assertHasClickAction()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val bounds = fetchSemanticsNode().boundsInWindow
        val minPx = with(compose.density) { 48.dp.roundToPx() }
        assertTrue(
            "$name visible bounds $bounds are smaller than 48dp",
            bounds.width >= minPx && bounds.height >= minPx,
        )
        return bounds
    }

    private fun assertTargetsDoNotOverlap(targets: List<Pair<String, Rect>>) {
        targets.forEachIndexed { index, (name, bounds) ->
            for (otherIndex in index + 1 until targets.size) {
                val (otherName, otherBounds) = targets[otherIndex]
                assertFalse("$name $bounds overlaps $otherName $otherBounds", bounds.overlaps(otherBounds))
            }
        }
    }

    private fun verifySubtitleChoices(
        shown: MutableState<Boolean>,
        confirmed: List<Boolean>,
        events: List<String>,
    ) {
        val cancel = compose.onNodeWithText("取消")
        compose.revealDialogAction("全部删除")
        val keep = compose.onNodeWithText("保留字幕")
        val deleteAll = compose.onNodeWithText("全部删除")
        assertTargetsDoNotOverlap(listOf(
            "取消" to cancel.assertActionTarget("取消"),
            "保留字幕" to keep.assertActionTarget("保留字幕"),
            "全部删除" to deleteAll.assertActionTarget("全部删除"),
        ))

        cancel.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(emptyList<Boolean>(), confirmed)
            assertEquals(listOf("cancel"), events)
            shown.value = true
        }
        compose.revealDialogAction("全部删除")
        keep.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf(false), confirmed)
            assertEquals(listOf("cancel", "keep"), events)
            shown.value = true
        }
        compose.revealDialogAction("全部删除")
        deleteAll.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(listOf(false, true), confirmed)
            assertEquals(listOf("cancel", "keep", "all"), events)
        }
    }

    @Test
    fun mixedSelectionShowsBothCountsAndKeepsCancelSeparateFromSubtitleChoices() {
        val shown = mutableStateOf(true)
        val subtitles = mutableStateOf(1)
        val confirmed = mutableListOf<Boolean>()
        val events = mutableListOf<String>()
        compose.setContent {
            AudioPlayerTheme {
                if (shown.value) DeleteAudioDialog(
                    itemCount = 1,
                    associationCount = 2,
                    subtitleCount = subtitles.value,
                    onConfirm = { confirmed += it; events += if (it) "all" else "keep"; shown.value = false },
                    onCancel = { events += "cancel"; shown.value = false },
                )
            }
        }

        val message = compose.onNodeWithText("将删除 1 个 App 内下载副本，并解除 2 首曲目的本地关联", substring = true)
        val layouts = mutableListOf<TextLayoutResult>()
        message.assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val visible = message.fetchSemanticsNode().boundsInWindow
        val firstLine = layouts.single().getLineBottom(0)
        assertTrue("Deletion notice $visible cannot show a full line ($firstLine px)", visible.height >= firstLine - 1)
        verifySubtitleChoices(shown, confirmed, events)
        compose.runOnIdle {
            subtitles.value = 0
            shown.value = true
        }
        val confirmCopy = "清理本地下载副本并解除本地关联"
        compose.revealDialogAction(confirmCopy)
        compose.onNodeWithText("保留字幕").assertDoesNotExist()
        compose.onNodeWithText(confirmCopy).assertIsDisplayed()
    }

    @Test
    fun subtitleFilesOnlyHidesKeepSubtitlesAndConfirmsDeletion() {
        val shown = mutableStateOf(true)
        val confirmed = mutableListOf<Boolean>()
        compose.setContent {
            MaterialTheme {
                if (shown.value) DeleteAudioDialog(
                    itemCount = 0,
                    subtitleCount = 0,
                    workSubtitleCount = 2,
                    onConfirm = { confirmed += it; shown.value = false },
                    onCancel = { shown.value = false },
                )
            }
        }

        compose.onNodeWithText("删除选中的 2 个字幕文件", substring = true).assertIsDisplayed()
        compose.onNodeWithText("保留字幕").assertDoesNotExist()
        val cancel = compose.onNodeWithText("取消")
        val delete = compose.onNodeWithText("删除")
        compose.revealDialogAction("删除")
        assertTargetsDoNotOverlap(listOf(
            "取消" to cancel.assertActionTarget("取消"),
            "删除" to delete.assertActionTarget("删除"),
        ))
        cancel.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(emptyList<Boolean>(), confirmed)
            shown.value = true
        }
        compose.revealDialogAction("删除")
        delete.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(true), confirmed) }
    }

    @Test
    fun mixedAudioOtherFilesAndSubtitlesShowsCountsAndBothOptions() {
        val shown = mutableStateOf(true)
        val confirmed = mutableListOf<Boolean>()
        val events = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                if (shown.value) DeleteAudioDialog(
                    itemCount = 1,
                    subtitleCount = 1,
                    otherFileCount = 2,
                    workSubtitleCount = 1,
                    customSubtitleCount = 1,
                    onConfirm = { confirmed += it; events += if (it) "all" else "keep"; shown.value = false },
                    onCancel = { events += "cancel"; shown.value = false },
                )
            }
        }

        compose.onNodeWithText("1 个本地音频下载副本和 2 个附属文件", substring = true).assertIsDisplayed()
        compose.onNodeWithText("包含 1 个作品内字幕文件", substring = true).assertIsDisplayed()
        compose.onNodeWithText("包含 1 个仅当前曲目使用的导入字幕副本", substring = true).assertIsDisplayed()
        verifySubtitleChoices(shown, confirmed, events)
    }
}
