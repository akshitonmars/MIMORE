package com.mimore.app.voice

import com.mimore.app.voice.audio.PcmWavUtil
import com.mimore.app.voice.audio.VadDecision
import com.mimore.app.voice.audio.VadEndpointTracker
import com.mimore.app.voice.output.ProceduralEarcons
import com.mimore.app.voice.output.StreamingAudioPlayer
import com.mimore.app.voice.output.VoiceOutputEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceAudioAndEarconsTest {

    @Test
    fun `encodePcm16MonoToWav produces valid RIFF WAVE PCM header`() {
        val pcm = PcmWavUtil.shortsToLittleEndianBytes(shortArrayOf(100, -100, 500, -500))
        val wav = PcmWavUtil.encodePcm16MonoToWav(pcm, sampleRateHz = 16_000)

        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))

        val bb = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1.toShort(), bb.getShort(20)) // PCM format
        assertEquals(1.toShort(), bb.getShort(22)) // mono
        assertEquals(16_000, bb.getInt(24)) // sample rate
        assertEquals(pcm.size, bb.getInt(40)) // data chunk size
    }

    @Test
    fun `VadEndpointTracker stops 1100ms after speech ends and handles no-speech timeout`() {
        val tracker = VadEndpointTracker(
            trailingSilenceStopMs = 1100L,
            preSpeechTimeoutMs = 4500L,
            maxCaptureMs = 15_000L,
        )

        // Ambient quiet before speech -> keeps listening until speech starts
        repeat(10) {
            assertEquals(VadDecision.CONTINUE, tracker.onFrame(120f, 40L))
        }
        assertFalse(tracker.hasDetectedSpeech)

        // Loud speech burst
        repeat(5) {
            assertEquals(VadDecision.CONTINUE, tracker.onFrame(2200f, 40L))
        }
        assertTrue(tracker.hasDetectedSpeech)

        // 1000ms trailing silence -> still continues
        repeat(25) {
            assertEquals(VadDecision.CONTINUE, tracker.onFrame(110f, 40L))
        }
        // Next ~120ms pushes past 1100ms trailing silence -> STOP_ENDPOINT
        assertEquals(VadDecision.CONTINUE, tracker.onFrame(110f, 40L))
        assertEquals(VadDecision.CONTINUE, tracker.onFrame(110f, 40L))
        assertEquals(VadDecision.STOP_ENDPOINT, tracker.onFrame(110f, 40L))

        // No-speech timeout branch
        val quietTracker = VadEndpointTracker(preSpeechTimeoutMs = 200L)
        repeat(4) { assertEquals(VadDecision.CONTINUE, quietTracker.onFrame(80f, 40L)) }
        assertEquals(VadDecision.STOP_NO_SPEECH_TIMEOUT, quietTracker.onFrame(80f, 40L))
    }

    @Test
    fun `ProceduralEarcons generates valid WAVs for all VoiceEarcon variants`() {
        for (earcon in VoiceEarcon.entries) {
            val wav = ProceduralEarcons.renderWav(earcon)
            assertTrue("${earcon.name} wav too small", wav.size > 2000)
            assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
            assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))
        }
    }

    @Test
    fun `sanitizeForSpeech removes markdown formatting and URLs`() {
        val dirty = "Done! Check **Zepto** `bread` at https://zepto.now/item123 right now."
        assertEquals("Done! Check Zepto bread at right now.", VoiceOutputEngine.sanitizeForSpeech(dirty))
        assertEquals("Total 240 rupees is 240 rupees.", VoiceOutputEngine.formatForNaturalSpeech("Total ₹240 is ₹240."))
    }

    @Test
    fun `alignEvenPcmChunk preserves odd trailing byte across streamed packets`() {
        val (firstOut, firstPending) = StreamingAudioPlayer.alignEvenPcmChunk(byteArrayOf(10, 20, 30), 3, null)
        assertArrayEquals(byteArrayOf(10, 20), firstOut)
        assertEquals(30.toByte(), firstPending)

        val (secondOut, secondPending) = StreamingAudioPlayer.alignEvenPcmChunk(byteArrayOf(40, 50, 60), 3, firstPending)
        assertArrayEquals(byteArrayOf(30, 40, 50, 60), secondOut)
        assertEquals(null, secondPending)
    }

    @Test
    fun `splitForProgressiveStreaming keeps short replies single-chunk and splits long multi-sentence replies`() {
        val shortReply = "Paradise biryani is 240 rupees on Zomato. Delivery is 25 minutes."
        assertEquals(listOf(shortReply), VoiceOutputEngine.splitForProgressiveStreaming(shortReply, maxChars = 220))

        val longReply = "First sentence gives the Zomato total and item breakdown for your lunch order. " +
            "Second sentence compares Swiggy Instamart pricing and estimated arrival window. " +
            "Third sentence confirms which store has free delivery right now in your area."
        val parts = VoiceOutputEngine.splitForProgressiveStreaming(longReply, maxChars = 160)
        assertTrue(parts.size >= 2)
        assertEquals(longReply, parts.joinToString(" "))
    }
}
