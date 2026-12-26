package com.nanahoshi.audioplayer.playback

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/** Stereo-linked sample-peak protection. Configure before processing, on the audio thread. */
internal class StereoPeakLimiter {
    private var attack = 0.0
    private var release = 0.0
    private var envelope = 1.0

    fun configure(sampleRateHz: Int) {
        require(sampleRateHz > 0)
        attack = 1.0 - exp(-1.0 / (0.002 * sampleRateHz))
        release = 1.0 - exp(-1.0 / (0.150 * sampleRateHz))
        reset()
    }

    fun reset() {
        envelope = 1.0
    }

    /** Call once per pre-amplified PCM16 frame; multiply both samples by the result. */
    fun gain(left: Float, right: Float): Float {
        val peak = maxOf(abs(left), abs(right))
        val target = if (peak <= KNEE_START) {
            1.0
        } else {
            val position = (peak / STEP).coerceAtMost(curve.lastIndex.toFloat())
            val index = position.toInt().coerceAtMost(curve.lastIndex - 1)
            curve[index] + (curve[index + 1] - curve[index]) * (position - index)
        }
        val rate = if (target < envelope) attack else release
        envelope += (target - envelope) * rate
        // No lookahead: catch the very first transient and release from that attenuation.
        if (peak * envelope > CEILING) envelope = CEILING / peak
        return envelope.toFloat()
    }

    private companion object {
        const val CEILING = 29204.0
        const val FULL_SCALE = 32768
        const val STEP = 64
        const val THRESHOLD_DB = -6.0
        const val KNEE_DB = 4.0
        const val RATIO = 4.0
        val KNEE_START = FULL_SCALE * 10.0.pow((THRESHOLD_DB - KNEE_DB / 2) / 20)

        // Shared table through 4x full scale: no log/pow or allocation in the frame loop.
        val curve = DoubleArray(4 * FULL_SCALE / STEP + 1) { index ->
            val peak = index * STEP
            if (peak <= KNEE_START) {
                1.0
            } else {
                val over = 20 * log10(peak.toDouble() / FULL_SCALE) - THRESHOLD_DB
                val distance = over + KNEE_DB / 2
                val effectiveOver = if (over < KNEE_DB / 2) distance * distance / (2 * KNEE_DB) else over
                10.0.pow((1 / RATIO - 1) * effectiveOver / 20)
            }
        }
    }
}
