package com.mimore.app.voice

import com.mimore.app.brain.BackendProvider
import com.mimore.app.brain.ConversationTurnPayload
import com.mimore.app.brain.HttpBinaryResult
import com.mimore.app.brain.HttpResult
import com.mimore.app.brain.HttpStreamResult
import com.mimore.app.brain.HttpTransport
import com.mimore.app.brain.IntentExecutionTier
import com.mimore.app.brain.ProviderException
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class BackendVoiceApiTest {

    private class FakeConfigSource(initial: AppPreferencesState) : BackendConfigSource {
        private val state = MutableStateFlow(initial)
        override val configFlow: StateFlow<AppPreferencesState> = state
        override fun currentConfig(): AppPreferencesState = state.value
        override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
            state.value = transform(state.value)
        }
    }

    private class VoiceFakeTransport : HttpTransport {
        var lastUrl: String = ""
        var lastHeaders: Map<String, String> = emptyMap()
        var lastBody: String = ""
        var lastMultipartFields: Map<String, String> = emptyMap()
        var nextPostResult: HttpResult = HttpResult(200, "{}")
        var nextGetResult: HttpResult = HttpResult(200, "{}")
        var nextBinaryResult: HttpBinaryResult = HttpBinaryResult(501, "application/json", ByteArray(0))
        var nextStreamResult: HttpStreamResult = HttpStreamResult(501, "application/json")

        override suspend fun getJson(url: String, headers: Map<String, String>): HttpResult {
            lastUrl = url
            lastHeaders = headers
            return nextGetResult
        }

        override suspend fun postJson(url: String, headers: Map<String, String>, jsonBody: String): HttpResult {
            lastUrl = url
            lastHeaders = headers
            lastBody = jsonBody
            return nextPostResult
        }

        override suspend fun postMultipartAudio(
            url: String,
            headers: Map<String, String>,
            audioBytes: ByteArray,
            filename: String,
            mimeType: String,
            fields: Map<String, String>,
        ): HttpResult {
            lastUrl = url
            lastHeaders = headers
            lastMultipartFields = fields
            return nextPostResult
        }

        override suspend fun postBinary(url: String, headers: Map<String, String>, jsonBody: String): HttpBinaryResult {
            lastUrl = url
            lastHeaders = headers
            lastBody = jsonBody
            return nextBinaryResult
        }

        override suspend fun openBinaryStream(url: String, headers: Map<String, String>, jsonBody: String): HttpStreamResult {
            lastUrl = url
            lastHeaders = headers
            lastBody = jsonBody
            return nextStreamResult
        }
    }

    @Test
    fun `planIntent parses Tier B unlock response and sends client key headers`() = runTest {
        val transport = VoiceFakeTransport().apply {
            nextPostResult = HttpResult(
                200,
                """{"providerUsed":"Groq","execution_tier":"TIER_B_REQUIRES_UNLOCK","target_app":"Zepto","spoken_ack":"Unlock to open Zepto.","spoken_result":""}""",
            )
        }
        val provider = BackendProvider(
            transport,
            FakeConfigSource(AppPreferencesState(backendBaseUrl = "https://backend.example", clientAccessToken = "k-123")),
        )

        val res = provider.planIntent(
            goal = "Check bread on Zepto",
            isDeviceLocked = true,
            voicePersona = "sharp_brief",
            languageStyle = "english",
        )

        assertTrue(res.isSuccess)
        val plan = res.getOrThrow()
        assertEquals("https://backend.example/v1/agent/plan", transport.lastUrl)
        assertEquals("k-123", transport.lastHeaders["X-Mimore-Client-Key"])
        assertEquals(IntentExecutionTier.TIER_B_REQUIRES_UNLOCK, plan.executionTier)
        assertEquals("Zepto", plan.targetApp)
        assertEquals("Unlock to open Zepto.", plan.spokenAck)
    }

    @Test
    fun `transcribeAudio parses Whisper JSON and forwards language hint`() = runTest {
        val transport = VoiceFakeTransport().apply {
            nextPostResult = HttpResult(
                200,
                """{"text":"Zepto pe bread check karo","detected_language":"hinglish","provider":"groq","latency_ms":210}""",
            )
        }
        val provider = BackendProvider(
            transport,
            FakeConfigSource(AppPreferencesState(backendBaseUrl = "https://backend.example")),
        )

        val res = provider.transcribeAudio(byteArrayOf(1, 2, 3), languageHint = "hinglish")
        assertTrue(res.isSuccess)
        val body = res.getOrThrow()
        assertEquals("hinglish", transport.lastMultipartFields["language_hint"])
        assertEquals("Zepto pe bread check karo", body.text)
        assertEquals("groq", body.provider)
    }

    @Test
    fun `synthesizeCloudSpeech handles 501 fallback and 200 audio bytes`() = runTest {
        val transport = VoiceFakeTransport()
        val provider = BackendProvider(
            transport,
            FakeConfigSource(AppPreferencesState(backendBaseUrl = "https://backend.example")),
        )

        val unconfigured = provider.synthesizeCloudSpeech("Hello")
        assertTrue(unconfigured.isFailure)
        assertTrue(unconfigured.exceptionOrNull() is ProviderException.NotImplemented)

        transport.nextBinaryResult = HttpBinaryResult(200, "audio/mpeg", byteArrayOf(9, 8, 7))
        val ok = provider.synthesizeCloudSpeech("Hello", voiceProfile = "warm_male", speechRate = 1.1f)
        assertTrue(ok.isSuccess)
        assertArrayEquals(byteArrayOf(9, 8, 7), ok.getOrThrow())
    }

    @Test
    fun `createLiveVoiceSession and openCloudSpeechStream parse provider metadata and PCM stream`() = runTest {
        val transport = VoiceFakeTransport().apply {
            nextPostResult = HttpResult(
                200,
                """{"provider":"gemini_live","model":"models/gemini-4-live","voice_name":"Sulafat","language_code":"en-IN","websocket_url":"wss://example.test/ws","ephemeral_token":"auth_tokens/123","sample_rate_in":16000,"sample_rate_out":24000}""",
            )
            nextStreamResult = HttpStreamResult(
                statusCode = 200,
                contentType = "audio/L16;rate=24000",
                voiceProvider = "gemini_tts (gemini-3.8-flash-tts:Sulafat)",
                stream = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
            )
        }
        val provider = BackendProvider(
            transport,
            FakeConfigSource(AppPreferencesState(backendBaseUrl = "https://backend.example")),
        )

        val liveRes = provider.createLiveVoiceSession(
            voiceProfile = "calm_female",
            languageStyle = "english",
            conversationHistory = listOf(ConversationTurnPayload("user", "Check Zepto")),
        )
        assertTrue(liveRes.isSuccess)
        val live = liveRes.getOrThrow()
        assertEquals("gemini_live", live.provider)
        assertEquals("models/gemini-4-live", live.model)
        assertEquals("Sulafat", live.voiceName)
        assertEquals("en-IN", live.languageCode)
        assertTrue(transport.lastBody.contains("Check Zepto"))

        val streamRes = provider.openCloudSpeechStream(
            text = "Paradise biryani is 240 rupees.",
            voiceProvider = "auto",
        )
        assertTrue(streamRes.isSuccess)
        val stream = streamRes.getOrThrow()
        assertEquals(24_000, stream.sampleRateHz)
        assertEquals("gemini_tts (gemini-3.8-flash-tts:Sulafat)", stream.voiceProvider)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), stream.stream.readBytes())
    }
}
