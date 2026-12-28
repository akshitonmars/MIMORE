package com.mimore.app.context

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ContextMode(val wireValue: String, val label: String, val subtitle: String) {
    WHISPER("whisper", "Whisper", "Drafts replies for 1-tap approval"),
    STAND_IN("stand_in", "Stand-In", "Sends automatically with human pacing"),
    ;

    companion object {
        fun fromWire(raw: String?): ContextMode =
            if (raw.equals("stand_in", ignoreCase = true)) STAND_IN else WHISPER
    }
}

enum class ContextTone(val wireValue: String, val label: String) {
    FRIEND("friend", "Friend"),
    FAMILY("family", "Family"),
    FORMAL("formal", "Formal"),
    STRANGER("stranger", "Stranger"),
    ;

    companion object {
        fun fromWire(raw: String?): ContextTone =
            entries.firstOrNull { it.wireValue.equals(raw, ignoreCase = true) } ?: FRIEND
    }
}

enum class ContextPulseState {
    IDLE,
    WAITING,
    THEM_TYPING,
    RECORDING,
    DEBOUNCING_BURST,
    THINKING,
    DRAFTING,
    PAUSED_FOR_USER,
    COMPLETED,
}

enum class ContextEngineStage {
    IDLE,
    ATTACHED_OBSERVING,
    WAITING_FOR_THEM,
    DEBOUNCING_BURST,
    THINKING,
    DRAFT_READY,
    SENDING,
    PAUSED_FOR_USER,
    COMPLETED,
}

@Serializable
data class TextingStyleProfile(
    val languages: List<String> = listOf("English"),
    val casing: String = "lowercase",
    val punctuation: String = "no full stops",
    @SerialName("emoji_usage") val emojiUsage: String = "rare",
    @SerialName("laugh_style") val laughStyle: String = "haha",
    @SerialName("message_style") val messageStyle: String = "short_bursts",
    @SerialName("tone_markers") val toneMarkers: List<String> = listOf("casual", "direct"),
    @SerialName("signature_words") val signatureWords: List<String> = emptyList(),
    @SerialName("style_prompt") val stylePrompt: String = "",
    @SerialName("sample_count") val sampleCount: Int = 0,
) {
    fun traitChips(): List<String> = buildList {
        if (languages.isNotEmpty()) add(languages.joinToString(" + "))
        add(
            when (casing.lowercase()) {
                "lowercase" -> "all lowercase"
                "mixed" -> "casual casing"
                else -> "sentence case"
            },
        )
        if (punctuation.isNotBlank()) add(punctuation)
        add(if (messageStyle == "short_bursts") "short 2-line bursts" else "concise 1-liners")
        if (emojiUsage.isNotBlank() && emojiUsage != "none") add("emojis: $emojiUsage")
        toneMarkers.take(2).forEach { marker ->
            if (none { it.equals(marker, ignoreCase = true) }) add(marker)
        }
    }.distinct().take(6)
}

@Serializable
data class ContextProfileRecord(
    @SerialName("profile_id") val profileId: String = DEFAULT_PROFILE_ID,
    val name: String = "Default",
    @SerialName("relationship_tone") val relationshipTone: String = "friend",
    @SerialName("is_default") val isDefault: Boolean = true,
    val profile: TextingStyleProfile = TextingStyleProfile(),
    @SerialName("updated_at") val updatedAt: String = "",
) {
    companion object {
        const val DEFAULT_PROFILE_ID = "default"
    }
}

@Serializable
data class ContextStatusSnapshot(
    val tier: String = "free",
    @SerialName("has_profile") val hasProfile: Boolean = false,
    @SerialName("sessions_used") val sessionsUsed: Int = 0,
    @SerialName("sessions_limit") val sessionsLimit: Int = 2,
    @SerialName("max_turns_per_session") val maxTurnsPerSession: Int = 6,
    @SerialName("max_profiles") val maxProfiles: Int = 1,
    @SerialName("resets_at") val resetsAt: String = "",
    val profiles: List<ContextProfileRecord> = emptyList(),
    val syncedWithServer: Boolean = false,
) {
    val isPro: Boolean get() = tier.equals("pro", ignoreCase = true)
    val sessionsRemaining: Int get() = (sessionsLimit - sessionsUsed).coerceAtLeast(0)
    val quotaLabel: String
        get() = if (isPro && sessionsLimit >= 50) {
            "Pro · Unlimited"
        } else {
            "$sessionsRemaining of $sessionsLimit left today"
        }
    val studioQuotaLabel: String
        get() = if (isPro && sessionsLimit >= 50) {
            "Pro · Unlimited"
        } else {
            "$sessionsRemaining of $sessionsLimit Context sessions left today · Free"
        }
}

@Serializable
data class ContextTranscriptMessage(
    val speaker: String, // "ME" | "THEM"
    val text: String,
    val timestamp: String = "",
)

@Serializable
data class ContextTurnDecision(
    val decision: String = "wait", // "reply" | "wait" | "pause_for_user" | "done"
    val messages: List<String> = emptyList(),
    val reason: String = "",
    @SerialName("safety_flag") val safetyFlag: String? = null,
    @SerialName("provider_used") val providerUsed: String = "",
    @SerialName("sessions_used") val sessionsUsed: Int? = null,
    @SerialName("sessions_limit") val sessionsLimit: Int? = null,
    @SerialName("turns_used") val turnsUsed: Int? = null,
    @SerialName("max_turns_per_session") val maxTurnsPerSession: Int? = null,
)

@Serializable
data class ContextConfirmSentResponse(
    val ok: Boolean = false,
    val tier: String = "free",
    val charged: Boolean = false,
    @SerialName("sessions_used") val sessionsUsed: Int = 0,
    @SerialName("sessions_limit") val sessionsLimit: Int = 2,
    @SerialName("turns_used") val turnsUsed: Int = 1,
    @SerialName("max_turns_per_session") val maxTurnsPerSession: Int = 6,
    @SerialName("resets_at") val resetsAt: String = "",
)

sealed interface ContextTurnResult {
    data class Success(val decision: ContextTurnDecision) : ContextTurnResult
    data class QuotaExceeded(
        val message: String,
        val sessionsUsed: Int,
        val sessionsLimit: Int,
        val resetsAt: String,
    ) : ContextTurnResult
    data class Failure(val message: String) : ContextTurnResult
}

data class ContextLaunchRequest(
    val goal: String,
    val contactName: String? = null,
    val useOpenChat: Boolean = true,
    val relationshipTone: ContextTone = ContextTone.FRIEND,
    val relationshipProfileId: String? = null,
    val mode: ContextMode = ContextMode.WHISPER,
)

data class ContextOverlaySnapshot(
    val visible: Boolean = false,
    val stage: ContextEngineStage = ContextEngineStage.IDLE,
    val pulseState: ContextPulseState = ContextPulseState.IDLE,
    val statusText: String = "Reading the room…",
    val contactName: String = "",
    val goal: String = "",
    val mode: ContextMode = ContextMode.WHISPER,
    val draftMessages: List<String> = emptyList(),
    val isEditingDraft: Boolean = false,
    val pauseReason: String = "",
    val safetyFlag: String? = null,
    val repliesSent: Int = 0,
    val isPaused: Boolean = false,
) {
    val isActive: Boolean
        get() = visible && stage != ContextEngineStage.IDLE && stage != ContextEngineStage.COMPLETED
}

data class ContextIntentRoute(
    val contactHint: String? = null,
    val suggestedGoal: String = "",
)

/**
 * Natural command router for Mimore Context prompts (kept separate from OS_AGENT).
 */
object ContextCommandMatcher {
    private val CONTEXT_EXPLICIT_RE = Regex(
        """\b(open\s+mimore\s+context|launch\s+mimore\s+context|start\s+mimore\s+context|mimore\s+context|texting\s+dna)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val HANDLE_CHAT_RE = Regex(
        """\b(?:handle|manage|take\s+over|babysit|watch)\s+(?:([a-zA-Z0-9 .'-]{1,32}?)(?:'s|s')?\s+)?(?:chat|whatsapp|messages?|dm)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val REPLY_LIVE_RE = Regex(
        """\b(?:reply|respond|text)\s+to\s+([a-zA-Z0-9 .'-]{1,32}?)\s+(?:live|for\s+me|on\s+whatsapp|in\s+my\s+voice)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun match(rawGoal: String): ContextIntentRoute? {
        val text = rawGoal.trim()
        if (text.isEmpty()) return null
        if (CONTEXT_EXPLICIT_RE.containsMatchIn(text)) {
            return ContextIntentRoute()
        }
        HANDLE_CHAT_RE.find(text)?.let { m ->
            val rawContact = m.groupValues.getOrNull(1)?.trim()
                ?.takeUnless { it.equals("my", true) || it.equals("this", true) || it.equals("the", true) || it.equals("a", true) }
                ?.takeIf { it.isNotBlank() }
            return ContextIntentRoute(contactHint = rawContact)
        }
        REPLY_LIVE_RE.find(text)?.let { m ->
            val rawContact = m.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
            return ContextIntentRoute(contactHint = rawContact)
        }
        return null
    }
}

object ContextMicroCopy {
    const val OBSERVING = "Reading the room…"
    const val BURST_WAIT = "Letting them finish…"
    const val DRAFT_READY = "In your voice:"
    const val SENDING = "Sending in your voice…"
    const val USER_TOOK_OVER = "Stepped back — you've got it."
    const val FINISHED = "Wrapped up cleanly."

    fun themTyping(name: String): String {
        val clean = name.trim().ifBlank { "them" }
        return "Holding fire — $clean is typing…"
    }

    fun themRecording(name: String): String {
        val clean = name.trim().ifBlank { "them" }
        return "Holding fire — $clean is recording…"
    }

    fun safetyPause(flag: String?, fallback: String = ""): String = when (flag) {
        "money_or_otp" -> "Your turn — money came up."
        "unreadable_media" -> "Your turn — voice note sent."
        "emotional_conflict" -> "Your turn — needs your take."
        "out_of_scope_promise" -> "Your turn — new promise needed."
        "sensitive_info" -> "Your turn — private info asked."
        else -> fallback.trim().ifBlank { "Your turn — needs your take." }
    }
}

data class ContextCalibrationPrompt(
    val id: String,
    val sender: String,
    val incoming: String,
    val hint: String,
)

val CONTEXT_CALIBRATION_PROMPTS = listOf(
    ContextCalibrationPrompt(
        id = "cancel",
        sender = "Rohan · Friend",
        incoming = "bro sorry something came up, can't make it at 6 today",
        hint = "How do you reply when a friend cancels last minute?",
    ),
    ContextCalibrationPrompt(
        id = "family",
        sender = "Mom · Family",
        incoming = "Beta what time will you reach home tonight?",
        hint = "Reply naturally to family asking when you'll be home.",
    ),
    ContextCalibrationPrompt(
        id = "notes",
        sender = "Ananya · Class",
        incoming = "Hey, could you send yesterday's notes/pdf when you get a sec?",
        hint = "How do you answer a classmate or colleague asking for a file?",
    ),
    ContextCalibrationPrompt(
        id = "favor",
        sender = "Kabir · Friend",
        incoming = "Hey quick favor, can you call the shop for me right now? I'm stuck",
        hint = "Reply while you're busy and can't do it immediately.",
    ),
    ContextCalibrationPrompt(
        id = "decline",
        sender = "Dev · Friend",
        incoming = "Spontaneous plan! Everyone's heading out in 20, u joining?",
        hint = "Politely decline an unplanned hangout in your own voice.",
    ),
)

val CONTEXT_REFINEMENT_CHIPS = listOf(
    "More emojis",
    "Less emojis",
    "Slightly warmer",
    "Shorter",
    "More direct",
    "All lowercase",
)

val CONTEXT_SANDBOX_QUICK_PROMPTS = listOf(
    "u free tonight?",
    "send me ₹500 on upi",
    "[VOICE_NOTE]",
    "cool thanks",
)
