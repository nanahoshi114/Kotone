package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AdaptiveReaderAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun switchingAwayAndRotatingPreservesReaderOnlyForTheSameQueueItem() {
        val item = mutableStateOf(41L)
        val visible = mutableStateOf(true)
        lateinit var reader: SubtitleReaderState
        val restore = StateRestorationTester(compose)
        restore.setContent {
            val state = rememberSubtitleReaderState(item.value)
            SideEffect { reader = state }
            if (visible.value) {
                LazyColumn(Modifier.height(128.dp).testTag("reader"), state = state.listState) {
                    items(100) { BasicText(it.toString(), Modifier.height(48.dp)) }
                }
            }
        }
        compose.onNodeWithTag("reader").performScrollToIndex(24)
        compose.runOnIdle {
            reader.follow.onUserScroll()
            reader.matchCursor.intValue = 3
            reader.editDraft.value = "draft"
            visible.value = false
        }
        compose.waitForIdle()
        restore.emulateSavedInstanceStateRestore()
        compose.runOnIdle { visible.value = true }
        compose.runOnIdle {
            assertEquals("draft", reader.editDraft.value)
            assertEquals(24, reader.listState.firstVisibleItemIndex)
            assertEquals(3, reader.matchCursor.intValue)
            assertFalse(reader.follow.following)
            item.value = 42L
        }
        compose.runOnIdle {
            assertEquals("", reader.editDraft.value)
            assertEquals(0, reader.listState.firstVisibleItemIndex)
            assertEquals(0, reader.matchCursor.intValue)
            assertTrue(reader.follow.following)
        }
    }

    @Test
    fun changingReaderHostKeepsLatestDraftAndInvalidatesOnlyTheChangedScope() {
        val split = mutableStateOf(true)
        val revision = mutableStateOf("base")
        val projection = mutableStateOf(listOf(0, 1))
        val restore = StateRestorationTester(compose)
        lateinit var state: SubtitleReaderState
        restore.setContent {
            val reader = rememberSubtitleReaderState(41L, "source", revision.value, projection.value)
            SideEffect { state = reader }
            if (split.value) {
                BasicText(reader.editDraft.value, Modifier.testTag("right"))
            } else {
                BasicText(reader.editDraft.value, Modifier.testTag("single"))
            }
        }
        compose.runOnIdle {
            state.editOrdinal.intValue = 1
            state.editField.value = "original"
            state.editDraft.value = "wide"
            state.searchQuery.value = "query"
            state.clipAnchorIndex.value = 0
            state.clipNote.value = "note"
            split.value = false
        }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("single").assertTextEquals("wide")
        compose.runOnIdle {
            assertEquals("note", state.clipNote.value)
            state.editDraft.value = "narrow"
            split.value = true
        }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag("right").assertTextEquals("narrow")
        compose.runOnIdle {
            assertEquals(1, state.editOrdinal.intValue)
            assertEquals("original", state.editField.value)
            projection.value = listOf(1)
        }
        compose.runOnIdle {
            assertEquals(null, state.clipAnchorIndex.value)
            assertEquals("", state.clipNote.value)
            assertEquals("narrow", state.editDraft.value)
            revision.value = "updated"
        }
        compose.runOnIdle {
            assertEquals(-1, state.editOrdinal.intValue)
            assertEquals("", state.editDraft.value)
            assertEquals("query", state.searchQuery.value)
        }
    }
}
