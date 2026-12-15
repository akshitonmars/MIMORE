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
    OPEN_APP,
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
                "open_app" -> OPEN_APP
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
data class AgentDecision(
    val thought: String = "",
    val action: String = "ask_user",
    @SerialName("node_id")
    val nodeId: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    @SerialName("summary_cards")
    val summaryCards: List<SummaryCard> = emptyList(),
) {
    val actionType: AgentActionType get() = AgentActionType.fromWire(action)
}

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
        val summaryCards: List<SummaryCard> = emptyList(),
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
