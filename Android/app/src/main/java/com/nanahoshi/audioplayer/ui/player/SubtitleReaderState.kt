package com.nanahoshi.audioplayer.ui.player

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable

@Stable
internal class SubtitleReaderState(
    val listState: LazyListState,
    val follow: SubtitleFollowState,
    val matchCursor: MutableIntState,
    val offsetBarExpanded: MutableState<Boolean>,
    val searchExpanded: MutableState<Boolean>,
    val searchQuery: MutableState<String>,
    val editOrdinal: MutableIntState,
    val editField: MutableState<String>,
    val editDraft: MutableState<String>,
    val unmatchedDialog: MutableState<Boolean>,
    val clipAnchorIndex: MutableState<Int?>,
    val clipEndIndex: MutableState<Int?>,
    val pendingClipBookmark: MutableState<Boolean>,
    val clipNote: MutableState<String>,
) {
    val placed = mutableStateOf(false)
    /** Kept above the branches: a remount must not replay the last search or match navigation. */
    val searchRequest = mutableIntStateOf(0)
    var consumedSearchRequest = 0
}

private val followSaver = Saver<SubtitleFollowState, Boolean>(
    save = { it.following },
    restore = { SubtitleFollowState(it) },
)

// Save above both layout branches. A provider inside each branch gives the same
// queue item different positional save keys in the single and split readers.
@Composable
internal fun rememberSubtitleReaderState(
    mediaId: Long,
    editScopeKey: String? = null,
    editRevision: String? = null,
    displayOrdinals: List<Int> = emptyList(),
): SubtitleReaderState = key(mediaId) {
    val list = rememberLazyListState()
    val follow = rememberSaveable(saver = followSaver) { SubtitleFollowState() }
    val cursor = rememberSaveable { mutableIntStateOf(0) }
    val offsetBar = rememberSaveable { mutableStateOf(false) }
    val search = rememberSaveable { mutableStateOf(false) }
    val query = rememberSaveable { mutableStateOf("") }
    key(editScopeKey, editRevision) {
        val ordinal = rememberSaveable { mutableIntStateOf(-1) }
        val field = rememberSaveable { mutableStateOf("") }
        val draft = rememberSaveable { mutableStateOf("") }
        val unmatched = rememberSaveable { mutableStateOf(false) }
        // Save only indices, never a potentially large transcript.
        val projection = remember(displayOrdinals) { displayOrdinals.hashCode() }
        key(projection) {
            val start = rememberSaveable { mutableStateOf<Int?>(null) }
            val end = rememberSaveable { mutableStateOf<Int?>(null) }
            val bookmarking = rememberSaveable { mutableStateOf(false) }
            val note = rememberSaveable { mutableStateOf("") }
            remember {
                SubtitleReaderState(
                    list, follow, cursor, offsetBar, search, query, ordinal, field, draft,
                    unmatched, start, end, bookmarking, note,
                )
            }
        }
    }
}
