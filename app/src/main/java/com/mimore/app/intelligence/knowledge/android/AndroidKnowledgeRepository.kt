package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Modular, searchable, token-budgeted repository spanning all 6 Android Intelligence domains:
 * OS, UI & Interaction, App Behaviour, Cross-App, Agent Execution, and Device Compatibility.
 */
@Singleton
class AndroidKnowledgeRepository @Inject constructor() {

    private val records = CopyOnWriteArrayList<AndroidKnowledgeRecord>(defaultRecords())

    fun listRecords(domain: AndroidKnowledgeDomain? = null): List<AndroidKnowledgeRecord> {
        return if (domain == null) records.toList() else records.filter { it.domain == domain }
    }

    fun registerOrUpdate(record: AndroidKnowledgeRecord) {
        records.removeAll { it.id == record.id }
        records.add(0, record)
    }

    fun updateConfidence(recordId: String, succeeded: Boolean) {
        val idx = records.indexOfFirst { it.id == recordId }
        if (idx < 0) return
        val existing = records[idx]
        val delta = if (succeeded) 0.04f else -0.10f
        val nextConfidence = (existing.confidence + delta).coerceIn(0.15f, 0.99f)
        val nextStatus = when {
            succeeded -> KnowledgeVerificationStatus.RUNTIME_VERIFIED
            nextConfidence < 0.45f -> KnowledgeVerificationStatus.STALE
            else -> existing.lastVerifiedStatus
        }
        records[idx] = existing.copy(confidence = nextConfidence, lastVerifiedStatus = nextStatus)
    }

    fun retrieveRelevant(
        goal: String,
        screen: PrunedScreen?,
        sdkInt: Int,
        manufacturer: String = "",
        isImeVisible: Boolean = false,
        milestone: String = "",
        previousAction: String = "",
        isLoopRecovery: Boolean = false,
        maxRecords: Int = DEFAULT_MAX_RECORDS,
        charBudget: Int = DEFAULT_CHAR_BUDGET,
    ): List<AndroidKnowledgeRecord> {
        val queryText = "$goal $milestone $previousAction".lowercase()
        val mfgLower = manufacturer.lowercase()
        val roles = screen?.nodes?.mapNotNull { node ->
            UiSemanticRole.entries.firstOrNull { it.wireValue == node.semanticRole }
        }?.toSet().orEmpty()
        val isWebViewOrUnclickable = screen != null && (
            screen.navigationState == ScreenNavigationState.WEBVIEW_OR_CUSTOM ||
                screen.isEmptyOrUnclickable
            )

        val scored = records.mapNotNull { record ->
            val cond = record.applicableConditions
            if (sdkInt !in cond.minSdk..cond.maxSdk) return@mapNotNull null
            if (record.lastVerifiedStatus == KnowledgeVerificationStatus.STALE && record.confidence < 0.35f) {
                return@mapNotNull null
            }

            var score = 0f

            if (screen != null) {
                if (screen.dialogKind != ScreenDialogKind.NONE && screen.dialogKind in cond.dialogKinds) {
                    score += 3.2f
                }
                if (screen.navigationState != ScreenNavigationState.UNKNOWN && screen.navigationState in cond.navigationStates) {
                    score += 2.6f
                }
                val roleHits = roles.intersect(cond.semanticRoles).size
                if (roleHits > 0) {
                    score += (roleHits * 1.4f).coerceAtMost(2.8f)
                }
            }

            if (cond.requiresIme && isImeVisible) score += 2.2f
            if (cond.requiresWebViewOrUnclickable && isWebViewOrUnclickable) score += 2.4f
            if (cond.requiresLoopRecovery && isLoopRecovery) score += 2.8f

            if (mfgLower.isNotBlank() && cond.manufacturerKeywords.any { mfgLower.contains(it) }) {
                score += 1.5f
            }

            val keywordHits = cond.keywords.count { kw -> queryText.contains(kw) }
            if (keywordHits > 0) {
                score += (keywordHits * 0.85f).coerceAtMost(2.6f)
            }

            // Require at least one contextual signal rather than injecting random records
            if (score <= 0f) return@mapNotNull null

            score += (record.confidence * 0.5f)
            record to score
        }.sortedByDescending { it.second }

        val selected = mutableListOf<AndroidKnowledgeRecord>()
        var usedChars = 0
        for ((record, _) in scored) {
            if (selected.size >= maxRecords) break
            val formattedLen = record.formatCompact().length
            if (usedChars + formattedLen > charBudget && selected.isNotEmpty()) continue
            selected += record
            usedChars += formattedLen
        }
        return selected
    }

    companion object {
        const val DEFAULT_MAX_RECORDS = 3
        const val DEFAULT_CHAR_BUDGET = 520

        private fun defaultRecords(): List<AndroidKnowledgeRecord> = buildList {
            addAll(OsIntelligenceRecords.entries)
            addAll(UiInteractionRecords.entries)
            addAll(AppBehaviourRecords.entries)
            addAll(CrossAppRecords.entries)
            addAll(AgentExecutionRecords.entries)
            addAll(DeviceCompatibilityRecords.entries)
        }
    }
}
