package com.nanahoshi.audioplayer.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class StereoChannelAudioProcessorTest {
    private fun processor() = StereoChannelAudioProcessor().apply {
        val pcm = AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
        assertEquals(pcm, configure(pcm))
        flush(StreamMetadata.DEFAULT)
        assertTrue(isActive)
        assertEquals(ChannelStatus.ACTIVE, status.value)
    }

    private fun StereoChannelAudioProcessor.feed(vararg bytes: Int): List<Int> {
        val input = ByteBuffer.allocateDirect(bytes.size + 2)
        input.position(1)
        bytes.forEach { input.put(it.toByte()) }
        input.flip()
        input.position(1)
        queueInput(input)
        assertEquals(input.limit(), input.position())
        val buffer = output
        return List(buffer.remaining()) { buffer.get().toInt() and 255 }
    }

    @Test fun protectedGainIsLinkedAcrossSplitFramesAndOffRestoresBypass() {
        val p = processor()
        val tuning = PlaybackTuning(peakProtection = true, loudnessBoostEnabled = true, loudnessBoostLevelMb = 1200)
        p.applyTuning(tuning)
        assertTrue(p.feed(0, 64, 0).isEmpty())
        val bytes = p.feed(32)
        val left = bytes[0] + 256 * bytes[1]
        val right = bytes[2] + 256 * bytes[3]
        assertEquals(29204, left)
        assertEquals(left, 2 * right)
        p.applyTuning(tuning.copy(peakProtection = false))
        assertEquals(listOf(0, 64, 0, 32), p.feed(0, 64, 0, 32))
        p.applyTuning(tuning.copy(channelBalance = -1f))
        assertEquals(listOf(0, 0), p.feed(255, 127, 255, 127).takeLast(2))
    }

    @Test fun preservesOrderAndReassemblesResidualFramesAcrossSlices() {
        val p = processor()
        assertEquals(listOf(1, 2, 3, 4), p.feed(1, 2, 3, 4))
        p.mode = ChannelMode.SWAP_LR
        assertTrue(p.feed(1, 2, 3).isEmpty())
        assertEquals(listOf(3, 4, 1, 2, 7, 8, 5, 6), p.feed(4, 5, 6, 7, 8, 9))
        p.flush(StreamMetadata.DEFAULT)
        assertEquals(listOf(11, 12, 9, 10), p.feed(9, 10, 11, 12))
        p.feed(1)
        p.queueEndOfStream()
        assertTrue(p.isEnded)
    }

    @Test fun signedLittleEndianMonoUsesWideIntermediate() {
        val p = processor()
        p.mode = ChannelMode.MONO_MIX
        assertEquals(listOf(255, 127, 255, 127), p.feed(255, 127, 255, 127))
        assertEquals(listOf(0, 128, 0, 128), p.feed(0, 128, 0, 128))
        assertEquals(listOf(0, 0, 0, 0), p.feed(0, 128, 255, 127))
        assertEquals(listOf(128, 255, 128, 255), p.feed(0, 255, 0, 0))
        p.mode = ChannelMode.NORMAL
        assertEquals(listOf(1, 0, 2, 0), p.feed(1, 0, 2, 0))
    }

    @Test fun bypassFloatMonoAndSurround() {
        val p = processor()
        for (format in listOf(AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT),
            AudioFormat(48000, 1, C.ENCODING_PCM_16BIT), AudioFormat(48000, 6, C.ENCODING_PCM_16BIT))) {
            assertEquals(AudioFormat.NOT_SET, p.configure(format))
            p.flush(StreamMetadata.DEFAULT)
            assertFalse(p.isActive)
            assertEquals(ChannelStatus.BYPASSED, p.status.value)
        }
    }

    @Test fun ignoresEmptyBufferWithoutSelfCopy() {
        val fresh = StereoChannelAudioProcessor()
        for (mode in ChannelMode.entries) {
            fresh.mode = mode
            fresh.queueInput(AudioProcessor.EMPTY_BUFFER)
            assertEquals(0, fresh.output.remaining())
        }

        val active = processor()
        for (mode in ChannelMode.entries) {
            active.mode = mode
            active.queueInput(AudioProcessor.EMPTY_BUFFER)
            assertEquals(0, active.output.remaining())
        }
        active.flush(StreamMetadata.DEFAULT)
        active.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertEquals(0, active.output.remaining())
        active.reset()
        active.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertEquals(0, active.output.remaining())

        val bypassed = processor().apply {
            assertEquals(AudioFormat.NOT_SET, configure(AudioFormat(48000, 1, C.ENCODING_PCM_16BIT)))
            flush(StreamMetadata.DEFAULT)
        }
        bypassed.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertEquals(0, bypassed.output.remaining())
    }

    @Test fun pendingFormatDoesNotChangeActiveFramesUntilFlush() {
        val p = processor()
        p.mode = ChannelMode.SWAP_LR
        p.feed(1)
        p.configure(AudioFormat(48000, 1, C.ENCODING_PCM_16BIT))
        assertEquals(ChannelStatus.ACTIVE, p.status.value)
        assertEquals(listOf(3, 4, 1, 2), p.feed(2, 3, 4, 5))
        p.flush(StreamMetadata.DEFAULT)
        assertEquals(ChannelStatus.BYPASSED, p.status.value)
        p.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        assertEquals(ChannelStatus.BYPASSED, p.status.value)
        p.flush(StreamMetadata.DEFAULT)
        assertEquals(listOf(8, 9, 6, 7), p.feed(6, 7, 8, 9))
    }

    @Test fun attenuatesAfterRoutingAcrossOddSlices() {
        val p = processor()
        assertEquals(listOf(0, 128, 255, 127), p.feed(0, 128, 255, 127))
        for ((b, expected) in listOf(
            -1f to listOf(100, 0, 0, 0),
            -0.5f to listOf(100, 0, 216, 255),
            0f to listOf(100, 0, 176, 255),
            0.5f to listOf(50, 0, 176, 255),
            1f to listOf(0, 0, 176, 255),
        )) {
            p.balance = b
            assertTrue(p.feed(100).isEmpty())
            assertEquals(expected, p.feed(0, 176, 255))
        }
        p.balance = 0.5f
        p.mode = ChannelMode.SWAP_LR
        assertEquals(listOf(216, 255, 100, 0), p.feed(100, 0, 176, 255))
        p.mode = ChannelMode.MONO_MIX
        assertEquals(listOf(5, 0, 10, 0), p.feed(100, 0, 176, 255))
    }

    @Test fun balanceBoundsAndCenterDeadZone() {
        for ((raw, expected) in listOf(-2f to -1f, 2f to 1f, 0.019f to 0f, -0.02f to -0.02f, Float.NaN to 0f)) {
            assertEquals(expected, PlaybackTuning(channelBalance = raw).bounded().channelBalance, 0f)
        }
    }
}
