package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole

enum class AndroidKnowledgeDomain(val wireValue: String, val label: String) {
    OS_INTELLIGENCE("os", "Android OS Intelligence"),
    UI_INTERACTION("ui_interaction", "UI & Interaction Intelligence"),
    APP_BEHAVIOUR("app_behaviour", "Application Behaviour Intelligence"),
    CROSS_APP("cross_app", "Cross-Application Intelligence"),
    AGENT_EXECUTION("agent_execution", "Agent Execution Intelligence"),
    DEVICE_COMPATIBILITY("compatibility", "Device & Compatibility Intelligence"),
}

enum class KnowledgeSource(val wireValue: String) {
    OFFICIAL_ANDROID_DOCS("official_android_docs"),
    ANDROIDX_DOCS("androidx_docs"),
    OBSERVED_RUNTIME("observed_runtime"),
}

enum class KnowledgeVerificationStatus(val wireValue: String) {
    DOCUMENTED("documented"),
    RUNTIME_VERIFIED("runtime_verified"),
    STALE("stale"),
}

data class KnowledgeConditions(
    val minSdk: Int = 21,
    val maxSdk: Int = 99,
    val navigationStates: Set<ScreenNavigationState> = emptySet(),
    val dialogKinds: Set<ScreenDialogKind> = emptySet(),
    val semanticRoles: Set<UiSemanticRole> = emptySet(),
    val keywords: Set<String> = emptySet(),
    val requiresIme: Boolean = false,
    val requiresWebViewOrUnclickable: Boolean = false,
    val requiresLoopRecovery: Boolean = false,
    val manufacturerKeywords: Set<String> = emptySet(),
)

data class AndroidKnowledgeRecord(
    val id: String,
    val domain: AndroidKnowledgeDomain,
    val category: String,
    val topic: String,
    val description: String,
    val applicableConditions: KnowledgeConditions = KnowledgeConditions(),
    val instructions: List<String>,
    val confidence: Float = 0.90f,
    val source: KnowledgeSource = KnowledgeSource.OFFICIAL_ANDROID_DOCS,
    val sourceUrl: String,
    val lastVerifiedStatus: KnowledgeVerificationStatus = KnowledgeVerificationStatus.DOCUMENTED,
) {
    fun formatCompact(): String {
        val rule = instructions.firstOrNull().orEmpty()
        return "[$category] $topic: $rule".trim()
    }
}
