package com.nanahoshi.audioplayer.importing

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.bilibili.BiliPart
import com.nanahoshi.audioplayer.data.ClipboardDlsiteWork
import com.nanahoshi.audioplayer.data.ClipboardImportPreview
import com.nanahoshi.audioplayer.data.ClipboardImportStage
import com.nanahoshi.audioplayer.data.ClipboardImportState
import com.nanahoshi.audioplayer.data.ClipboardSource
import com.nanahoshi.audioplayer.data.ClipboardTarget
import com.nanahoshi.audioplayer.dlsite.DlsiteShowcase
import com.nanahoshi.audioplayer.text.TextRef
import com.nanahoshi.audioplayer.ui.importing.ClipboardImportDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ClipboardImportAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val strings = InstrumentationRegistry.getInstrumentation().targetContext
    private val target = ClipboardTarget(ClipboardSource.BILIBILI, "BV1234567890")

    private fun SemanticsNodeInteraction.assertFullyVisible() {
        val node = assertIsDisplayed().fetchSemanticsNode()
        val visible = node.boundsInWindow
        // Allow only pixel rounding, not a clipped first or last line.
        assertTrue("Visible $visible, measured ${node.size}",
            visible.height >= node.size.height - 1 && visible.width >= node.size.width - 1)
    }

    @Test fun readyPreviewShowsTitleAndCoverBeforeConfirmation() {
        var state by mutableStateOf(ClipboardImportState(
            ClipboardImportPreview(target, "视频标题", null,
                parts = listOf(BiliPart(target.id, 42, 1, "one", "UP", 1000, "")))))
        var imports = 0
        compose.setContent { MaterialTheme {
            ClipboardImportDialog(state, {}, { imports++ }, onOpenDetails = {})
        } }
        compose.onNodeWithText(strings.getString(R.string.import_confirm_title)).assertIsDisplayed()
        compose.onNodeWithText("视频标题").assertIsDisplayed().assertFullyVisible()
        compose.onNodeWithContentDescription(strings.getString(R.string.a11y_import_cover)).assertExists().assertFullyVisible()
        compose.runOnIdle { assertEquals(0, imports) }
        compose.onNodeWithText(strings.getString(R.string.import_choose_mode)).assertDoesNotExist()
        compose.onNodeWithText(strings.getString(R.string.import_action)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, imports) }
        compose.runOnIdle { state = state.copy(preview = state.preview.copy(alreadySaved = true)) }
        compose.onNodeWithText(strings.getString(R.string.import_already_saved)).assertIsDisplayed()
        compose.onNodeWithText(strings.getString(R.string.import_action)).assertDoesNotExist()
        compose.onNodeWithText(strings.getString(R.string.common_close)).assertIsEnabled()
        compose.onNodeWithText(strings.getString(R.string.import_choose_mode)).assertDoesNotExist()
    }

    @Test fun multiPartPreviewDefersSelectionToTheSharedImportDialog() {
        val parts = listOf(BiliPart(target.id, 42, 1, "one", "UP", 1000, ""), BiliPart(target.id, 43, 2, "two", "UP", 1000, ""))
        val state = ClipboardImportState(ClipboardImportPreview(target, "标题", null, parts = parts))
        var choices = 0
        compose.setContent { MaterialTheme { ClipboardImportDialog(state, {}, { choices++ }, onOpenDetails = {}) } }
        compose.onNodeWithText("P2 · two").assertDoesNotExist()
        compose.onNodeWithText(strings.getString(R.string.import_choose_mode)).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, choices) }
    }

    @Test fun unpurchasedDlsiteWorkCanOpenDetails() {
        val work = ClipboardTarget(ClipboardSource.ASMR, "RJ01234567")
        val product = DlsiteShowcase(work.id, "商品标题", "", emptyList(), emptyList(), "",
            null, "maniax", emptyList(), emptyList())
        val state = ClipboardImportState(
            ClipboardImportPreview(work, product.title, null, dlsiteWork = ClipboardDlsiteWork(product, purchased = false)))
        var opened: String? = null
        compose.setContent { MaterialTheme { ClipboardImportDialog(state, {}, { error("Unexpected import") }) { opened = it } } }
        compose.onNodeWithText(strings.getString(R.string.import_no_source)).assertIsDisplayed().assertFullyVisible()
        compose.onNodeWithText(strings.getString(R.string.import_action)).assertDoesNotExist()
        compose.onNodeWithText(strings.getString(R.string.common_retry)).assertDoesNotExist()
        compose.onNodeWithText(strings.getString(R.string.import_view_details)).performClick()
        compose.runOnIdle { assertEquals(work.id, opened) }
    }

    private fun previewState(
        error: TextRef? = null,
        stage: ClipboardImportStage = ClipboardImportStage.PREVIEW,
    ) = ClipboardImportState(
        ClipboardImportPreview(target, "视频标题", null,
            parts = listOf(BiliPart(target.id, 42, 1, "one", "UP", 1000, ""))),
        stage = stage,
        error = error,
    )

    private fun actionLabels() = listOf(
        R.string.import_action_play_now,
        R.string.import_action_watch_later_download,
        R.string.import_action,
        R.string.common_cancel,
    ).map { strings.getString(it) }

    @Test fun shortWindowKeepsActionTouchTargetsSeparate() {
        val state = previewState()
        val events = mutableListOf<String>()
        compose.setContent { MaterialTheme {
            ClipboardImportDialog(
                state,
                onDismiss = { events += "dismiss" },
                onConfirm = { events += "import" },
                onPlayNow = { events += "play" },
                onWatchLaterDownload = { events += "later" },
                onOpenDetails = { events += "details" },
            )
        } }
        val labels = actionLabels()
        val bounds = labels.map { label ->
            compose.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        bounds.forEachIndexed { index, rect ->
            assertTrue("${labels[index]} keeps a 48dp touch target: $rect",
                rect.right - rect.left >= 48.dp && rect.bottom - rect.top >= 48.dp)
        }
        for (i in bounds.indices) for (j in i + 1 until bounds.size) {
            val first = bounds[i]
            val second = bounds[j]
            val overlaps = first.left < second.right && second.left < first.right &&
                first.top < second.bottom && second.top < first.bottom
            assertTrue("${labels[i]} overlaps ${labels[j]}: $first / $second", !overlaps)
        }
        val expected = listOf("play", "later", "import", "dismiss")
        labels.forEachIndexed { index, label ->
            compose.onNodeWithText(label).performTouchInput { click() }
            compose.runOnIdle {
                assertEquals("touching $label", expected.take(index + 1), events.toList())
            }
        }
        compose.runOnIdle { assertEquals(expected, events.toList()) }
    }

    @Test fun busyImportDisablesEveryAction() {
        val state = previewState(stage = ClipboardImportStage.SAVING)
        var fired = 0
        compose.setContent { MaterialTheme {
            ClipboardImportDialog(
                state,
                onDismiss = { fired++ },
                onConfirm = { fired++ },
                onPlayNow = { fired++ },
                onWatchLaterDownload = { fired++ },
                onOpenDetails = { fired++ },
            )
        } }
        actionLabels().forEach { label ->
            compose.onNodeWithText(label).assertIsNotEnabled().performScrollTo()
                .assertIsDisplayed().performTouchInput { click() }
        }
        compose.onNodeWithText(strings.getString(R.string.import_importing)).assertExists()
        compose.runOnIdle { assertEquals(0, fired) }
    }

    @Test fun longErrorTextScrollsInsideShortDialog() {
        val longError = List(40) { strings.getString(R.string.import_no_source) }.joinToString("\n")
        val state = previewState(error = TextRef.Raw(longError))
        var dismissed = 0
        compose.setContent { MaterialTheme {
            ClipboardImportDialog(state, { dismissed++ }, { error("Unexpected import") }, onOpenDetails = {})
        } }
        val errorNode = compose.onNodeWithText(longError)
        errorNode.assertExists()
        val scrollables = compose.onAllNodes(hasScrollAction())
        assertTrue("Long error must render inside a scrollable dialog body",
            scrollables.fetchSemanticsNodes().isNotEmpty())
        val before = errorNode.getUnclippedBoundsInRoot().top
        scrollables.onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 200f) }
        compose.waitForIdle()
        val after = errorNode.getUnclippedBoundsInRoot().top
        assertTrue("Long error must scroll with the dialog body: $before -> $after", after < before)
        errorNode.performScrollTo()
        assertTrue("Scrolled error text must be on screen",
            errorNode.fetchSemanticsNode().boundsInRoot.height > 0f)
        compose.onNodeWithText(strings.getString(R.string.common_cancel))
            .performScrollTo().assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, dismissed) }
    }
}
