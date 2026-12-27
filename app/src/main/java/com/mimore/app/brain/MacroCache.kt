package com.mimore.app.brain

import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.MacroDao
import com.mimore.app.data.db.MacroRecordEntity
import com.mimore.app.intelligence.learning.RecordedExecutionTrace
import com.mimore.app.perception.PrunedScreen
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class MacroStepSkeleton(
    val expectedActivity: String = "",
    val targetResourceIdOrDesc: String = "",
    val actionType: String = "TAP",
    val parameterSlot: String? = null,
    val submit: Boolean = false,
    val direction: String? = null,
)

data class MacroTemplate(
    val intentSignature: String,
    val parameterValue: String?,
)

data class LoadedMacro(
    val id: Long,
    val intentSignature: String,
    val appPackage: String,
    val steps: List<MacroStepSkeleton>,
    val parameterValue: String?,
)

/**
 * Room-backed Verified Macro Replay Cache.
 * Stores parameterized action skeletons for completed multi-step flows keyed by
 * `(intent_signature, app_package)` so repeat commands execute deterministically
 * with zero LLM calls until the screen deviates from the expected state.
 */
@Singleton
class MacroCache @Inject constructor(
    private val macroDao: MacroDao,
    private val sessionManager: SessionManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun extractTemplate(goal: String): MacroTemplate? {
        val cleaned = goal.trim()
        if (cleaned.length < 6) return null

        val quoted = QUOTED_PARAM_REGEX.find(cleaned)
        if (quoted != null) {
            val param = quoted.groupValues[1].trim()
            if (param.length in 1..48) {
                val signature = normalizeSignature(cleaned.replace(quoted.value, " [item] "))
                return MacroTemplate(intentSignature = signature, parameterValue = param)
            }
        }

        SEARCH_PATTERN_REGEX.find(cleaned)?.let { match ->
            val verb = match.groupValues[1].lowercase()
            val param = match.groupValues[2].trim().trim('"', '\'')
            val app = match.groupValues[3].trim().lowercase()
            if (param.length in 2..40 && app.length >= 2) {
                return MacroTemplate(
                    intentSignature = normalizeSignature("$verb [item] on $app"),
                    parameterValue = param,
                )
            }
        }

        GALLERY_FIND_REGEX.find(cleaned)?.let { match ->
            val param = match.groupValues[1].trim().trim('"', '\'')
            val app = match.groupValues[2].trim().lowercase()
            if (param.length in 2..40 && app.length >= 2) {
                return MacroTemplate(
                    intentSignature = normalizeSignature("find [item] in $app"),
                    parameterValue = param,
                )
            }
        }

        return null
    }

    suspend fun findMatchingMacro(goal: String, appPackage: String): LoadedMacro? {
        if (appPackage.isBlank()) return null
        val ownerUid = sessionManager.currentUid ?: return null
        val template = extractTemplate(goal) ?: return null
        val record = macroDao.find(ownerUid, template.intentSignature, appPackage) ?: return null
        val steps = runCatching {
            json.decodeFromString<List<MacroStepSkeleton>>(record.stepsJson)
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        return LoadedMacro(
            id = record.id,
            intentSignature = record.intentSignature,
            appPackage = record.appPackage,
            steps = steps,
            parameterValue = template.parameterValue,
        )
    }

    suspend fun saveFromCompletedTask(
        goal: String,
        appPackage: String,
        traces: List<RecordedExecutionTrace>,
    ) {
        if (appPackage.isBlank()) return
        val template = extractTemplate(goal) ?: return
        val verified = traces.filter {
            it.verification.succeededAndVerified &&
                (it.actionType == AgentActionType.TAP ||
                    it.actionType == AgentActionType.TYPE ||
                    it.actionType == AgentActionType.SCROLL)
        }.take(MAX_MACRO_STEPS)
        if (verified.isEmpty()) return

        val skeletons = verified.map { trace ->
            val targetKey = trace.resId?.takeIf { it.isNotBlank() }
                ?: trace.targetLabel.takeIf { it.isNotBlank() && it.length <= 48 }
                ?: ""
            val isParamType = trace.actionType == AgentActionType.TYPE &&
                !template.parameterValue.isNullOrBlank() &&
                trace.targetLabel.contains(template.parameterValue, ignoreCase = true)
            MacroStepSkeleton(
                expectedActivity = trace.packageName,
                targetResourceIdOrDesc = targetKey,
                actionType = trace.actionType.name,
                parameterSlot = if (isParamType) "ITEM" else null,
                submit = trace.actionType == AgentActionType.TYPE,
                direction = if (trace.actionType == AgentActionType.SCROLL) "down" else null,
            )
        }
        // Only cache macros that have reliable resource-ID/label selectors on every tap/type step.
        if (skeletons.any { it.actionType != "SCROLL" && it.targetResourceIdOrDesc.isBlank() }) {
            return
        }

        val ownerUid = sessionManager.currentUid ?: return
        val now = System.currentTimeMillis()
        macroDao.upsert(
            MacroRecordEntity(
                ownerUid = ownerUid,
                intentSignature = template.intentSignature,
                appPackage = appPackage,
                stepsJson = json.encodeToString(skeletons),
                successCount = 1,
                lastUsedAtMs = now,
                createdAtMs = now,
            ),
        )
    }

    suspend fun markHit(macroId: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        macroDao.recordHit(ownerUid, macroId)
    }

    suspend fun clearAll() {
        val ownerUid = sessionManager.currentUid ?: return
        macroDao.clearAll(ownerUid)
    }

    suspend fun count(): Int {
        val ownerUid = sessionManager.currentUid ?: return 0
        return macroDao.count(ownerUid)
    }

    fun resolveActionForScreen(
        step: MacroStepSkeleton,
        screen: PrunedScreen,
        parameterValue: String?,
    ): AgentDecision? {
        if (step.expectedActivity.isNotBlank() &&
            !screen.packageName.equals(step.expectedActivity, ignoreCase = true)
        ) {
            return null
        }

        return when (step.actionType) {
            AgentActionType.SCROLL.name -> AgentDecision(
                shortLabel = "Replayed scroll",
                thought = "Macro replay scroll",
                action = "scroll",
                direction = step.direction ?: "down",
            )
            AgentActionType.TAP.name, AgentActionType.TYPE.name -> {
                val needle = step.targetResourceIdOrDesc.trim().lowercase()
                if (needle.isBlank()) return null
                val matched = screen.nodes.firstOrNull { node ->
                    (node.clickable || node.editable || node.parentClickable) &&
                        node.enabled &&
                        (node.resId?.lowercase() == needle ||
                            node.desc?.trim()?.lowercase() == needle ||
                            node.text?.trim()?.lowercase() == needle ||
                            node.ocrLabel?.trim()?.lowercase() == needle)
                } ?: return null

                if (step.actionType == AgentActionType.TYPE.name) {
                    val value = if (step.parameterSlot != null) parameterValue else null
                    if (value.isNullOrBlank()) return null
                    AgentDecision(
                        shortLabel = "Replayed search",
                        thought = "Macro replay type query",
                        action = "type",
                        nodeId = matched.nodeId,
                        text = value,
                        submit = step.submit,
                    )
                } else {
                    AgentDecision(
                        shortLabel = "Replayed tap",
                        thought = "Macro replay tap",
                        action = "tap",
                        nodeId = matched.nodeId,
                    )
                }
            }
            else -> null
        }
    }

    private fun normalizeSignature(raw: String): String {
        return raw.lowercase()
            .replace(Regex("""[^a-z0-9\[\]\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(80)
    }

    companion object {
        private const val MAX_MACRO_STEPS = 8
        private val QUOTED_PARAM_REGEX = Regex("""["“]([^"”]{1,48})["”]""")
        private val SEARCH_PATTERN_REGEX = Regex(
            """^(search|find|order|buy|add)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+([a-z0-9\s]{2,20})""",
            RegexOption.IGNORE_CASE,
        )
        private val GALLERY_FIND_REGEX = Regex(
            """^(?:find|open|show)\s+(.+?)(?:\s+photo|\s+image|\s+picture)?\s+(?:in|from)\s+(gallery|photos|files|downloads)""",
            RegexOption.IGNORE_CASE,
        )
    }
}
