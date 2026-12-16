package com.mimore.app.voice.wake

import com.mimore.app.voice.audio.PcmWavUtil

/**
 * Lock-free-friendly single-producer / snapshot ring buffer retaining the most recent
 * [capacitySamples] 16kHz mono PCM samples (default: 2.0 seconds = 32,000 samples).
 */
class RollingPcmRingBuffer(
    val capacitySamples: Int = PcmWavUtil.SAMPLE_RATE_HZ * 2,
) {
    private val buffer = ShortArray(capacitySamples)
    private var writePos = 0
    private var filled = 0
    private val lock = Any()

    fun append(samples: ShortArray, count: Int = samples.size) {
        if (count <= 0) return
        synchronized(lock) {
            val usable = count.coerceAtMost(samples.size)
            for (i in 0 until usable) {
                buffer[writePos] = samples[i]
                writePos = (writePos + 1) % capacitySamples
                if (filled < capacitySamples) filled++
            }
        }
    }

    fun snapshotSamples(): ShortArray = synchronized(lock) {
        if (filled == 0) return ShortArray(0)
        val out = ShortArray(filled)
        val start = if (filled < capacitySamples) 0 else writePos
        val firstChunk = (capacitySamples - start).coerceAtMost(filled)
        buffer.copyInto(out, destinationOffset = 0, startIndex = start, endIndex = start + firstChunk)
        val remaining = filled - firstChunk
        if (remaining > 0) {
            buffer.copyInto(out, destinationOffset = firstChunk, startIndex = 0, endIndex = remaining)
        }
        out
    }

    fun snapshotTailSamples(sampleCount: Int): ShortArray {
        val full = snapshotSamples()
        if (full.size <= sampleCount) return full
        return full.copyOfRange(full.size - sampleCount, full.size)
    }

    fun snapshotPcm16Bytes(): ByteArray {
        val samples = snapshotSamples()
        return PcmWavUtil.shortsToLittleEndianBytes(samples, samples.size)
    }

    fun clear() = synchronized(lock) {
        writePos = 0
        filled = 0
    }
}
