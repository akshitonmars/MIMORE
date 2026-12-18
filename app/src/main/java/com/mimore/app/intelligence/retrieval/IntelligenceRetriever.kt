package com.mimore.app.intelligence.retrieval

import android.os.Build
import com.mimore.app.brain.DeviceContextSnapshot
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.intelligence.knowledge.AndroidKnowledgeEngine
import com.mimore.app.intelligence.knowledge.AppKnowledgeRegistry
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.memory.TemporaryTaskContext
import com.mimore.app.intelligence.profiling.PipelineProfiler
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.exp
import kotlin.math.max

@Serializable
data class RetrievedMemoryHint(
    val id: Long,
    val category: String,
    val title: String,
    val content: String,
    val confidence: Float,
    @SerialName("scope_package")
    val scopePackage: String = "*",
)

@Serializable
data class IntelligencePromptContext(
    @SerialName("android_hints")
    val androidHints: List<String> = emptyList(),
    @SerialName("app_knowledge")
    val appKnowledge: String = "",
    @SerialName("retrieved_memories")
    val retrievedMemories: List<RetrievedMemoryHint> = emptyList(),
    @SerialName("screen_understanding")
    val screenUnderstanding: String = "",
    @SerialName("temporary_plan")
    val temporaryPlan: String = "",
    @SerialName("device_profile")
    val deviceProfile: String = "",
)

data class RetrievalBundle(
    val promptContext: IntelligencePromptContext,
    val usedMemoryIds: List<Long>,
)

/**
 * Retrieves ONLY compact, goal- and screen-relevant Android knowledge,
 * app workflows, and high-confidence approved memories within strict token bounds.
 */
@Singleton
class IntelligenceRetriever @Inject constructor(
    private val androidKnowledgeEngine: AndroidKnowledgeEngine,
    private val appKnowledgeRegistry: AppKnowledgeRegistry,
    private val memoryStore: MemoryStore,
    private val piiRedactor: PiiRedactor,
    private val profiler: PipelineProfiler? = null,
) {
    private val taskApprovedMemoryCache = ConcurrentHashMap<Long, List<MemoryRecordEntity>>()
    private val taskModuleCache = ConcurrentHashMap<String, String>()

    fun clearTaskCache(taskId: Long) {
        taskApprovedMemoryCache.remove(taskId)
        taskModuleCache.keys.removeAll { it.startsWith("$taskId:") }
    }

    suspend fun retrieve(
        goal: String,
        screen: PrunedScreen?,
        deviceContext: DeviceContextSnapshot?,
        temporaryContext: TemporaryTaskContext? = null,
        sdkInt: Int = safeSdkInt(),
        manufacturer: String = safeManufacturer(),
        nowMs: Long = System.currentTimeMillis(),
        step: Int = 1,
        previousPackage: String? = null,
        isLoopRecovery: Boolean = false,
        milestone: String = "",
        previousAction: String = "",
    ): RetrievalBundle {
        val startNs = System.nanoTime()
        val fgPkg = screen?.packageName?.takeIf { it.isNotBlank() }
            ?: deviceContext?.foregroundPackage.orEmpty()
        val samePackageContinuation = step > 1 && !isLoopRecovery &&
            previousPackage != null && previousPackage == fgPkg &&
            (screen == null || screen.dialogKind == com.mimore.app.perception.ScreenDialogKind.NONE)

        // Independently retrieve compact Android OS knowledge when entering screen, recovering, or advancing milestone.
        val osHints = if (samePackageContinuation && milestone.isBlank() && previousAction.isBlank()) {
            emptyList()
        } else {
            androidKnowledgeEngine.retrieveStructuredGuidance(
                goal = goal,
                screen = screen,
                sdkInt = sdkInt,
                manufacturer = manufacturer,
                isImeVisible = deviceContext?.isImeVisible == true,
                milestone = milestone,
                previousAction = previousAction,
                isLoopRecovery = isLoopRecovery,
            )
        }

        val taskId = temporaryContext?.taskId ?: -1L
        val modCacheKey = "$taskId:$fgPkg"
        val compactAppKnowledge = if (samePackageContinuation && taskModuleCache.containsKey(modCacheKey)) {
            profiler?.recordCacheHit()
            "" // Already sent on earlier step for this exact package!
        } else {
            val cached = if (taskId >= 0) taskModuleCache[modCacheKey] else null
            if (cached != null) {
                profiler?.recordCacheHit()
                cached
            } else {
                profiler?.recordCacheMiss()
                val matchedAppModule = appKnowledgeRegistry.matchRelevantModule(
                    packageName = fgPkg,
                    goal = goal,
                    screen = screen,
                )
                val formatted = matchedAppModule
                    ?.let { appKnowledgeRegistry.formatCompactModuleContext(it, goal) }
                    .orEmpty()
                if (taskId >= 0 && formatted.isNotEmpty()) {
                    taskModuleCache[modCacheKey] = formatted
                }
                formatted
            }
        }

        // Cache active approved memories per task so we query Room at most ONCE per task!
        val activeMemories = if (taskId >= 0) {
            taskApprovedMemoryCache[taskId]?.also {
                profiler?.recordCacheHit()
            } ?: run {
                profiler?.recordCacheMiss()
                memoryStore.getActiveApproved(nowMs).also { loaded ->
                    taskApprovedMemoryCache[taskId] = loaded
                }
            }
        } else {
            memoryStore.getActiveApproved(nowMs)
        }

        val ranked = rankMemories(
            candidates = activeMemories,
            goal = goal,
            foregroundPackage = fgPkg,
            targetHintPackage = temporaryContext?.targetPackage,
            nowMs = nowMs,
        )

        val selectedMemories = mutableListOf<RetrievedMemoryHint>()
        val usedIds = mutableListOf<Long>()
        var charBudget = MEMORY_CHAR_BUDGET

        for (scored in ranked) {
            val item = scored.entity
            val lineLen = item.title.length + item.content.length + 24
            if (selectedMemories.size >= MAX_MEMORIES_PER_STEP || (charBudget - lineLen < 0 && selectedMemories.isNotEmpty())) {
                break
            }
            selectedMemories += RetrievedMemoryHint(
                id = item.id,
                category = item.category,
                title = piiRedactor.redactText(item.title),
                content = piiRedactor.redactText(item.content),
                confidence = scored.effectiveConfidence,
                scopePackage = item.scopePackage,
            )
            usedIds += item.id
            charBudget -= lineLen
        }

        val screenUnderstanding = if (screen != null) {
            buildString {
                append(screen.semanticSummary.ifBlank { "nav=${screen.navigationState.wireValue}" })
                append(",clickable=").append(screen.clickableCount)
                if (screen.isLoading) append(",loading=true")
            }
        } else {
            ""
        }

        val tempPlan = temporaryContext?.let { ctx ->
            buildString {
                if (ctx.completedSteps.isNotEmpty()) {
                    append("Completed: ").append(ctx.completedSteps.takeLast(3).joinToString(" -> ")).append(". ")
                }
                if (ctx.recoveryHint.isNotBlank()) {
                    append("Recovery: ").append(ctx.recoveryHint)
                }
            }.trim()
        }.orEmpty()

        val deviceProfile = if (samePackageContinuation) {
            "" // Already sent on step 1 for this package
        } else {
            buildString {
                append("Android SDK ").append(sdkInt)
                if (manufacturer.isNotBlank()) append(" ($manufacturer)")
                deviceContext?.let { dc ->
                    append(",fg=").append(dc.foregroundAppName.ifBlank { dc.foregroundPackage })
                    append(",ime=").append(dc.isImeVisible)
                    append(",net=").append(dc.isNetworkConnected)
                }
            }
        }

        profiler?.recordStage("IntelligenceRetriever", System.nanoTime() - startNs)
        return RetrievalBundle(
            promptContext = IntelligencePromptContext(
                androidHints = osHints,
                appKnowledge = compactAppKnowledge,
                retrievedMemories = selectedMemories,
                screenUnderstanding = screenUnderstanding,
                temporaryPlan = tempPlan,
                deviceProfile = deviceProfile,
            ),
            usedMemoryIds = usedIds,
        )
    }

    internal fun rankMemories(
        candidates: List<MemoryRecordEntity>,
        goal: String,
        foregroundPackage: String,
        targetHintPackage: String?,
        nowMs: Long,
    ): List<ScoredMemory> {
        val goalTokens = tokenize(goal)
        val fgLower = foregroundPackage.lowercase()
        val hintLower = targetHintPackage?.lowercase().orEmpty()

        return candidates.mapNotNull { mem ->
            val effectiveConf = computeEffectiveConfidence(mem, nowMs)
            if (effectiveConf < MIN_ACTIVE_CONFIDENCE) return@mapNotNull null

            val memTokens = tokenize("${mem.title} ${mem.content}")
            val overlap = if (goalTokens.isEmpty() || memTokens.isEmpty()) {
                0f
            } else {
                val hits = goalTokens.intersect(memTokens).size.toFloat()
                hits / goalTokens.size.toFloat()
            }

            val scopeLower = mem.scopePackage.lowercase()
            val scopeBoost = when {
                fgLower.isNotBlank() && scopeLower == fgLower -> 0.45f
                fgLower.isNotBlank() && scopeLower != "*" && fgLower.startsWith(scopeLower) -> 0.35f
                hintLower.isNotBlank() && scopeLower != "*" && hintLower.startsWith(scopeLower) -> 0.30f
                scopeLower == "*" -> 0.12f
                else -> 0f
            }

            // Corrections & Workflows are highest-value operational memories when relevant.
            val categoryBoost = when (MemoryCategory.fromWire(mem.category)) {
                MemoryCategory.CORRECTION -> 0.25f
                MemoryCategory.WORKFLOW -> 0.22f
                MemoryCategory.USER -> 0.16f
                MemoryCategory.APP -> 0.14f
                MemoryCategory.DEVICE -> 0.10f
            }

            // Require some topical or package relevance unless it's a high-confidence correction/preference.
            val rawScore = (overlap * 0.55f) + scopeBoost + (effectiveConf * 0.35f) + (mem.relevanceScore * 0.15f) + categoryBoost
            val hasRelevance = overlap > 0f || scopeBoost >= 0.30f || (mem.category == MemoryCategory.USER.wireValue && effectiveConf >= 0.8f)
            if (!hasRelevance && rawScore < 0.58f) return@mapNotNull null

            ScoredMemory(entity = mem, score = rawScore, effectiveConfidence = effectiveConf)
        }.sortedByDescending { it.score }
    }

    internal fun computeEffectiveConfidence(mem: MemoryRecordEntity, nowMs: Long): Float {
        val ageDays = max(0L, nowMs - mem.lastVerifiedAtMs).toDouble() / ONE_DAY_MS
        val halfLifeDays = when (MemoryCategory.fromWire(mem.category)) {
            MemoryCategory.USER, MemoryCategory.DEVICE -> 90.0
            MemoryCategory.CORRECTION -> 60.0
            MemoryCategory.WORKFLOW -> 45.0
            MemoryCategory.APP -> 30.0
        }
        val decayFactor = exp(-0.693 * (ageDays / halfLifeDays)).toFloat()
        val failurePenalty = (mem.failureCount * 0.14f)
        return (mem.confidence * decayFactor - failurePenalty).coerceIn(0f, 1f)
    }

    private fun tokenize(text: String): Set<String> {
        return text.lowercase()
            .split(Regex("""\W+"""))
            .filter { it.length >= 3 && it !in STOP_WORDS }
            .toSet()
    }

    internal data class ScoredMemory(
        val entity: MemoryRecordEntity,
        val score: Float,
        val effectiveConfidence: Float,
    )

    companion object {
        private const val ONE_DAY_MS = 86_400_000.0
        private const val MAX_MEMORIES_PER_STEP = 5
        private const val MEMORY_CHAR_BUDGET = 900
        private const val MIN_ACTIVE_CONFIDENCE = 0.28f
        private val STOP_WORDS = setOf("the", "and", "for", "with", "from", "this", "that", "into", "open", "app", "please", "can", "you")

        private fun safeSdkInt(): Int = runCatching { Build.VERSION.SDK_INT }.getOrDefault(34)
        private fun safeManufacturer(): String = runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("")
    }
}
