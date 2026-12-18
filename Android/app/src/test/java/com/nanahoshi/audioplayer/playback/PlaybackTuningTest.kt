package com.nanahoshi.audioplayer.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackTuningTest {
    @Test fun invalidStepDoesNotResetOtherSettings() {
        val tuning = PlaybackTuning(true, 800, true, 8, 15)
        assertEquals(tuning.copy(seekStepSeconds = 10), tuning.copy(seekStepSeconds = Int.MAX_VALUE).bounded())
    }

    @Test fun seekPresetsAndDefault() {
        assertEquals(10, PlaybackTuning().seekStepSeconds)
        assertEquals(listOf(5, 10, 15, 30), SEEK_STEP_PRESETS_SECONDS)
        for (step in SEEK_STEP_PRESETS_SECONDS) {
            assertEquals(step, PlaybackTuning(seekStepSeconds = step).bounded().seekStepSeconds)
        }
        for (step in listOf(-1, 0, 6, 20, 31)) {
            assertEquals(10, PlaybackTuning(seekStepSeconds = step).bounded().seekStepSeconds)
        }
    }
}
