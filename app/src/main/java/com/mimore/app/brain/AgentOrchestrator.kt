package com.mimore.app.brain

import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.debug.TraceRecorder
import com.mimore.app.debug.VisualTraceStep
import com.mimore.app.deeplink.DeepLinkRegistry
import com.mimore.app.overlay.AppLabelResolver
import com.mimore.app.reflex.DialogReflex
import com.mimore.app.reflex.OtpHelper
import com.mimore.app.reflex.PackageInstallWaiter
import com.mimore.app.security.LocalSecretVault
import com.mimore.app.intelligence.fastpath.DeterministicFastPathEngine
import com.mimore.app.intelligence.fastpath.FastPathDecision
import com.mimore.app.intelligence.learning.LearningEngine
import com.mimore.app.intelligence.learning.RecordedExecutionTrace
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.memory.TemporaryTaskContext
import com.mimore.app.intelligence.planning.ActionPreconditionGuard
import com.mimore.app.intelligence.planning.TaskGoalContract
import com.mimore.app.intelligence.planning.TaskIntentKind
import com.mimore.app.intelligence.planning.TaskProgressLedger
import com.mimore.app.perception.UiSemanticRole
import com.mimore.app.intelligence.profiling.PipelineProfiler
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.intelligence.verification.ActionVerificationEngine
import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.HardBlockGuard
import com.mimore.app.perception.PerceptionMode
import com.mimore.app.perception.PerceptionModeDecider
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PerceptionUnavailableReason
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.ScrollDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Context-aware Observe -> FastPath/Retrieve -> Plan/Decide -> Check Permission -> Act -> Verify -> Async Learn
 * orchestrator minimizing critical-path latency while preserving semantic intelligence and safety.
 */
@Singleton
class AgentOrchestrator @Inject constructor(
    private val perceptionGateway: ScreenPerceptionGateway,
    private val actionGateway: UiActionGateway,
    private val deviceContextGateway: DeviceContextGateway,
    private val inferenceGateway: InferenceGateway,
    private val piiRedactor: PiiRedactor,
    private val configSource: BackendConfigSource,
    private val tier0Gateway: Tier0Gateway,
    private val hudGateway: HudGateway,
    private val taskLogSink: TaskLogSink,
    private val librarySink: LibrarySink,
    private val intelligenceRetriever: IntelligenceRetriever,
    private val verificationEngine: ActionVerificationEngine,
    private val learningEngine: LearningEngine,
    private val memoryStore: MemoryStore,
    private val fastPathEngine: DeterministicFastPathEngine = DeterministicFastPathEngine(),
    private val profiler: PipelineProfiler? = null,
    private val perceptionModeDecider: PerceptionModeDecider = PerceptionModeDecider(),
    private val macroCache: MacroCache? = null,
    private val runTelemetryCollector: RunTelemetryCollector? = null,
    private val traceRecorder: TraceRecorder? = null,
    private val dialogReflex: DialogReflex? = null,
    private val packageInstallWaiter: PackageInstallWaiter? = null,
    private val otpHelper: OtpHelper? = null,
    private val localSecretVault: LocalSecretVault? = null,
    private val appLabelResolver: AppLabelResolver? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val learningScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<AgentRuntimeState>(AgentRuntimeState.Idle)
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var lastTaskMaxSteps: Int = 15

    @Volatile
    private var lastBackgroundLearningJob: Job? = null

    @Volatile
    private var lastPurgeAtMs: Long = 0L

    @Volatile
    private var lastDeviceObserveAtMs: Long = 0L

    @Volatile
    private var isPausedByUser: Boolean = false

    @Volatile
    private var pendingSteerHint: String? = null

    @Volatile
    var lastInterruptedContext: TemporaryTaskContext? = null
        private set

    fun startTask(
        goal: String,
        vipAutoApproved: Boolean = false,
        maxSteps: Int? = null,
        inputMode: String = "text",
    ) {
        val trimmedGoal = goal.trim()
        if (trimmedGoal.isEmpty()) return

        activeJob?.cancel()
        val configuredCap = configSource.currentConfig().maxStepsCap
        val dynamicCap = computeDynamicStepBudget(trimmedGoal, configuredCap)
        val cappedSteps = (maxSteps ?: dynamicCap).coerceIn(1, 30)
        lastTaskMaxSteps = cappedSteps

        activeJob = scope.launch {
            runTaskLoop(
                goal = trimmedGoal,
                vipAutoApproved = vipAutoApproved,
                maxSteps = cappedSteps,
                inputMode = inputMode,
                resumeContext = null,
            )
        }
    }

    fun resumeInterruptedTask(): Boolean {
        val saved = lastInterruptedContext ?: return false
        if (System.currentTimeMillis() - saved.updatedAtMs > TEMP_RESUME_WINDOW_MS) {
            lastInterruptedContext = null
            return false
        }
        activeJob?.cancel()
        val cappedSteps = lastTaskMaxSteps.coerceIn(1, 30)
        activeJob = scope.launch {
            runTaskLoop(
                goal = saved.goal,
                vipAutoApproved = false,
                maxSteps = cappedSteps,
                inputMode = "text",
                resumeContext = saved,
            )
        }
        return true
    }

    fun killSwitch() {
        isPausedByUser = false
        pendingSteerHint = null
        activeJob?.cancel()
        activeJob = null
        updateState(AgentRuntimeState.Cancelled("Kill switch activated"))
    }

    fun pauseTask() {
        if (activeJob?.isActive == true) {
            isPausedByUser = true
        }
    }

    fun resumePausedTask() {
        isPausedByUser = false
    }

    fun steerTask(instruction: String) {
        val clean = instruction.trim()
        if (clean.isEmpty()) return
        pendingSteerHint = clean
        isPausedByUser = false
    }

    fun dismissResult() {
        if (activeJob?.isActive != true) {
            updateState(AgentRuntimeState.Idle)
            hudGateway.hideHud()
        }
    }

    suspend fun awaitBackgroundLearning() {
        lastBackgroundLearningJob?.join()
    }

    suspend fun runTaskLoop(
        goal: String,
        vipAutoApproved: Boolean,
        maxSteps: Int,
        inputMode: String,
        resumeContext: TemporaryTaskContext? = null,
        stepSettleMs: Long = STEP_SETTLE_DELAY_MS,
        postActionVerifyMs: Long = POST_ACTION_VERIFY_DELAY_MS,
    ) {
        localSecretVault?.clear()
        val tokenizedGoal = localSecretVault?.tokenizeAndStore(goal) ?: goal
        val redactedGoal = piiRedactor.redactText(tokenizedGoal)
        val taskId = taskLogSink.startTask(redactedGoal)
        val saveVisualTrace = configSource.currentConfig().saveVisualTraceHtml
        if (saveVisualTrace) {
            traceRecorder?.startTask(taskId)
        }
        val otpAttemptedScreens = HashSet<String>()
        var lastInstalledTargetPkg: String? = null
        var tappedStoreInstall = false
        var sparseSearchRetries = 0
        val runStartedMs = System.currentTimeMillis()
        val stepDurationsMs = mutableListOf<Long>()
        val debugSteps = mutableListOf<StepDebugTrace>()
        var activeDebugStepIdx: Int = -1
        var lastProviderUsed = "Tier0"
        var lastFailoverReason = ""
        var lastPerceptionModeUsed = PerceptionMode.XML_ONLY.wireValue
        var lastStepExecuted = 0
        var runOutcome = "UNKNOWN"
        var telemetryEmitted = false
        val tracker = ExecutionStateTracker()
        fun emitTelemetryOnce(outcome: String) {
            if (telemetryEmitted) return
            telemetryEmitted = true
            runOutcome = outcome
            val totalMs = (System.currentTimeMillis() - runStartedMs).coerceAtLeast(1L)
            val avgStepMs = if (stepDurationsMs.isNotEmpty()) stepDurationsMs.average().toLong() else 0L
            runTelemetryCollector?.record(
                RunTelemetrySummary(
                    taskId = taskId,
                    perceptionMode = lastPerceptionModeUsed,
                    providerUsed = lastProviderUsed,
                    stepCount = lastStepExecuted,
                    avgStepMs = avgStepMs,
                    totalMs = totalMs,
                    loopGuardTriggers = tracker.loopGuardTriggerCount,
                    outcome = runOutcome,
                    failoverReason = lastFailoverReason,
                    goal = redactedGoal.take(160),
                    forcedModeOverride = runTelemetryCollector.forcedPerceptionModeOverride,
                    steps = debugSteps.toList(),
                ),
            )
        }
        val goalContract = TaskGoalContract.parse(redactedGoal)
        val taskProgress = TaskProgressLedger(goalContract)
        val traces = mutableListOf<RecordedExecutionTrace>()
        val usedMemoryIds = linkedSetOf<Long>()
        hudGateway.showHud()
        updateState(
            AgentRuntimeState.Running(
                taskId = taskId,
                goal = goal,
                step = 1,
                maxSteps = maxSteps,
                statusLabel = "Starting…",
                lastThought = "Preparing task",
                currentApp = "",
            ),
        )

        var lastActionSummary = resumeContext?.completedSteps?.lastOrNull().orEmpty()
        var lastScreen: PrunedScreen? = null
        var pendingVerification: PendingStepVerification? = null
        var lastDecision: AgentDecision? = null
        var lastTargetNode: PrunedUiNode? = null
        var previousPackage: String? = null
        var alreadyTypedSearch = false

        var tempContext = resumeContext?.copy(
            taskId = taskId,
            interrupted = false,
            updatedAtMs = System.currentTimeMillis(),
        ) ?: TemporaryTaskContext(
            taskId = taskId,
            goal = redactedGoal,
            targetPackage = if (goalContract.kind == TaskIntentKind.NAVIGATE_WEBSITE) null else tier0Gateway.resolvePackageHint(goal),
        )

        var activeMacro: LoadedMacro? = if (resumeContext == null) {
            runCatching {
                macroCache?.findMatchingMacro(goal, tempContext.targetPackage.orEmpty())
            }.getOrNull()
        } else {
            null
        }
        var activeMacroIdx = 0

        // Schedule non-blocking maintenance & directive ingestion off critical path
        val nowMs = System.currentTimeMillis()
        val shouldPurge = nowMs - lastPurgeAtMs > PURGE_COOLDOWN_MS
        val isDirective = learningEngine.looksLikeExplicitDirective(goal)
        if (shouldPurge || isDirective) {
            if (shouldPurge) lastPurgeAtMs = nowMs
            learningScope.launch {
                if (shouldPurge) runCatching { memoryStore.purgeExpired(nowMs) }
                if (isDirective) runCatching { learningEngine.ingestExplicitUserDirective(goal, tempContext.targetPackage) }
            }
        }

        try {
            if (resumeContext == null) {
                // Phase 2: zero-LLM native Android Intent fast paths (dial, timer, alarm, YouTube search, Maps, Settings)
                val shortcutOutcome = tier0Gateway.tryNativeShortcut(goal)
                if (shortcutOutcome != null) {
                    if (shortcutOutcome.success) {
                        profiler?.recordFastPathHit()
                        lastInterruptedContext = null
                        updateState(
                            AgentRuntimeState.Completed(
                                taskId = taskId,
                                goal = goal,
                                summary = shortcutOutcome.detail,
                                spokenSummary = shortcutOutcome.detail,
                            ),
                        )
                        taskLogSink.recordStep(taskId, 0, "", shortcutOutcome.detail.take(40),
                            "Native OS shortcut", "intent_shortcut", shortcutOutcome.detail, "Tier0-Intent")
                        taskLogSink.finishTask(taskId, "COMPLETED", shortcutOutcome.detail)
                        lastPerceptionModeUsed = "TIER0"
                        lastProviderUsed = "Tier0-Intent"
                        debugSteps += StepDebugTrace(
                            step = 0,
                            stepMs = (System.currentTimeMillis() - runStartedMs).coerceAtLeast(1L),
                            perceptionMode = "TIER0",
                            providerUsed = "Tier0-Intent",
                            actionSignature = "intent_shortcut",
                            shortLabel = shortcutOutcome.detail.take(40),
                            thought = "Native Android OS shortcut resolved with 0 LLM calls",
                            executionDetail = shortcutOutcome.detail,
                            verificationStatus = "VERIFIED",
                            verificationSummary = shortcutOutcome.detail,
                        )
                        emitTelemetryOnce("COMPLETED")
                        return
                    }
                    lastActionSummary = shortcutOutcome.detail
                }

                // Non-terminal head-start (e.g. "Open YouTube, search for 'X', open first video & share")
                val headStart = tier0Gateway.tryHeadStart(goal)
                if (headStart != null && headStart.success) {
                    profiler?.recordFastPathHit()
                    lastActionSummary = headStart.detail
                    tracker.recordExternalNavigation(0, "head_start", headStart.detail, true, headStart.detail)
                    debugSteps += StepDebugTrace(
                        step = 0,
                        stepMs = (System.currentTimeMillis() - runStartedMs).coerceAtLeast(1L),
                        perceptionMode = "TIER0_HEADSTART",
                        providerUsed = "Tier0-DeepLink",
                        actionSignature = "head_start",
                        shortLabel = headStart.detail.take(40),
                        thought = "Skipped manual app launch & search typing via deep link",
                        executionDetail = headStart.detail,
                        verificationStatus = "VERIFIED",
                        verificationSummary = headStart.detail,
                    )
                    if (stepSettleMs > 0L) delay(stepSettleMs)
                }

                val initialScreen = (perceptionGateway.captureScreen() as? PerceptionState.Ready)?.screen
                if (initialScreen != null && goalContract.isDestinationSatisfied(initialScreen, tempContext.targetPackage)) {
                    val label = goalContract.destinationLabel.ifBlank { shortAppLabel(initialScreen.packageName) }
                    val summary = "Already at $label."
                    profiler?.recordFastPathHit()
                    updateState(AgentRuntimeState.Completed(taskId, goal, summary, summary))
                    taskLogSink.finishTask(taskId, "COMPLETED", summary)
                    return
                }

                if (goalContract.websiteUrl != null) {
                    val alreadyAtSiteBehindDialog = initialScreen?.let {
                        goalContract.isDestinationVisible(it, tempContext.targetPackage)
                    } == true
                    if (alreadyAtSiteBehindDialog) {
                        lastActionSummary = "Requested website is already open; handle the visible overlay first"
                    } else {
                        updateState(
                            AgentRuntimeState.Running(
                                taskId = taskId,
                                goal = goal,
                                step = 1,
                                maxSteps = maxSteps,
                                statusLabel = "Opening website",
                                lastThought = "Navigating directly to the requested website",
                                currentApp = "Browser",
                            ),
                        )
                        val opened = tier0Gateway.openWebsite(goalContract.websiteUrl)
                        lastActionSummary = opened.detail
                        tracker.recordExternalNavigation(0, "open_url:${goalContract.websiteUrl}", goalContract.websiteUrl, opened.success, opened.detail)
                        taskLogSink.recordStep(taskId, 0, initialScreen?.packageName.orEmpty(), "Opened website",
                            "Direct web navigation", "open_url", opened.detail, "Tier0-Web")
                    }
                } else {
                    tempContext.targetPackage?.let { pkg ->
                        val headStartAlreadyLaunched = headStart?.success == true &&
                            (!headStart.launchedPackage.isNullOrBlank() || pkg.equals("com.google.android.youtube", ignoreCase = true))
                        if (headStartAlreadyLaunched) {
                            if (headStart?.launchedPackage == DeepLinkRegistry.PKG_PLAY_STORE && pkg != DeepLinkRegistry.PKG_PLAY_STORE) {
                                lastInstalledTargetPkg = pkg
                            }
                            tempContext = tempContext.copy(currentPackage = headStart?.launchedPackage ?: pkg)
                            if (stepSettleMs > 0L) {
                                waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                            }
                        } else if (initialScreen?.packageName.equals(pkg, ignoreCase = true)) {
                            lastActionSummary = "Requested app was already foregrounded"
                        } else {
                            val appLabel = shortAppLabel(pkg)
                            updateState(
                                AgentRuntimeState.Running(
                                    taskId = taskId,
                                    goal = goal,
                                    step = 1,
                                    maxSteps = maxSteps,
                                    statusLabel = "Opening $appLabel",
                                    lastThought = "Launching $appLabel via Tier 0 shortcut",
                                    currentApp = appLabel,
                                ),
                            )
                            val launched = tier0Gateway.launchApp(pkg)
                            if (!launched.success &&
                                launched.detail.contains("not installed", ignoreCase = true) &&
                                INSTALL_GOAL_REGEX.containsMatchIn(goal)
                            ) {
                                val storeOutcome = tier0Gateway.openPlayStore(pkg)
                                lastInstalledTargetPkg = pkg
                                lastActionSummary = storeOutcome.detail
                                tracker.recordExternalNavigation(0, "open_play_store:$pkg", pkg, storeOutcome.success, storeOutcome.detail)
                                taskLogSink.recordStep(taskId, 0, "com.android.vending", "Opened Play Store", "App not installed; redirected to Play Store", "open_play_store", storeOutcome.detail, "Tier0-Store")
                                if (storeOutcome.success && stepSettleMs > 0L) {
                                    waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                                }
                            } else {
                                lastActionSummary = launched.detail
                                tracker.recordExternalNavigation(0, "open_app:$pkg", pkg, launched.success, launched.detail)
                                tempContext = tempContext.copy(
                                    currentPackage = pkg,
                                    completedSteps = tempContext.completedSteps + "Opened $appLabel",
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                                taskLogSink.recordStep(taskId, 0, pkg, "Opened $appLabel", "Tier 0 app launch", "open_app", launched.detail, "Tier0")
                                if (launched.success) {
                                    if (stepSettleMs > 0L) {
                                        waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                                    }
                                    if (fastPathEngine.isSimpleOpenGoal(goal)) {
                                        when (val postLaunch = perceptionGateway.captureScreenSettled()) {
                                            is PerceptionState.Ready -> {
                                                val fastComplete = fastPathEngine.evaluatePostLaunchCompletion(goal, pkg, postLaunch.screen)
                                                if (fastComplete is FastPathDecision.CompleteImmediately) {
                                                    profiler?.recordFastPathHit()
                                                    lastInterruptedContext = null
                                                    updateState(
                                                        AgentRuntimeState.Completed(
                                                            taskId = taskId,
                                                            goal = goal,
                                                            summary = fastComplete.summary,
                                                            spokenSummary = fastComplete.spokenSummary,
                                                        ),
                                                    )
                                                    taskLogSink.finishTask(taskId, "COMPLETED", fastComplete.summary)
                                                    return
                                                }
                                            }
                                            is PerceptionState.Blocked -> {
                                                updateState(AgentRuntimeState.PausedBlocked(postLaunch.packageName, postLaunch.message))
                                                taskLogSink.finishTask(taskId, "PAUSED_BLOCKED", postLaunch.message)
                                                return
                                            }
                                            PerceptionState.Unavailable -> Unit
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for (step in 1..maxSteps) {
                if (!currentCoroutineContext().isActive) break
                awaitPauseAndConsumeSteer(step, tracker)?.let { lastActionSummary = it }
                if (!currentCoroutineContext().isActive) break
                lastStepExecuted = step

                // 1. OBSERVE LIVE SCREEN (always fresh so nodeIds & bounds never go stale after app animations/loads)
                var screen = when (val perception = perceptionGateway.captureScreenSettled()) {
                    is PerceptionState.Blocked -> {
                        val blocked = AgentRuntimeState.PausedBlocked(perception.packageName, perception.message)
                        updateState(blocked)
                        taskLogSink.recordStep(
                            taskId,
                            step,
                            perception.packageName,
                            "Paused on protected app",
                            "HardBlockGuard triggered",
                            "blocked",
                            perception.message,
                            "Guard",
                        )
                        taskLogSink.finishTask(taskId, "PAUSED_BLOCKED", perception.message)
                        return
                    }
                    PerceptionState.Unavailable -> {
                        val msg = buildUnavailableMessage()
                        updateState(AgentRuntimeState.Failed(msg))
                        taskLogSink.finishTask(taskId, "FAILED", msg)
                        return
                    }
                    is PerceptionState.Ready -> perception.screen
                }

                // Verify previous step's action against this freshly settled live screen
                pendingVerification?.let { prev ->
                    pendingVerification = null
                    val verification = profiler?.trace("ActionVerificationEngine") {
                        verificationEngine.verify(
                            preScreen = prev.preScreen,
                            decision = prev.decision,
                            expectation = prev.expectation,
                            executionSucceeded = true,
                            executionDetail = prev.executionDetail,
                            postScreen = screen,
                        )
                    } ?: verificationEngine.verify(
                        preScreen = prev.preScreen,
                        decision = prev.decision,
                        expectation = prev.expectation,
                        executionSucceeded = true,
                        executionDetail = prev.executionDetail,
                        postScreen = screen,
                    )
                    traces += RecordedExecutionTrace(
                        stepIndex = prev.step,
                        packageName = prev.preScreen.packageName,
                        actionType = prev.decision.actionType,
                        semanticRole = prev.targetNode?.semanticRole ?: "screen",
                        targetLabel = prev.targetNode?.text ?: prev.targetNode?.desc ?: prev.decision.text.orEmpty(),
                        resId = prev.targetNode?.resId,
                        expectedTransition = prev.expectation.description,
                        verification = verification,
                    )
                    lastActionSummary = "${prev.decision.actionType.name}: ${verification.summary}"
                    if (activeDebugStepIdx in debugSteps.indices && debugSteps[activeDebugStepIdx].step == prev.step) {
                        debugSteps[activeDebugStepIdx] = debugSteps[activeDebugStepIdx].copy(
                            verificationStatus = verification.status.name,
                            verificationSummary = verification.summary,
                        )
                    }
                    if (goalContract.isCartTask &&
                        prev.targetNode?.semanticRole == UiSemanticRole.ADD_TO_CART.wireValue
                    ) {
                        when {
                            verification.succeededAndVerified -> taskProgress.confirmPendingAdd()
                            verification.status == com.mimore.app.intelligence.verification.VerificationStatus.FAILED_NO_CHANGE ||
                                verification.status == com.mimore.app.intelligence.verification.VerificationStatus.UNEXPECTED_STATE ->
                                taskProgress.clearPendingAdd()
                        }
                    }
                    tempContext = tempContext.copy(
                        currentPackage = screen.packageName,
                        currentNavigationState = screen.navigationState.wireValue,
                        completedSteps = tempContext.completedSteps + prev.stepLabel,
                        lastVerificationStatus = verification.status.name,
                        recoveryHint = verification.recoveryHint,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                    learningScope.launch {
                        runCatching {
                            taskLogSink.recordStep(
                                taskId,
                                prev.step,
                                prev.preScreen.packageName,
                                prev.stepLabel,
                                prev.decision.thought,
                                ExecutionStateTracker.buildActionSignature(prev.decision),
                                verification.summary,
                                prev.providerUsed,
                            )
                        }
                    }
                    val postRecord = tracker.recordVerificationOutcome(prev.step, prev.preScreen, prev.decision, verification)
                    if (postRecord is LoopDecision.GracefulStop) {
                        lastBackgroundLearningJob = learningScope.launch {
                            runCatching {
                                learningEngine.learnFromUserOverrideOrFailure(
                                    goal = goal,
                                    screen = prev.preScreen,
                                    lastDecision = prev.decision,
                                    targetNode = prev.targetNode,
                                    usedMemoryIds = usedMemoryIds.toList(),
                                    reason = postRecord.reason,
                                    userExplicitlyRejected = false,
                                )
                            }
                        }
                        updateState(AgentRuntimeState.Failed(postRecord.reason))
                        taskLogSink.finishTask(taskId, "FAILED", postRecord.reason)
                        return
                    }
                }

                taskProgress.reconcilePendingFromCart(screen)
                lastScreen = screen
                tracker.onScreenObserved(screen)
                tempContext = tempContext.copy(
                    currentPackage = screen.packageName,
                    currentNavigationState = screen.navigationState.wireValue,
                    updatedAtMs = System.currentTimeMillis(),
                )

                if (goalContract.isDestinationSatisfied(screen, tempContext.targetPackage)) {
                    val destination = goalContract.destinationLabel.ifBlank { shortAppLabel(screen.packageName) }
                    val summary = "Opened $destination."
                    lastInterruptedContext = null
                    updateState(AgentRuntimeState.Completed(taskId, goal, summary, summary))
                    taskLogSink.finishTask(taskId, "COMPLETED", summary)
                    return
                }

                val activeAppLabel = shortAppLabel(screen.packageName)

                // Pure search-only goal completion (Log #3157 fix): finish cleanly once matching search results show.
                if (goalContract.isSearchOnlySatisfied(screen, alreadyTypedSearch)) {
                    val summary = "Searched for \"${goalContract.itemQuery}\" in $activeAppLabel."
                    completeGoalWithStep(taskId, goal, step, screen.packageName, "Results ready", "search_done", summary, "SearchGuard-Local")
                    lastInterruptedContext = null
                    lastProviderUsed = "SearchGuard-Local"
                    emitTelemetryOnce("COMPLETED")
                    return
                }

                // YouTube player & pre-roll ad deterministic guards (Trace #4160 fix).
                when (
                    val ytGuard = handleYouTubePlayerGuard(
                        taskId = taskId,
                        goal = goal,
                        redactedGoal = redactedGoal,
                        screen = screen,
                        step = step,
                        maxSteps = maxSteps,
                        activeAppLabel = activeAppLabel,
                    )
                ) {
                    is YouTubeGuardOutcome.Completed -> {
                        lastInterruptedContext = null
                        lastProviderUsed = "YouTubeGuard-Local"
                        emitTelemetryOnce("COMPLETED")
                        return
                    }
                    is YouTubeGuardOutcome.Continued -> {
                        lastActionSummary = ytGuard.detail
                        continue
                    }
                    YouTubeGuardOutcome.NotHandled -> Unit
                }

                // Universal install-in-progress detection. Never scroll away from an active download/install screen.
                when (
                    val installGuard = handleInstallInProgress(
                        tappedStoreInstall = tappedStoreInstall,
                        screen = screen,
                        lastInstalledTargetPkg = lastInstalledTargetPkg,
                        fallbackTargetPkg = tempContext.targetPackage,
                        redactedGoal = redactedGoal,
                        goal = goal,
                        taskId = taskId,
                        step = step,
                        maxSteps = maxSteps,
                        stepSettleMs = stepSettleMs,
                    )
                ) {
                    is InstallGuardOutcome.Completed -> {
                        lastInterruptedContext = null
                        lastProviderUsed = "InstallGuard-Local"
                        emitTelemetryOnce("COMPLETED")
                        return
                    }
                    is InstallGuardOutcome.Continued -> {
                        lastActionSummary = installGuard.detail
                        tappedStoreInstall = false
                        continue
                    }
                    InstallGuardOutcome.NotHandled -> Unit
                }

                // Wait briefly if screen shows pure loading state (or sparse post-search loading screen)
                // — up to 2 x 800ms retries before spending an LLM call.
                val isSparsePostSearchLoading = screen.navigationState == ScreenNavigationState.LOADING &&
                    screen.clickableCount <= 4
                if ((screen.isLoading && screen.clickableCount == 0 && !tracker.isInStallOrLoop) ||
                    (isSparsePostSearchLoading && sparseSearchRetries < 2)
                ) {
                    if (isSparsePostSearchLoading) sparseSearchRetries++
                    updateState(
                        AgentRuntimeState.Running(
                            taskId = taskId,
                            goal = goal,
                            step = step,
                            maxSteps = maxSteps,
                            statusLabel = "Waiting on $activeAppLabel",
                            lastThought = "Screen is loading; waiting before acting",
                            activeProvider = "Guard-Wait",
                            currentApp = activeAppLabel,
                        ),
                    )
                    if (stepSettleMs > 0L) delay(if (isSparsePostSearchLoading) 800L else stepSettleMs)
                    continue
                }
                if (!isSparsePostSearchLoading) sparseSearchRetries = 0

                // Zero-LLM Dialog & Permission Controller Reflex (<50ms, 0 API calls).
                val currentProtectedPkgs = configSource.currentConfig().protectedAppPackages
                val reflexTap = dialogReflex?.evaluate(screen, redactedGoal, currentProtectedPkgs)
                if (reflexTap != null && tracker.shouldTryPromoDismiss(screen)) {
                    tracker.markPromoDismissed(screen)
                    updateState(
                        AgentRuntimeState.Running(
                            taskId = taskId,
                            goal = redactedGoal,
                            step = step,
                            maxSteps = maxSteps,
                            statusLabel = "Handling dialog",
                            lastThought = reflexTap.reason,
                            activeProvider = "Tier0-Reflex",
                            currentApp = activeAppLabel,
                        ),
                    )
                    val dismissResult = actionGateway.tap(reflexTap.node.nodeId)
                    lastActionSummary = "${reflexTap.logMessage}: ${dismissResult.describe()}"
                    taskLogSink.recordStep(
                        taskId,
                        step,
                        screen.packageName,
                        reflexTap.logMessage.take(40),
                        reflexTap.reason,
                        "tap(${reflexTap.node.nodeId})",
                        lastActionSummary,
                        "Tier0-Reflex",
                    )
                    if (stepSettleMs > 0L) perceptionGateway.awaitUiTransition(stepSettleMs)
                    continue
                } else if (dialogReflex == null) {
                    val popupDismissNode = if (tracker.shouldTryPromoDismiss(screen)) {
                        detectBlockingPromoDismissNode(screen)
                    } else {
                        null
                    }
                    if (popupDismissNode != null) {
                        tracker.markPromoDismissed(screen)
                        updateState(
                            AgentRuntimeState.Running(
                                taskId = taskId,
                                goal = redactedGoal,
                                step = step,
                                maxSteps = maxSteps,
                                statusLabel = "Clearing popup",
                                lastThought = "Dismissing overlay (${popupDismissNode.text ?: popupDismissNode.desc})",
                                activeProvider = "Tier0-Reflex",
                                currentApp = activeAppLabel,
                            ),
                        )
                        val dismissResult = actionGateway.tap(popupDismissNode.nodeId)
                        val detail = dismissResult.describe()
                        lastActionSummary = "Dismissed popup #${popupDismissNode.nodeId}: $detail"
                        taskLogSink.recordStep(
                            taskId,
                            step,
                            screen.packageName,
                            "Dismissed promo overlay",
                            "Auto-dismissed promo dialog",
                            "tap(${popupDismissNode.nodeId})",
                            lastActionSummary,
                            "Tier0-Reflex",
                        )
                        if (stepSettleMs > 0L) perceptionGateway.awaitUiTransition(stepSettleMs)
                        continue
                    }
                }

                // Zero-cloud Local OTP Reflex (never sends OTP digits to /backend or logs).
                if (otpHelper != null &&
                    otpHelper.isOtpScreen(screen, redactedGoal) &&
                    otpAttemptedScreens.add(screen.screenHash)
                ) {
                    updateState(
                        AgentRuntimeState.Running(
                            taskId = taskId,
                            goal = redactedGoal,
                            step = step,
                            maxSteps = maxSteps,
                            statusLabel = "Reading OTP locally",
                            lastThought = "Checking autofill / Messages on-device (redacted)",
                            activeProvider = "OtpReflex-Local",
                            currentApp = activeAppLabel,
                        ),
                    )
                    val senderHint = shortAppLabel(screen.packageName)
                    val otpRes = otpHelper.fetchAndFillOtp(senderHint, screen)
                    lastActionSummary = otpRes.redactedLogMessage
                    taskLogSink.recordStep(
                        taskId,
                        step,
                        screen.packageName,
                        "Local OTP reflex",
                        "Handled OTP strictly on-device",
                        "fetch_and_fill_otp",
                        otpRes.redactedLogMessage,
                        "OtpReflex-Local",
                    )
                    if (otpRes.filled) {
                        if (stepSettleMs > 0L) perceptionGateway.awaitUiTransition(stepSettleMs)
                        continue
                    }
                }

                val safeGoal = redactedGoal
                val blockedForScreen = tracker.blockedActionsFor(screen)

                // 2. MACRO REPLAY -> FAST-PATH DETERMINISTIC CHECK -> HYBRID OCR/SOM REASONING
                val macroDecision = if (
                    activeMacro != null &&
                    activeMacroIdx < activeMacro.steps.size &&
                    !tracker.isInStallOrLoop
                ) {
                    val resolved = macroCache?.resolveActionForScreen(
                        step = activeMacro.steps[activeMacroIdx],
                        screen = screen,
                        parameterValue = activeMacro.parameterValue,
                    )
                    if (resolved == null) {
                        // Screen diverged from cached macro: seamlessly fall back to AI loop at this exact step.
                        activeMacro = null
                    }
                    resolved
                } else {
                    null
                }

                val fastDecision = if (macroDecision == null && !tracker.isInStallOrLoop) {
                    fastPathEngine.evaluateScreenFastPath(
                        goal = safeGoal,
                        screen = screen,
                        blockedActions = blockedForScreen,
                        alreadyTypedQuery = alreadyTypedSearch,
                    )
                } else {
                    FastPathDecision.NeedsReasoning
                }

                var decision: AgentDecision
                var providerUsed: String
                var latestModelRequest: ModelRequest? = null
                var stepSomBytes: ByteArray? = null
                var stepCaptureMs = 0L
                var stepOcrMs = 0L
                var stepNetworkMs = 0L
                var stepDHashBefore: Long? = null
                var stepModeLabel = "XML_ONLY"
                var stepDebugEntry = StepDebugTrace(
                    step = step,
                    packageName = screen.packageName,
                    navState = screen.navigationState.wireValue,
                    nodeCount = screen.nodes.size,
                    clickableCount = screen.clickableCount,
                    ocrEnrichedCount = screen.ocrEnrichedCount,
                    estimatedTokens = screen.estimatedTokens,
                    blockedActions = blockedForScreen,
                )

                if (macroDecision != null) {
                    profiler?.recordFastPathHit()
                    decision = macroDecision
                    providerUsed = "MacroCache-Local"
                    lastPerceptionModeUsed = "MACRO"
                    lastProviderUsed = providerUsed
                    stepDebugEntry = stepDebugEntry.copy(
                        perceptionMode = "MACRO",
                        providerUsed = providerUsed,
                    )
                    activeMacroIdx++
                    if (activeMacroIdx == activeMacro?.steps?.size) {
                        val hitId = activeMacro?.id
                        if (hitId != null) {
                            learningScope.launch { runCatching { macroCache?.markHit(hitId) } }
                        }
                    }
                } else if (fastDecision is FastPathDecision.ExecuteDecision) {
                    profiler?.recordFastPathHit()
                    decision = fastDecision.decision
                    providerUsed = "FastPath-Local"
                    lastProviderUsed = providerUsed
                    stepDebugEntry = stepDebugEntry.copy(
                        perceptionMode = "FAST_PATH",
                        providerUsed = providerUsed,
                    )
                } else {
                    val forcedMode = runTelemetryCollector?.forcedPerceptionModeOverride?.let { raw ->
                        runCatching { PerceptionMode.valueOf(raw) }.getOrNull()
                    }
                    val perceptionMode = perceptionModeDecider.decide(
                        screen = screen,
                        loopGuardStrike = tracker.stallStrikeCount,
                        forceMode = forcedMode,
                    )
                    lastPerceptionModeUsed = perceptionMode.wireValue
                    val visualCapture = perceptionGateway.captureHybridVisual(
                        screen = screen,
                        renderSom = perceptionMode == PerceptionMode.SOM_VISION,
                        runOcr = true,
                    )
                    screen = visualCapture.screen
                    lastScreen = screen
                    stepCaptureMs = visualCapture.captureMs
                    stepOcrMs = visualCapture.ocrMs
                    stepDHashBefore = visualCapture.dHash
                    stepModeLabel = perceptionMode.wireValue
                    var screenshotBytes = if (perceptionMode == PerceptionMode.SOM_VISION) {
                        visualCapture.somJpegBytes
                    } else {
                        null
                    }
                    // Never send a completely blind frame (nodes==0 && ocr==0 && screenshot==0B) to /backend;
                    // wait up to 1500ms for cold-launch splash settle or attach the 720px screenshot first.
                    if (screen.nodes.isEmpty() && screen.ocrEnrichedCount == 0 && (screenshotBytes == null || screenshotBytes.isEmpty())) {
                        waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                        val settled = (perceptionGateway.captureScreen() as? PerceptionState.Ready)?.screen
                        if (settled != null && settled.nodes.isNotEmpty()) {
                            screen = settled
                            lastScreen = screen
                        }
                        if (screen.nodes.isEmpty() && screen.ocrEnrichedCount == 0) {
                            screenshotBytes = perceptionGateway.captureCompressedScreenshot()
                        }
                    }
                    stepSomBytes = if (saveVisualTrace) (visualCapture.somJpegBytes ?: screenshotBytes) else null
                    val inferStartedMs = System.currentTimeMillis()

                    updateState(
                        AgentRuntimeState.Running(
                            taskId = taskId,
                            goal = goal,
                            step = step,
                            maxSteps = maxSteps,
                            statusLabel = "Understanding $activeAppLabel",
                            lastThought = lastActionSummary.ifBlank { "Analyzing ${screen.navigationState.wireValue} screen" },
                            currentApp = activeAppLabel,
                        ),
                    )

                    val deviceContext = withContext(Dispatchers.IO) {
                        deviceContextGateway.collect(screen.packageName)
                    }
                    val devObsNow = System.currentTimeMillis()
                    if (devObsNow - lastDeviceObserveAtMs > DEVICE_OBSERVE_COOLDOWN_MS) {
                        lastDeviceObserveAtMs = devObsNow
                        learningScope.launch {
                            runCatching { learningEngine.observeDeviceApps(deviceContext) }
                        }
                    }

                    val prefs = configSource.currentConfig()
                    val retrievalBundle = intelligenceRetriever.retrieve(
                        goal = safeGoal,
                        screen = screen,
                        deviceContext = deviceContext,
                        temporaryContext = tempContext,
                        step = step,
                        previousPackage = previousPackage,
                        isLoopRecovery = tracker.isInStallOrLoop,
                        milestone = screen.navigationState.wireValue,
                        previousAction = lastActionSummary,
                    )
                    usedMemoryIds += retrievalBundle.usedMemoryIds
                    previousPackage = screen.packageName

                    // Strip installedApps on step > 1 unless recovering to save ~200 tokens per step
                    val compactDeviceContext = if (step > 1 && !tracker.isInStallOrLoop) {
                        deviceContext.copy(installedApps = emptyList())
                    } else {
                        deviceContext
                    }

                    val discoveredLinks = tier0Gateway.getDiscoveredDeepLinks(
                        packageName = screen.packageName.ifBlank { tempContext.targetPackage.orEmpty() },
                        goal = safeGoal,
                    )

                    val maskedScreenText = localSecretVault?.maskSecretsInText(screen.compactText) ?: screen.compactText
                    val request = ModelRequest(
                        goal = safeGoal,
                        step = step,
                        maxSteps = maxSteps,
                        prunedScreenText = maskedScreenText,
                        previousActionSummary = lastActionSummary,
                        stepHistory = tracker.stepHistory,
                        blockedActions = blockedForScreen,
                        deviceContext = compactDeviceContext,
                        screenshotJpegBytes = screenshotBytes,
                        requiresPlanning = step == 1,
                        isLoopRecovery = tracker.isInStallOrLoop,
                        isDeviceLocked = deviceContext.isDeviceLocked,
                        voicePersona = prefs.voicePersona.wireValue,
                        languageStyle = prefs.voiceLanguageStyle.wireValue,
                        inputMode = inputMode,
                        intelligenceContext = retrievalBundle.promptContext,
                        taskState = goalContract.renderTaskState(taskProgress, screen),
                        idempotencyKey = "$taskId-s$step-${screen.screenHash}",
                        perceptionMode = perceptionMode.wireValue,
                        discoveredDeepLinks = discoveredLinks,
                    )
                    latestModelRequest = request

                    val routedResult = inferenceGateway.routeAndInfer(request)
                    val measuredStepMs = (System.currentTimeMillis() - inferStartedMs).coerceAtLeast(1L)
                    stepNetworkMs = measuredStepMs
                    stepDurationsMs += measuredStepMs
                    if (routedResult.isFailure) {
                        val errMsg = routedResult.exceptionOrNull()?.message ?: "Backend request failed"
                        debugSteps += stepDebugEntry.copy(
                            stepMs = measuredStepMs,
                            perceptionMode = perceptionMode.wireValue,
                            ocrEnrichedCount = screen.ocrEnrichedCount,
                            screenshotBytes = screenshotBytes?.size ?: 0,
                            estimatedTokens = screen.estimatedTokens,
                            providerUsed = "ERROR",
                            failoverReason = errMsg.take(240),
                            executionDetail = "Backend call failed: $errMsg",
                        )
                        lastFailoverReason = errMsg.take(140)
                        lastInterruptedContext = tempContext.copy(interrupted = true, updatedAtMs = System.currentTimeMillis())
                        learningScope.launch {
                            runCatching {
                                learningEngine.learnFromUserOverrideOrFailure(
                                    goal = goal,
                                    screen = screen,
                                    lastDecision = lastDecision,
                                    targetNode = lastTargetNode,
                                    usedMemoryIds = usedMemoryIds.toList(),
                                    reason = errMsg,
                                    userExplicitlyRejected = false,
                                )
                            }
                        }
                        updateState(AgentRuntimeState.Failed(errMsg))
                        taskLogSink.finishTask(taskId, "FAILED", errMsg)
                        return
                    }

                    val modelResult = routedResult.getOrThrow()
                    decision = modelResult.decision
                    providerUsed = modelResult.providerUsed
                    lastProviderUsed = providerUsed
                    if (!modelResult.failoverReason.isNullOrBlank()) {
                        lastFailoverReason = modelResult.failoverReason.take(140)
                    }
                    stepDebugEntry = stepDebugEntry.copy(
                        stepMs = measuredStepMs,
                        perceptionMode = perceptionMode.wireValue,
                        nodeCount = screen.nodes.size,
                        clickableCount = screen.clickableCount,
                        ocrEnrichedCount = screen.ocrEnrichedCount,
                        screenshotBytes = screenshotBytes?.size ?: 0,
                        estimatedTokens = screen.estimatedTokens,
                        providerUsed = modelResult.providerUsed,
                        failoverReason = modelResult.failoverReason.orEmpty(),
                        backendLatencyMs = modelResult.stepTelemetry?.latencyMs ?: 0L,
                        backendMaxTokens = modelResult.stepTelemetry?.maxTokens ?: 0,
                        backendAttempts = modelResult.stepTelemetry?.attempts.orEmpty(),
                    )
                }

                // A planner's DONE is a claim, not proof. Refresh the screen and ask
                // a separate verifier pass to confirm the requested outcome from evidence.
                if (decision.actionType == AgentActionType.DONE && latestModelRequest != null) {
                    screen = when (val latest = perceptionGateway.captureScreenSettled()) {
                        is PerceptionState.Ready -> latest.screen
                        is PerceptionState.Blocked -> {
                            updateState(AgentRuntimeState.PausedBlocked(latest.packageName, latest.message))
                            taskLogSink.finishTask(taskId, "COMPLETION_UNVERIFIED", latest.message)
                            return
                        }
                        PerceptionState.Unavailable -> {
                            val message = buildUnavailableMessage(fallback = "Could not refresh the screen to verify task completion.")
                            updateState(AgentRuntimeState.Failed(message))
                            taskLogSink.finishTask(taskId, "COMPLETION_UNVERIFIED", message)
                            return
                        }
                    }

                    val verificationRequest = latestModelRequest.copy(
                        prunedScreenText = screen.compactText,
                        stepHistory = tracker.stepHistory + "Completion verifier: re-check the goal against the current screen.",
                        blockedActions = tracker.blockedActionsFor(screen),
                        screenshotJpegBytes = if (screen.isEmptyOrUnclickable) {
                            latestModelRequest.screenshotJpegBytes ?: perceptionGateway.captureCompressedScreenshot()
                        } else {
                            null
                        },
                        requiresPlanning = false,
                        isLoopRecovery = tracker.isInStallOrLoop,
                        isCompletionCheck = true,
                    )
                    val verificationResult = inferenceGateway.routeAndInfer(verificationRequest)
                    if (verificationResult.isFailure) {
                        val message = "Completion could not be independently verified: " +
                            (verificationResult.exceptionOrNull()?.message ?: "verification request failed")
                        updateState(AgentRuntimeState.Failed(message))
                        taskLogSink.finishTask(taskId, "COMPLETION_UNVERIFIED", message)
                        return
                    }

                    val proposedCompletion = decision
                    val verifier = verificationResult.getOrThrow()
                    providerUsed = "$providerUsed + verifier: ${verifier.providerUsed}"
                    decision = if (verifier.decision.actionType == AgentActionType.DONE) {
                        verifier.decision.copy(
                            shortLabel = verifier.decision.shortLabel.ifBlank { proposedCompletion.shortLabel },
                            thought = proposedCompletion.thought.ifBlank { verifier.decision.thought },
                            spokenResult = proposedCompletion.spokenResult.ifBlank { verifier.decision.spokenResult },
                            summaryCards = proposedCompletion.summaryCards.ifEmpty { verifier.decision.summaryCards },
                            capturedItems = proposedCompletion.capturedItems.ifEmpty { verifier.decision.capturedItems },
                        )
                    } else {
                        verifier.decision
                    }
                }

                // Guard: never let the model waste steps inside Mimore's own UI on external app tasks.
                decision = applySelfAppGuard(goal, screen, tempContext.targetPackage, decision)

                decision = ActionPreconditionGuard.enforce(
                    contract = goalContract,
                    progress = taskProgress,
                    screen = screen,
                    decision = decision,
                )

                lastDecision = decision

                // Loop-prevention safeguard before execution
                when (val loopEval = tracker.evaluateProposedAction(screen, decision, safeGoal)) {
                    is LoopDecision.GracefulStop -> {
                        debugSteps += stepDebugEntry.copy(
                            actionSignature = ExecutionStateTracker.buildActionSignature(decision),
                            shortLabel = decision.shortLabel,
                            thought = decision.thought,
                            expectedOutcome = decision.expectedOutcome,
                            loopGuardNote = "STOP: ${loopEval.reason}",
                        )
                        learningScope.launch {
                            runCatching {
                                learningEngine.learnFromUserOverrideOrFailure(
                                    goal = goal,
                                    screen = screen,
                                    lastDecision = decision,
                                    targetNode = null,
                                    usedMemoryIds = usedMemoryIds.toList(),
                                    reason = loopEval.reason,
                                    userExplicitlyRejected = false,
                                )
                            }
                        }
                        updateState(AgentRuntimeState.Failed(loopEval.reason))
                        taskLogSink.finishTask(taskId, "STOPPED_LOOP_GUARD", loopEval.reason)
                        return
                    }
                    is LoopDecision.ForceRecovery -> {
                        if (loopEval.fallbackAction != null) {
                            stepDebugEntry = stepDebugEntry.copy(loopGuardNote = "RECOVER: ${loopEval.reason}")
                            decision = loopEval.fallbackAction
                        } else {
                            val recoverMsg = "Stopped gracefully: repeated stalled action on $activeAppLabel."
                            learningScope.launch {
                                runCatching {
                                    learningEngine.learnFromUserOverrideOrFailure(
                                        goal = goal,
                                        screen = screen,
                                        lastDecision = decision,
                                        targetNode = null,
                                        usedMemoryIds = usedMemoryIds.toList(),
                                        reason = recoverMsg,
                                        userExplicitlyRejected = false,
                                    )
                                }
                            }
                            updateState(AgentRuntimeState.Failed(recoverMsg))
                            taskLogSink.finishTask(taskId, "STOPPED_LOOP_GUARD", recoverMsg)
                            return
                        }
                    }
                    LoopDecision.Proceed -> Unit
                }

                val targetNode = decision.nodeId?.let { id -> screen.nodes.firstOrNull { it.nodeId == id } }
                lastTargetNode = targetNode

                // 3. CHECK PERMISSION & SAFETY CONFIRMATION
                val currentPrefs = configSource.currentConfig()
                val tapPolicy = SensitiveTapPolicy(
                    enabled = currentPrefs.strictLevel3Confirm && currentPrefs.sensitiveTapLevel.wireValue != "off",
                    level = currentPrefs.sensitiveTapLevel.wireValue,
                    confirmPaymentsAndOrders = currentPrefs.confirmPaymentsAndOrders,
                    confirmMessagesAndPosts = currentPrefs.confirmMessagesAndPosts,
                    confirmDeleteAndRemove = currentPrefs.confirmDeleteAndRemove,
                    confirmPermissionsAndSettings = currentPrefs.confirmPermissionsAndSettings,
                    confirmLoginsAndAccounts = currentPrefs.confirmLoginsAndAccounts,
                    confirmFileShares = currentPrefs.confirmFileShares,
                )
                val strictConfirm = tapPolicy.enabled
                val permissionLevel = PermissionEvaluator.classify(
                    decision = decision,
                    targetNode = targetNode,
                    vipAutoApproved = vipAutoApproved,
                    policy = tapPolicy,
                )

                if (permissionLevel == PermissionLevel.LEVEL_4_BLOCKED) {
                    updateState(AgentRuntimeState.PausedBlocked(screen.packageName, HardBlockGuard.PAUSED_MESSAGE))
                    taskLogSink.finishTask(taskId, "PAUSED_BLOCKED", HardBlockGuard.PAUSED_MESSAGE)
                    return
                }

                if (permissionLevel == PermissionLevel.LEVEL_3_CONFIRM && strictConfirm) {
                    val confirmPrompt = "Confirm ${decision.actionType.name.lowercase().replace('_', ' ')}"
                    val detail = decision.thought.ifBlank {
                        "About to interact with '${targetNode?.text ?: targetNode?.desc ?: decision.text ?: "action"}'"
                    }
                    updateState(
                        AgentRuntimeState.WaitingConfirmation(
                            taskId = taskId,
                            step = step,
                            maxSteps = maxSteps,
                            prompt = confirmPrompt,
                            detail = detail,
                            decision = decision,
                        ),
                    )
                    val approved = hudGateway.requestUserConfirmation(confirmPrompt, detail, decision)
                    if (!approved) {
                        val cancelMsg = "User declined confirmation at step $step"
                        lastBackgroundLearningJob = learningScope.launch {
                            runCatching {
                                learningEngine.learnFromUserOverrideOrFailure(
                                    goal = goal,
                                    screen = screen,
                                    lastDecision = decision,
                                    targetNode = targetNode,
                                    usedMemoryIds = usedMemoryIds.toList(),
                                    reason = cancelMsg,
                                    userExplicitlyRejected = true,
                                )
                            }
                        }
                        updateState(AgentRuntimeState.Cancelled(cancelMsg))
                        taskLogSink.finishTask(taskId, "CANCELLED", cancelMsg)
                        return
                    }
                }

                // 4. IDEMPOTENT ACT + EXPECTATION
                if (!tracker.tryClaimExecutionSlot(step, decision)) {
                    continue
                }
                if (decision.actionType == AgentActionType.TYPE) {
                    alreadyTypedSearch = true
                }

                val expectation = verificationEngine.buildExpectation(
                    decision = decision,
                    targetNode = targetNode,
                    preScreen = screen,
                    isCartTask = goalContract.isCartTask,
                )
                val humanStepTitle = resolveRunningStepTitle(decision, targetNode, activeAppLabel)
                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId,
                        goal = goal,
                        step = step,
                        maxSteps = maxSteps,
                        statusLabel = humanStepTitle,
                        lastThought = expectation.description.ifBlank { decision.thought },
                        activeProvider = providerUsed,
                        currentApp = activeAppLabel,
                    ),
                )

                val execStartedMs = System.currentTimeMillis()
                val execution = executeDecision(
                    decision = decision,
                    goal = redactedGoal,
                    currentPackage = screen.packageName,
                    expectedScreenHash = screen.screenHash,
                    stepSettleMs = stepSettleMs,
                    currentScreen = screen,
                )
                val stepExecMs = (System.currentTimeMillis() - execStartedMs).coerceAtLeast(1L)
                // Play Store native install-and-launch waiter (0 LLM calls while downloading).
                if (execution.succeeded &&
                    screen.packageName == DeepLinkRegistry.PKG_PLAY_STORE &&
                    decision.actionType == AgentActionType.TAP
                ) {
                    val tappedLabel = (targetNode?.text ?: targetNode?.desc).orEmpty().trim().lowercase()
                    if (tappedLabel == "install" || tappedLabel == "download") {
                        tappedStoreInstall = true
                        val installPkg = lastInstalledTargetPkg
                            ?: tempContext.targetPackage?.takeIf { it != DeepLinkRegistry.PKG_PLAY_STORE }
                        val appLabel = installPkg?.let(::shortAppLabel) ?: "app"
                        val wantsOpenOrUse = OPEN_AFTER_INSTALL_REGEX.containsMatchIn(redactedGoal)
                        if (!wantsOpenOrUse) {
                            val summary = "Started installing $appLabel."
                            lastInterruptedContext = null
                            updateState(AgentRuntimeState.Completed(taskId, goal, summary, summary))
                            taskLogSink.recordStep(
                                taskId, step, installPkg ?: DeepLinkRegistry.PKG_PLAY_STORE,
                                "Tapped Install", "Install-only goal; tapped Install on Play Store",
                                "tap_install", summary, providerUsed,
                            )
                            taskLogSink.finishTask(taskId, "COMPLETED", summary)
                            emitTelemetryOnce("COMPLETED")
                            return
                        }
                        if (packageInstallWaiter != null) {
                            val waitResult = packageInstallWaiter.waitAndLaunch(
                                targetPackage = installPkg,
                                appDisplayName = appLabel,
                                onStatus = { status ->
                                    updateState(
                                        AgentRuntimeState.Running(
                                            taskId = taskId,
                                            goal = redactedGoal,
                                            step = step,
                                            maxSteps = maxSteps,
                                            statusLabel = status,
                                            lastThought = "Waiting for Play Store install broadcast",
                                            activeProvider = "InstallWaiter-Local",
                                            currentApp = "Play Store",
                                        ),
                                    )
                                },
                            )
                            lastActionSummary = waitResult.detail
                            if (waitResult.launched && stepSettleMs > 0L) {
                                waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                            }
                            taskLogSink.recordStep(
                                taskId,
                                step,
                                installPkg ?: DeepLinkRegistry.PKG_PLAY_STORE,
                                "Install watcher",
                                "Waited natively for ACTION_PACKAGE_ADDED",
                                "wait_install",
                                waitResult.detail,
                                "InstallWaiter-Local",
                            )
                            continue
                        }
                    }
                }
                if (saveVisualTrace) {
                    recordVisualTraceStep(
                        taskId = taskId,
                        step = step,
                        screen = screen,
                        decision = decision,
                        execution = execution,
                        stepModeLabel = stepModeLabel,
                        stepSomBytes = stepSomBytes,
                        stepDHashBefore = stepDHashBefore,
                        stepDebugEntry = stepDebugEntry,
                        providerUsed = providerUsed,
                        stepCaptureMs = stepCaptureMs,
                        stepOcrMs = stepOcrMs,
                        stepNetworkMs = stepNetworkMs,
                        stepExecMs = stepExecMs,
                    )
                }
                debugSteps += stepDebugEntry.copy(
                    actionSignature = ExecutionStateTracker.buildActionSignature(decision),
                    shortLabel = decision.shortLabel.ifBlank { buildFallbackStepLabel(decision, targetNode) },
                    thought = decision.thought,
                    expectedOutcome = decision.expectedOutcome,
                    executionDetail = execution.detail + if (execution.isStaleTarget) " [STALE]" else "",
                )
                activeDebugStepIdx = debugSteps.lastIndex
                if (execution.isStaleTarget) {
                    val staleStop = tracker.recordStaleReobserve()
                    if (staleStop is LoopDecision.GracefulStop) {
                        updateState(AgentRuntimeState.Failed(staleStop.reason))
                        taskLogSink.finishTask(taskId, "STOPPED_STALE_SCREEN", staleStop.reason)
                        return
                    }
                    lastActionSummary = "Screen updated during planning; re-observing"
                    continue
                }
                val succeeded = execution.succeeded
                val outcomeDetail = execution.detail
                if (succeeded && goalContract.isCartTask &&
                    decision.actionType == AgentActionType.TAP &&
                    targetNode?.semanticRole == UiSemanticRole.ADD_TO_CART.wireValue
                ) {
                    taskProgress.markPendingAdd(
                        ActionPreconditionGuard.relatedProductTitle(screen, targetNode),
                    )
                }
                val stepLabel = decision.shortLabel.trim().ifEmpty {
                    buildFallbackStepLabel(decision, targetNode)
                }

                if (decision.actionType == AgentActionType.DONE) {
                    lastInterruptedContext = null
                    val summary = decision.thought.ifBlank { "Task completed" }
                    val spoken = decision.spokenResult.ifBlank { summary }
                    val prefsNow = configSource.currentConfig()

                    // Emit Completed IMMEDIATELY; run workflow extraction & Library writes non-blocking in background!
                    val willLearnHint = if (traces.count { it.verification.succeededAndVerified } >= 2) {
                        "Saved verified workflow in background"
                    } else {
                        ""
                    }

                    updateState(
                        AgentRuntimeState.Completed(
                            taskId = taskId,
                            goal = goal,
                            summary = summary,
                            spokenSummary = spoken,
                            summaryCards = decision.summaryCards,
                            capturedCount = decision.capturedItems.size,
                            learningNote = willLearnHint,
                        ),
                    )
                    lastBackgroundLearningJob = learningScope.launch {
                        runCatching {
                            taskLogSink.recordStep(
                                taskId,
                                step,
                                screen.packageName,
                                stepLabel,
                                decision.thought,
                                ExecutionStateTracker.buildActionSignature(decision),
                                outcomeDetail,
                                providerUsed,
                            )
                            learningEngine.learnFromCompletedTask(
                                goal = goal,
                                traces = traces,
                                usedMemoryIds = usedMemoryIds.toList(),
                                capturedCandidates = decision.capturedItems,
                                libraryCaptureAllowed = prefsNow.allowLibraryCapture,
                            )
                            macroCache?.saveFromCompletedTask(
                                goal = goal,
                                appPackage = screen.packageName,
                                traces = traces,
                            )
                            handleLibraryCapture(goal, decision)
                            taskLogSink.finishTask(taskId, "COMPLETED", summary)
                        }
                    }
                    emitTelemetryOnce("COMPLETED")
                    return
                }

                if (decision.actionType == AgentActionType.ASK_USER) {
                    val prompt = decision.text ?: decision.thought.ifBlank { "Needs your input" }
                    updateState(
                        AgentRuntimeState.WaitingConfirmation(
                            taskId = taskId,
                            step = step,
                            maxSteps = maxSteps,
                            prompt = "Mimore asks",
                            detail = prompt,
                            decision = decision,
                        ),
                    )
                    val resume = hudGateway.requestUserConfirmation("Continue?", prompt, decision)
                    if (!resume) {
                        lastBackgroundLearningJob = learningScope.launch {
                            runCatching {
                                learningEngine.learnFromUserOverrideOrFailure(
                                    goal = goal,
                                    screen = screen,
                                    lastDecision = decision,
                                    targetNode = targetNode,
                                    usedMemoryIds = usedMemoryIds.toList(),
                                    reason = "User stopped at clarification prompt",
                                    userExplicitlyRejected = true,
                                )
                            }
                        }
                        updateState(AgentRuntimeState.Cancelled("Stopped at user prompt"))
                        taskLogSink.finishTask(taskId, "CANCELLED", "Stopped at user prompt")
                        return
                    }
                    taskLogSink.recordStep(taskId, step, screen.packageName, stepLabel, decision.thought, "ask_user", "User confirmed", providerUsed)
                    continue
                }

                // 5. SETTLE & DEFER VERIFICATION TO NEXT LIVE OBSERVATION (or record immediate failure)
                if (!succeeded) {
                    val verification = verificationEngine.verify(
                        preScreen = screen,
                        decision = decision,
                        expectation = expectation,
                        executionSucceeded = false,
                        executionDetail = outcomeDetail,
                        postScreen = null,
                    )
                    traces += RecordedExecutionTrace(
                        stepIndex = step,
                        packageName = screen.packageName,
                        actionType = decision.actionType,
                        semanticRole = targetNode?.semanticRole ?: "screen",
                        targetLabel = targetNode?.text ?: targetNode?.desc ?: decision.text.orEmpty(),
                        resId = targetNode?.resId,
                        expectedTransition = expectation.description,
                        verification = verification,
                    )
                    lastActionSummary = "${decision.actionType.name}: ${verification.summary}"
                    val postRecord = tracker.recordVerificationOutcome(step, screen, decision, verification)
                    if (postRecord is LoopDecision.GracefulStop) {
                        lastBackgroundLearningJob = learningScope.launch {
                            runCatching {
                                learningEngine.learnFromUserOverrideOrFailure(
                                    goal = goal,
                                    screen = screen,
                                    lastDecision = decision,
                                    targetNode = targetNode,
                                    usedMemoryIds = usedMemoryIds.toList(),
                                    reason = postRecord.reason,
                                    userExplicitlyRejected = false,
                                )
                            }
                        }
                        updateState(AgentRuntimeState.Failed(postRecord.reason))
                        taskLogSink.finishTask(taskId, "FAILED", postRecord.reason)
                        return
                    }
                } else {
                    pendingVerification = PendingStepVerification(
                        step = step,
                        preScreen = screen,
                        decision = decision,
                        targetNode = targetNode,
                        expectation = expectation,
                        executionDetail = outcomeDetail,
                        providerUsed = providerUsed,
                        stepLabel = stepLabel,
                    )
                    if (stepSettleMs > 0L) {
                        perceptionGateway.awaitUiTransition(stepSettleMs)
                    }
                }
            }

            val capMessage = "Reached step limit ($maxSteps/$maxSteps) without completion"
            lastInterruptedContext = tempContext.copy(interrupted = true, updatedAtMs = System.currentTimeMillis())
            updateState(AgentRuntimeState.Failed(capMessage))
            taskLogSink.finishTask(taskId, "MAX_STEPS", capMessage)
        } catch (ce: CancellationException) {
            lastInterruptedContext = tempContext.copy(interrupted = true, updatedAtMs = System.currentTimeMillis())
            withContext(NonCancellable) {
                if (traces.isNotEmpty() || lastDecision != null) {
                    lastBackgroundLearningJob = learningScope.launch {
                        runCatching {
                            learningEngine.learnFromUserOverrideOrFailure(
                                goal = goal,
                                screen = lastScreen,
                                lastDecision = lastDecision,
                                targetNode = lastTargetNode,
                                usedMemoryIds = usedMemoryIds.toList(),
                                reason = "Task stopped by user kill switch",
                                userExplicitlyRejected = true,
                            )
                        }
                    }
                }
                taskLogSink.finishTask(taskId, "CANCELLED", "Kill switch activated")
            }
            throw ce
        } catch (t: Throwable) {
            val errMsg = t.message ?: "Unexpected agent error"
            lastInterruptedContext = tempContext.copy(interrupted = true, updatedAtMs = System.currentTimeMillis())
            updateState(AgentRuntimeState.Failed(errMsg))
            taskLogSink.finishTask(taskId, "FAILED", errMsg)
        } finally {
            if (!telemetryEmitted) {
                val fallbackOutcome = when (_state.value) {
                    is AgentRuntimeState.Completed -> "COMPLETED"
                    is AgentRuntimeState.PausedBlocked -> "PAUSED_BLOCKED"
                    is AgentRuntimeState.Cancelled -> "CANCELLED"
                    is AgentRuntimeState.Failed -> "FAILED"
                    else -> "FINISHED"
                }
                emitTelemetryOnce(fallbackOutcome)
            }
            if (saveVisualTrace) {
                val totalRunMs = (System.currentTimeMillis() - runStartedMs).coerceAtLeast(1L)
                learningScope.launch {
                    runCatching {
                        traceRecorder?.flushHtml(
                            taskId = taskId,
                            goal = redactedGoal,
                            outcome = runOutcome,
                            mode = lastPerceptionModeUsed,
                            totalTimeMs = totalRunMs,
                            failoverChain = lastFailoverReason,
                        )
                    }
                }
            } else {
                traceRecorder?.discard(taskId)
            }
            localSecretVault?.clear()
            intelligenceRetriever.clearTaskCache(taskId)
        }
    }

    private suspend fun handleLibraryCapture(goal: String, decision: AgentDecision): Int {
        val prefs = configSource.currentConfig()
        if (!prefs.allowLibraryCapture) return 0
        if (decision.capturedItems.isEmpty() && decision.summaryCards.isEmpty()) return 0
        return librarySink.saveCapturedItems(
            goal = goal,
            items = decision.capturedItems,
            summaryCards = decision.summaryCards,
        )
    }

    private suspend fun executeDecision(
        decision: AgentDecision,
        goal: String,
        currentPackage: String,
        expectedScreenHash: String,
        stepSettleMs: Long,
        currentScreen: PrunedScreen? = null,
    ): ExecutionOutcome {
        return when (decision.actionType) {
            AgentActionType.TAP -> {
                val id = decision.nodeId
                val result = when {
                    id != null -> actionGateway.tap(id, expectedScreenHash)
                    decision.xPct != null && decision.yPct != null ->
                        actionGateway.tapNormalizedCoordinates(decision.xPct, decision.yPct, expectedScreenHash)
                    else -> ActionResult.Failed("Missing node_id or coordinates for tap")
                }
                result.toOutcome()
            }
            AgentActionType.TYPE -> {
                val text = decision.text.orEmpty()
                val explicitId = decision.nodeId
                val fallbackEditableId = if (explicitId == null) {
                    currentScreen?.nodes?.firstOrNull {
                        it.nodeId > 0 && it.editable && it.enabled &&
                            it.semanticRole == UiSemanticRole.SEARCH_INPUT.wireValue
                    }?.nodeId ?: currentScreen?.nodes?.singleOrNull {
                        it.nodeId > 0 && it.editable && it.enabled
                    }?.nodeId
                } else {
                    explicitId
                }
                val res = if (fallbackEditableId != null) {
                    actionGateway.typeText(fallbackEditableId, text, submit = decision.submit, expectedScreenHash = expectedScreenHash)
                } else {
                    actionGateway.typeTextFocused(text, submit = decision.submit, expectedScreenHash = expectedScreenHash)
                }
                res.toOutcome()
            }
            AgentActionType.SCROLL -> {
                val dir = if (decision.direction.equals("up", ignoreCase = true)) {
                    ScrollDirection.UP
                } else {
                    ScrollDirection.DOWN
                }
                actionGateway.scroll(dir, decision.nodeId, expectedScreenHash).toOutcome()
            }
            AgentActionType.BACK -> actionGateway.back().toOutcome()
            AgentActionType.HOME -> actionGateway.home().toOutcome()
            AgentActionType.WAIT -> {
                if (stepSettleMs > 0L) delay(stepSettleMs * 2)
                ExecutionOutcome(true, "Waited for UI update")
            }
            AgentActionType.OPEN_APP -> {
                val rawTarget = (decision.appName ?: decision.text)?.trim().orEmpty()
                val target = rawTarget.ifEmpty {
                    tier0Gateway.resolvePackageHint("${decision.shortLabel} ${decision.thought}").orEmpty()
                }
                if (target.isEmpty()) {
                    ExecutionOutcome(false, "Missing app name for open_app")
                } else {
                    val outcome = tier0Gateway.launchApp(target)
                    if (!outcome.success &&
                        outcome.detail.contains("not installed", ignoreCase = true) &&
                        INSTALL_GOAL_REGEX.containsMatchIn(goal)
                    ) {
                        val storeOutcome = tier0Gateway.openPlayStore(target)
                        if (storeOutcome.success && stepSettleMs > 0L) {
                            waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                        }
                        ExecutionOutcome(storeOutcome.success, storeOutcome.detail)
                    } else if (outcome.success) {
                        if (stepSettleMs > 0L) {
                            waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                        }
                        // Foreground recovery guard (Log #3157): verify launch actually left com.mimore.app.
                        if (currentPackage == "com.mimore.app" && !target.equals("com.mimore.app", ignoreCase = true)) {
                            var fgState = perceptionGateway.captureScreen()
                            var fgPkg = (fgState as? PerceptionState.Ready)?.screen?.packageName.orEmpty()
                            if (fgPkg == "com.mimore.app") {
                                delay(250L)
                                val retryOutcome = tier0Gateway.launchApp(target)
                                if (retryOutcome.success && stepSettleMs > 0L) {
                                    waitForNonEmptyScreen(maxWaitMs = 1800L, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                                }
                                fgState = perceptionGateway.captureScreen()
                                fgPkg = (fgState as? PerceptionState.Ready)?.screen?.packageName.orEmpty()
                            }
                            if (fgPkg == "com.mimore.app") {
                                return ExecutionOutcome(false, "App launch did not leave Mimore (foreground still com.mimore.app)")
                            }
                        }
                        ExecutionOutcome(true, outcome.detail)
                    } else {
                        ExecutionOutcome(false, "App '$target' is not installed")
                    }
                }
            }
            AgentActionType.DEEP_LINK -> {
                val rawUri = (decision.uri ?: decision.text)?.trim().orEmpty()
                val targetPkg = decision.appName?.trim()?.takeIf { it.isNotBlank() }
                    ?.let { if (it.contains('.')) it else tier0Gateway.resolvePackageHint(it) }
                    ?: currentPackage.takeIf { it.isNotBlank() && it != "com.mimore.app" }
                if (rawUri.isEmpty()) {
                    ExecutionOutcome(false, "Missing uri for deep_link")
                } else {
                    val outcome = tier0Gateway.openDeepLink(rawUri, targetPkg)
                    if (outcome.success) {
                        if (stepSettleMs > 0L) {
                            waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
                        }
                        ExecutionOutcome(true, outcome.detail)
                    } else if (!targetPkg.isNullOrBlank()) {
                        val fallback = tier0Gateway.launchApp(targetPkg)
                        ExecutionOutcome(fallback.success, "Deep link failed; ${fallback.detail}")
                    } else {
                        ExecutionOutcome(false, outcome.detail)
                    }
                }
            }
            AgentActionType.FETCH_AND_FILL_OTP -> {
                val helper = otpHelper ?: return ExecutionOutcome(false, "OTP reflex unavailable")
                val hint = decision.text?.takeIf { it.isNotBlank() } ?: shortAppLabel(currentPackage)
                val origin = currentScreen ?: return ExecutionOutcome(false, "No active screen for OTP fill")
                val otpRes = helper.fetchAndFillOtp(hint, origin)
                ExecutionOutcome(otpRes.filled, otpRes.redactedLogMessage)
            }
            AgentActionType.OPEN_SETTINGS -> {
                val target = decision.text.orEmpty()
                val outcome = tier0Gateway.openSettings(target)
                if (outcome.success && stepSettleMs > 0L) delay(stepSettleMs)
                ExecutionOutcome(outcome.success, outcome.detail)
            }
            AgentActionType.SHARE_FILE -> {
                val keywordOrPath = decision.text.orEmpty()
                val outcome = tier0Gateway.shareLocalFile(keywordOrPath, currentPackage, null)
                ExecutionOutcome(outcome.success, outcome.detail)
            }
            AgentActionType.ASK_USER -> ExecutionOutcome(true, decision.text ?: "Waiting for user")
            AgentActionType.DONE -> ExecutionOutcome(true, decision.thought)
        }
    }

    private fun ActionResult.toOutcome(): ExecutionOutcome = when (this) {
        is ActionResult.Success -> ExecutionOutcome(true, detail)
        is ActionResult.Blocked -> ExecutionOutcome(false, reason)
        is ActionResult.Failed -> ExecutionOutcome(false, reason, isStaleTarget = isStaleTarget)
    }

    private fun buildUnavailableMessage(fallback: String? = null): String {
        return when (perceptionGateway.unavailableReason()) {
            PerceptionUnavailableReason.NO_ACTIVE_WINDOW ->
                fallback ?: "No active app window detected after transition. Return to the app and try again."
            PerceptionUnavailableReason.SERVICE_DISCONNECTED,
            PerceptionUnavailableReason.NONE,
            -> {
                if (tier0Gateway.isAccessibilitySettingEnabled()) {
                    "Accessibility service is enabled in Settings, but Android disconnected it. Open Accessibility settings and toggle Mimore OS Agent off and back on."
                } else {
                    fallback ?: "Accessibility service is off. Turn on Mimore OS Agent in Settings."
                }
            }
        }
    }

    private data class ExecutionOutcome(
        val succeeded: Boolean,
        val detail: String,
        val isStaleTarget: Boolean = false,
    )

    private fun buildFallbackStepLabel(decision: AgentDecision, targetNode: PrunedUiNode?): String {
        return when (decision.actionType) {
            AgentActionType.OPEN_APP -> "Opened ${decision.appName ?: decision.text ?: "app"}"
            AgentActionType.DEEP_LINK -> "Opened deep link"
            AgentActionType.FETCH_AND_FILL_OTP -> "Local OTP reflex"
            AgentActionType.OPEN_SETTINGS -> "Opened ${decision.text ?: ""} settings"
            AgentActionType.TYPE -> "Entered \"${decision.text.orEmpty().take(18)}\""
            AgentActionType.TAP -> "Tapped ${targetNode?.text?.take(20) ?: "control"}"
            AgentActionType.SCROLL -> "Scrolled ${decision.direction ?: "down"}"
            AgentActionType.BACK -> "Navigated back"
            AgentActionType.HOME -> "Returned home"
            AgentActionType.WAIT -> "Waited for screen"
            AgentActionType.SHARE_FILE -> "Shared ${decision.text ?: "file"}"
            AgentActionType.DONE -> "Completed task"
            AgentActionType.ASK_USER -> "Asked for input"
        }
    }

    private fun ActionResult.describe(): String = when (this) {
        is ActionResult.Success -> detail
        is ActionResult.Blocked -> reason
        is ActionResult.Failed -> reason
    }

    private fun detectBlockingPromoDismissNode(screen: PrunedScreen): PrunedUiNode? {
        val dismissLabels = setOf("skip", "not now", "maybe later", "no thanks", "dismiss")
        return screen.nodes.firstOrNull { node ->
            if (!node.clickable || !node.enabled) return@firstOrNull false
            val textLower = node.text?.trim()?.lowercase().orEmpty()
            val descLower = node.desc?.trim()?.lowercase().orEmpty()
            textLower in dismissLabels || descLower in dismissLabels
        }
    }

    private fun updateState(newState: AgentRuntimeState) {
        _state.value = newState
        hudGateway.publishState(newState)
    }

    private sealed interface InstallGuardOutcome {
        data object NotHandled : InstallGuardOutcome
        data class Continued(val detail: String) : InstallGuardOutcome
        data object Completed : InstallGuardOutcome
    }

    private suspend fun awaitPauseAndConsumeSteer(
        step: Int,
        tracker: ExecutionStateTracker,
    ): String? {
        while (isPausedByUser && currentCoroutineContext().isActive) {
            delay(120L)
        }
        val hint = pendingSteerHint ?: return null
        pendingSteerHint = null
        tracker.recordExternalNavigation(
            step = step,
            actionSignature = "user_steer",
            targetPackageOrUrl = "",
            succeeded = true,
            detail = "USER STEERING INSTRUCTION (prioritize immediately): $hint",
        )
        return "USER STEERING INSTRUCTION: $hint"
    }

    private suspend fun completeGoalWithStep(
        taskId: Long,
        goal: String,
        step: Int,
        packageName: String,
        shortLabel: String,
        actionSig: String,
        summary: String,
        provider: String,
    ) {
        updateState(AgentRuntimeState.Completed(taskId, goal, summary, summary))
        taskLogSink.recordStep(taskId, step, packageName, shortLabel, summary, actionSig, summary, provider)
        taskLogSink.finishTask(taskId, "COMPLETED", summary)
    }

    private suspend fun handleInstallInProgress(
        tappedStoreInstall: Boolean,
        screen: PrunedScreen,
        lastInstalledTargetPkg: String?,
        fallbackTargetPkg: String?,
        redactedGoal: String,
        goal: String,
        taskId: Long,
        step: Int,
        maxSteps: Int,
        stepSettleMs: Long,
    ): InstallGuardOutcome {
        if ((!tappedStoreInstall && screen.packageName != DeepLinkRegistry.PKG_PLAY_STORE) ||
            !isInstallInProgressScreen(screen)
        ) {
            return InstallGuardOutcome.NotHandled
        }
        val installPkg = lastInstalledTargetPkg ?: fallbackTargetPkg?.takeIf { it != DeepLinkRegistry.PKG_PLAY_STORE }
        val appLabel = installPkg?.let(::shortAppLabel) ?: "app"
        if (!OPEN_AFTER_INSTALL_REGEX.containsMatchIn(redactedGoal)) {
            completeGoalWithStep(
                taskId, goal, step, screen.packageName, "Install in progress",
                "install_started", "Started installing $appLabel.", "InstallGuard-Local",
            )
            return InstallGuardOutcome.Completed
        }
        val waiter = packageInstallWaiter ?: return InstallGuardOutcome.NotHandled
        val waitResult = waiter.waitAndLaunch(
            targetPackage = installPkg,
            appDisplayName = appLabel,
            onStatus = { status ->
                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId, goal = redactedGoal, step = step, maxSteps = maxSteps,
                        statusLabel = status, lastThought = "Waiting for active install to complete",
                        activeProvider = "InstallWaiter-Local", currentApp = "Play Store",
                    ),
                )
            },
        )
        if (waitResult.launched && stepSettleMs > 0L) {
            waitForNonEmptyScreen(maxWaitMs = SPLASH_POLL_MAX_MS, pollIntervalMs = SPLASH_POLL_INTERVAL_MS)
        }
        return InstallGuardOutcome.Continued(waitResult.detail)
    }

    private fun applySelfAppGuard(
        goal: String,
        screen: PrunedScreen,
        targetPackage: String?,
        decision: AgentDecision,
    ): AgentDecision {
        val isSelfAppTask = Regex(
            """\b(mimore|privacy|library|memory|profile|theme|dark mode|light mode)\b""",
            RegexOption.IGNORE_CASE,
        ).containsMatchIn(goal)
        if (isSelfAppTask || screen.packageName != "com.mimore.app") return decision
        if (decision.actionType in setOf(
                AgentActionType.OPEN_APP,
                AgentActionType.DEEP_LINK,
                AgentActionType.DONE,
                AgentActionType.ASK_USER,
                AgentActionType.HOME,
            )
        ) {
            return decision
        }
        return if (!targetPackage.isNullOrBlank()) {
            AgentDecision(
                shortLabel = "Opening ${shortAppLabel(targetPackage)}",
                thought = "Leave Mimore and launch target app directly",
                action = "open_app",
                appName = shortAppLabel(targetPackage),
                text = targetPackage,
            )
        } else {
            AgentDecision(
                shortLabel = "Going Home",
                thought = "Avoid interacting with Mimore's own interface during task",
                action = "home",
            )
        }
    }

    private fun resolveRunningStepTitle(
        decision: AgentDecision,
        targetNode: PrunedUiNode?,
        activeAppLabel: String,
    ): String {
        val targetAppName = if (decision.actionType == AgentActionType.OPEN_APP) {
            val raw = (decision.appName ?: decision.text).orEmpty().trim()
            if (raw.contains('.')) shortAppLabel(raw) else raw.ifBlank { activeAppLabel }
        } else {
            activeAppLabel
        }
        return AppLabelResolver.formatStepTitle(
            actionType = decision.actionType.name,
            appLabel = targetAppName,
            targetText = targetNode?.text?.takeIf { it.isNotBlank() } ?: targetNode?.desc,
            queryText = if (decision.actionType == AgentActionType.TYPE) decision.text else null,
        )
    }

    private fun shortAppLabel(packageName: String): String {
        if (packageName.isBlank()) return "Phone"
        return appLabelResolver?.resolve(packageName) ?: AppLabelResolver.fallbackHumanLabel(packageName)
    }

    private data class PendingStepVerification(
        val step: Int,
        val preScreen: PrunedScreen,
        val decision: AgentDecision,
        val targetNode: PrunedUiNode?,
        val expectation: com.mimore.app.intelligence.verification.ExpectedTransition,
        val executionDetail: String,
        val providerUsed: String,
        val stepLabel: String,
    )

    private suspend fun waitForNonEmptyScreen(
        maxWaitMs: Long = SPLASH_POLL_MAX_MS,
        pollIntervalMs: Long = SPLASH_POLL_INTERVAL_MS,
    ) {
        var elapsed = 0L
        while (elapsed < maxWaitMs) {
            delay(pollIntervalMs)
            elapsed += pollIntervalMs
            val state = perceptionGateway.captureScreen()
            if (state is PerceptionState.Blocked) {
                return
            }
            if (state is PerceptionState.Ready && state.screen.nodes.isNotEmpty() && !state.screen.isLoading) {
                // Quick dHash visual stability settle if the screen is still animating (capped at 2200ms).
                perceptionGateway.awaitVisualStability(
                    maxWaitMs = (2200L - elapsed).coerceAtLeast(300L),
                    debounceMs = 250L,
                )
                return
            }
        }
    }

    private sealed interface YouTubeGuardOutcome {
        data object NotHandled : YouTubeGuardOutcome
        data class Continued(val detail: String) : YouTubeGuardOutcome
        data object Completed : YouTubeGuardOutcome
    }

    private suspend fun handleYouTubePlayerGuard(
        taskId: Long,
        goal: String,
        redactedGoal: String,
        screen: PrunedScreen,
        step: Int,
        maxSteps: Int,
        activeAppLabel: String,
    ): YouTubeGuardOutcome {
        if (screen.navigationState == ScreenNavigationState.VIDEO_AD) {
            val skipNode = screen.nodes.firstOrNull { node ->
                node.enabled && node.clickable && (
                    node.resId.orEmpty().contains("skip_ad_button", ignoreCase = true) ||
                        node.text?.contains("skip ad", ignoreCase = true) == true ||
                        node.desc?.contains("skip ad", ignoreCase = true) == true
                    )
            }
            if (skipNode != null) {
                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId,
                        goal = goal,
                        step = step,
                        maxSteps = maxSteps,
                        statusLabel = "Skipping ad",
                        lastThought = "Tapping Skip ad button on YouTube",
                        activeProvider = "YouTubeGuard-Local",
                        currentApp = activeAppLabel,
                    ),
                )
                val skipRes = actionGateway.tap(skipNode.nodeId, screen.screenHash)
                val detail = "Skipped YouTube ad: ${skipRes.describe()}"
                taskLogSink.recordStep(
                    taskId,
                    step,
                    screen.packageName,
                    "Skipped ad",
                    "Tapped skip_ad_button",
                    "tap(${skipNode.nodeId})",
                    detail,
                    "YouTubeGuard-Local",
                )
                return YouTubeGuardOutcome.Continued(detail)
            }
            updateState(
                AgentRuntimeState.Running(
                    taskId = taskId,
                    goal = goal,
                    step = step,
                    maxSteps = maxSteps,
                    statusLabel = "Waiting for ad",
                    lastThought = "YouTube ad playing; waiting for skip button",
                    activeProvider = "YouTubeGuard-Local",
                    currentApp = activeAppLabel,
                ),
            )
            delay(3_000L)
            return YouTubeGuardOutcome.Continued("Waiting 3s for YouTube ad to finish or become skippable")
        }

        if (screen.navigationState == ScreenNavigationState.VIDEO_PLAYER && isYouTubePlayGoalSatisfied(redactedGoal, screen)) {
            completeGoalWithStep(
                taskId = taskId,
                goal = goal,
                step = step,
                packageName = screen.packageName,
                shortLabel = "Playing video",
                actionSig = "yt_playing_done",
                summary = "Now playing your video on YouTube.",
                provider = "YouTubeGuard-Local",
            )
            return YouTubeGuardOutcome.Completed
        }
        return YouTubeGuardOutcome.NotHandled
    }

    private suspend fun recordVisualTraceStep(
        taskId: Long,
        step: Int,
        screen: PrunedScreen,
        decision: AgentDecision,
        execution: ExecutionOutcome,
        stepModeLabel: String,
        stepSomBytes: ByteArray?,
        stepDHashBefore: Long?,
        stepDebugEntry: StepDebugTrace,
        providerUsed: String,
        stepCaptureMs: Long,
        stepOcrMs: Long,
        stepNetworkMs: Long,
        stepExecMs: Long,
    ) {
        // Bind crosshair strictly to THIS step's executed tap coordinates — never carry over previous steps.
        val tapCoords = if (decision.actionType == AgentActionType.TAP && !execution.isStaleTarget) {
            actionGateway.lastTapNormalizedXY() ?: if (execution.succeeded && decision.xPct != null && decision.yPct != null) {
                decision.xPct to decision.yPct
            } else {
                null
            }
        } else {
            null
        }
        val afterDHash = if (stepDHashBefore != null) perceptionGateway.captureDHash() else null
        val compactJson = """{"action":"${decision.action}","node_id":${decision.nodeId},"x_pct":${decision.xPct},"y_pct":${decision.yPct},"text":${decision.text?.let { "\"$it\"" } ?: "null"},"thought":"${decision.thought.replace("\"", "'")}"}"""
        val tracePrunedXml = localSecretVault?.maskSecretsInText(screen.compactText) ?: screen.compactText
        val traceModelJson = localSecretVault?.maskSecretsInText(compactJson) ?: compactJson
        val traceActionSummary = localSecretVault?.maskSecretsInText(execution.detail) ?: execution.detail
        traceRecorder?.recordStep(
            taskId = taskId,
            step = VisualTraceStep(
                step = step,
                packageName = screen.packageName,
                perceptionMode = stepModeLabel,
                somJpegBytes = stepSomBytes,
                tapXNorm = tapCoords?.first,
                tapYNorm = tapCoords?.second,
                dHashBefore = stepDHashBefore,
                dHashAfter = afterDHash,
                nodesCount = screen.nodes.size,
                clickableCount = screen.clickableCount,
                ocrCount = screen.ocrEnrichedCount,
                prunedXml = tracePrunedXml,
                rawModelJson = traceModelJson,
                providerAttempts = stepDebugEntry.backendAttempts.joinToString(" -> ") {
                    "${it.provider}:${if (it.ok) "OK(${it.latencyMs}ms)" else "ERR(${it.status ?: "?"})"}"
                }.ifBlank { providerUsed },
                actionSummary = traceActionSummary,
                captureMs = stepCaptureMs,
                ocrMs = stepOcrMs,
                networkMs = stepNetworkMs,
                llmMs = stepDebugEntry.backendLatencyMs,
                execMs = stepExecMs,
            ),
        )
    }

    companion object {
        private const val STEP_SETTLE_DELAY_MS = 550L
        private const val POST_ACTION_VERIFY_DELAY_MS = 400L
        private const val SPLASH_POLL_MAX_MS = 1500L
        private const val SPLASH_POLL_INTERVAL_MS = 300L
        private val INSTALL_GOAL_REGEX = Regex("""\b(install|download|play\s*store|get\s+app)\b""", RegexOption.IGNORE_CASE)
        private val OPEN_AFTER_INSTALL_REGEX = Regex("""\b(open|login|log\s*in|sign\s*in|use|search|order|browse|otp|send|share|play)\b""", RegexOption.IGNORE_CASE)
        private val INSTALL_PROGRESS_REGEX = Regex("""\b(?:pending|downloading|installing|\d{1,3}%)\b""", RegexOption.IGNORE_CASE)

        fun isInstallInProgressScreen(screen: PrunedScreen): Boolean {
            val combined = screen.nodes.joinToString(" ") {
                listOfNotNull(it.text, it.desc).joinToString(" ")
            }
            if (INSTALL_PROGRESS_REGEX.containsMatchIn(combined)) return true
            val hasCancel = screen.nodes.any {
                it.text?.trim().equals("cancel", true) || it.desc?.trim().equals("cancel", true)
            }
            val hasDisabledOpenOrUninstall = screen.nodes.any {
                !it.enabled && (
                    it.text?.trim().equals("open", true) ||
                        it.text?.trim().equals("uninstall", true) ||
                        it.desc?.trim().equals("open", true)
                    )
            }
            return hasCancel && hasDisabledOpenOrUninstall
        }
        private const val TEMP_RESUME_WINDOW_MS = 20 * 60 * 1000L
        private const val PURGE_COOLDOWN_MS = 15 * 60 * 1000L
        private const val DEVICE_OBSERVE_COOLDOWN_MS = 10 * 60 * 1000L

        private val MULTI_APP_WORKFLOW_REGEX = Regex(
            """\b(install|download|login|log\s*in|sign\s*in|otp|share|send|add\s+.*\bcart|checkout|order|compare)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val CLAUSE_SPLIT_REGEX = Regex("""\s*(?:,|;|\band\b|\bthen\b)\s*""", RegexOption.IGNORE_CASE)

        fun computeDynamicStepBudget(goal: String, configuredCap: Int = 15): Int {
            val lower = goal.lowercase()
            val mentionedApps = DeepLinkRegistry.KNOWN_PACKAGES.keys.count { key ->
                key.length >= 3 && Regex("""\b${Regex.escape(key)}\b""").containsMatchIn(lower)
            }
            val clauseCount = CLAUSE_SPLIT_REGEX.split(goal).count { it.trim().length >= 4 }
            val isComplex = mentionedApps >= 2 ||
                clauseCount >= 3 ||
                MULTI_APP_WORKFLOW_REGEX.containsMatchIn(lower)
            return if (isComplex) maxOf(configuredCap, 28).coerceAtMost(30) else configuredCap.coerceIn(1, 30)
        }

        private val YT_PLAY_GOAL_REGEX = Regex(
            """\b(?:play|watch)\s+(.+?)(?:\s+on\s+youtube|\s+in\s+youtube|\s*$)|(?:youtube).*?\b(?:play|watch)\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val YT_TIME_REGEX = Regex("""\b\d+\s+minutes?\s+\d+\s+seconds?\b|\b\d{1,2}:\d{2}\b""", RegexOption.IGNORE_CASE)
        private val YT_STOP_WORDS = setOf("play", "watch", "on", "in", "the", "a", "an", "song", "video", "music", "official", "youtube", "by", "from")

        fun isYouTubePlayGoalSatisfied(goal: String, screen: PrunedScreen): Boolean {
            if (screen.navigationState != ScreenNavigationState.VIDEO_PLAYER) return false
            if (!screen.packageName.contains("youtube", ignoreCase = true)) return false
            val match = YT_PLAY_GOAL_REGEX.find(goal.trim()) ?: return false
            val rawQuery = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
            val tokens = Regex("""[a-z0-9]{3,}""").findAll(rawQuery.lowercase())
                .map { it.value }
                .filter { it !in YT_STOP_WORDS }
                .toList()
            val allText = screen.nodes.joinToString(" ") {
                listOfNotNull(it.text, it.desc).joinToString(" ")
            }.lowercase()
            val hasPlaybackActive = allText.contains("pause video") || YT_TIME_REGEX.containsMatchIn(allText)
            if (!hasPlaybackActive) return false
            return tokens.isEmpty() || tokens.any { tok -> allText.contains(tok) }
        }
    }
}
