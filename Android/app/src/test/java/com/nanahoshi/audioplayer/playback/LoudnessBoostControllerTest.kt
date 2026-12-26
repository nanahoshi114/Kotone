package com.nanahoshi.audioplayer.playback

import org.junit.Assert.*
import org.junit.Test

class LoudnessBoostControllerTest {
    private val calls = mutableListOf<String>()
    private val enabled = PlaybackTuning(loudnessBoostEnabled = true)
    private val controller = LoudnessBoostController { id ->
        calls += "bind:$id"
        object : SessionBoost {
            override fun enable(gainMb: Int) { calls += "gain:$gainMb" }
            override fun release() { calls += "release:$id" }
        }
    }

    @Test fun defaultOffAndInvalidSessionsNeverBind() {
        controller.update(5, PlaybackTuning())
        controller.update(0, enabled)
        controller.update(-1, enabled)
        assertTrue(calls.isEmpty())
    }

    @Test fun onlySessionGainChangesAndIsBounded() {
        controller.update(7, enabled.copy(loudnessBoostLevelMb = -1))
        controller.update(7, enabled.copy(loudnessBoostLevelMb = 1500))
        assertEquals(listOf("bind:7", "gain:0", "gain:1200"), calls)
        assertEquals(1200, enabled.copy(loudnessBoostLevelMb = Int.MAX_VALUE).bounded().loudnessBoostLevelMb)
    }

    @Test fun sessionChangeDisableInvalidationAndDestroyReleaseOnce() {
        controller.update(1, enabled)
        controller.update(2, enabled)
        controller.update(2, PlaybackTuning())
        controller.update(3, enabled)
        controller.update(0, enabled)
        controller.update(4, enabled)
        controller.release()
        controller.release()
        assertEquals((1..4).flatMap { listOf("bind:$it", "gain:400", "release:$it") }, calls)
    }

    @Test fun protectionExcludesDeviceBoostAcrossSessions() {
        controller.update(8, enabled)
        controller.update(8, enabled.copy(peakProtection = true))
        controller.update(9, enabled.copy(peakProtection = true))
        assertEquals(listOf("bind:8", "gain:400", "release:8"), calls)
        controller.update(9, enabled)
        assertEquals(listOf("bind:9", "gain:400"), calls.takeLast(2))
    }

    @Test fun brokenEffectsAreDiscardedEvenWhenReleaseFails() {
        var releases = 0
        val broken = LoudnessBoostController { id ->
            if (id == 1) throw UnsupportedOperationException()
            object : SessionBoost {
                override fun enable(gainMb: Int) = throw IllegalStateException()
                override fun release() { releases++; throw RuntimeException() }
            }
        }
        listOf(1, 2, 2).forEach { broken.update(it, enabled) }
        broken.release()
        assertEquals(2, releases)
    }
}
