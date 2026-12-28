package com.nanahoshi.audioplayer.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptivePlayerPanelTest {
    @Test fun defaultTracksSubtitleAvailabilityButExplicitSelectionWins() {
        assertEquals(PlayerRightPane.Queue, resolvePlayerPanel(null, false, false))
        assertEquals(PlayerRightPane.Subtitles, resolvePlayerPanel(null, true, false))
        assertEquals(PlayerRightPane.Subtitles, resolvePlayerPanel(PlayerRightPane.Subtitles, false, false))
        assertEquals(PlayerRightPane.Queue, resolvePlayerPanel(PlayerRightPane.Queue, true, false))
    }

    @Test fun openQueueSheetMovesToQueueInsteadOfOpeningTwoPanels() {
        assertEquals(PlayerRightPane.Queue, resolvePlayerPanel(PlayerRightPane.Subtitles, true, true))
    }

    @Test fun temporaryQueuePreservesBothSinglePaneOrigins() {
        for (reading in listOf(false, true)) {
            val state = PlayerPanelState()
            if (reading) state.select(PlayerRightPane.Subtitles)
            state.requestQueue(true)
            repeat(2) {
                assertEquals(false, state.sheetVisible(split = true))
                assertEquals(PlayerRightPane.Queue, state.panel(hasCues = true))
                state.syncSplitStage(hasCues = true)
                assertEquals(true, state.sheetVisible(split = false))
            }
            state.requestQueue(false)
            assertEquals(reading, state.showSubtitles)
            assertEquals(PlayerRightPane.Subtitles, state.panel(hasCues = true))
            assertEquals(if (reading) PlayerRightPane.Subtitles else PlayerRightPane.Queue, state.panel(false))
        }
    }

    @Test fun explicitSubtitlesConsumeTemporaryQueueEvenWithoutCues() {
        val state = PlayerPanelState()
        state.requestQueue(true)
        state.syncSplitStage(hasCues = false)
        state.select(PlayerRightPane.Subtitles)
        assertEquals(false, state.sheetVisible(split = false))
        assertEquals(true, state.showSubtitles)
        assertEquals(PlayerRightPane.Subtitles, state.panel(false))
    }

    @Test fun temporaryQueueDoesNotReplaceExplicitQueueOrReopenAfterPanelSwitch() {
        val state = PlayerPanelState()
        state.select(PlayerRightPane.Queue)
        state.requestQueue(true)
        state.syncSplitStage(hasCues = true)
        state.requestQueue(false)
        assertEquals(PlayerRightPane.Queue, state.panel(hasCues = true))
        assertEquals(false, state.showSubtitles)

        state.requestQueue(true)
        state.select(PlayerRightPane.Subtitles)
        state.select(PlayerRightPane.Queue)
        assertEquals(false, state.sheetVisible(split = false))
        assertEquals(PlayerRightPane.Queue, state.panel(hasCues = true))
    }

    @Test fun returningToCoverReleasesExplicitReadingEvenWhenCuesArriveLate() {
        val state = PlayerPanelState()
        state.select(PlayerRightPane.Subtitles)
        state.showCover()
        assertEquals(false, state.showSubtitles)
        assertEquals(PlayerRightPane.Queue, state.panel(hasCues = false))
        assertEquals(PlayerRightPane.Subtitles, state.panel(hasCues = true))
        assertEquals(false, state.showSubtitles)
    }
}
