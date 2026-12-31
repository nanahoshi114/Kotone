package com.nanahoshi.audioplayer.ui.components

import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.R
import com.nanahoshi.audioplayer.data.ByteSizeFormatter
import com.nanahoshi.audioplayer.data.DlsiteDownloadMode
import com.nanahoshi.audioplayer.data.DlsiteDownloadRequests
import com.nanahoshi.audioplayer.data.SplitTaskPhase
import com.nanahoshi.audioplayer.data.SplitTaskState
import com.nanahoshi.audioplayer.ui.theme.AudioPlayerTheme
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Also run in a real 800 x 360 dp window at system font scale 2.0: Dialog has its own root. */
@RunWith(AndroidJUnit4::class)
class DialogViewportAndroidTest {
    @get:Rule val ui = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cancel = R.string.common_cancel

    private fun SemanticsNodeInteraction.fullBounds(): Rect {
        val node = assertIsDisplayed().fetchSemanticsNode()
        val r = node.boundsInWindow
        assertTrue("Visible $r, measured ${node.size}", r.width > 0 && r.height > 0 &&
            r.width >= node.size.width - 1 && r.height >= node.size.height - 1)
        return r
    }

    private fun button(id: Int) = ui.onNode(hasText(context.getString(id)) and hasClickAction())

    private fun actions(vararg ids: Int): List<Rect> {
        val min = with(ui.density) { 48.dp.roundToPx() }
        val bounds = ids.map { id ->
            val action = button(id).assertIsEnabled()
            val visible = action.fullBounds()
            val touch = action.fetchSemanticsNode().touchBoundsInRoot
            assertTrue("${context.getString(id)} <48dp: $visible / $touch",
                minOf(visible.width, visible.height, touch.width, touch.height) >= min)
            ui.onNodeWithText(context.getString(id), useUnmergedTree = true).fullBounds()
            touch
        }
        for (i in bounds.indices) for (j in i + 1 until bounds.size) {
            assertFalse("Overlapping targets: $bounds", bounds[i].overlaps(bounds[j]))
        }
        return bounds
    }

    // Check actual line endings, not hasVisualOverflow (paragraph metrics can exceed rounded bounds).
    private fun SemanticsNodeInteraction.completeText(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val line = layout.lineCount - 1
        assertTrue("Last line exceeds measured height", layout.getLineBottom(line) <= layout.size.height + 1)
        assertFalse(layout.isLineEllipsized(line))
        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(line, visibleEnd = true))
        return layout
    }

    // A tall Text need not fit at once. Require a real viewport, traversal to its end,
    // a complete final line (not an ellipsis), and either pinned or fully reachable actions.
    private fun checkBodyEnd(last: String, vararg ids: Int) {
        val scrolls = !ui.hasPinnedDialogAction(context.getString(ids.first()))
        val before = if (scrolls) emptyList() else actions(*ids)
        val body = ui.onNode(hasScrollAction())
        val viewport = body.fullBounds()
        val node = body.fetchSemanticsNode()
        if (!scrolls) assertFalse("Actions cover the body", before.any { it.overlaps(node.boundsInRoot) })
        val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
        ui.runOnIdle {
            assertEquals(0f, range.value(), 0f)
            assertTrue("Expected a scrollable body", range.maxValue() > 0f)
        }
        // LazyColumn reports estimated scroll semantics, not a pixel distance.
        val tailText = ui.onNodeWithText(last, substring = true, useUnmergedTree = true)
        // In whole-dialog mode include space for both the heading and the final action row.
        val distance = tailText.fetchSemanticsNode().size.height.toFloat() + viewport.height * 2
        body.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, distance) }
        ui.runOnIdle { assertEquals(range.maxValue(), range.value(), 1f) }
        val tail = tailText.assertIsDisplayed()
        val layout = tail.completeText()
        val line = layout.lineCount - 1
        assertTrue(layout.layoutInput.text.text.endsWith(last))
        val textTop = tail.fetchSemanticsNode().positionInWindow.y
        assertTrue("Last line clipped by $viewport", textTop + layout.getLineTop(line) >= viewport.top - 1 &&
            textTop + layout.getLineBottom(line) <= viewport.bottom + 1)
        val after = actions(*ids)
        if (scrolls) {
            val tailBounds = tail.fetchSemanticsNode().boundsInRoot
            assertTrue("Actions must follow the text", after.all { it.top >= tailBounds.bottom - 1 })
            assertTrue("Actions must be inside the scroll viewport", after.all { node.boundsInRoot.intersect(it) == it })
        } else {
            assertEquals(before, after)
        }
    }

    @Test fun dlsiteArchive() = choose(R.string.dlsite_download_archive, DlsiteDownloadMode.ARCHIVE)
    @Test fun dlsiteSelected() = choose(R.string.dlsite_download_selected, DlsiteDownloadMode.PARTIAL)
    @Test fun dlsiteCancel() = choose(cancel, null)

    private fun choose(action: Int, expected: DlsiteDownloadMode?) {
        // Only the in-memory prompt is connected. Nothing consumes its answer to enqueue work.
        val requests = DlsiteDownloadRequests()
        val names = (1..24).map { "Work $it" }
        runBlocking {
            val answer = async(start = CoroutineStart.UNDISPATCHED) { requests.choose(names, allowPartial = true) }
            try {
                ui.setContent { AudioPlayerTheme { DlsiteDownloadDialog(requests) } }
                ui.onNodeWithText(context.getString(R.string.dlsite_download_partial_warning)).assertIsDisplayed()
                checkBodyEnd(names.last(), R.string.dlsite_download_archive, R.string.dlsite_download_selected, cancel)
                assertFalse(answer.isCompleted)
                button(action).performTouchInput { click() }
                assertEquals(expected, withTimeout(3000L) { answer.await() })
                assertNull(requests.pending.value)
                ui.onNode(isDialog()).assertDoesNotExist()
            } finally {
                answer.cancel()
            }
        }
    }

    @Test fun bookmarkPreviewScrollsWithoutMovingCopyShareOrClose() {
        val lines = (1..48).map { "Bookmark $it" }
        var closed = 0
        ui.setContent {
            AudioPlayerTheme { BookmarkExportDialog(lines.joinToString("\n")) { closed++ } }
        }
        ui.onNodeWithText(lines.first(), substring = true).assertIsDisplayed()
        checkBodyEnd(lines.last(), R.string.bookmark_export_copy, R.string.bookmark_export_share, R.string.common_close)
        // No pointer injection into a dialog with live clipboard and share handlers.
        button(R.string.common_close).performClick()
        ui.runOnIdle { assertEquals(1, closed) }
    }

    @Test fun bookmarkEditorKeepsDraftAndActionsAboveKeyboard() {
        val saved = mutableListOf<String>()
        lateinit var host: View
        ui.setContent {
            host = LocalView.current.rootView
            AudioPlayerTheme {
                BookmarkEditDialog("initial", { saved += it }, { fail("Unexpected dismissal") })
            }
        }
        val field = ui.onNode(hasSetTextAction())
        val view = field.fetchSemanticsNode().root as View
        val ime = WindowInsetsCompat.Type.ime()
        // Let the dialog acquire its window before starting the input connection.
        ui.waitUntil(7_000) { ui.runOnUiThread { view.hasWindowFocus() } }
        field.performTouchInput { click() }
        field.assertIsFocused()
        ui.waitUntil(7_000) {
            ui.runOnUiThread { ViewCompat.getRootWindowInsets(host)?.isVisible(ime) == true }
        }
        field.performTextReplacement("  draft  ")
        // A wrapping dialog above the keyboard has zero local IME overlap. Use the host
        // for the actual keyboard edge and the dialog origin for the controls on screen.
        var previous: Pair<Rect, Offset>? = null
        var since = 0L
        ui.waitUntil(7_000) {
            val current = ui.runOnUiThread {
                val insets = ViewCompat.getRootWindowInsets(host) ?: return@runOnUiThread null
                val bottom = insets.getInsets(ime).bottom
                if (!insets.isVisible(ime) || bottom == 0) return@runOnUiThread null
                val frame = android.graphics.Rect().also(host::getWindowVisibleDisplayFrame)
                val xy = IntArray(2)
                host.getLocationOnScreen(xy)
                val end = minOf(frame.bottom, xy[1] + host.height - bottom)
                view.getLocationOnScreen(xy)
                Rect(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), end.toFloat()) to
                    Offset(xy[0].toFloat(), xy[1].toFloat())
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (current != previous) {
                previous = current
                since = now
            }
            current != null && now - since >= 300
        }
        val (safe, origin) = checkNotNull(previous)
        field.assertIsFocused().assertTextContains("  draft  ")
        val save = button(R.string.common_save)
        actions(cancel, R.string.common_save)
        val title = ui.onNodeWithText(context.getString(R.string.bookmark_edit_title))
        val rects = listOf(title, field, button(cancel), save).map { target ->
            target.fullBounds()
            val bounds = target.fetchSemanticsNode().boundsInRoot.translate(origin)
            assertTrue("Expected $bounds inside $safe", safe.intersect(bounds) == bounds)
            bounds
        }
        for (i in rects.indices) for (j in i + 1 until rects.size) {
            assertFalse("Overlapping editor controls: $rects", rects[i].overlaps(rects[j]))
        }
        save.performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf("draft"), saved) }
    }

    @Test fun preparingShowsIndeterminateTrackAndCancel() = checkSplit(SplitTaskPhase.PREPARING)
    @Test fun splittingShowsCompleteTrackAndByteCounts() = checkSplit(SplitTaskPhase.SPLITTING)

    private fun checkSplit(phase: SplitTaskPhase) {
        val splitting = phase == SplitTaskPhase.SPLITTING
        val task = SplitTaskState(
            "split", "RJ00000001", 42L, "Source.wav", phase, if (splitting) 1 else 0, 4,
            if (splitting) 50L else 0L, if (splitting) 100L else 0L,
        )
        val cancelled = mutableListOf<String>()
        ui.setContent { AudioPlayerTheme { ChapterSplitProgressDialog(task) { cancelled += it } } }
        val before = actions(cancel)
        val status = if (splitting) {
            context.getString(R.string.ja_split_progress_splitting, task.completedChapters, task.totalChapters)
        } else {
            context.getString(R.string.ja_split_progress_preparing)
        }
        ui.onNodeWithText(status).fullBounds()
        val expected = if (splitting) {
            ProgressBarRangeInfo(0.5f, 0f..1f)
        } else {
            ProgressBarRangeInfo.Indeterminate
        }
        val bar = ui.onNodeWithContentDescription(context.getString(R.string.a11y_ja_split_progress))
        bar.assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, expected))
        // Material expands progress semantics vertically. Measure the actual 6dp track, not that padding.
        val node = bar.assertIsDisplayed().fetchSemanticsNode()
        val r = node.boundsInWindow
        val track = with(ui.density) { 6.dp.roundToPx() }
        val center = node.positionInWindow.y + node.size.height / 2f
        assertTrue("Clipped progress: $r, measured ${node.size}", r.width > 0 &&
            r.width >= node.size.width - 1 && r.height >= track &&
            r.top <= center - track / 2f + 1 && r.bottom >= center + track / 2f - 1)
        if (splitting) {
            val bytes = context.getString(
                R.string.ja_split_progress_bytes,
                ByteSizeFormatter.format(task.bytesProcessed),
                ByteSizeFormatter.format(task.totalBytes),
            )
            val detail = ui.onNodeWithText(bytes)
            detail.fullBounds()
            detail.completeText()
        }
        assertEquals(before, actions(cancel))
        button(cancel).performTouchInput { click() }
        ui.runOnIdle { assertEquals(listOf(task.taskId), cancelled) }
    }
}
