package com.mimore.app.brain

import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRouterTest {

    private class FakeBackendConfigSource(initial: AppPreferencesState) : BackendConfigSource {
        private val flow = MutableStateFlow(initial)
        override val configFlow: StateFlow<AppPreferencesState> = flow
        override fun currentConfig(): AppPreferencesState = flow.value
        override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
            flow.value = transform(flow.value)
        }
    }

    private class FakeTransport(
        private val postHandler: (url: String, headers: Map<String, String>, jsonBody: String) -> HttpResult,
        private val getHandler: (url: String, headers: Map<String, String>) -> HttpResult = { _, _ -> HttpResult(200, """{"ok":true}""") },
    ) : HttpTransport {
        val calledUrls = mutableListOf<String>()
        val capturedHeaders = mutableListOf<Map<String, String>>()

        override suspend fun getJson(url: String, headers: Map<String, String>): HttpResult {
            calledUrls += url
            capturedHeaders += headers
            return getHandler(url, headers)
        }

        override suspend fun postJson(url: String, headers: Map<String, String>, jsonBody: String): HttpResult {
            calledUrls += url
            capturedHeaders += headers
            return postHandler(url, headers, jsonBody)
        }
    }

    @Test
    fun `routes step through BackendProvider with client token header`() = runTest {
        val config = FakeBackendConfigSource(
            AppPreferencesState(
                backendBaseUrl = "https://mimore-api.example.com",
                clientAccessToken = "secret-token",
            ),
        )
        val transport = FakeTransport(
            postHandler = { _, _, _ ->
                HttpResult(
                    200,
                    """{"providerUsed":"Groq (openai/gpt-oss-120b)","escalatedToVision":false,"decision":{"thought":"Tap search","action":"tap","node_id":3}}""",
                )
            },
        )

        val router = ModelRouter(
            configSource = config,
            backendProvider = BackendProvider(transport, config),
            localEdgeProvider = LocalEdgeProvider(),
        )

        val result = router.routeAndInfer(
            ModelRequest(
                goal = "Search rasgulla",
                step = 2,
                maxSteps = 15,
                prunedScreenText = "#3 EditText [click,edit] [0,0,100,40]",
            ),
        )

        assertTrue(result.isSuccess)
        val routed = result.getOrThrow()
        assertEquals("https://mimore-api.example.com/api/v1/agent-step", transport.calledUrls.first())
        assertEquals("secret-token", transport.capturedHeaders.first()["X-Mimore-Client-Token"])
        assertEquals("Groq (openai/gpt-oss-120b)", routed.providerUsed)
        assertEquals(AgentActionType.TAP, routed.decision.actionType)
        assertEquals(3, routed.decision.nodeId)
    }

    @Test
    fun `local edge stub returns NotImplemented and falls back to BackendProvider`() = runTest {
        val config = FakeBackendConfigSource(
            AppPreferencesState(
                backendBaseUrl = "https://mimore-api.example.com",
                useLocalEdgeStub = true,
            ),
        )
        val transport = FakeTransport(
            postHandler = { _, _, _ ->
                HttpResult(
                    200,
                    """{"providerUsed":"Gemini (gemini-2.5-flash)","escalatedToVision":true,"failoverReason":"Groq 429","decision":{"thought":"Done","action":"done","summary_cards":[{"title":"Haldiram","subtitle":"Rasgulla","meta":"₹160 · 20m"}]}}""",
                )
            },
        )

        val router = ModelRouter(
            configSource = config,
            backendProvider = BackendProvider(transport, config),
            localEdgeProvider = LocalEdgeProvider(),
        )

        val result = router.routeAndInfer(
            ModelRequest(
                goal = "Compare rasgulla",
                step = 2,
                maxSteps = 15,
                prunedScreenText = "#1 TextView \"Haldiram\"",
            ),
        )

        assertTrue(result.isSuccess)
        val routed = result.getOrThrow()
        assertEquals("Gemini (gemini-2.5-flash)", routed.providerUsed)
        assertNotNull(routed.failoverReason)
        assertTrue(routed.failoverReason!!.contains("Phase 3"))
        assertTrue(routed.failoverReason!!.contains("Groq 429"))
        assertEquals(1, routed.decision.summaryCards.size)
    }

    @Test
    fun `health check parses server provider availability without exposing keys`() = runTest {
        val config = FakeBackendConfigSource(
            AppPreferencesState(backendBaseUrl = "https://mimore-api.example.com"),
        )
        val transport = FakeTransport(
            postHandler = { _, _, _ -> HttpResult(500, "") },
            getHandler = { _, _ ->
                HttpResult(
                    200,
                    """{"ok":true,"version":"2.0.0","providers":{"gemini":true,"groq":true,"cloudflare":true,"nvidia":true,"openrouter":false}}""",
                )
            },
        )

        val health = BackendProvider(transport, config).checkHealth()
        assertTrue(health.isSuccess)
        val body = health.getOrThrow()
        assertTrue(body.ok)
        assertTrue(body.providers.gemini)
        assertTrue(body.providers.groq)
        assertTrue(body.providers.cloudflare)
        assertTrue(body.providers.nvidia)
    }

    @Test
    fun `completion verification always uses backend instead of local edge stub`() = runTest {
        val config = FakeBackendConfigSource(
            AppPreferencesState(
                backendBaseUrl = "https://mimore-api.example.com",
                useLocalEdgeStub = true,
            ),
        )
        var sentBody = ""
        val transport = FakeTransport(
            postHandler = { _, _, body ->
                sentBody = body
                HttpResult(
                    200,
                    """{"providerUsed":"Gemini (gemini-flash)","decision":{"thought":"Evidence confirms the result","action":"done"}}""",
                )
            },
        )

        val router = ModelRouter(
            configSource = config,
            backendProvider = BackendProvider(transport, config),
            localEdgeProvider = LocalEdgeProvider(),
        )

        val result = router.routeAndInfer(
            ModelRequest(
                goal = "Verify the requested result",
                step = 4,
                maxSteps = 15,
                prunedScreenText = "#1 TextView \"Result ready\"",
                isCompletionCheck = true,
            ),
        )

        assertTrue(result.isSuccess)
        assertTrue(sentBody.contains("\"is_completion_check\":true"))
        assertTrue(transport.calledUrls.single().endsWith("/api/v1/agent-step"))
    }
}
