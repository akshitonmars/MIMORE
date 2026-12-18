package com.mimore.app.brain

import com.mimore.app.perception.PrunedUiNode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class AgentActionType {
    TAP,
    TYPE,
    SCROLL,
    BACK,
    HOME,
    WAIT,
    OPEN_APP,
    OPEN_SETTINGS,
    SHARE_FILE,
    ASK_USER,
    DONE,
    ;

    companion object {
        fun fromWire(value: String): AgentActionType {
            return when (value.trim().lowercase()) {
                "tap" -> TAP
                "type" -> TYPE
                "scroll" -> SCROLL
                "back" -> BACK
                "home" -> HOME
                "wait" -> WAIT
                "open_app" -> OPEN_APP
                "open_settings" -> OPEN_SETTINGS
                "share_file" -> SHARE_FILE
                "ask_user" -> ASK_USER
                "done" -> DONE
                else -> ASK_USER
            }
        }
    }
}

@Serializable
data class SummaryCard(
    val title: String,
    val subtitle: String = "",
    val meta: String = "",
    @SerialName("action_label")
    val actionLabel: String = "Open",
    @SerialName("target_package")
    val targetPackage: String? = null,
)

@Serializable
data class CapturedMemoryCandidate(
    val title: String,
    val content: String,
    val category: String = "fact",
    @SerialName("source_app")
    val sourceApp: String = "",
)

@Serializable
data class AgentDecision(
    @SerialName("short_label")
    val shortLabel: String = "",
    val thought: String = "",
    @SerialName("spoken_ack")
    val spokenAck: String = "",
    @SerialName("spoken_result")
    val spokenResult: String = "",
    val action: String = "ask_user",
    @SerialName("node_id")
    val nodeId: Int? = null,
    @SerialName("x_pct")
    val xPct: Float? = null,
    @SerialName("y_pct")
    val yPct: Float? = null,
    val text: String? = null,
    val submit: Boolean = false,
    val direction: String? = null,
    @SerialName("expected_outcome")
    val expectedOutcome: String = "",
    @SerialName("summary_cards")
    val summaryCards: List<SummaryCard> = emptyList(),
    @SerialName("captured_items")
    val capturedItems: List<CapturedMemoryCandidate> = emptyList(),
) {
    val actionType: AgentActionType get() = AgentActionType.fromWire(action)
}

@Serializable
data class InstalledAppHint(
    val name: String,
    val packageName: String,
)

@Serializable
data class DeviceContextSnapshot(
    @SerialName("foreground_package")
    val foregroundPackage: String = "",
    @SerialName("foreground_app")
    val foregroundAppName: String = "",
    @SerialName("installed_apps")
    val installedApps: List<InstalledAppHint> = emptyList(),
    @SerialName("battery_percent")
    val batteryPercent: Int = -1,
    @SerialName("network_online")
    val isNetworkConnected: Boolean = true,
    @SerialName("device_locked")
    val isDeviceLocked: Boolean = false,
    @SerialName("ime_visible")
    val isImeVisible: Boolean = false,
    @SerialName("library_capture_allowed")
    val libraryCaptureAllowed: Boolean = false,
)

enum class PermissionLevel {
    LEVEL_1_READ,
    LEVEL_2_VIP_AUTO,
    LEVEL_3_CONFIRM,
    LEVEL_4_BLOCKED,
}

sealed interface AgentRuntimeState {
    data object Idle : AgentRuntimeState

    data class Running(
        val taskId: Long,
        val goal: String,
        val step: Int,
        val maxSteps: Int,
        val statusLabel: String,
        val lastThought: String = "",
        val activeProvider: String = "",
        val currentApp: String = "",
    ) : AgentRuntimeState

    data class WaitingConfirmation(
        val taskId: Long,
        val step: Int,
        val maxSteps: Int,
        val prompt: String,
        val detail: String,
        val decision: AgentDecision,
    ) : AgentRuntimeState

    data class PausedBlocked(
        val packageName: String,
        val message: String,
    ) : AgentRuntimeState

    data class Completed(
        val taskId: Long,
        val goal: String,
        val summary: String,
        val spokenSummary: String = "",
        val summaryCards: List<SummaryCard> = emptyList(),
        val capturedCount: Int = 0,
        val learningNote: String = "",
    ) : AgentRuntimeState

    data class Cancelled(
        val message: String = "Stopped by user",
    ) : AgentRuntimeState

    data class Failed(
        val message: String,
    ) : AgentRuntimeState
}

object PermissionEvaluator {
    private val highRiskVerbs = listOf(
        "send",
        "pay",
        "place order",
        "order now",
        "confirm order",
        "checkout",
        "proceed to pay",
        "post",
        "publish",
        "delete",
        "remove",
        "transfer",
        "buy now",
        "submit payment",
    )

    fun classify(
        decision: AgentDecision,
        targetNode: PrunedUiNode?,
        vipAutoApproved: Boolean = false,
    ): PermissionLevel {
        return when (decision.actionType) {
            AgentActionType.SHARE_FILE -> {
                if (vipAutoApproved) PermissionLevel.LEVEL_2_VIP_AUTO else PermissionLevel.LEVEL_3_CONFIRM
            }
            AgentActionType.TAP -> {
                val role = targetNode?.semanticRole.orEmpty()
                if (role == "checkout_cta") {
                    return PermissionLevel.LEVEL_3_CONFIRM
                }
                if (role == "send_action") {
                    return if (vipAutoApproved) PermissionLevel.LEVEL_2_VIP_AUTO else PermissionLevel.LEVEL_3_CONFIRM
                }
                val combined = buildString {
                    append(targetNode?.text.orEmpty()).append(' ')
                    append(targetNode?.desc.orEmpty()).append(' ')
                    append(targetNode?.resId.orEmpty()).append(' ')
                    append(decision.thought)
                }.lowercase()
                val matchesHighRisk = highRiskVerbs.any { verb ->
                    Regex("""\b${Regex.escape(verb)}\b""").containsMatchIn(combined)
                }
                if (matchesHighRisk) {
                    if (vipAutoApproved && combined.contains("send")) {
                        PermissionLevel.LEVEL_2_VIP_AUTO
                    } else {
                        PermissionLevel.LEVEL_3_CONFIRM
                    }
                } else {
                    PermissionLevel.LEVEL_1_READ
                }
            }
            else -> PermissionLevel.LEVEL_1_READ
        }
    }
}
