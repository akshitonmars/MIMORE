package com.mimore.app.brain

import com.mimore.app.data.prefs.ModelRouterConfig
import com.mimore.app.data.prefs.RouterConfigSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRouterTest {

    private class FakeConfigSource(initial: ModelRouterConfig) : RouterConfigSource {
        private val flow = MutableStateFlow(initial)
        override val configFlow: StateFlow<ModelRouterConfig> = flow
        override fun currentConfig(): ModelRouterConfig = flow.value
        override fun updateConfig(transform: (ModelRouterConfig) -> ModelRouterConfig) {
            flow.value = transform(flow.value)
        }
    }

    private class FakeTransport(
        private val handler: (url: String, jsonBody: String) -> HttpResult,
    ) : HttpTransport {
        val calledUrls = mutableListOf<String>()
        override suspend fun postJson(
            url: String,
            headers: Map<String, String>,
            jsonBody: String,
        ): HttpResult {
            calledUrls += url
            return handler(url, jsonBody)
        }
    }

    @Test
    fun `routes fast xml steps to OpenAiCompatibleProvider and fails over on 429 to Gemini`() = runTest {
        val config = FakeConfigSource(
            ModelRouterConfig(
                geminiApiKey = "gem-key",
                fastBaseUrl = "https://api.groq.com/openai/v1/",
                fastApiKey = "groq-key",
                fastModel = "openai/gpt-oss-120b",
                preferFastTextProvider = true,
            ),
        )

        val transport = FakeTransport { url, _ ->
            if (url.contains("groq.com")) {
                HttpResult(429, """{"error":"rate limit"}""")
            } else {
                HttpResult(
                    200,
                    """{"candidates":[{"content":{"parts":[{"text":"{\"thought\":\"Tap search bar\",\"action\":\"tap\",\"node_id\":1}"}]}}]}""",
                )
            }
        }

        val router = ModelRouter(
            configSource = config,
            geminiProvider = GeminiProvider(transport, config),
            localEdgeProvider = LocalEdgeProvider(),
            httpTransport = transport,
        )

        val res = router.routeAndInfer(
            ModelRequest(
                goal = "Search rasgulla",
                step = 2,
                maxSteps = 15,
                prunedScreenText = "#1 EditText [click,edit] [0,0,100,40]",
            ),
        )

        assertTrue(res.isSuccess)
        val routed = res.getOrThrow()
        assertEquals(2, transport.calledUrls.size)
        assertTrue(transport.calledUrls[0].contains("groq.com"))
        assertTrue(transport.calledUrls[1].contains("generativelanguage.googleapis.com"))
        assertEquals("Gemini", routed.providerUsed)
        assertNotNull(routed.failoverReason)
        assertEquals(AgentActionType.TAP, routed.decision.actionType)
        assertEquals(1, routed.decision.nodeId)
    }

    @Test
    fun `escalates screenshot fallback directly to GeminiProvider`() = runTest {
        val config = FakeConfigSource(
            ModelRouterConfig(
                geminiApiKey = "gem-key",
                fastBaseUrl = "https://api.groq.com/openai/v1/",
                fastApiKey = "groq-key",
                fastModel = "openai/gpt-oss-120b",
                preferFastTextProvider = true,
            ),
        )

        val transport = FakeTransport { _, _ ->
            HttpResult(
                200,
                """{"candidates":[{"content":{"parts":[{"text":"{\"thought\":\"Done comparing\",\"action\":\"done\",\"summary_cards\":[{\"title\":\"Bikanervala\",\"subtitle\":\"Rasgulla 2 pcs\",\"meta\":\"₹140 · 22 mins\"}]}"}]}}]}""",
            )
        }

        val router = ModelRouter(
            configSource = config,
            geminiProvider = GeminiProvider(transport, config),
            localEdgeProvider = LocalEdgeProvider(),
            httpTransport = transport,
        )

        val res = router.routeAndInfer(
            ModelRequest(
                goal = "Check rasgulla prices",
                step = 4,
                maxSteps = 15,
                prunedScreenText = "PKG:com.application.zomato",
                screenshotJpegBytes = byteArrayOf(1, 2, 3),
            ),
        )

        assertTrue(res.isSuccess)
        val routed = res.getOrThrow()
        assertEquals("Gemini", routed.providerUsed)
        assertTrue(routed.escalatedToVision)
        assertEquals(1, routed.decision.summaryCards.size)
        assertEquals("Bikanervala", routed.decision.summaryCards.first().title)
    }

    @Test
    fun `local edge stub returns NotImplemented and falls back to cloud`() = runTest {
        val config = FakeConfigSource(
            ModelRouterConfig(
                geminiApiKey = "gem-key",
                useLocalEdgeStub = true,
                preferFastTextProvider = false,
            ),
        )

        val transport = FakeTransport { _, _ ->
            HttpResult(
                200,
                """{"candidates":[{"content":{"parts":[{"text":"{\"thought\":\"Scroll list\",\"action\":\"scroll\",\"direction\":\"down\"}"}]}}]}""",
            )
        }

        val router = ModelRouter(
            configSource = config,
            geminiProvider = GeminiProvider(transport, config),
            localEdgeProvider = LocalEdgeProvider(),
            httpTransport = transport,
        )

        val res = router.routeAndInfer(
            ModelRequest(
                goal = "Scroll results",
                step = 2,
                maxSteps = 15,
                prunedScreenText = "#1 RecyclerView [scroll] [0,0,1080,1920]",
            ),
        )

        assertTrue(res.isSuccess)
        assertEquals("Gemini", res.getOrThrow().providerUsed)
        assertTrue(res.getOrThrow().failoverReason!!.contains("Phase 3"))
    }
}
