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
    DEEP_LINK,
    FETCH_AND_FILL_OTP,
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
                "deep_link" -> DEEP_LINK
                "fetch_and_fill_otp" -> FETCH_AND_FILL_OTP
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
    @SerialName("app_name")
    val appName: String? = null,
    val uri: String? = null,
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

data class SensitiveTapPolicy(
    val enabled: Boolean = true,
    val level: String = "standard",
    val confirmPaymentsAndOrders: Boolean = true,
    val confirmMessagesAndPosts: Boolean = true,
    val confirmDeleteAndRemove: Boolean = true,
    val confirmPermissionsAndSettings: Boolean = false,
    val confirmLoginsAndAccounts: Boolean = false,
    val confirmFileShares: Boolean = true,
)

object PermissionEvaluator {
    private val paymentVerbs = listOf(
        "pay",
        "place order",
        "order now",
        "confirm order",
        "checkout",
        "proceed to pay",
        "transfer",
        "buy now",
        "submit payment",
        "confirm payment",
    )

    private val messageVerbs = listOf(
        "send",
        "post",
        "publish",
        "reply",
        "submit",
    )

    private val deleteVerbs = listOf(
        "delete",
        "remove",
        "clear all",
        "uninstall",
        "erase",
        "reset",
    )

    private val permissionVerbs = listOf(
        "allow",
        "grant",
        "permission",
        "install",
        "disable",
        "turn off",
        "enable accessibility",
        "factory reset",
    )

    private val loginVerbs = listOf(
        "sign in",
        "log in",
        "login",
        "sign out",
        "log out",
        "logout",
        "change password",
        "link account",
        "authorize",
    )

    fun classify(
        decision: AgentDecision,
        targetNode: PrunedUiNode?,
        vipAutoApproved: Boolean = false,
        policy: SensitiveTapPolicy = SensitiveTapPolicy(),
    ): PermissionLevel {
        val levelLower = policy.level.lowercase()
        if (!policy.enabled || levelLower == "off") {
            return PermissionLevel.LEVEL_1_READ
        }
        val isStrictOrHigher = levelLower == "strict" || levelLower == "paranoid"
        val isParanoid = levelLower == "paranoid"

        return when (decision.actionType) {
            AgentActionType.DEEP_LINK -> {
                val targetUri = (decision.uri ?: decision.text).orEmpty().lowercase()
                if (targetUri.startsWith("upi://") || targetUri.contains("pay?") || targetUri.contains("/checkout")) {
                    if (policy.confirmPaymentsAndOrders || isStrictOrHigher) PermissionLevel.LEVEL_3_CONFIRM
                    else PermissionLevel.LEVEL_1_READ
                } else {
                    PermissionLevel.LEVEL_1_READ
                }
            }
            AgentActionType.SHARE_FILE -> {
                if (vipAutoApproved && !isParanoid) PermissionLevel.LEVEL_2_VIP_AUTO
                else if (policy.confirmFileShares || isStrictOrHigher) PermissionLevel.LEVEL_3_CONFIRM
                else PermissionLevel.LEVEL_1_READ
            }
            AgentActionType.TAP -> {
                if (isParanoid) {
                    return PermissionLevel.LEVEL_3_CONFIRM
                }
                val role = targetNode?.semanticRole.orEmpty()
                if (role == "checkout_cta") {
                    return if (policy.confirmPaymentsAndOrders) PermissionLevel.LEVEL_3_CONFIRM else PermissionLevel.LEVEL_1_READ
                }
                if (role == "send_action") {
                    if (!policy.confirmMessagesAndPosts) return PermissionLevel.LEVEL_1_READ
                    return if (vipAutoApproved) PermissionLevel.LEVEL_2_VIP_AUTO else PermissionLevel.LEVEL_3_CONFIRM
                }
                val combined = buildString {
                    append(targetNode?.text.orEmpty()).append(' ')
                    append(targetNode?.desc.orEmpty()).append(' ')
                    append(targetNode?.resId.orEmpty()).append(' ')
                    append(decision.thought)
                }.lowercase()

                fun matchesAny(verbs: List<String>): Boolean = verbs.any { verb ->
                    Regex("""\b${Regex.escape(verb)}\b""").containsMatchIn(combined)
                }

                when {
                    policy.confirmPaymentsAndOrders && matchesAny(paymentVerbs) ->
                        PermissionLevel.LEVEL_3_CONFIRM
                    policy.confirmDeleteAndRemove && matchesAny(deleteVerbs) ->
                        PermissionLevel.LEVEL_3_CONFIRM
                    policy.confirmMessagesAndPosts && matchesAny(messageVerbs) -> {
                        if (vipAutoApproved && combined.contains("send")) {
                            PermissionLevel.LEVEL_2_VIP_AUTO
                        } else {
                            PermissionLevel.LEVEL_3_CONFIRM
                        }
                    }
                    (policy.confirmPermissionsAndSettings || isStrictOrHigher) && matchesAny(permissionVerbs) ->
                        PermissionLevel.LEVEL_3_CONFIRM
                    (policy.confirmLoginsAndAccounts || isStrictOrHigher) && matchesAny(loginVerbs) ->
                        PermissionLevel.LEVEL_3_CONFIRM
                    else -> PermissionLevel.LEVEL_1_READ
                }
            }
            else -> PermissionLevel.LEVEL_1_READ
        }
    }
}
