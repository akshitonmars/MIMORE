package com.mimore.app.ui.viewmodel

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.BackendHealthResponse
import com.mimore.app.brain.BackendProvider
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.db.LibraryDao
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.MemorySource
import com.mimore.app.data.db.TaskLogDao
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.data.db.VipRuleDao
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.overlay.FloatingHudManager
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.tier0.IntentExecutor
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.PermissionChecker
import com.mimore.app.voice.AssistantRoleHelper
import com.mimore.app.voice.MimoreAssistActivity
import com.mimore.app.voice.VoiceTelemetrySnapshot
import com.mimore.app.voice.VoiceTelemetryTracker
import com.mimore.app.voice.output.VoiceOutputEngine
import com.mimore.app.voice.wake.EnrollmentUiState
import com.mimore.app.voice.wake.MimoreWakeWordService
import com.mimore.app.voice.wake.VoiceEnrollmentController
import com.mimore.app.voice.wake.VoiceModelManager
import com.mimore.app.voice.wake.VoicePacksStatus
import com.mimore.app.voice.wake.WakeGuardMonitor
import com.mimore.app.voice.wake.WakeGuardSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class TaskSessionUi(
    val taskId: Long,
    val goal: String,
    val status: String,
    val summary: String,
    val startedAtMs: Long,
    val steps: List<TaskLogEntity>,
)

sealed interface BackendHealthUi {
    data object Idle : BackendHealthUi
    data object Checking : BackendHealthUi
    data class Connected(val health: BackendHealthResponse) : BackendHealthUi
    data class Error(val message: String) : BackendHealthUi
}

@HiltViewModel
class MimoreMainViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val orchestrator: AgentOrchestrator,
    private val floatingHudManager: FloatingHudManager,
    private val backendProvider: BackendProvider,
    private val permissionChecker: PermissionChecker,
    private val accessibilityBridge: AccessibilityBridge,
    private val securePreferences: SecurePreferences,
    private val vipRuleDao: VipRuleDao,
    private val taskLogDao: TaskLogDao,
    private val libraryDao: LibraryDao,
    private val intentExecutor: IntentExecutor,
    private val assistantRoleHelper: AssistantRoleHelper,
    private val voiceEnrollmentController: VoiceEnrollmentController,
    private val voiceModelManager: VoiceModelManager,
    private val wakeGuardMonitor: WakeGuardMonitor,
    private val voiceOutputEngine: VoiceOutputEngine,
    private val voiceTelemetryTracker: VoiceTelemetryTracker,
    private val memoryStore: MemoryStore,
) : ViewModel() {

    val agentState: StateFlow<AgentRuntimeState> = orchestrator.state
    val preferences: StateFlow<AppPreferencesState> = securePreferences.configFlow
    val activePackage: StateFlow<String> = accessibilityBridge.activePackage

    val vipRules: StateFlow<List<VipRuleEntity>> = vipRuleDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val libraryItems: StateFlow<List<LibraryItemEntity>> = libraryDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val memories: StateFlow<List<MemoryRecordEntity>> = memoryStore.observeManageable()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingMemoryApprovals: StateFlow<List<MemoryRecordEntity>> = memoryStore.observePendingApprovals()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val taskSessions: StateFlow<List<TaskSessionUi>> = taskLogDao.observeRecentLogs()
        .map { logs -> groupLogsIntoSessions(logs) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dynamicSuggestions: StateFlow<List<String>> = taskSessions
        .map { sessions -> buildDynamicSuggestions(sessions) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DEFAULT_SUGGESTIONS)

    val voiceEnrollment: StateFlow<EnrollmentUiState> = voiceEnrollmentController.state
    val voicePacksStatus: StateFlow<VoicePacksStatus> = voiceModelManager.status
    val wakeGuardStatus: StateFlow<WakeGuardSnapshot> = wakeGuardMonitor.guardState
    val voiceTelemetry: StateFlow<VoiceTelemetrySnapshot> = voiceTelemetryTracker.snapshot
    val previewingVoiceProfile: StateFlow<VoiceProfile?> = voiceOutputEngine.previewingProfile

    private val _permissions = MutableStateFlow(permissionChecker.snapshot())
    val permissions: StateFlow<MimorePermissionsSnapshot> = _permissions.asStateFlow()

    val oemRestrictedHint: OemRestrictedHint = permissionChecker.oemRestrictedHint()

    private val _showAccessibilityDisclosure = MutableStateFlow(false)
    val showAccessibilityDisclosure: StateFlow<Boolean> = _showAccessibilityDisclosure.asStateFlow()

    private val _goalInput = MutableStateFlow("")
    val goalInput: StateFlow<String> = _goalInput.asStateFlow()

    private val _backendHealth = MutableStateFlow<BackendHealthUi>(BackendHealthUi.Idle)
    val backendHealth: StateFlow<BackendHealthUi> = _backendHealth.asStateFlow()

    init {
        viewModelScope.launch {
            if (vipRuleDao.count() == 0) {
                vipRuleDao.insert(
                    VipRuleEntity(
                        senderPattern = "Mom",
                        packageFilter = "com.whatsapp",
                        triggerKeyword = "ticket",
                        quickReplyTemplate = "Okay, finding it",
                        fileKeyword = "ticket",
                        autoSendWhenUnlocked = false,
                        enabled = true,
                    ),
                )
            }
        }
        if (securePreferences.currentConfig().hasBackendUrl) {
            checkBackendHealth()
        }
    }

    fun refreshPermissions() {
        _permissions.value = permissionChecker.snapshot()
        voiceEnrollmentController.refreshInitialState()
        MimoreWakeWordService.syncWithPreferences(context, securePreferences.currentConfig().wakeWordMode)
    }

    fun updateGoalInput(value: String) {
        _goalInput.value = value
    }

    fun runGoal(customGoal: String? = null) {
        val goal = (customGoal ?: _goalInput.value).trim()
        if (goal.isEmpty()) return
        if (customGoal != null) {
            _goalInput.value = customGoal
        }
        MimoreAgentForegroundService.startGoal(context, goal)
    }

    fun triggerKillSwitch() {
        floatingHudManager.resolveConfirmation(false)
        orchestrator.killSwitch()
        MimoreAgentForegroundService.stopAgent(context)
    }

    fun confirmLevel3(approved: Boolean) {
        floatingHudManager.resolveConfirmation(approved)
    }

    fun dismissAgentResult() {
        orchestrator.dismissResult()
    }

    fun openSummaryTarget(card: SummaryCard) {
        val target = card.targetPackage?.takeIf { it.isNotBlank() } ?: card.title
        intentExecutor.launchApp(target)
    }

    fun saveSummaryToLibrary(goal: String, cards: List<SummaryCard>) {
        if (cards.isEmpty() || !preferences.value.allowLibraryCapture) return
        viewModelScope.launch {
            val content = cards.joinToString("\n") { card ->
                listOf(card.title, card.subtitle, card.meta)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            }
            libraryDao.insert(
                LibraryItemEntity(
                    title = goal.take(60).ifBlank { cards.first().title },
                    content = content,
                    category = "comparison",
                    sourceApp = cards.firstOrNull()?.targetPackage?.substringAfterLast('.').orEmpty(),
                    promptGoal = goal,
                ),
            )
        }
    }

    fun toggleLibraryCapture(enabled: Boolean) {
        securePreferences.updateConfig { it.copy(allowLibraryCapture = enabled) }
    }

    fun toggleCaptureComparisons(enabled: Boolean) {
        securePreferences.updateConfig { it.copy(allowCaptureComparisons = enabled) }
    }

    fun toggleCaptureFacts(enabled: Boolean) {
        securePreferences.updateConfig { it.copy(allowCaptureFacts = enabled) }
    }

    fun toggleLibraryPin(item: LibraryItemEntity) {
        viewModelScope.launch {
            libraryDao.update(item.copy(pinned = !item.pinned))
        }
    }

    fun addManualLibraryNote(title: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        viewModelScope.launch {
            libraryDao.insert(
                LibraryItemEntity(
                    title = title.trim(),
                    content = content.trim(),
                    category = "note",
                    sourceApp = "User",
                    promptGoal = "Manual entry",
                ),
            )
        }
    }

    fun deleteLibraryItem(id: Long) {
        viewModelScope.launch { libraryDao.deleteById(id) }
    }

    fun clearLibrary() {
        viewModelScope.launch { libraryDao.clearAll() }
    }

    fun approveMemory(id: Long) {
        viewModelScope.launch { memoryStore.approveMemory(id) }
    }

    fun rejectMemory(id: Long) {
        viewModelScope.launch { memoryStore.rejectMemory(id) }
    }

    fun updateMemory(id: Long, title: String, content: String) {
        viewModelScope.launch { memoryStore.updateMemoryContent(id, title, content) }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch { memoryStore.deleteMemory(id) }
    }

    fun addManualPreferenceMemory(title: String, content: String) {
        viewModelScope.launch {
            memoryStore.proposeOrReinforce(
                MemoryProposal(
                    category = MemoryCategory.USER,
                    scopePackage = "*",
                    title = title,
                    content = content,
                    source = MemorySource.USER_EXPLICIT,
                    confidence = 0.92f,
                    relevanceScore = 0.90f,
                    requiresUserApproval = false,
                ),
            )
        }
    }

    fun addVipRule(
        senderPattern: String,
        triggerKeyword: String,
        quickReply: String,
        fileKeyword: String,
        autoSendWhenUnlocked: Boolean,
    ) {
        if (senderPattern.isBlank() || triggerKeyword.isBlank()) return
        viewModelScope.launch {
            vipRuleDao.insert(
                VipRuleEntity(
                    senderPattern = senderPattern.trim(),
                    packageFilter = "com.whatsapp",
                    triggerKeyword = triggerKeyword.trim(),
                    quickReplyTemplate = quickReply.trim().ifEmpty { "Okay, finding it" },
                    fileKeyword = fileKeyword.trim(),
                    autoSendWhenUnlocked = autoSendWhenUnlocked,
                    enabled = true,
                ),
            )
        }
    }

    fun toggleVipRuleEnabled(rule: VipRuleEntity) {
        viewModelScope.launch {
            vipRuleDao.update(rule.copy(enabled = !rule.enabled))
        }
    }

    fun toggleVipAutoSend(rule: VipRuleEntity) {
        viewModelScope.launch {
            vipRuleDao.update(rule.copy(autoSendWhenUnlocked = !rule.autoSendWhenUnlocked))
        }
    }

    fun deleteVipRule(id: Long) {
        viewModelScope.launch { vipRuleDao.deleteById(id) }
    }

    fun clearLogs() {
        viewModelScope.launch { taskLogDao.clearAll() }
    }

    fun updatePreferences(transform: (AppPreferencesState) -> AppPreferencesState) {
        val prevWake = securePreferences.currentConfig().wakeWordMode
        securePreferences.updateConfig(transform)
        val nextWake = securePreferences.currentConfig().wakeWordMode
        if (prevWake != nextWake) {
            MimoreWakeWordService.syncWithPreferences(context, nextWake)
        }
    }

    fun completeAppOnboarding() {
        securePreferences.updateConfig { it.copy(appOnboardingCompleted = true) }
    }

    fun buildDefaultAssistantIntent(): Intent = assistantRoleHelper.buildSetDefaultAssistantIntent()

    fun openExtendUnlockSettings() {
        runCatching { context.startActivity(assistantRoleHelper.buildExtendUnlockSettingsIntent()) }
    }

    fun openAssistSheet() {
        val intent = Intent(context, MimoreAssistActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MimoreAssistActivity.EXTRA_TRIGGER_SOURCE, MimoreAssistActivity.TRIGGER_APP_SHORTCUT)
        }
        context.startActivity(intent)
    }

    fun recordNextVoiceSample() {
        viewModelScope.launch { voiceEnrollmentController.recordNextSample() }
    }

    fun resetVoiceSamples() {
        voiceEnrollmentController.resetSamples()
    }

    fun testWakeWord() {
        viewModelScope.launch { voiceEnrollmentController.testWakeWordLive() }
    }

    fun deleteVoiceprint() {
        securePreferences.clearVoiceprintEmbedding()
        voiceEnrollmentController.resetSamples()
    }

    fun previewVoice() {
        viewModelScope.launch { voiceOutputEngine.previewVoice() }
    }

    fun previewVoice(profile: VoiceProfile) {
        viewModelScope.launch { voiceOutputEngine.previewVoice(profile) }
    }

    fun downloadCoreVoicePack() {
        viewModelScope.launch { voiceModelManager.downloadCoreWakePack() }
    }

    fun clearVoicePacks() {
        voiceModelManager.clearAllModels()
    }

    fun checkBackendHealth() {
        viewModelScope.launch {
            _backendHealth.value = BackendHealthUi.Checking
            val res = backendProvider.checkHealth()
            _backendHealth.value = res.fold(
                onSuccess = { BackendHealthUi.Connected(it) },
                onFailure = { BackendHealthUi.Error(it.message ?: "Unreachable") },
            )
        }
    }

    fun persistSafFolderUri(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        securePreferences.setSafTreeUri(uri.toString())
        refreshPermissions()
    }

    fun requestAccessibilitySetup() {
        _showAccessibilityDisclosure.value = true
    }

    fun dismissAccessibilityDisclosure() {
        _showAccessibilityDisclosure.value = false
    }

    fun openAccessibilitySettings() {
        _showAccessibilityDisclosure.value = false
        context.startActivity(permissionChecker.accessibilitySettingsIntent())
    }

    fun openAppInfoSettings() = context.startActivity(permissionChecker.appInfoSettingsIntent())
    fun openOverlaySettings() = context.startActivity(permissionChecker.overlaySettingsIntent())
    fun openNotificationListenerSettings() = context.startActivity(permissionChecker.notificationListenerSettingsIntent())

    private fun groupLogsIntoSessions(logs: List<TaskLogEntity>): List<TaskSessionUi> {
        if (logs.isEmpty()) return emptyList()
        return logs
            .groupBy { it.taskId }
            .entries
            .map { (taskId, items) ->
                val ordered = items.sortedBy { it.timestampMs }
                val first = ordered.first()
                val finishRow = ordered.lastOrNull { it.action == "finish" || it.step < 0 }
                val stepsOnly = ordered.filter { it.step >= 0 && it.action != "start" && it.action != "finish" }
                val goal = ordered.firstOrNull { it.goal.isNotBlank() }?.goal ?: "Task #$taskId"
                val status = finishRow?.status ?: ordered.lastOrNull()?.status ?: "RUNNING"
                val summary = finishRow?.result ?: stepsOnly.lastOrNull()?.result ?: "In progress"
                TaskSessionUi(
                    taskId = taskId,
                    goal = goal,
                    status = status,
                    summary = summary,
                    startedAtMs = first.timestampMs,
                    steps = stepsOnly,
                )
            }
            .sortedByDescending { it.startedAtMs }
    }

    private fun buildDynamicSuggestions(sessions: List<TaskSessionUi>): List<String> {
        val fromHistory = sessions
            .asSequence()
            .filter { !it.goal.startsWith("VIP Notification", ignoreCase = true) }
            .map { it.goal.trim() }
            .filter { it.length >= 6 }
            .distinctBy { it.lowercase() }
            .take(3)
            .toList()

        if (fromHistory.size >= 3) return fromHistory

        val combined = fromHistory.toMutableList()
        for (fallback in DEFAULT_SUGGESTIONS) {
            if (combined.size >= 3) break
            if (combined.none { it.equals(fallback, ignoreCase = true) }) {
                combined += fallback
            }
        }
        return combined
    }

    companion object {
        private val DEFAULT_SUGGESTIONS = listOf(
            "Check rasgulla prices & delivery times on Zomato",
            "Find my latest train tickets PDF and share to WhatsApp",
            "Open Wi-Fi settings to switch networks",
        )
    }
}
