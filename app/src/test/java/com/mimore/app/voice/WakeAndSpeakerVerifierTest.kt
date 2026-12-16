package com.mimore.app.voice

import com.mimore.app.voice.wake.RollingPcmRingBuffer
import com.mimore.app.voice.wake.SpeakerVerifier
import com.mimore.app.voice.wake.WakeWordDetector
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

class WakeAndSpeakerVerifierTest {

    @Test
    fun `RollingPcmRingBuffer preserves chronological order after wrap-around`() {
        val ring = RollingPcmRingBuffer(capacitySamples = 6)
        ring.append(shortArrayOf(1, 2, 3, 4))
        ring.append(shortArrayOf(5, 6, 7, 8))

        val snap = ring.snapshotSamples()
        assertArrayEquals(shortArrayOf(3, 4, 5, 6, 7, 8), snap)

        val tail = ring.snapshotTailSamples(3)
        assertArrayEquals(shortArrayOf(6, 7, 8), tail)
    }

    @Test
    fun `cosineSimilarity and averageAndNormalize compute normalized similarity accurately`() {
        val a = SpeakerVerifier.l2Normalize(floatArrayOf(3f, 4f, 0f))
        assertEquals(0.6f, a[0], 0.001f)
        assertEquals(0.8f, a[1], 0.001f)

        val same = SpeakerVerifier.cosineSimilarity(a, a)
        assertEquals(1.0f, same, 0.001f)

        val ortho = SpeakerVerifier.l2Normalize(floatArrayOf(0f, 0f, 1f))
        assertEquals(0.0f, SpeakerVerifier.cosineSimilarity(a, ortho), 0.001f)

        val centroid = SpeakerVerifier.averageAndNormalize(
            listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f)),
        )
        assertEquals(0.7071f, centroid[0], 0.002f)
        assertEquals(0.7071f, centroid[1], 0.002f)
    }

    @Test
    fun `extractSpectralProfileEmbedding separates distinct speaker spectral profiles`() {
        fun synthVoice(f0: Double, f1: Double, len: Int = 12_800): ShortArray {
            return ShortArray(len) { i ->
                val t = i / 16_000.0
                val signal = 0.55 * sin(2.0 * PI * f0 * t) +
                    0.35 * sin(2.0 * PI * f1 * t) +
                    0.20 * sin(2.0 * PI * (f1 * 1.45) * t)
                (signal * 7000.0).roundToInt().toShort()
            }
        }

        val speakerA1 = synthVoice(140.0, 520.0)
        val speakerA2 = synthVoice(142.0, 535.0)
        val speakerB = synthVoice(260.0, 1450.0)

        val embA1 = SpeakerVerifier.extractSpectralProfileEmbedding(speakerA1)
        val embA2 = SpeakerVerifier.extractSpectralProfileEmbedding(speakerA2)
        val embB = SpeakerVerifier.extractSpectralProfileEmbedding(speakerB)

        assertNotNull(embA1)
        assertNotNull(embA2)
        assertNotNull(embB)

        val sameSim = SpeakerVerifier.cosineSimilarity(embA1!!, embA2!!)
        val diffSim = SpeakerVerifier.cosineSimilarity(embA1, embB!!)
        assertTrue("Expected same-speaker similarity ($sameSim) > different ($diffSim)", sameSim > diffSim + 0.15f)
        assertTrue("Expected same-speaker similarity ($sameSim) >= 0.62", sameSim >= 0.62f)
    }
}
