package com.mimore.app.intelligence.learning

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.CapturedMemoryCandidate
import com.mimore.app.brain.DeviceContextSnapshot
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemorySource
import com.mimore.app.data.db.MemoryWorkflowPayload
import com.mimore.app.data.db.SemanticWorkflowStep
import com.mimore.app.intelligence.knowledge.AndroidKnowledgeEngine
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.verification.ActionVerificationResult
import com.mimore.app.intelligence.verification.VerificationStatus
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class RecordedExecutionTrace(
    val stepIndex: Int,
    val packageName: String,
    val actionType: AgentActionType,
    val semanticRole: String,
    val targetLabel: String,
    val resId: String?,
    val expectedTransition: String,
    val verification: ActionVerificationResult,
)

data class LearningOutcome(
    val storedMemoryIds: List<Long> = emptyList(),
    val pendingApprovalCount: Int = 0,
    val summaryNote: String = "",
)

/**
 * Evidence-based learning engine that extracts reusable semantic workflows
 * from verified tasks, records user corrections, penalizes stale knowledge,
 * and filters out transient task noise.
 */
@Singleton
class LearningEngine @Inject constructor(
    private val memoryStore: MemoryStore,
    private val piiRedactor: PiiRedactor,
    private val androidKnowledgeEngine: AndroidKnowledgeEngine,
) {
    constructor(
        memoryStore: MemoryStore,
        piiRedactor: PiiRedactor,
    ) : this(memoryStore, piiRedactor, AndroidKnowledgeEngine())
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun looksLikeExplicitDirective(rawGoal: String): Boolean {
        val clean = rawGoal.trim()
        if (clean.length < 18) return false
        val lower = clean.lowercase()
        return lower.startsWith("whenever ") ||
            lower.contains("whenever i ask") ||
            (lower.contains("use the ") && lower.contains("workflow")) ||
            lower.contains("always use ") ||
            lower.startsWith("don't ") ||
            lower.startsWith("do not ") ||
            lower.startsWith("never ") ||
            lower.contains("instead of ") ||
            lower.startsWith("remember ") ||
            lower.contains("i prefer ") ||
            lower.contains("my favorite ") ||
            lower.contains("my preferred ")
    }

    /**
     * Captures explicit rules, preferences, or procedures stated directly by the user
     * (e.g., "Whenever I ask you to share a document on WhatsApp, use Document instead of Gallery").
     */
    suspend fun ingestExplicitUserDirective(
        rawGoal: String,
        targetPackageHint: String? = null,
    ): LearningOutcome {
        if (!looksLikeExplicitDirective(rawGoal)) return LearningOutcome()
        val cleanGoal = piiRedactor.redactText(rawGoal.trim())
        if (cleanGoal.length < 18) return LearningOutcome()

        val lower = cleanGoal.lowercase()
        val isProcedureRule = lower.startsWith("whenever ") ||
            lower.contains("whenever i ask") ||
            lower.contains("use the ") && lower.contains("workflow") ||
            lower.contains("always use ")
        val isCorrectionRule = lower.startsWith("don't ") ||
            lower.startsWith("do not ") ||
            lower.startsWith("never ") ||
            lower.contains("instead of ")
        val isPreferenceRule = lower.startsWith("remember ") ||
            lower.contains("i prefer ") ||
            lower.contains("my favorite ") ||
            lower.contains("my preferred ")

        if (!isProcedureRule && !isCorrectionRule && !isPreferenceRule) {
            return LearningOutcome()
        }

        val category = when {
            isCorrectionRule && !isProcedureRule -> MemoryCategory.CORRECTION
            isProcedureRule -> MemoryCategory.WORKFLOW
            else -> MemoryCategory.USER
        }

        val inferredScope = inferScopePackage(cleanGoal, targetPackageHint)
        val title = cleanGoal.take(64).trimEnd('.', ',', ';')
        val sensitive = isPreferenceRule || containsConsequentialHint(lower)

        val proposal = MemoryProposal(
            category = category,
            scopePackage = inferredScope,
            title = title,
            content = cleanGoal,
            source = if (isCorrectionRule) MemorySource.USER_CORRECTION else MemorySource.USER_EXPLICIT,
            confidence = 0.85f,
            relevanceScore = 0.90f,
            isSensitive = sensitive,
            requiresUserApproval = true, // Explicit approval before activating persistent rules/procedures
        )

        val id = memoryStore.proposeOrReinforce(proposal) ?: return LearningOutcome()
        return LearningOutcome(
            storedMemoryIds = listOf(id),
            pendingApprovalCount = 1,
            summaryNote = "Proposed ${category.label.lowercase()} for your approval",
        )
    }

    /**
     * Distills a reusable procedure from a verified successful multi-step run,
     * keeping semantic roles & resource hints (never brittle coordinates).
     */
    suspend fun learnFromCompletedTask(
        goal: String,
        traces: List<RecordedExecutionTrace>,
        usedMemoryIds: List<Long>,
        capturedCandidates: List<CapturedMemoryCandidate> = emptyList(),
        libraryCaptureAllowed: Boolean = true,
    ): LearningOutcome {
        if (usedMemoryIds.isNotEmpty()) {
            memoryStore.markUsedAndVerified(usedMemoryIds, verified = true)
        }

        val verifiedSteps = traces.filter { trace ->
            trace.verification.succeededAndVerified &&
                trace.actionType != AgentActionType.WAIT &&
                trace.actionType != AgentActionType.DONE &&
                trace.actionType != AgentActionType.ASK_USER
        }

        if (verifiedSteps.isEmpty()) return LearningOutcome()

        val primaryPkg = verifiedSteps
            .map { it.packageName }
            .firstOrNull { it.isNotBlank() && !it.startsWith("com.mimore") }
            ?: "*"

        val cleanGoal = piiRedactor.redactText(goal.trim())
        val storedIds = mutableListOf<Long>()
        var pendingApprovals = 0

        // Only extract procedural workflows for meaningful multi-step tasks (>= 2 verified UI steps)
        // and ignore transient one-off searches like weather/news lookups.
        if (verifiedSteps.size >= 2 && !isTransientOneOffGoal(cleanGoal)) {
            val semanticSteps = verifiedSteps.mapIndexed { idx, trace ->
                SemanticWorkflowStep(
                    stepIndex = idx + 1,
                    action = trace.actionType.name.lowercase(),
                    semanticRole = trace.semanticRole,
                    targetHint = piiRedactor.redactText(trace.targetLabel).take(40),
                    resIdHint = trace.resId,
                    expectedTransition = trace.verification.summary.take(80),
                )
            }
            val payload = MemoryWorkflowPayload(
                goalPattern = summarizeGoalPattern(cleanGoal),
                triggerKeywords = extractKeywords(cleanGoal),
                targetPackage = primaryPkg,
                steps = semanticSteps,
                recoveryHint = "Re-check live accessibility roles if targetHint or resIdHint moved.",
            )
            val stepSummary = semanticSteps.joinToString(" -> ") { s ->
                listOfNotNull(s.action, s.semanticRole.takeIf { it != "unknown" }, s.targetHint.takeIf { it.isNotBlank() })
                    .joinToString(":")
            }
            val hasSideEffect = verifiedSteps.any {
                it.actionType == AgentActionType.SHARE_FILE ||
                    it.semanticRole == "send_action" ||
                    it.semanticRole == "checkout_cta" ||
                    it.semanticRole == "confirm_cta"
            }

            val wfId = memoryStore.proposeOrReinforce(
                MemoryProposal(
                    category = MemoryCategory.WORKFLOW,
                    scopePackage = primaryPkg,
                    title = payload.goalPattern.take(68),
                    content = stepSummary,
                    structuredPayloadJson = json.encodeToString(payload),
                    source = MemorySource.TASK_VERIFIED,
                    confidence = 0.78f,
                    relevanceScore = 0.82f,
                    requiresUserApproval = hasSideEffect,
                ),
            )
            if (wfId != null) {
                storedIds += wfId
                if (hasSideEffect) pendingApprovals++
            }

            // Reinforce verified Android knowledge patterns and distill reusable APP interface pattern
            val rolesObserved = verifiedSteps.map { it.semanticRole }.toSet()
            if (rolesObserved.contains("search_trigger") || rolesObserved.contains("search_input")) {
                androidKnowledgeEngine?.recordOutcome("ui.components.two_stage_search", succeeded = true)
                androidKnowledgeEngine?.recordOutcome("app.search.results_vs_prompt", succeeded = true)
            }
            if (rolesObserved.contains("add_to_cart") || rolesObserved.contains("cart_button")) {
                androidKnowledgeEngine?.recordOutcome("app.commerce.cart_and_checkout", succeeded = true)
            }
            if (verifiedSteps.size >= 3 && primaryPkg != "*" && rolesObserved.any { it != "screen" && it != "unknown" }) {
                val appPatternId = memoryStore.proposeOrReinforce(
                    MemoryProposal(
                        category = MemoryCategory.APP,
                        scopePackage = primaryPkg,
                        title = "${primaryPkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }} verified UI roles",
                        content = "Observed verified controls: ${rolesObserved.filter { it != "screen" && it != "unknown" }.joinToString(", ")}",
                        source = MemorySource.TASK_VERIFIED,
                        confidence = 0.74f,
                        relevanceScore = 0.76f,
                        expiresAtMs = System.currentTimeMillis() + FOURTEEN_DAYS_MS * 2,
                        requiresUserApproval = false,
                    ),
                )
                if (appPatternId != null) storedIds += appPatternId
            }
        }

        // Handle model-suggested long-term memories conservatively (require approval if enabled)
        if (libraryCaptureAllowed) {
            for (cand in capturedCandidates.take(2)) {
                val candCategory = when (cand.category.lowercase()) {
                    "workflow" -> MemoryCategory.WORKFLOW
                    "app_state", "app" -> MemoryCategory.APP
                    "preference", "user" -> MemoryCategory.USER
                    else -> continue // Leave transient price/comparison snapshots solely in LibraryItemEntity!
                }
                val candId = memoryStore.proposeOrReinforce(
                    MemoryProposal(
                        category = candCategory,
                        scopePackage = cand.sourceApp.ifBlank { primaryPkg },
                        title = cand.title,
                        content = cand.content,
                        source = MemorySource.TASK_VERIFIED,
                        confidence = 0.72f,
                        requiresUserApproval = candCategory == MemoryCategory.USER,
                    ),
                )
                if (candId != null) {
                    storedIds += candId
                    if (candCategory == MemoryCategory.USER) pendingApprovals++
                }
            }
        }

        val note = when {
            pendingApprovals > 0 -> "Learned reusable workflow (pending approval in Library)"
            storedIds.isNotEmpty() -> "Updated verified workflow memory"
            else -> ""
        }
        return LearningOutcome(storedIds, pendingApprovals, note)
    }

    /**
     * Records a user rejection/cancellation or unexpected navigation dead-end as
     * an actionable Correction memory and penalizes any stale retrieved memories.
     */
    suspend fun learnFromUserOverrideOrFailure(
        goal: String,
        screen: PrunedScreen?,
        lastDecision: AgentDecision?,
        targetNode: PrunedUiNode?,
        usedMemoryIds: List<Long>,
        reason: String,
        userExplicitlyRejected: Boolean,
    ): LearningOutcome {
        if (usedMemoryIds.isNotEmpty()) {
            memoryStore.markUsedAndVerified(usedMemoryIds, verified = false)
        }

        val cleanReason = piiRedactor.redactText(reason.trim())
        val pkg = screen?.packageName?.takeIf { it.isNotBlank() } ?: "*"
        if (lastDecision == null && !userExplicitlyRejected) {
            return LearningOutcome()
        }

        val targetDesc = targetNode?.text ?: targetNode?.desc ?: targetNode?.resId ?: lastDecision?.text.orEmpty()
        val cleanTarget = piiRedactor.redactText(targetDesc).take(36)
        val role = targetNode?.semanticRole ?: "control"
        val nav = screen?.navigationState?.wireValue ?: "screen"

        val title = if (userExplicitlyRejected) {
            "User stopped before ${lastDecision?.action ?: "action"} ($cleanTarget)".trim()
        } else {
            "Avoid stalling on $role in ${pkg.substringAfterLast('.')}"
        }

        val content = buildString {
            append("Context: goal='").append(piiRedactor.redactText(goal).take(48)).append("', ")
            append("nav=").append(nav).append(". ")
            if (userExplicitlyRejected) {
                append("User declined or stopped before interacting with '").append(cleanTarget.ifBlank { role }).append("'. ")
                append("Always confirm or pick a safer step.")
            } else {
                append("Failure on '").append(cleanTarget.ifBlank { role }).append("': ").append(cleanReason)
            }
        }

        val id = memoryStore.proposeOrReinforce(
            MemoryProposal(
                category = MemoryCategory.CORRECTION,
                scopePackage = pkg,
                title = title,
                content = content,
                source = if (userExplicitlyRejected) MemorySource.USER_CORRECTION else MemorySource.TASK_VERIFIED,
                confidence = if (userExplicitlyRejected) 0.88f else 0.72f,
                relevanceScore = 0.85f,
                expiresAtMs = if (userExplicitlyRejected) null else System.currentTimeMillis() + FOURTEEN_DAYS_MS,
                requiresUserApproval = false,
            ),
        ) ?: return LearningOutcome()

        return LearningOutcome(
            storedMemoryIds = listOf(id),
            summaryNote = "Recorded navigation correction",
        )
    }

    /**
     * Records a lightweight domain-level app mapping in Device memory when the user's device
     * consistently uses an installed app for a domain (e.g., Zepto/Amazon/WhatsApp), with expiry
     * if uninstalled later.
     */
    suspend fun observeDeviceApps(deviceContext: DeviceContextSnapshot) {
        if (deviceContext.installedApps.isEmpty()) return
        val keyDomains = buildList {
            val pkgs = deviceContext.installedApps.map { it.packageName.lowercase() }
            val names = deviceContext.installedApps.filter { app ->
                val p = app.packageName.lowercase()
                p.contains("whatsapp") || p.contains("zomato") || p.contains("swiggy") ||
                    p.contains("zepto") || p.contains("grofers") || p.contains("amazon") ||
                    p.contains("flipkart") || p.contains("maps") || p.contains("chrome")
            }
            if (names.isNotEmpty()) {
                add(names.joinToString(", ") { "${it.name} (${it.packageName})" })
            } else {
                add("Top launcher apps: " + pkgs.take(6).joinToString(", "))
            }
        }.firstOrNull().orEmpty()

        if (keyDomains.isBlank()) return
        memoryStore.proposeOrReinforce(
            MemoryProposal(
                category = MemoryCategory.DEVICE,
                scopePackage = "*",
                title = "Installed key assistant apps",
                content = keyDomains,
                source = MemorySource.SYSTEM_OBSERVED,
                confidence = 0.90f,
                relevanceScore = 0.70f,
                expiresAtMs = System.currentTimeMillis() + SEVEN_DAYS_MS,
                requiresUserApproval = false,
            ),
        )
    }

    private fun inferScopePackage(text: String, hint: String?): String {
        val lower = text.lowercase()
        return when {
            !hint.isNullOrBlank() -> hint
            lower.contains("whatsapp") -> "com.whatsapp"
            lower.contains("amazon") -> "in.amazon.mShop.android.shopping"
            lower.contains("flipkart") -> "com.flipkart.android"
            lower.contains("zomato") -> "com.application.zomato"
            lower.contains("swiggy") -> "in.swiggy.android"
            lower.contains("zepto") -> "com.zeptoconsumerapp"
            lower.contains("blinkit") -> "com.grofers.customerapp"
            lower.contains("maps") -> "com.google.android.apps.maps"
            else -> "*"
        }
    }

    private fun containsConsequentialHint(lower: String): Boolean {
        return lower.contains("send") || lower.contains("order") || lower.contains("pay") ||
            lower.contains("checkout") || lower.contains("share") || lower.contains("address")
    }

    private fun isTransientOneOffGoal(goal: String): Boolean {
        val lower = goal.lowercase()
        val looksEphemeral = (lower.contains("price of ") || lower.contains("weather") || lower.contains("what is the time")) &&
            !lower.contains("whenever") && !lower.contains("share")
        return looksEphemeral && lower.length < 36
    }

    private fun summarizeGoalPattern(goal: String): String {
        return goal
            .replace(Regex(""""[^"]+""""), "<query>")
            .trim()
            .take(64)
    }

    private fun extractKeywords(goal: String): List<String> {
        return goal.lowercase()
            .split(Regex("""\W+"""))
            .filter { it.length >= 4 }
            .distinct()
            .take(6)
    }

    companion object {
        private const val SEVEN_DAYS_MS = 7L * 24 * 60 * 60 * 1000L
        private const val FOURTEEN_DAYS_MS = 14L * 24 * 60 * 60 * 1000L
    }
}
