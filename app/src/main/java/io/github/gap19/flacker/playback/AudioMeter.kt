package io.github.gap19.flacker.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Passive, zero-copy stereo peak and RMS probe attached to ExoPlayer's audio sink.
 * Never alters a single sample and skips all work unless [enabled] is true.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
object AudioMeter {
    /** True only when the Stereo meter preference is on, Audio tab is visible, and playback is active. */
    val enabled = AtomicBoolean(false)

    private val values = AtomicIntegerArray(4)
    private val lastSampleNs = AtomicLong(Long.MIN_VALUE / 2)

    /** Returns `[peakL, peakR, rmsL, rmsR]` in linear amplitude (`0f..1f+`). */
    fun read(): FloatArray = floatArrayOf(
        Float.fromBits(values.get(0)),
        Float.fromBits(values.get(1)),
        Float.fromBits(values.get(2)),
        Float.fromBits(values.get(3)),
    )

    fun reset() {
        for (i in 0 until 4) values.set(i, 0)
    }

    /**
     * Analyzes interleaved PCM samples in `[position, limit)` without mutating [buf]'s cursor.
     * Samples at most 4096 frames regardless of sample rate or buffer size.
     */
    internal fun analyzePcm(
        buf: ByteBuffer,
        position: Int,
        limit: Int,
        encoding: Int,
        channels: Int,
    ): FloatArray? {
        if (channels <= 0 || channels > 64 || limit <= position) return null
        val sampleWidth = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> return null
        }
        val frameWidth = sampleWidth * channels
        val frames = (limit - position) / frameWidth
        if (frames <= 0) return null
        val step = ((frames + 4095) / 4096).coerceAtLeast(1)
        var peakL = 0.0
        var peakR = 0.0
        var powerL = 0.0
        var powerR = 0.0
        var count = 0
        var frame = 0
        val rightChannel = if (channels > 1) 1 else 0
        while (frame < frames) {
            val base = position + frame * frameWidth
            val l = decodeSample(buf, base, encoding)
            val r = if (rightChannel == 0) l else decodeSample(buf, base + sampleWidth, encoding)
            if (l.isFinite()) {
                val al = abs(l)
                if (al > peakL) peakL = al
                powerL += l * l
            }
            if (r.isFinite()) {
                val ar = abs(r)
                if (ar > peakR) peakR = ar
                powerR += r * r
            }
            count++
            frame += step
        }
        if (count == 0) return null
        return floatArrayOf(
            peakL.toFloat(),
            peakR.toFloat(),
            sqrt(powerL / count).toFloat(),
            sqrt(powerR / count).toFloat(),
        )
    }

    private fun decodeSample(buf: ByteBuffer, offset: Int, encoding: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT -> {
            val lo = buf.get(offset).toInt() and 0xFF
            val hi = buf.get(offset + 1).toInt()
            ((hi shl 8) or lo).toShort().toDouble() / 32768.0
        }
        C.ENCODING_PCM_24BIT -> {
            val b0 = buf.get(offset).toInt() and 0xFF
            val b1 = buf.get(offset + 1).toInt() and 0xFF
            val b2 = buf.get(offset + 2).toInt() and 0xFF
            (((b2 shl 24) or (b1 shl 16) or (b0 shl 8)) shr 8).toDouble() / 8388608.0
        }
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> {
            val b0 = buf.get(offset).toInt() and 0xFF
            val b1 = buf.get(offset + 1).toInt() and 0xFF
            val b2 = buf.get(offset + 2).toInt() and 0xFF
            (((b0 shl 24) or (b1 shl 16) or (b2 shl 8)) shr 8).toDouble() / 8388608.0
        }
        C.ENCODING_PCM_32BIT -> {
            val b0 = buf.get(offset).toInt() and 0xFF
            val b1 = buf.get(offset + 1).toInt() and 0xFF
            val b2 = buf.get(offset + 2).toInt() and 0xFF
            val b3 = buf.get(offset + 3).toInt()
            ((b3 shl 24) or (b2 shl 16) or (b1 shl 8) or b0).toDouble() / 2147483648.0
        }
        C.ENCODING_PCM_FLOAT -> {
            val bits = (buf.get(offset).toInt() and 0xFF) or
                ((buf.get(offset + 1).toInt() and 0xFF) shl 8) or
                ((buf.get(offset + 2).toInt() and 0xFF) shl 16) or
                ((buf.get(offset + 3).toInt() and 0xFF) shl 24)
            Float.fromBits(bits).toDouble()
        }
        else -> 0.0
    }

    /** Pass-through processor wired into ExoPlayer's `DefaultAudioSink` using `BaseAudioProcessor`'s pooled direct buffer. */
    class Processor : BaseAudioProcessor() {
        override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_24BIT_BIG_ENDIAN,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT,
            -> inputAudioFormat
            else -> AudioFormat.NOT_SET
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val pos = inputBuffer.position()
            val lim = inputBuffer.limit()
            val remaining = lim - pos
            if (remaining <= 0) return
            if (enabled.get()) {
                val nowNs = System.nanoTime()
                if (nowNs - lastSampleNs.get() >= 75_000_000L) {
                    lastSampleNs.set(nowNs)
                    analyzePcm(inputBuffer, pos, lim, inputAudioFormat.encoding, inputAudioFormat.channelCount)?.let { out ->
                        for (i in 0 until 4) values.set(i, out[i].toRawBits())
                    }
                }
            }
            replaceOutputBuffer(remaining).put(inputBuffer).flip()
        }

        override fun onReset() {
            AudioMeter.reset()
        }
    }
}
