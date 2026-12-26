package com.nanahoshi.audioplayer.playback

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoPeakLimiterTest {
    private val limiter = StereoPeakLimiter().apply { configure(48000) }

    private fun amplitude(db: Double) = 10.0.pow(db / 20)

    @Test
    fun settledGainFollowsSoftKneeAndFourToOneRatio() {
        fun check(inputDb: Double, reductionDb: Double) {
            limiter.reset()
            val sample = (32768 * amplitude(inputDb)).toFloat()
            repeat(2400) { limiter.gain(sample, 0f) }
            assertEquals(amplitude(-reductionDb), limiter.gain(sample, 0f).toDouble(), 0.00001)
        }
        check(-8.0, 0.0)
        check(-7.0, 0.09375)
        check(-6.0, 0.375)
        check(-4.0, 1.5)
        check(0.0, 4.5)
    }

    @Test
    fun attackAndReleaseFollowWallTimeAtDifferentSampleRates() {
        val target = amplitude(-4.5)
        for (hz in listOf(8000, 44100, 48000, 96000, 192000)) {
            limiter.configure(hz)
            val frames = (hz * 0.002).roundToInt()
            repeat(frames - 1) { limiter.gain(-32768f, 0f) }
            val actual = limiter.gain(-32768f, 0f)
            val expected = target + (29204.0 / 32768 - target) * exp(-(frames - 1) / (hz * 0.002))
            assertEquals(expected, actual.toDouble(), 0.00001)
            repeat((hz * 0.150).roundToInt() - 1) { limiter.gain(0f, 0f) }
            assertEquals(1 - (1 - expected) * exp(-1.0), limiter.gain(0f, 0f).toDouble(), 0.00001)
            repeat(hz * 2) { limiter.gain(0f, 0f) }
            assertEquals(1f, limiter.gain(100f, 200f), 0.00001f)
        }
    }

    @Test
    fun eitherChannelTriggersImmediateLinkedAttenuationAndResetClearsIt() {
        val gain = limiter.gain(8192f, -131072f)
        assertEquals(-29204, (-131072f * gain).roundToInt())
        assertEquals(1825, (8192f * gain).roundToInt())
        assertEquals(gain, limiter.gain(10f, 10f), 0.001f)
        limiter.reset()
        assertEquals(1f, limiter.gain(-12000f, 12000f), 0f)
        assertEquals(gain, limiter.gain(-131072f, 8192f), 0f)
        limiter.configure(44100)
        assertEquals(1f, limiter.gain(0f, 0f), 0f)
    }

    @Test
    fun roundedSamplesStayWithinCeilingAcrossBoostedPcmRange() {
        for (sample in -32768..32767) {
            val left = sample * 4f
            val right = (-1 - sample) * 3.9810717f
            val gain = limiter.gain(left, right)
            assertTrue(gain > 0f && gain <= 1f)
            assertTrue(abs((left * gain).roundToInt()) <= 29204)
            assertTrue(abs((right * gain).roundToInt()) <= 29204)
        }
    }
}
