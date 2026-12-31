package com.nanahoshi.audioplayer.ui.asmr

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import com.nanahoshi.audioplayer.AudioPlayerApplication
import com.nanahoshi.audioplayer.asmr.AsmrNode
import com.nanahoshi.audioplayer.asmr.AsmrWork
import com.nanahoshi.audioplayer.dlsite.PlayEntry
import com.nanahoshi.audioplayer.ui.theme.AudioPlayerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnlineDirectoryAndroidTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun enteringAShortFolderDoesNotRemeasureTheParentWhileDetailsArrive() = checkRoundTrip(play = false)

    @Test
    fun enteringAShortPlayFolderKeepsTheParentPosition() = checkRoundTrip(play = true)

    private fun checkRoundTrip(play: Boolean) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext.applicationContext as AudioPlayerApplication
        val id = "RJ00000000"
        val folders = List(80) { n ->
            val children = List(2) { AsmrNode("child-$n-$it", "folder", emptyList(), null, 0L, "c$n-$it") }
            AsmrNode("folder${100 + n}", "folder", children, null, 0L, "p$n")
        }
        val work = AsmrWork(0L, id, "QA", "", emptyList(), emptyList(), "", null, folders)
        lateinit var vm: OnlineWorkViewModel
        lateinit var state: OnlineWorkProgressiveState
        // Seed a cache hit without making network requests or adding a test API to the product.
        inst.runOnMainSync {
            vm = OnlineWorkViewModel(app)
            state = vm.javaClass.getDeclaredField("progressive").apply { isAccessible = true }
                .get(vm) as OnlineWorkProgressiveState
            state.beginLoad(id, null, app.graph.dlsite.committedSessionGeneration, false, false)
            state.work = work
            state.facts = work.facts()
            state.busy = true
            vm.load(id, false)
            if (play) {
                state.purchased = true
                state.playRoot = folders.map { folder ->
                    val files = folder.children.map { PlayEntry(it.title, emptyList(), null, null) }
                    PlayEntry(folder.title, files, null, null)
                }
                vm.useFileSource(WorkFileSource.PLAY)
                assertTrue(vm.showPlay)
            } else {
                vm.javaClass.getDeclaredMethod("publishNodes").apply { isAccessible = true }.invoke(vm)
            }
        }
        try {
            lateinit var scope: CoroutineScope
            ui.setContent {
                scope = rememberCoroutineScope()
                AudioPlayerTheme { OnlineWorkScreen(id, {}, {}, {}, {}, { _, _, _ -> }, viewModel = vm) }
            }
            // Reveal the list below the header in short windows before setting the anchor.
            val outer = hasScrollAction() and hasAnyDescendant(hasScrollToIndexAction())
            if (ui.onAllNodes(outer).fetchSemanticsNodes().isNotEmpty()) {
                val page = ui.onNode(outer)
                val range = page.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                page.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, range.maxValue()) }
            }
            ui.onNodeWithText(folders.first().title).assertIsDisplayed()
            val parent = ui.runOnIdle { vm.browserListState() }
            ui.runOnIdle { scope.launch { parent.scrollToItem(30, 7) } }
            ui.waitUntil(5_000) { parent.firstVisibleItemIndex == 30 && !parent.isScrollInProgress }

            val firstKey = ui.runOnIdle { parent.layoutInfo.visibleItemsInfo.first().key }
            fun checkParent() {
                assertEquals(80, parent.layoutInfo.totalItemsCount)
                assertEquals(30, parent.firstVisibleItemIndex)
                assertEquals(7, parent.firstVisibleItemScrollOffset)
                val row = parent.layoutInfo.visibleItemsInfo.first()
                assertEquals(firstKey, row.key)
                assertEquals(-7, row.offset)
            }
            ui.runOnIdle { checkParent() }
            repeat(3) { attempt ->
                ui.onNodeWithText(folders[30].title).assertIsDisplayed().performClick()
                ui.onNodeWithText("child-30-0").assertExists()
                ui.runOnIdle {
                    assertTrue(vm.canGoUp())
                    assertEquals(2, vm.browserListState().layoutInfo.totalItemsCount)
                    if (attempt == 0) {
                        state.facts = work.copy(title = "QA-late").facts()
                        state.busy = false
                    }
                }
                ui.runOnIdle {
                    checkParent()
                    vm.up()
                }
                ui.runOnIdle {
                    assertSame(parent, vm.browserListState())
                    checkParent()
                }
                ui.onNodeWithText(folders[30].title).assertIsDisplayed()
            }
        } finally {
            inst.runOnMainSync { vm.viewModelScope.cancel() }
        }
    }
}
