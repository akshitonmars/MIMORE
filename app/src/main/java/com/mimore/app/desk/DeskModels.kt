package com.mimore.app.desk

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.security.MessageDigest

enum class DeskTaskMode(
    val wire: String,
    val label: String,
    val etaLabel: String,
    val subtitle: String,
) {
    QUICK(
        wire = "quick",
        label = "Quick",
        etaLabel = "~20–30 sec",
        subtitle = "Fast web sweep, 10–15 sources & live snapshots. Best for comparisons, facts, and prices.",
    ),
    DEEP(
        wire = "deep",
        label = "Deep",
        etaLabel = "2–3+ min",
        subtitle = "Exhaustive multi-wave research across 40–80+ pages with deep verification & full analyst report.",
    ),
    ;

    companion object {
        fun fromWire(value: String?): DeskTaskMode =
            if (value.equals("deep", ignoreCase = true)) DEEP else QUICK
    }
}

enum class DeskTaskType(val wire: String) {
    ONE_SHOT("ONE_SHOT"),
    WATCH("WATCH"),
    SCHEDULED("SCHEDULED"),
}

enum class DeskTaskStatus(val wire: String) {
    RUNNING("RUNNING"),
    WATCHING("WATCHING"),
    PAUSED("PAUSED"),
    NEEDS_USER("NEEDS_USER"),
    DONE("DONE"),
    FAILED("FAILED"),
}

enum class DeskWatchInterval(val minutes: Int, val label: String) {
    ONE_HOUR(60, "1h"),
    THREE_HOURS(180, "3h"),
    SIX_HOURS(360, "6h"),
    DAILY(1440, "Daily"),
    ;

    companion object {
        fun fromMinutes(min: Int): DeskWatchInterval =
            entries.firstOrNull { it.minutes == min } ?: ONE_HOUR
    }
}

@Serializable
data class DeskSourceLink(
    val title: String = "",
    val url: String = "",
)

@Serializable
data class DeskResultCard(
    val title: String = "",
    val summary: String = "",
    val highlights: List<String> = emptyList(),
    val sources: List<DeskSourceLink> = emptyList(),
)

@Serializable
data class DeskActResponse(
    val ok: Boolean = false,
    val action: String = "done", // click | type | scroll | open_url | compare | pause_for_user | done
    @SerialName("target_id") val targetId: String? = null,
    val text: String? = null,
    val url: String? = null,
    @SerialName("status_line") val statusLine: String = "",
    @SerialName("result_card") val resultCard: DeskResultCard? = null,
    @SerialName("pause_reason") val pauseReason: String? = null,
    @SerialName("provider_used") val providerUsed: String = "",
)

@Serializable
data class DeskWatchEvalResponse(
    val ok: Boolean = false,
    val triggered: Boolean = false,
    val headline: String = "",
    val summary: String = "",
    @SerialName("provider_used") val providerUsed: String = "",
)

@Serializable
data class DeskChatMessageWire(
    val role: String,
    val content: String,
)

@Serializable
data class DeskChatResponse(
    val ok: Boolean = false,
    val mode: String = "chat", // chat | browser_action
    val action: String = "done", // open_url | click | type | scroll | read_page | create_watch | pause_for_user | done
    @SerialName("target_id") val targetId: String? = null,
    val text: String? = null,
    val url: String? = null,
    @SerialName("watch_condition") val watchCondition: String? = null,
    @SerialName("watch_interval_minutes") val watchIntervalMinutes: Int? = null,
    @SerialName("thinking_step") val thinkingStep: String = "",
    val reply: String = "",
    val sources: List<DeskSourceLink> = emptyList(),
    @SerialName("pause_reason") val pauseReason: String? = null,
    @SerialName("provider_used") val providerUsed: String = "",
)

@Serializable
data class DeskStepRecord(
    val label: String,
    val url: String = "",
)

@Serializable
data class DeskVisitedTab(
    val id: String = "",
    val title: String = "",
    val url: String = "",
)

@Serializable
data class DeskHandoffInfo(
    val reason: String = "",
    val url: String = "",
)

@Serializable
data class DeskWatchSuggestion(
    val url: String = "",
    val condition: String = "",
    @SerialName("interval_minutes") val intervalMinutes: Int = 60,
)

@Serializable
data class DeskAttachedImageWire(
    val name: String = "",
    @SerialName("mime_type") val mimeType: String = "image/jpeg",
    @SerialName("data_base64") val dataBase64: String = "",
)

data class DeskLiveFrame(
    val url: String = "",
    val title: String = "",
    val screenshotBase64: String = "",
    val seq: Long = 0L,
)

data class DeskLiveSession(
    val sessionId: String,
    val viewOnlyUrl: String,
    val interactiveUrl: String,
    val isPausedByUser: Boolean = false,
)

data class DeskChallengeNotice(
    val sessionId: String,
    val domain: String,
    val url: String,
    val message: String,
    val windowMs: Long = 12_000L,
)

sealed class DeskStreamEvent {
    data class Job(val jobId: String, val threadId: String, val status: String) : DeskStreamEvent()
    data class ApprovalRequired(val card: com.mimore.app.muse.DeskApprovalCard) : DeskStreamEvent()
    data class Step(val stepId: Int, val statusText: String, val url: String = "") : DeskStreamEvent()
    data class LiveSession(
        val sessionId: String,
        val viewOnlyUrl: String,
        val interactiveUrl: String,
    ) : DeskStreamEvent()
    data class ChallengeDetected(
        val sessionId: String,
        val domain: String,
        val url: String,
        val message: String,
        val windowMs: Long = 12_000L,
    ) : DeskStreamEvent()
    data class Frame(val url: String, val title: String, val screenshotBase64: String) : DeskStreamEvent()
    data class TabUpdate(val tabs: List<DeskVisitedTab>) : DeskStreamEvent()
    data class Handoff(val reason: String, val url: String, val sessionId: String = "") : DeskStreamEvent()
    data class Done(
        val replyMarkdown: String,
        val sources: List<DeskSourceLink>,
        val stepsSummary: List<DeskStepRecord>,
        val error: Boolean = false,
        val handoff: DeskHandoffInfo? = null,
        val watch: DeskWatchSuggestion? = null,
        val quotaCharged: Boolean = false,
        val threadTitle: String? = null,
        val followUps: List<String> = emptyList(),
        val taskMode: String = "quick",
        val elapsedMs: Long = 0L,
        val sourcesCount: Int = 0,
        val livePagesCount: Int = 0,
    ) : DeskStreamEvent()
}

object DeskUrlHelper {
    private val DOMAIN_RE = Regex("""^(?:https?://)?(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)+(?::\d+)?(?:/.*)?$""", RegexOption.IGNORE_CASE)

    fun looksLikeUrl(input: String): Boolean {
        val t = input.trim()
        if (t.isEmpty() || t.contains(' ')) return false
        return t.startsWith("http://", true) || t.startsWith("https://", true) || DOMAIN_RE.matches(t)
    }

    fun normalizeUrl(input: String): String {
        val t = input.trim()
        return when {
            t.isEmpty() -> "https://duckduckgo.com/"
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            looksLikeUrl(t) -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + URLEncoder.encode(t, "UTF-8")
        }
    }

    fun extractDomain(url: String): String {
        if (url.isBlank()) return "New Tab"
        return runCatching {
            val cleaned = if (url.startsWith("http")) url else "https://$url"
            java.net.URI(cleaned).host?.removePrefix("www.").orEmpty().ifBlank { url }
        }.getOrDefault(url)
    }

    /**
     * Normalizes extracted page text (strips volatile whitespace/punctuation noise)
     * and computes a stable SHA-256 hash for the zero-token watch diff gate.
     */
    fun computeSnapshotHash(rawText: String): String {
        val normalized = rawText
            .lowercase()
            .replace(Regex("""\s+"""), " ")
            .trim()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

object DeskCommandMatcher {
    private val OPEN_DESK_RE = Regex(
        """\b(open\s+(?:mimore\s+)?desk|launch\s+(?:mimore\s+)?desk|go\s+to\s+desk)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val WATCH_RE = Regex(
        """\b(watch\s+(?:this\s+)?(?:price|page|site|url|drop)|monitor\s+(?:this\s+)?(?:price|page|site|stock)|notify\s+me\s+(?:when|if)\s+.*(?:price|drops?|back\s+in\s+stock|changes?))\b""",
        RegexOption.IGNORE_CASE,
    )
    private val BACKGROUND_RESEARCH_RE = Regex(
        """\b(in\s+(?:the\s+)?background|compare\s+.*across\s+(?:sites|tabs|stores)|daily\s+.*headlines|every\s+(?:morning|day|hour)\s+check|scheduled\s+digest)\b""",
        RegexOption.IGNORE_CASE,
    )

    data class DeskRouteMatch(
        val type: DeskTaskType?,
        val goal: String,
    )

    fun match(rawGoal: String): DeskRouteMatch? {
        val text = rawGoal.trim()
        if (text.isEmpty()) return null
        if (OPEN_DESK_RE.containsMatchIn(text)) {
            return DeskRouteMatch(type = null, goal = "")
        }
        if (WATCH_RE.containsMatchIn(text)) {
            return DeskRouteMatch(type = DeskTaskType.WATCH, goal = text)
        }
        if (BACKGROUND_RESEARCH_RE.containsMatchIn(text)) {
            val isScheduled = Regex("""\b(daily|every\s+(?:morning|day|hour)|scheduled)\b""", RegexOption.IGNORE_CASE)
                .containsMatchIn(text)
            return DeskRouteMatch(
                type = if (isScheduled) DeskTaskType.SCHEDULED else DeskTaskType.ONE_SHOT,
                goal = text,
            )
        }
        return null
    }
}

/**
 * Lightweight bundled host blocklist filter for WebViewClient.shouldInterceptRequest.
 * Cuts ads, trackers, and analytics noise before mimore_dom_bridge.js extracts #id nodes.
 */
object DeskAdBlocker {
    private val BLOCKED_SUFFIXES = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "facebook.net",
        "connect.facebook.net",
        "scorecardresearch.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "criteo.net",
        "pubmatic.com",
        "rubiconproject.com",
        "openx.net",
        "adnxs.com",
        "adsrvr.org",
        "amazon-adsystem.com",
        "media.net",
        "moatads.com",
        "hotjar.com",
        "mixpanel.com",
        "segment.io",
        "segment.com",
        "amplitude.com",
        "sentry.io",
        "clarity.ms",
        "bing.com/bat",
        "quantserve.com",
        "ads-twitter.com",
        "analytics.tiktok.com",
        "snap.licdn.com",
        "branch.io",
        "appsflyer.com",
        "bugsnag.com",
        "newrelic.com",
        "nr-data.net",
        "adroll.com",
        "popads.net",
        "propellerads.com",
    )

    fun isBlockedUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        val host = runCatching { java.net.URI(lower).host.orEmpty() }.getOrDefault("")
        if (host.isEmpty()) return false
        return BLOCKED_SUFFIXES.any { blocked ->
            val domain = blocked.substringBefore('/')
            val pathPart = blocked.substringAfter('/', "")
            val hostMatch = host == domain || host.endsWith(".$domain")
            hostMatch && (pathPart.isEmpty() || lower.contains("/$pathPart"))
        }
    }
}
