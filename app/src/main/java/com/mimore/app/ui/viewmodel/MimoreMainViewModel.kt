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
import com.mimore.app.brain.MacroCache
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.RunTelemetryCollector
import com.mimore.app.brain.RunTelemetrySummary
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.auth.AuthState
import com.mimore.app.data.auth.AvatarImageCache
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.auth.UserSession
import com.mimore.app.data.db.DeskBookmarkEntity
import com.mimore.app.data.db.DeskMessageEntity
import com.mimore.app.data.db.DeskTabEntity
import com.mimore.app.data.db.DeskTaskEntity
import com.mimore.app.data.db.DeskThreadEntity
import com.mimore.app.data.db.LibraryDao
import com.mimore.app.desk.DeskBrowserController
import com.mimore.app.desk.DeskChatEngine
import com.mimore.app.desk.DeskCommandMatcher
import com.mimore.app.desk.DeskForegroundService
import com.mimore.app.desk.DeskLiveFrame
import com.mimore.app.desk.DeskRepository
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.desk.DeskStepRecord
import com.mimore.app.desk.DeskTaskStatus
import com.mimore.app.desk.DeskTaskType
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskVisitedTab
import com.mimore.app.desk.DeskWatchWorker
import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.estimatedSizeBytes
import com.mimore.app.data.usage.MemoryStorageStats
import com.mimore.app.data.db.MemorySource
import com.mimore.app.data.db.RoomTaskLogSink
import com.mimore.app.data.db.TaskLogDao
import com.mimore.app.web.BrowserSheetState
import com.mimore.app.web.ExecutionLane
import com.mimore.app.web.InternalBrowserAgent
import com.mimore.app.web.LocalIntentRouter
import com.mimore.app.web.MimoreWebClient
import com.mimore.app.web.WebAnswerResponse
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.data.db.VipRuleDao
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.data.usage.LimitReason
import com.mimore.app.data.usage.ReservationOutcome
import com.mimore.app.data.usage.UsageManager
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.theme.ThemeMode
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class UsageLimitNotice(
    val reason: LimitReason,
    val message: String,
    val nextEligibleAtMs: Long?,
    val resetAtMs: Long,
)

data class AuthUiState(
    val loading: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null,
    val waitlistLoading: Boolean = false,
    val waitlistError: String? = null,
    val waitlistMessage: String? = null,
    val profileSaving: Boolean = false,
    val profileMessage: String? = null,
    val profileError: String? = null,
)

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

@OptIn(ExperimentalCoroutinesApi::class)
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
    private val authClient: NeonAuthClient,
    private val sessionManager: SessionManager,
    val avatarImageCache: AvatarImageCache,
    private val usageManager: UsageManager,
    private val macroCache: MacroCache,
    private val runTelemetryCollector: RunTelemetryCollector,
    private val webClient: MimoreWebClient,
    val internalBrowserAgent: InternalBrowserAgent,
    private val taskLogSink: RoomTaskLogSink,
    private val deskRepository: DeskRepository,
    val deskBrowserController: DeskBrowserController,
    val deskChatEngine: DeskChatEngine,
    val museApiClient: com.mimore.app.muse.MuseApiClient,
) : ViewModel() {

    val sessionState: StateFlow<AuthState> = sessionManager.authState
    val currentUser: StateFlow<UserSession?> = sessionManager.authState
        .map { (it as? AuthState.SignedIn)?.user }
        .stateIn(viewModelScope, SharingStarted.Eagerly, sessionManager.currentUser)

    val agentState: StateFlow<AgentRuntimeState> = orchestrator.state
    val preferences: StateFlow<AppPreferencesState> = securePreferences.configFlow
    val activePackage: StateFlow<String> = accessibilityBridge.activePackage

    val vipRules: StateFlow<List<VipRuleEntity>> = sessionManager.activeUidFlow
        .flatMapLatest { uid -> if (uid.isBlank()) flowOf(emptyList()) else vipRuleDao.observeAll(uid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val libraryItems: StateFlow<List<LibraryItemEntity>> = sessionManager.activeUidFlow
        .flatMapLatest { uid -> if (uid.isBlank()) flowOf(emptyList()) else libraryDao.observeAll(uid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val memories: StateFlow<List<MemoryRecordEntity>> = memoryStore.observeManageable()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val pendingMemoryApprovals: StateFlow<List<MemoryRecordEntity>> = memoryStore.observePendingApprovals()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val taskSessions: StateFlow<List<TaskSessionUi>> = sessionManager.activeUidFlow
        .flatMapLatest { uid -> if (uid.isBlank()) flowOf(emptyList()) else taskLogDao.observeRecentLogs(uid) }
        .map { logs -> groupLogsIntoSessions(logs) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Deduplicated presentation slice for Command screen (full history remains in taskSessions).
    val recentUniqueSessions: StateFlow<List<TaskSessionUi>> = taskSessions
        .map { sessions -> deduplicateSessions(sessions) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dynamicSuggestions: StateFlow<List<String>> = recentUniqueSessions
        .map { sessions -> buildDynamicSuggestions(sessions) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DEFAULT_SUGGESTIONS)

    val voiceEnrollment: StateFlow<EnrollmentUiState> = voiceEnrollmentController.state
    val voicePacksStatus: StateFlow<VoicePacksStatus> = voiceModelManager.status
    val wakeGuardStatus: StateFlow<WakeGuardSnapshot> = wakeGuardMonitor.guardState
    val voiceTelemetry: StateFlow<VoiceTelemetrySnapshot> = voiceTelemetryTracker.snapshot
    val previewingVoiceProfile: StateFlow<VoiceProfile?> = voiceOutputEngine.previewingProfile

    val usageLoading: StateFlow<Boolean> = usageManager.usageLoading

    val usageSnapshot: StateFlow<UsageSnapshot> = usageManager.serverSnapshot
        .map { snap -> snap ?: UsageSnapshot(syncedWithServer = false) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UsageSnapshot(syncedWithServer = false))

    val memoryStorage: StateFlow<MemoryStorageStats> = combine(
        memories,
        usageSnapshot,
    ) { list, usage ->
        val isPro = usage.plan.equals("pro", ignoreCase = true)
        val limitBytes = UsagePolicy.limitsForPlan(usage.plan).memoryLimitBytes
        val usedBytes = list.sumOf { it.estimatedSizeBytes() }
        MemoryStorageStats(
            usedBytes = usedBytes,
            limitBytes = limitBytes,
            itemCount = list.size,
            isPro = isPro,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryStorageStats())

    private val _usageLimitNotice = MutableStateFlow<UsageLimitNotice?>(null)
    val usageLimitNotice: StateFlow<UsageLimitNotice?> = _usageLimitNotice.asStateFlow()

    private val _authUiState = MutableStateFlow(AuthUiState())
    val authUiState: StateFlow<AuthUiState> = _authUiState.asStateFlow()

    private val _permissions = MutableStateFlow(permissionChecker.snapshot())
    val permissions: StateFlow<MimorePermissionsSnapshot> = _permissions.asStateFlow()

    val oemRestrictedHint: OemRestrictedHint = permissionChecker.oemRestrictedHint()

    private val _showAccessibilityDisclosure = MutableStateFlow(false)
    val showAccessibilityDisclosure: StateFlow<Boolean> = _showAccessibilityDisclosure.asStateFlow()

    private val _goalInput = MutableStateFlow("")
    val goalInput: StateFlow<String> = _goalInput.asStateFlow()

    private val _backendHealth = MutableStateFlow<BackendHealthUi>(BackendHealthUi.Idle)
    val backendHealth: StateFlow<BackendHealthUi> = _backendHealth.asStateFlow()

    val recentRunTelemetry: StateFlow<List<RunTelemetrySummary>> = runTelemetryCollector.recentRuns

    private val _forcedPerceptionMode = MutableStateFlow(runTelemetryCollector.forcedPerceptionModeOverride)
    val forcedPerceptionMode: StateFlow<String?> = _forcedPerceptionMode.asStateFlow()

    private val _liveWebAnswer = MutableStateFlow<WebAnswerResponse?>(null)
    val liveWebAnswer: StateFlow<WebAnswerResponse?> = _liveWebAnswer.asStateFlow()

    private val _liveWebLoading = MutableStateFlow(false)
    val liveWebLoading: StateFlow<Boolean> = _liveWebLoading.asStateFlow()

    val browserState: StateFlow<BrowserSheetState> = internalBrowserAgent.state

    val deskTabs: StateFlow<List<DeskTabEntity>> = deskRepository.tabsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val deskBookmarks: StateFlow<List<DeskBookmarkEntity>> = deskRepository.bookmarksFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val deskTasks: StateFlow<List<DeskTaskEntity>> = deskRepository.tasksFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val deskThreads: StateFlow<List<DeskThreadEntity>> = deskRepository.threadsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val activeDeskThreadId: StateFlow<Long?> = deskChatEngine.activeThreadId
    val deskTurnRunning: StateFlow<Boolean> = deskChatEngine.isTurnRunning
    val deskActiveTurnStartedAtMs: StateFlow<Long> = deskChatEngine.activeTurnStartedAtMs
    val deskTaskMode: StateFlow<com.mimore.app.desk.DeskTaskMode> = deskChatEngine.taskMode
    val deskLiveFrames: StateFlow<Map<Long, DeskLiveFrame>> = deskChatEngine.liveFrames
    val deskLiveSessions: StateFlow<Map<Long, com.mimore.app.desk.DeskLiveSession>> = deskChatEngine.liveSessions
    val deskActiveControlSession: StateFlow<Pair<Long, com.mimore.app.desk.DeskLiveSession>?> = deskChatEngine.activeControlSession
    val deskActiveChallenges: StateFlow<Map<Long, com.mimore.app.desk.DeskChallengeNotice>> = deskChatEngine.activeChallenges
    val deskActiveApprovals: StateFlow<Map<Long, com.mimore.app.muse.DeskApprovalCard>> = deskChatEngine.activeApprovals

    private val _connectors = MutableStateFlow<List<com.mimore.app.muse.ConnectorInfo>>(emptyList())
    val connectors: StateFlow<List<com.mimore.app.muse.ConnectorInfo>> = _connectors.asStateFlow()

    private val _connectorsLoading = MutableStateFlow(false)
    val connectorsLoading: StateFlow<Boolean> = _connectorsLoading.asStateFlow()

    private val _browserProfile = MutableStateFlow(com.mimore.app.muse.BrowserProfileStatus())
    val browserProfile: StateFlow<com.mimore.app.muse.BrowserProfileStatus> = _browserProfile.asStateFlow()

    private val _monitors = MutableStateFlow<List<com.mimore.app.muse.MonitorItem>>(emptyList())
    val monitors: StateFlow<List<com.mimore.app.muse.MonitorItem>> = _monitors.asStateFlow()
    val deskMessageFrames: StateFlow<Map<Long, List<DeskLiveFrame>>> = deskChatEngine.messageFrames
    val deskTabThumbnails: StateFlow<Map<String, String>> = deskChatEngine.tabThumbnails
    val deskVisitedTabs: StateFlow<List<DeskVisitedTab>> = deskChatEngine.activeThreadTabs
    val deskMessages: StateFlow<List<DeskMessageEntity>> = activeDeskThreadId
        .flatMapLatest { threadId ->
            if (threadId == null || threadId <= 0L) flowOf(emptyList())
            else deskRepository.observeMessages(threadId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val deskActiveTabId: StateFlow<Long?> = deskRepository.activeTabId

    private val _pendingDeskOpenUrl = MutableStateFlow<String?>(null)
    val pendingDeskOpenUrl: StateFlow<String?> = _pendingDeskOpenUrl.asStateFlow()

    private val _pendingDeskOpen = MutableStateFlow(false)
    val pendingDeskOpen: StateFlow<Boolean> = _pendingDeskOpen.asStateFlow()

    init {
        sessionManager.registerClearStateHook {
            _goalInput.value = ""
            _usageLimitNotice.value = null
            _liveWebAnswer.value = null
            _liveWebLoading.value = false
            _pendingDeskOpenUrl.value = null
            _pendingDeskOpen.value = false
            internalBrowserAgent.closeSheet()
            internalBrowserAgent.clearSessionCookies()
            lastGoalSubmitKey = ""
            lastGoalSubmitMs = 0L
            _authUiState.value = AuthUiState()
        }
        if (securePreferences.currentConfig().hasBackendUrl) {
            checkBackendHealth()
        }
        viewModelScope.launch {
            sessionManager.lastSignOutReason.collectLatest { reason ->
                if (!reason.isNullOrBlank()) {
                    _authUiState.value = AuthUiState(infoMessage = reason)
                }
            }
        }
        viewModelScope.launch {
            sessionManager.activeUidFlow.collectLatest { uid ->
                if (uid.isBlank()) {
                    usageManager.resetInMemory()
                    return@collectLatest
                }
                usageManager.onActiveAccountChanged(uid)
                val userScope = sessionManager.userScope
                userScope.launch {
                    if (vipRuleDao.count(uid) == 0) {
                        vipRuleDao.insert(
                            VipRuleEntity(
                                ownerUid = uid,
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
                userScope.launch {
                    authClient.fetchAccountProfile(requestUid = uid)
                }
                userScope.launch {
                    usageManager.refreshFromServer()
                }
                userScope.launch {
                    authClient.fetchProWaitlistStatus(requestUid = uid)
                }
            }
        }
        observeTaskOutcomesForUsage()
    }

    private fun observeTaskOutcomesForUsage() {
        var lastRecordedSteps = -1
        var lastRecordedStatus = ""
        viewModelScope.launch {
            agentState.collect { st ->
                when (st) {
                    is AgentRuntimeState.Running -> {
                        if (st.step != lastRecordedSteps || lastRecordedStatus != "running") {
                            lastRecordedSteps = st.step
                            lastRecordedStatus = "running"
                            usageManager.recordActiveTaskOutcome("running", st.step)
                        }
                    }
                    is AgentRuntimeState.Completed -> {
                        lastRecordedStatus = "completed"
                        usageManager.recordActiveTaskOutcome("completed", lastRecordedSteps.coerceAtLeast(1))
                        lastRecordedSteps = -1
                    }
                    is AgentRuntimeState.Failed -> {
                        lastRecordedStatus = "failed"
                        usageManager.recordActiveTaskOutcome("failed", lastRecordedSteps.coerceAtLeast(0))
                        lastRecordedSteps = -1
                    }
                    is AgentRuntimeState.Cancelled -> {
                        lastRecordedStatus = "cancelled"
                        usageManager.recordActiveTaskOutcome("cancelled", lastRecordedSteps.coerceAtLeast(0))
                        lastRecordedSteps = -1
                    }
                    else -> Unit
                }
            }
        }
    }

    fun setMainActivityResumed(resumed: Boolean) {
        accessibilityBridge.isMainActivityResumed = resumed
    }

    fun refreshPermissions() {
        _permissions.value = permissionChecker.snapshot()
        voiceEnrollmentController.refreshInitialState()
        MimoreWakeWordService.syncWithPreferences(context, securePreferences.currentConfig().wakeWordMode)
    }

    fun updateGoalInput(value: String) {
        _goalInput.value = value
    }

    @Volatile
    private var lastGoalSubmitKey: String = ""
    @Volatile
    private var lastGoalSubmitMs: Long = 0L

    fun runGoal(customGoal: String? = null) {
        if (!sessionManager.isSignedIn) {
            _authUiState.value = AuthUiState(errorMessage = "Please sign in to run tasks.")
            return
        }
        val goal = (customGoal ?: _goalInput.value).trim()
        if (goal.isEmpty()) return
        val now = System.currentTimeMillis()
        // Duplicate-tap protection within a short debounce window.
        val submitKey = goal.lowercase()
        if (submitKey == lastGoalSubmitKey && now - lastGoalSubmitMs < 2_500L) {
            return
        }
        lastGoalSubmitKey = submitKey
        lastGoalSubmitMs = now

        // Clear input field immediately on submit so the composer resets cleanly;
        // the submitted query remains visible in the result card header and Recent list.
        _goalInput.value = ""

        // Seamless Command -> Desk handoff for "open Desk", page watches, and background web research.
        DeskCommandMatcher.match(goal)?.let { deskMatch ->
            if (deskMatch.type == null) {
                _pendingDeskOpen.value = true
            } else {
                deskChatEngine.startFreshThread()
                deskChatEngine.sendUserPrompt(deskMatch.goal)
                _pendingDeskOpen.value = true
            }
            return
        }

        // Three-lane intent router: LIVE_INFO and INTERNAL_BROWSER bypass AccessibilityService completely.
        val route = LocalIntentRouter.classify(goal)
        if (route.lane == ExecutionLane.LIVE_INFO) {
            val requestUid = sessionManager.currentUid ?: return
            _liveWebLoading.value = true
            _liveWebAnswer.value = null
            sessionManager.userScope.launch {
                val reservation = usageManager.reserveTaskSlot(goal = goal, maxSteps = 1)
                if (reservation is ReservationOutcome.Blocked) {
                    if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
                    _liveWebLoading.value = false
                    _usageLimitNotice.value = UsageLimitNotice(
                        reason = reservation.reason,
                        message = reservation.message,
                        nextEligibleAtMs = reservation.nextEligibleAtMs,
                        resetAtMs = reservation.resetAtMs,
                    )
                    lastGoalSubmitKey = ""
                    return@launch
                }
                _usageLimitNotice.value = null
                val taskId = taskLogSink.startTask(goal)
                val res = webClient.fetchWebAnswer(
                    query = goal,
                    cityHint = route.weatherCity,
                    forceWeather = route.isWeather,
                )
                if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
                _liveWebLoading.value = false
                res.fold(
                    onSuccess = { ans ->
                        _liveWebAnswer.value = ans
                        val isBillable = ans.billable && ans.providerUsed != "fallback_link" && ans.providerUsed != "needs_city"
                        taskLogSink.finishTask(taskId, if (isBillable) "COMPLETED" else "FAILED", ans.summary)
                        usageManager.recordActiveTaskOutcome(if (isBillable) "completed" else "failed", if (isBillable) 1 else 0)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Unable to fetch live answer right now."
                        _liveWebAnswer.value = WebAnswerResponse(
                            lane = "LIVE_INFO",
                            cardType = "web_answer",
                            summary = msg,
                            searchUrl = route.targetUrl,
                            query = goal,
                        )
                        taskLogSink.finishTask(taskId, "FAILED", msg)
                        usageManager.recordActiveTaskOutcome("failed", 0)
                    },
                )
            }
            return
        }

        if (route.lane == ExecutionLane.INTERNAL_BROWSER) {
            val requestUid = sessionManager.currentUid ?: return
            _liveWebAnswer.value = null
            sessionManager.userScope.launch {
                val reservation = usageManager.reserveTaskSlot(goal = goal, maxSteps = 10)
                if (reservation is ReservationOutcome.Blocked) {
                    if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
                    _usageLimitNotice.value = UsageLimitNotice(
                        reason = reservation.reason,
                        message = reservation.message,
                        nextEligibleAtMs = reservation.nextEligibleAtMs,
                        resetAtMs = reservation.resetAtMs,
                    )
                    lastGoalSubmitKey = ""
                    return@launch
                }
                val allowed = reservation as? ReservationOutcome.Allowed ?: return@launch
                _usageLimitNotice.value = null
                internalBrowserAgent.runBrowserGoal(
                    goal = goal,
                    startUrl = route.targetUrl,
                    maxSteps = allowed.maxSteps.coerceAtMost(10),
                    onComplete = {
                        sessionManager.userScope.launch {
                            usageManager.recordActiveTaskOutcome("completed", 1)
                        }
                    },
                )
            }
            return
        }

        val requestUid = sessionManager.currentUid ?: return
        sessionManager.userScope.launch {
            val maxSteps = securePreferences.currentConfig().maxStepsCap.coerceIn(5, usageSnapshot.value.maxStepsPerTask)
            // Strictly server-authoritative atomic reservation before executing any task.
            when (val outcome = usageManager.reserveTaskSlot(goal = goal, maxSteps = maxSteps)) {
                is ReservationOutcome.Blocked -> {
                    if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
                    _usageLimitNotice.value = UsageLimitNotice(
                        reason = outcome.reason,
                        message = outcome.message,
                        nextEligibleAtMs = outcome.nextEligibleAtMs,
                        resetAtMs = outcome.resetAtMs,
                    )
                    lastGoalSubmitKey = ""
                }
                is ReservationOutcome.Allowed -> {
                    if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
                    _usageLimitNotice.value = null
                    MimoreAgentForegroundService.startGoal(context, goal, maxSteps = outcome.maxSteps)
                }
            }
        }
    }

    fun dismissUsageLimitNotice() {
        _usageLimitNotice.value = null
    }

    fun dismissLiveWebAnswer() {
        _liveWebAnswer.value = null
        _liveWebLoading.value = false
    }

    fun openUrlInBrowser(url: String) {
        if (url.isBlank()) return
        internalBrowserAgent.openUrlManually(url)
    }

    fun stopBrowserAgent() {
        internalBrowserAgent.stopAgentOnly()
    }

    fun closeBrowserSheet() {
        internalBrowserAgent.closeSheet()
    }

    fun refreshUsage() {
        val uid = sessionManager.currentUid ?: return
        sessionManager.userScope.launch {
            if (sessionManager.isCurrentRequestUid(uid)) usageManager.refreshFromServer()
        }
    }

    fun clearAuthMessages() {
        sessionManager.clearLastSignOutReason()
        _authUiState.value = _authUiState.value.copy(
            errorMessage = null,
            infoMessage = null,
            profileMessage = null,
            profileError = null,
            waitlistError = null,
            waitlistMessage = null,
        )
    }

    fun signInWithEmail(email: String, password: String, onSuccess: () -> Unit = {}) {
        if (_authUiState.value.loading || sessionManager.authInProgress.value) return
        viewModelScope.launch {
            _authUiState.value = _authUiState.value.copy(loading = true, errorMessage = null, infoMessage = null)
            val res = authClient.signInWithEmail(email, password)
            res.fold(
                onSuccess = { profile ->
                    _usageLimitNotice.value = null
                    lastGoalSubmitKey = ""
                    lastGoalSubmitMs = 0L
                    usageManager.onActiveAccountChanged(profile.id)
                    _authUiState.value = _authUiState.value.copy(loading = false, infoMessage = "Signed in.")
                    onSuccess()
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        loading = false,
                        errorMessage = err.message ?: "Unable to sign in.",
                    )
                },
            )
        }
    }

    fun signUpWithEmail(email: String, password: String, displayName: String, onSuccess: () -> Unit = {}) {
        if (_authUiState.value.loading || sessionManager.authInProgress.value) return
        viewModelScope.launch {
            _authUiState.value = _authUiState.value.copy(loading = true, errorMessage = null, infoMessage = null)
            val res = authClient.signUpWithEmail(email, password, displayName)
            res.fold(
                onSuccess = { user ->
                    if (user != null) {
                        _usageLimitNotice.value = null
                        lastGoalSubmitKey = ""
                        lastGoalSubmitMs = 0L
                        usageManager.onActiveAccountChanged(user.id)
                        _authUiState.value = _authUiState.value.copy(loading = false, infoMessage = "Account created.")
                        onSuccess()
                    } else {
                        _authUiState.value = _authUiState.value.copy(
                            loading = false,
                            infoMessage = "Check your email to confirm your account, then sign in.",
                        )
                    }
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        loading = false,
                        errorMessage = err.message ?: "Unable to create account.",
                    )
                },
            )
        }
    }

    fun sendPasswordRecovery(email: String) {
        viewModelScope.launch {
            _authUiState.value = _authUiState.value.copy(loading = true, errorMessage = null, infoMessage = null)
            val res = authClient.sendPasswordRecovery(email)
            res.fold(
                onSuccess = {
                    _authUiState.value = _authUiState.value.copy(
                        loading = false,
                        infoMessage = "Password reset link sent to $email.",
                    )
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        loading = false,
                        errorMessage = err.message ?: "Could not send reset email.",
                    )
                },
            )
        }
    }

    fun handleOAuthCallback(uri: Uri, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _authUiState.value = _authUiState.value.copy(loading = true, errorMessage = null, infoMessage = null)
            val res = authClient.handleOAuthCallback(uri)
            res.fold(
                onSuccess = {
                    _authUiState.value = _authUiState.value.copy(loading = false, infoMessage = "Signed in with Google.")
                    authClient.fetchAccountProfile()
                    usageManager.refreshFromServer()
                    authClient.fetchProWaitlistStatus()
                    onSuccess()
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        loading = false,
                        errorMessage = err.message ?: "Google sign-in could not be completed.",
                    )
                },
            )
        }
    }

    fun updateProfileDetails(
        displayName: String,
        username: String,
        onDone: () -> Unit = {},
    ) {
        val requestUid = sessionManager.currentUid ?: return
        sessionManager.userScope.launch {
            _authUiState.value = _authUiState.value.copy(profileSaving = true, profileError = null, profileMessage = null)
            val res = authClient.updateProfile(
                displayName = displayName,
                username = username,
                hasAvatarUpdate = false,
                themePreference = securePreferences.currentConfig().themeMode.wireValue,
                notificationsEnabled = securePreferences.currentConfig().notificationsEnabled,
            )
            if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
            res.fold(
                onSuccess = {
                    _authUiState.value = _authUiState.value.copy(
                        profileSaving = false,
                        profileMessage = "Profile saved and synced.",
                    )
                    onDone()
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        profileSaving = false,
                        profileError = err.message ?: "Could not sync profile changes.",
                    )
                },
            )
        }
    }

    fun updateProfilePhoto(uri: Uri) {
        val requestUid = sessionManager.currentUid ?: return
        sessionManager.userScope.launch {
            _authUiState.value = _authUiState.value.copy(profileSaving = true, profileError = null, profileMessage = null)
            val uploadedRes = authClient.uploadAvatar(uri)
            if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
            val finalUri = uploadedRes.getOrElse { if (uri == Uri.EMPTY) "" else uri.toString() }
            authClient.updateProfile(
                avatarUrl = finalUri,
                hasAvatarUpdate = true,
            )
            if (!sessionManager.isCurrentRequestUid(requestUid)) return@launch
            _authUiState.value = _authUiState.value.copy(
                profileSaving = false,
                profileMessage = if (finalUri.isBlank()) "Profile photo removed." else "Profile photo updated.",
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        securePreferences.updateConfig { it.copy(themeMode = mode) }
        if (sessionManager.isSignedIn) {
            sessionManager.userScope.launch {
                authClient.updateProfile(themePreference = mode.wireValue, hasAvatarUpdate = false)
            }
        }
    }

    fun signOut(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            sessionManager.signOut()
            _authUiState.value = AuthUiState(infoMessage = "Signed out.")
            onDone()
        }
    }

    fun deleteAccount(onDone: () -> Unit = {}) {
        val deletedUid = sessionManager.currentUid ?: return
        viewModelScope.launch {
            _authUiState.value = _authUiState.value.copy(loading = true, errorMessage = null)
            val res = authClient.deleteAccount()
            res.fold(
                onSuccess = {
                    taskLogDao.clearAll(deletedUid)
                    libraryDao.clearAll(deletedUid)
                    deskRepository.clearAllForDeletedAccount(deletedUid)
                    vipRuleDao.getAllEnabled(deletedUid).forEach { vipRuleDao.deleteById(deletedUid, it.id) }
                    _authUiState.value = AuthUiState(infoMessage = "Account deleted.")
                    onDone()
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        loading = false,
                        errorMessage = err.message ?: "Account deletion failed on server.",
                    )
                },
            )
        }
    }

    fun refreshProWaitlistStatus() {
        val uid = sessionManager.currentUid ?: return
        sessionManager.userScope.launch { authClient.fetchProWaitlistStatus(requestUid = uid) }
    }

    fun joinProWaitlist() {
        val uid = sessionManager.currentUid ?: return
        val name = sessionManager.currentUser?.effectiveDisplayName.orEmpty()
        sessionManager.userScope.launch {
            _authUiState.value = _authUiState.value.copy(
                waitlistLoading = true,
                waitlistError = null,
                waitlistMessage = null,
            )
            val res = authClient.joinProWaitlist(name)
            if (!sessionManager.isCurrentRequestUid(uid)) return@launch
            res.fold(
                onSuccess = { result ->
                    _authUiState.value = _authUiState.value.copy(
                        waitlistLoading = false,
                        waitlistMessage = result.message.ifBlank { "You're on the Mimore Pro Early Access waitlist." },
                    )
                },
                onFailure = { err ->
                    _authUiState.value = _authUiState.value.copy(
                        waitlistLoading = false,
                        waitlistError = err.message ?: "Unable to join waitlist right now.",
                    )
                },
            )
        }
    }

    fun dismissProBanner() {
        securePreferences.updateConfig { it.copy(proBannerDismissed = true) }
    }

    fun completeAppOnboardingFull() {
        securePreferences.updateConfig { it.copy(appOnboardingCompleted = true) }
        if (authClient.isSignedIn) {
            viewModelScope.launch {
                val cfg = securePreferences.currentConfig()
                authClient.updateProfile(
                    displayName = cfg.profileDisplayName.takeIf { it.isNotBlank() },
                    username = cfg.profileUsername.takeIf { it.isNotBlank() },
                    themePreference = cfg.themeMode.wireValue,
                    notificationsEnabled = cfg.notificationsEnabled,
                    onboardingCompleted = true,
                )
            }
        }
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
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch {
            val content = cards.joinToString("\n") { card ->
                listOf(card.title, card.subtitle, card.meta)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            }
            libraryDao.insert(
                LibraryItemEntity(
                    ownerUid = ownerUid,
                    title = goal.take(60).ifBlank { cards.first().title },
                    content = content,
                    category = com.mimore.app.data.db.RoomLibrarySink.inferCategory(goal, content),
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
        val ownerUid = sessionManager.currentUid ?: return
        if (item.ownerUid != ownerUid) return
        viewModelScope.launch {
            libraryDao.update(item.copy(pinned = !item.pinned))
        }
    }

    fun addManualLibraryNote(title: String, content: String) {
        if (title.isBlank() || content.isBlank()) return
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch {
            libraryDao.insert(
                LibraryItemEntity(
                    ownerUid = ownerUid,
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
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch { libraryDao.deleteById(ownerUid, id) }
    }

    fun clearLibrary() {
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch { libraryDao.clearAll(ownerUid) }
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
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch {
            vipRuleDao.insert(
                VipRuleEntity(
                    ownerUid = ownerUid,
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
        val ownerUid = sessionManager.currentUid ?: return
        if (rule.ownerUid != ownerUid) return
        viewModelScope.launch {
            vipRuleDao.update(rule.copy(enabled = !rule.enabled))
        }
    }

    fun toggleVipAutoSend(rule: VipRuleEntity) {
        val ownerUid = sessionManager.currentUid ?: return
        if (rule.ownerUid != ownerUid) return
        viewModelScope.launch {
            vipRuleDao.update(rule.copy(autoSendWhenUnlocked = !rule.autoSendWhenUnlocked))
        }
    }

    fun deleteVipRule(id: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch { vipRuleDao.deleteById(ownerUid, id) }
    }

    fun clearLogs() {
        val ownerUid = sessionManager.currentUid ?: return
        viewModelScope.launch { taskLogDao.clearAll(ownerUid) }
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
        completeAppOnboardingFull()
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
            .distinctBy { normalizeTaskCommandKey(it) }
            .take(3)
            .toList()

        if (fromHistory.size >= 3) return fromHistory

        val combined = fromHistory.toMutableList()
        for (fallback in DEFAULT_SUGGESTIONS) {
            if (combined.size >= 3) break
            if (combined.none { normalizeTaskCommandKey(it) == normalizeTaskCommandKey(fallback) }) {
                combined += fallback
            }
        }
        return combined
    }

    fun setForcedPerceptionMode(mode: String?) {
        val normalized = when (mode?.uppercase()) {
            "XML_ONLY", "SOM_VISION" -> mode.uppercase()
            else -> null
        }
        runTelemetryCollector.forcedPerceptionModeOverride = normalized
        _forcedPerceptionMode.value = normalized
    }

    fun clearTelemetryRuns() {
        runTelemetryCollector.clear()
    }

    fun clearCachedShortcuts(onDone: (String) -> Unit = {}) {
        viewModelScope.launch {
            val count = runCatching { macroCache.count() }.getOrDefault(0)
            runCatching { macroCache.clearAll() }
            onDone(if (count > 0) "Cleared $count cached shortcut${if (count == 1) "" else "s"}." else "No cached shortcuts to clear.")
        }
    }

    fun consumePendingDeskOpen() {
        _pendingDeskOpen.value = false
    }

    fun openDeskThread(threadId: Long) {
        deskChatEngine.selectThread(threadId)
    }

    fun startNewDeskChat() {
        deskChatEngine.startFreshThread()
    }

    fun setDeskTaskMode(mode: com.mimore.app.desk.DeskTaskMode) {
        deskChatEngine.setTaskMode(mode)
    }

    fun sendDeskPrompt(
        prompt: String,
        seedUrl: String? = null,
        images: List<com.mimore.app.desk.DeskAttachedImageWire> = emptyList(),
    ) {
        deskChatEngine.sendUserPrompt(prompt, seedUrl, images = images)
    }

    fun regenerateDeskMessage(messageId: Long, forceMode: com.mimore.app.desk.DeskTaskMode? = null) {
        deskChatEngine.regenerateAssistantMessage(messageId, forceMode)
    }

    fun editAndResendDeskMessage(
        messageId: Long,
        newPrompt: String,
        images: List<com.mimore.app.desk.DeskAttachedImageWire> = emptyList(),
    ) {
        deskChatEngine.editAndResendUserMessage(messageId, newPrompt, images)
    }

    fun decodeDeskFollowUps(raw: String): List<String> = deskRepository.decodeFollowUps(raw)

    fun decodeDeskAttachedImages(raw: String): List<com.mimore.app.desk.DeskAttachedImageWire> =
        deskRepository.decodeAttachedImages(raw)

    fun stopDeskTurn() {
        deskChatEngine.stopActiveTurn()
    }

    fun takeControlDeskSession(messageId: Long) {
        deskChatEngine.pauseSessionForControl(messageId)
    }

    fun resumeDeskSessionFromControl(messageId: Long) {
        deskChatEngine.resumeSessionFromControl(messageId)
    }

    fun onDeskScreenDisposed() {
        deskChatEngine.onDeskScreenDisposed()
    }

    fun decideDeskApproval(messageId: Long, approvalId: String, decision: String) {
        deskChatEngine.decideApproval(messageId, approvalId, decision)
    }

    fun submitDeskReport(threadId: String, messageId: String, reason: String, note: String, excerpt: String) {
        viewModelScope.launch {
            museApiClient.submitReport(threadId, messageId, reason, note, excerpt)
        }
    }

    fun sendDeskLocalOrCloudPrompt(
        prompt: String,
        seedUrl: String?,
        images: List<com.mimore.app.desk.DeskAttachedImageWire>,
    ) {
        if (images.isEmpty() && seedUrl.isNullOrBlank()) {
            val local = com.mimore.app.desk.LocalIntentRouter.tryHandle(context, prompt)
            if (local != null) {
                deskChatEngine.recordLocalIntentTurn(prompt, local.replyText)
                return
            }
        }
        sendDeskPrompt(prompt, seedUrl, images)
    }

    fun syncFcmToken() {
        com.mimore.app.fcm.MimoreMessagingService.syncCurrentToken(museApiClient)
    }

    fun refreshConnectors() {
        viewModelScope.launch {
            _connectorsLoading.value = true
            museApiClient.listConnectors().onSuccess { _connectors.value = it }
            museApiClient.getBrowserProfile().onSuccess { _browserProfile.value = it }
            _connectorsLoading.value = false
        }
    }

    fun refreshBrowserProfile() {
        viewModelScope.launch {
            museApiClient.getBrowserProfile().onSuccess { _browserProfile.value = it }
        }
    }

    fun updateBrowserProfile(status: com.mimore.app.muse.BrowserProfileStatus) {
        _browserProfile.value = status
    }

    fun resetBrowserProfile() {
        viewModelScope.launch {
            museApiClient.deleteBrowserProfile().onSuccess {
                _browserProfile.value = com.mimore.app.muse.BrowserProfileStatus()
            }
        }
    }

    fun releaseBrowserProfileSession(sessionId: String) {
        deskChatEngine.releaseActiveLiveSessionAsync(sessionId)
    }

    fun disconnectConnector(provider: String) {
        viewModelScope.launch {
            museApiClient.disconnectConnector(provider).onSuccess { refreshConnectors() }
        }
    }

    fun refreshMonitors() {
        viewModelScope.launch {
            museApiClient.listMonitors().onSuccess { _monitors.value = it }
        }
    }

    fun createMonitor(title: String, prompt: String, frequency: String = "daily") {
        viewModelScope.launch {
            museApiClient.createMonitor(title, prompt, frequency).onSuccess { refreshMonitors() }
        }
    }

    fun toggleMonitor(monitorId: String, isActive: Boolean) {
        viewModelScope.launch {
            museApiClient.toggleMonitor(monitorId, isActive).onSuccess { refreshMonitors() }
        }
    }

    fun deleteMonitor(monitorId: String) {
        viewModelScope.launch {
            museApiClient.deleteMonitor(monitorId).onSuccess { refreshMonitors() }
        }
    }

    fun openDeskTabById(tabId: Long) {
        deskRepository.selectTab(tabId)
    }

    fun decodeDeskSteps(raw: String): List<DeskStepRecord> = deskRepository.decodeSteps(raw)

    fun consumePendingDeskOpenUrl() {
        _pendingDeskOpenUrl.value = null
    }

    fun requestOpenDeskTab(url: String) {
        _pendingDeskOpenUrl.value = DeskUrlHelper.normalizeUrl(url)
    }

    fun openDeskUrlInPersistentTab(url: String, onReady: () -> Unit = {}) {
        viewModelScope.launch {
            deskRepository.openOrCreateTab(url)
            onReady()
        }
    }

    fun selectDeskTab(tab: DeskTabEntity) {
        deskRepository.selectTab(tab.id)
    }

    fun closeDeskTab(tabId: Long) {
        viewModelScope.launch { deskRepository.closeTab(tabId) }
    }

    fun updateDeskTabMeta(tabId: Long, url: String, title: String) {
        viewModelScope.launch { deskRepository.updateTabMetadata(tabId, url, title) }
    }

    fun toggleDeskBookmark(url: String, title: String, currentlyBookmarked: Boolean) {
        viewModelScope.launch { deskRepository.toggleBookmark(url, title, currentlyBookmarked) }
    }

    fun startDeskTask(
        type: DeskTaskType,
        goal: String,
        targetUrl: String = "",
        condition: String = "",
        intervalMinutes: Int = 60,
    ) {
        val uid = sessionManager.currentUid ?: return
        viewModelScope.launch {
            val task = deskRepository.createTask(
                type = type,
                goal = goal,
                targetUrl = targetUrl,
                condition = condition,
                intervalMinutes = intervalMinutes,
            ) ?: return@launch
            if (type == DeskTaskType.ONE_SHOT) {
                DeskForegroundService.startTask(context, uid, task.id)
            } else {
                DeskWatchWorker.schedulePeriodic(context, task)
                DeskWatchWorker.checkNow(context, task)
            }
        }
    }

    fun stopDeskTask(task: DeskTaskEntity) {
        viewModelScope.launch {
            if (task.status == DeskTaskStatus.RUNNING.wire) {
                DeskForegroundService.stopAll(context)
            }
            DeskWatchWorker.cancel(context, task.ownerUid, task.id)
            deskRepository.updateTask(task.copy(status = DeskTaskStatus.PAUSED.wire, statusLine = "Stopped"))
        }
    }

    fun togglePauseDeskWatch(task: DeskTaskEntity) {
        viewModelScope.launch {
            val resuming = task.status == DeskTaskStatus.PAUSED.wire
            val updated = task.copy(
                status = if (resuming) DeskTaskStatus.WATCHING.wire else DeskTaskStatus.PAUSED.wire,
                statusLine = if (resuming) "Watching" else "Paused",
            )
            deskRepository.updateTask(updated)
            if (resuming) DeskWatchWorker.schedulePeriodic(context, updated)
            else DeskWatchWorker.cancel(context, task.ownerUid, task.id)
        }
    }

    fun checkDeskWatchNow(task: DeskTaskEntity) {
        DeskWatchWorker.checkNow(context, task)
    }

    fun deleteDeskTask(taskId: Long) {
        viewModelScope.launch { deskRepository.deleteTask(taskId) }
    }

    fun decodeDeskHighlights(raw: String): List<String> = deskRepository.decodeHighlights(raw)
    fun decodeDeskSources(raw: String): List<DeskSourceLink> = deskRepository.decodeSources(raw)

    companion object {
        private val DEFAULT_SUGGESTIONS = listOf(
            "Check rasgulla prices & delivery times on Zomato",
            "Find my latest train tickets PDF and share to WhatsApp",
            "Open Wi-Fi settings to switch networks",
        )

        fun normalizeTaskCommandKey(raw: String): String {
            return raw
                .trim()
                .lowercase(java.util.Locale.ROOT)
                .replace(Regex("\\s+"), " ")
                .trimEnd('.', '!', '?', ',', ';', ':')
        }

        fun deduplicateSessions(sessions: List<TaskSessionUi>): List<TaskSessionUi> {
            return sessions
                .filter { !it.goal.startsWith("VIP Notification", ignoreCase = true) }
                .sortedByDescending { it.startedAtMs }
                .distinctBy { normalizeTaskCommandKey(it.goal) }
        }
    }
}
