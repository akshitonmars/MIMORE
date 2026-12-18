package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenNavigationState

object AgentExecutionRecords {
    val entries: List<AndroidKnowledgeRecord> = listOf(
        AndroidKnowledgeRecord(
            id = "exec.loop.avoid_repeated_search",
            domain = AndroidKnowledgeDomain.AGENT_EXECUTION,
            category = "execution",
            topic = "Prevent Repeated Search on Visible Results",
            description = "Submitting an already-completed search query when matching results are on screen wastes steps and causes navigation loops.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.SEARCH_RESULTS),
                requiresLoopRecovery = true,
                keywords = setOf("search", "find", "video", "youtube", "results", "select", "play"),
            ),
            instructions = listOf(
                "Never re-type or re-submit a search query already completed in STEP_HISTORY when search_results is active; pick a matching result or scroll.",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_loop_guard",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
        AndroidKnowledgeRecord(
            id = "exec.recovery.stalled_action",
            domain = AndroidKnowledgeDomain.AGENT_EXECUTION,
            category = "recovery",
            topic = "Stalled Action & Oscillation Recovery",
            description = "When an action produces identical screen hashes or A->B->A oscillation, repeating the same node fails.",
            applicableConditions = KnowledgeConditions(
                requiresLoopRecovery = true,
                keywords = setOf("stalled", "repeat", "recover", "back", "scroll"),
            ),
            instructions = listOf(
                "On recovery, pick a genuinely different semantic control, scroll to reveal new nodes, or navigate Back rather than retrying blocked nodes.",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_recovery_engine",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
        AndroidKnowledgeRecord(
            id = "exec.verification.goal_completion",
            domain = AndroidKnowledgeDomain.AGENT_EXECUTION,
            category = "execution",
            topic = "Independent Evidence-Based Completion",
            description = "Action success codes only mean a gesture/click was dispatched, not that the user's requested outcome occurred.",
            applicableConditions = KnowledgeConditions(
                keywords = setOf("done", "complete", "verify", "check", "confirm"),
            ),
            instructions = listOf(
                "Return 'done' only when visible screen evidence proves every part of GOAL (destination open, playback started, or cart items verified).",
            ),
            source = KnowledgeSource.OBSERVED_RUNTIME,
            sourceUrl = "runtime:mimore_completion_verifier",
            lastVerifiedStatus = KnowledgeVerificationStatus.RUNTIME_VERIFIED,
        ),
    )
}
