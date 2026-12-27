package com.mimore.app.web

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URLEncoder

enum class ExecutionLane {
    LIVE_INFO,
    INTERNAL_BROWSER,
    OS_AGENT,
}

@Serializable
data class WebWeatherData(
    @SerialName("temp_c") val tempC: Int = 0,
    @SerialName("feels_like_c") val feelsLikeC: Int = 0,
    val condition: String = "",
    val humidity: Int = 0,
    @SerialName("wind_kmh") val windKmh: Int = 0,
    @SerialName("rain_prob") val rainProb: Int = 0,
    @SerialName("hourly_summary") val hourlySummary: String = "",
    @SerialName("location_name") val locationName: String = "",
)

@Serializable
data class WebSource(
    val title: String = "",
    val url: String = "",
    val domain: String = "",
)

@Serializable
data class WebAnswerResponse(
    val lane: String = "LIVE_INFO",
    @SerialName("card_type") val cardType: String = "web_answer",
    @SerialName("provider_used") val providerUsed: String = "",
    val billable: Boolean = true,
    val summary: String = "",
    val weather: WebWeatherData? = null,
    val sources: List<WebSource> = emptyList(),
    @SerialName("can_open_in_browser") val canOpenInBrowser: Boolean = true,
    @SerialName("search_url") val searchUrl: String = "",
    val query: String = "",
)

@Serializable
data class BrowserStepAction(
    val thought: String = "",
    val action: String = "done",
    @SerialName("node_id") val nodeId: Int? = null,
    val text: String = "",
    val url: String = "",
    val direction: String = "down",
    val submit: Boolean = true,
    @SerialName("final_answer") val finalAnswer: String = "",
)

data class BrowserStepResult(
    val ok: Boolean,
    val providerUsed: String = "",
    val action: BrowserStepAction = BrowserStepAction(),
    val error: String = "",
)

data class BrowserSheetState(
    val isOpen: Boolean = false,
    val isAgentDriving: Boolean = false,
    val agentGoal: String = "",
    val statusLabel: String = "",
    val finalAnswer: String? = null,
    val step: Int = 0,
    val maxSteps: Int = 10,
    val url: String = "",
    val title: String = "",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
)

data class WebRouteDecision(
    val lane: ExecutionLane,
    val reason: String,
    val isWeather: Boolean = false,
    val weatherCity: String = "",
    val targetUrl: String = "",
)

object LocalIntentRouter {
    private val NATIVE_APPS = listOf(
        "whatsapp", "youtube", "yt music", "blinkit", "zepto", "swiggy", "zomato",
        "play store", "playstore", "instagram", "telegram", "spotify", "netflix",
        "maps", "google maps", "gmail", "settings", "camera", "clock", "alarm",
        "timer", "calendar", "calculator", "contacts", "phone", "dialer", "messages",
        "sms", "keep", "notes", "files", "gallery", "photos", "uber", "ola",
        "phonepe", "paytm", "gpay", "google pay", "amazon app", "flipkart app",
    )

    private val WEATHER_RE = Regex(
        """\b(weather|wheather|wether|weathr|waether|weater|temperature|temprature|temperture|tempurature|forecast|forcast|forecst|rain|raining|humidity|humdity|wind|aqi|air quality|hot outside|cold outside|umbrella)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun normalizeQueryTypos(raw: String): String = raw
        .replace(Regex("""\b(wheather|wether|weathr|waether|weater)\b""", RegexOption.IGNORE_CASE), "weather")
        .replace(Regex("""\b(temprature|temperture|tempurature)\b""", RegexOption.IGNORE_CASE), "temperature")
        .replace(Regex("""\b(forcast|forecst)\b""", RegexOption.IGNORE_CASE), "forecast")
        .replace(Regex("""\bhumdity\b""", RegexOption.IGNORE_CASE), "humidity")
    private val LIVE_INFO_RE = Regex(
        """\b(news|headline|headlines|score|scores|match score|live score|ipl|cricket|football|stock|share price|sensex|nifty|nasdaq|bitcoin|btc|eth|crypto|gold price|silver price|exchange rate|usd to inr|convert \d|who is|who was|what is|what's|when is|when did|where is|how tall|how old|how many|define |meaning of|latest |current |today'?s |breaking |right now)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val BROWSER_RE = Regex(
        """\b(search (on |the )?web|google |duckduckgo|browse |open (the )?(website|site|url|link|page)|read (this |the )?(article|page|site|url|blog)|summarize (this |the )?(article|page|site|url)|compare .*prices online|fill (out )?(the |this )?(web )?form|research online|look up on the web)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val URL_RE = Regex(
        """(https?://[^\s]+|(?:www\.)?[a-z0-9-]+\.(?:com|org|net|io|ai|in|co\.in|gov|edu|dev)(?:/[^\s]*)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val NATIVE_ACTION_RE = Regex(
        """\b(send (a )?(message|msg|text|whatsapp)|call |dial |ring |add .* to cart|order .* (on|from) |install |uninstall |download app|turn (on|off) (wifi|bluetooth|flashlight|hotspot|dnd|airplane)|set (an )?(alarm|timer)|take (a )?(photo|selfie|screenshot)|open my |launch )\b""",
        RegexOption.IGNORE_CASE,
    )

    fun classify(rawGoal: String): WebRouteDecision {
        val text = normalizeQueryTypos(rawGoal.trim())
        val lower = text.lowercase()
        if (text.isEmpty()) {
            return WebRouteDecision(ExecutionLane.OS_AGENT, "empty_goal")
        }

        val urlMatch = URL_RE.find(text)?.groupValues?.getOrNull(1).orEmpty()
            .trimEnd('.', ',', ';', '!', '?')
        val normalizedUrl = when {
            urlMatch.isBlank() -> ""
            urlMatch.startsWith("http://", true) || urlMatch.startsWith("https://", true) -> urlMatch
            else -> "https://$urlMatch"
        }
        val searchUrl = "https://duckduckgo.com/?q=" + URLEncoder.encode(text, "UTF-8")
        val isWeather = WEATHER_RE.containsMatchIn(lower)
        val city = if (isWeather) extractWeatherCity(text) else ""

        val mentionsNativeApp = NATIVE_APPS.any { lower.contains(it) }
        if (NATIVE_ACTION_RE.containsMatchIn(lower) || (mentionsNativeApp && !BROWSER_RE.containsMatchIn(lower) && normalizedUrl.isEmpty())) {
            return WebRouteDecision(ExecutionLane.OS_AGENT, "native_app_action", targetUrl = searchUrl)
        }

        if (normalizedUrl.isNotEmpty() || BROWSER_RE.containsMatchIn(lower)) {
            return WebRouteDecision(
                lane = ExecutionLane.INTERNAL_BROWSER,
                reason = if (normalizedUrl.isNotEmpty()) "explicit_url" else "explicit_browser_intent",
                isWeather = isWeather,
                weatherCity = city,
                targetUrl = normalizedUrl.ifEmpty { searchUrl },
            )
        }

        if (isWeather || LIVE_INFO_RE.containsMatchIn(lower)) {
            return WebRouteDecision(
                lane = ExecutionLane.LIVE_INFO,
                reason = if (isWeather) "weather_query" else "live_info_query",
                isWeather = isWeather,
                weatherCity = city,
                targetUrl = searchUrl,
            )
        }

        return WebRouteDecision(ExecutionLane.OS_AGENT, "default_os_agent", targetUrl = searchUrl)
    }

    private val WEATHER_FILLER_RE = Regex(
        """\b(check|show|tell|give|get|find|what|what's|whats|is|are|the|my|our|current|currently|local|outside|here|today|tomorrow|tonight|right|now|this|week|please|how|can|you|me|for|in|at|of|about|weather|wheather|wether|weathr|waether|weater|temperature|temprature|forecast|forcast|rain|aqi|humidity)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun extractWeatherCity(goal: String): String {
        val cleaned = normalizeQueryTypos(goal).trimEnd('?', '!', '.', ',').trim()
        val patterns = listOf(
            Regex("""\b(?:weather|temperature|forecast|rain|aqi|air quality)\s+(?:in|at|for|of)\s+([a-zA-Z\s.'-]{2,40})""", RegexOption.IGNORE_CASE),
            Regex("""\b(?:in|at|for)\s+([a-zA-Z\s.'-]{2,40})\s+(?:weather|temperature|forecast|rain|today|tomorrow)""", RegexOption.IGNORE_CASE),
            Regex("""^([a-zA-Z\s.'-]{2,30})\s+(?:weather|temperature|forecast)\b""", RegexOption.IGNORE_CASE),
        )
        for (re in patterns) {
            val match = re.find(cleaned)?.groupValues?.getOrNull(1)
            if (!match.isNullOrBlank()) {
                val stripped = match.replace(WEATHER_FILLER_RE, " ").replace(Regex("""\s+"""), " ").trim()
                if (stripped.length >= 2) return stripped
            }
        }
        return ""
    }
}
