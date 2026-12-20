package com.nanahoshi.audioplayer.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import kotlin.math.roundToInt

enum class ChannelMode { NORMAL, SWAP_LR, MONO_MIX }
enum class ChannelStatus { ACTIVE, BYPASSED }

@androidx.annotation.OptIn(UnstableApi::class)
class StereoChannelAudioProcessor : BaseAudioProcessor() {
    private data class Config(val mode: ChannelMode, val balance: Float)
    @Volatile private var config = Config(ChannelMode.NORMAL, 0f)
    var mode: ChannelMode
        get() = config.mode
        @Synchronized set(value) { config = config.copy(mode = value) }
    var balance: Float
        get() = config.balance
        @Synchronized set(value) {
            config = config.copy(balance = if (value.isNaN()) 0f else value.coerceIn(-1f, 1f))
        }

    private var active = false
    private val current = MutableStateFlow(ChannelStatus.BYPASSED)
    val status = current.asStateFlow()
    private val frame = ByteArray(4)
    private var buffered = 0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.channelCount == 2 && inputAudioFormat.encoding == C.ENCODING_PCM_16BIT
        // BaseAudioProcessor stages this result and promotes it to outputAudioFormat on flush.
        return if (supported) inputAudioFormat else AudioFormat.NOT_SET
    }

    internal fun reportSinkBypass() { current.value = ChannelStatus.BYPASSED }

    override fun onFlush(streamMetadata: androidx.media3.common.audio.AudioProcessor.StreamMetadata) {
        active = outputAudioFormat != AudioFormat.NOT_SET
        buffered = 0
        current.value = if (active) ChannelStatus.ACTIVE else ChannelStatus.BYPASSED
    }

    override fun onReset() {
        active = false
        buffered = 0
        reportSinkBypass()
    }

    override fun onQueueEndOfStream() { buffered = 0 }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val (selected, b) = config
        if (!active || (selected == ChannelMode.NORMAL && b == 0f && buffered == 0 && inputBuffer.remaining() % 4 == 0)) {
            replaceOutputBuffer(inputBuffer.remaining()).put(inputBuffer).flip()
            return
        }
        val leftGain = if (b > 0f) 1f - b else 1f
        val rightGain = if (b < 0f) 1f + b else 1f
        val output = replaceOutputBuffer((buffered + inputBuffer.remaining()) / 4 * 4)
        while (inputBuffer.hasRemaining()) {
            val count = minOf(4 - buffered, inputBuffer.remaining())
            inputBuffer.get(frame, buffered, count)
            buffered += count
            if (buffered < 4) break
            buffered = 0
            val left = (frame[0].toInt() and 255) or (frame[1].toInt() shl 8)
            val right = (frame[2].toInt() and 255) or (frame[3].toInt() shl 8)
            when (selected) {
                ChannelMode.NORMAL -> output.writeStereo(left, right, leftGain, rightGain)
                ChannelMode.SWAP_LR -> output.writeStereo(right, left, leftGain, rightGain)
                ChannelMode.MONO_MIX -> {
                    val mono = (left + right) / 2
                    output.writeStereo(mono, mono, leftGain, rightGain)
                }
            }
        }
        output.flip()
    }

    private fun ByteBuffer.writeStereo(left: Int, right: Int, leftGain: Float, rightGain: Float) {
        writeSample(left * leftGain)
        writeSample(right * rightGain)
    }

    private fun ByteBuffer.writeSample(value: Float) {
        val sample = value.roundToInt().coerceIn(-32768, 32767)
        put(sample.toByte()).put((sample shr 8).toByte())
    }
}
