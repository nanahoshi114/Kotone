package com.nanahoshi.audioplayer.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

internal class PlayerPanelState(
    reading: MutableState<Boolean> = mutableStateOf(false),
    selection: MutableState<PlayerRightPane?> = mutableStateOf(null),
    sheetRequested: MutableState<Boolean> = mutableStateOf(false),
) {
    var showSubtitles by reading
        private set
    private var selected by selection
    private var queueRequested by sheetRequested

    fun panel(hasCues: Boolean) = resolvePlayerPanel(selected, hasCues, queueRequested)

    // A sheet becomes a temporary queue pane, not a selection or a change of stage.
    fun sheetVisible(split: Boolean) = queueRequested && !split

    fun requestQueue(open: Boolean) {
        queueRequested = open
    }

    fun select(pane: PlayerRightPane) {
        queueRequested = false
        selected = pane
        showSubtitles = pane == PlayerRightPane.Subtitles
    }

    fun showCover() {
        showSubtitles = false
        if (selected == PlayerRightPane.Subtitles) selected = null
    }

    fun syncSplitStage(hasCues: Boolean) {
        if (!queueRequested) showSubtitles = panel(hasCues) == PlayerRightPane.Subtitles
    }
}

// Keep the stage and sheet alive across skips, including an in-flight sheet dismissal.
// Only losing media ends that session. Only the explicit pane belongs to an occurrence.
@Composable
internal fun rememberPlayerPanelState(queueItemId: Long?): PlayerPanelState = key(queueItemId != null) {
    val reading = rememberSaveable { mutableStateOf(false) }
    val sheetRequested = rememberSaveable { mutableStateOf(false) }
    val selection = key(queueItemId) {
        rememberSaveable { mutableStateOf<PlayerRightPane?>(null) }
    }
    remember(reading, selection, sheetRequested) {
        PlayerPanelState(reading, selection, sheetRequested)
    }
}
