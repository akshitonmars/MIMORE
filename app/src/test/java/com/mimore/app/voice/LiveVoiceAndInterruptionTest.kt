package com.mimore.app.voice

import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.voice.live.GeminiLiveTransport
import com.mimore.app.voice.live.InterruptionManager
import com.mimore.app.voice.live.LiveVoiceEvent
import com.mimore.app.voice.live.OpenAiRealtimeTransport
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LiveVoiceAndInterruptionTest {

    @Test
    fun `InterruptionManager resists speaker echo and single spikes then triggers barge-in on sustained human speech`() {
        val mgr = InterruptionManager()

        // Calm baseline adapts noise floor
        repeat(5) {
            val eval = mgr.evaluateFrame(micRms = 120f, isAssistantSpeaking = false, playbackRms = 0f, hasHardwareAec = true)
            assertFalse(eval.isUserSpeaking)
            assertFalse(eval.shouldInterrupt)
        }

        // Speaker echo leakage during playback (below echo guard) -> does not trigger barge-in
        repeat(5) {
            val eval = mgr.evaluateFrame(micRms = 310f, isAssistantSpeaking = true, playbackRms = 2200f, hasHardwareAec = true)
            assertFalse(eval.shouldInterrupt)
        }

        // Single brief transient click -> resets without interrupting
        val spike = mgr.evaluateFrame(micRms = 900f, isAssistantSpeaking = true, playbackRms = 1200f, hasHardwareAec = true)
        assertFalse(spike.shouldInterrupt)
        val quietAfterSpike = mgr.evaluateFrame(micRms = 150f, isAssistantSpeaking = true, playbackRms = 1200f, hasHardwareAec = true)
        assertFalse(quietAfterSpike.shouldInterrupt)

        // Sustained human speech barge-in (3 frames ~96ms with AEC) -> interrupts immediately
        assertFalse(mgr.evaluateFrame(950f, isAssistantSpeaking = true, playbackRms = 1200f, hasHardwareAec = true).shouldInterrupt)
        assertFalse(mgr.evaluateFrame(980f, isAssistantSpeaking = true, playbackRms = 1200f, hasHardwareAec = true).shouldInterrupt)
        val bargeIn = mgr.evaluateFrame(1020f, isAssistantSpeaking = true, playbackRms = 1200f, hasHardwareAec = true)
        assertTrue(bargeIn.shouldInterrupt)
        assertTrue(bargeIn.isUserSpeaking)
    }

    @Test
    fun `GeminiLiveTransport parses setupComplete, transcriptions, 24kHz audio, toolCall, interrupted, and turnComplete`() = runTest {
        val transport = GeminiLiveTransport(OkHttpTransport())
        val pcmSample = byteArrayOf(1, 2, 3, 4, 5, 6)
        val b64 = Base64.getEncoder().encodeToString(pcmSample)

        transport.handleServerPayload("""{"setupComplete":{}}""")
        transport.handleServerPayload("""{"serverContent":{"inputTranscription":{"text":"Open Zomato"}}}""")
        transport.handleServerPayload(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$b64"}}]},"outputTranscription":{"text":"Opening Zomato now."}}}""",
        )
        transport.handleServerPayload(
            """{"toolCall":{"functionCalls":[{"id":"call_42","name":"run_phone_task","args":{"goal":"Open Zomato"}}]}}""",
        )
        transport.handleServerPayload("""{"serverContent":{"interrupted":true}}""")
        transport.handleServerPayload("""{"sessionResumptionUpdate":{"newHandle":"resume-99","resumable":true}}""")
        transport.handleServerPayload("""{"serverContent":{"turnComplete":true}}""")

        val events = transport.events.take(8).toList()
        assertTrue(events[0] is LiveVoiceEvent.SetupComplete)
        assertEquals("Open Zomato", (events[1] as LiveVoiceEvent.InputTranscript).text)
        assertEquals("Opening Zomato now.", (events[2] as LiveVoiceEvent.OutputTranscript).text)
        val audioEv = events[3] as LiveVoiceEvent.AudioChunk
        assertEquals(24_000, audioEv.sampleRateHz)
        assertArrayEquals(pcmSample, audioEv.pcmBytes)
        val toolEv = events[4] as LiveVoiceEvent.ToolCall
        assertEquals("call_42", toolEv.callId)
        assertEquals("run_phone_task", toolEv.name)
        assertTrue(events[5] is LiveVoiceEvent.Interrupted)
        assertEquals("resume-99", (events[6] as LiveVoiceEvent.SessionResumed).handle)
        assertTrue(events[7] is LiveVoiceEvent.TurnComplete)
    }

    @Test
    fun `OpenAiRealtimeTransport parses session, audio deltas, barge-in, toolCall, and response done`() = runTest {
        val transport = OpenAiRealtimeTransport(OkHttpTransport())
        val pcmSample = byteArrayOf(11, 22, 33, 44)
        val b64 = Base64.getEncoder().encodeToString(pcmSample)

        transport.handleServerPayload("""{"type":"session.created"}""")
        transport.handleServerPayload("""{"type":"conversation.item.input_audio_transcription.completed","transcript":"Check Zepto"}""")
        transport.handleServerPayload("""{"type":"response.output_audio.delta","delta":"$b64"}""")
        transport.handleServerPayload("""{"type":"response.output_audio_transcript.delta","delta":"Checking Zepto."}""")
        transport.handleServerPayload("""{"type":"input_audio_buffer.speech_started"}""")
        transport.handleServerPayload("""{"type":"response.function_call_arguments.done","call_id":"oa_1","name":"run_phone_task","arguments":"{\"goal\":\"Open Zepto\"}"}""")
        transport.handleServerPayload("""{"type":"response.done"}""")

        val events = transport.events.take(7).toList()
        assertTrue(events[0] is LiveVoiceEvent.SetupComplete)
        assertEquals("Check Zepto", (events[1] as LiveVoiceEvent.InputTranscript).text)
        assertArrayEquals(pcmSample, (events[2] as LiveVoiceEvent.AudioChunk).pcmBytes)
        assertEquals("Checking Zepto.", (events[3] as LiveVoiceEvent.OutputTranscript).text)
        assertTrue(events[4] is LiveVoiceEvent.Interrupted)
        assertEquals("run_phone_task", (events[5] as LiveVoiceEvent.ToolCall).name)
        assertTrue(events[6] is LiveVoiceEvent.TurnComplete)
    }

    @Test
    fun `VoiceTelemetryTracker records TTFA, live connect, interruptions, and fallbacks`() {
        val tracker = VoiceTelemetryTracker()
        tracker.recordLiveConnect("gemini_live", 340L)
        tracker.recordTtfa("gemini_live (gemini-4-live)", 490L)
        tracker.recordInterruption()
        tracker.recordFallback("android_tts", "Offline")

        val snap = tracker.snapshot.value
        assertEquals("android_tts", snap.activeProvider)
        assertEquals(490L, snap.lastTtfaMs)
        assertEquals(340L, snap.lastConnectMs)
        assertEquals(1, snap.totalTurns)
        assertEquals(1, snap.interruptionCount)
        assertEquals(1, snap.fallbackCount)
        assertEquals("Offline", snap.lastFailureReason)
    }
}
