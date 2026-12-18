package com.mimore.app.brain

import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.ActionExecutor
import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.DeviceContextCollector
import com.mimore.app.perception.HardBlockGuard
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScrollDirection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
 * Context-aware Observe -> Think -> Check Permission -> Act orchestrator
 * with execution-state tracking, action blacklisting, and graceful loop exit.
 */
@Singleton
class AgentOrchestrator @Inject constructor(
    private val accessibilityBridge: AccessibilityBridge,
    private val actionExecutor: ActionExecutor,
    private val deviceContextCollector: DeviceContextCollector,
    private val modelRouter: ModelRouter,
    private val piiRedactor: PiiRedactor,
    private val configSource: BackendConfigSource,
    private val tier0Gateway: Tier0Gateway,
    private val hudGateway: HudGateway,
    private val taskLogSink: TaskLogSink,
    private val librarySink: LibrarySink,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<AgentRuntimeState>(AgentRuntimeState.Idle)
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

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
        val cappedSteps = (maxSteps ?: configuredCap).coerceIn(1, 20)

        activeJob = scope.launch {
            runTaskLoop(
                goal = trimmedGoal,
                vipAutoApproved = vipAutoApproved,
                maxSteps = cappedSteps,
                inputMode = inputMode,
            )
        }
    }

    fun killSwitch() {
        activeJob?.cancel()
        activeJob = null
        updateState(AgentRuntimeState.Cancelled("Kill switch activated"))
    }

    fun dismissResult() {
        if (activeJob?.isActive != true) {
            updateState(AgentRuntimeState.Idle)
            hudGateway.hideHud()
        }
    }

    private suspend fun runTaskLoop(
        goal: String,
        vipAutoApproved: Boolean,
        maxSteps: Int,
        inputMode: String,
    ) {
        val taskId = taskLogSink.startTask(goal)
        val tracker = ExecutionStateTracker()
        hudGateway.showHud()

        var lastActionSummary = ""

        try {
            tier0Gateway.resolvePackageHint(goal)?.let { pkg ->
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
                lastActionSummary = launched.detail
                taskLogSink.recordStep(taskId, 0, pkg, "Opened $appLabel", "Tier 0 app launch", "open_app", launched.detail, "Tier0")
                if (launched.success) {
                    delay(1200)
                }
            }

            for (step in 1..maxSteps) {
                if (!scope.isActive) break

                // 1. OBSERVE
                var screen = when (val perception = accessibilityBridge.captureScreen()) {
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
                        val msg = "Accessibility service is off. Turn on Mimore OS Agent in Settings."
                        updateState(AgentRuntimeState.Failed(msg))
                        taskLogSink.finishTask(taskId, "FAILED", msg)
                        return
                    }
                    is PerceptionState.Ready -> perception.screen
                }

                tracker.onScreenObserved(screen)

                val activeAppLabel = shortAppLabel(screen.packageName)

                // If screen is clearly loading with zero clickable controls, wait briefly.
                if (screen.isLoading && screen.clickableCount == 0 && !tracker.isInStallOrLoop) {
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
                    delay(900)
                    continue
                }

                // One-time promo/overlay dismissal reflex per screen fingerprint.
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
                            goal = goal,
                            step = step,
                            maxSteps = maxSteps,
                            statusLabel = "Clearing popup",
                            lastThought = "Dismissing overlay (${popupDismissNode.text ?: popupDismissNode.desc})",
                            activeProvider = "Tier0-Reflex",
                            currentApp = activeAppLabel,
                        ),
                    )
                    val dismissResult = actionExecutor.tap(popupDismissNode.nodeId)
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
                    delay(750)
                    continue
                }

                val needsScreenshot = screen.isEmptyOrUnclickable || tracker.isInStallOrLoop
                val screenshotBytes = if (needsScreenshot) {
                    accessibilityBridge.captureCompressedScreenshot()
                } else {
                    null
                }

                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId,
                        goal = goal,
                        step = step,
                        maxSteps = maxSteps,
                        statusLabel = "Thinking in $activeAppLabel",
                        lastThought = lastActionSummary.ifBlank { "Analyzing screen context" },
                        currentApp = activeAppLabel,
                    ),
                )

                // 2. THINK (Device-aware + execution trace + blocked actions)
                val deviceContext = withContext(Dispatchers.IO) {
                    deviceContextCollector.collect(screen.packageName)
                }
                val prefs = configSource.currentConfig()
                val safeGoal = piiRedactor.redactText(goal)
                val request = ModelRequest(
                    goal = safeGoal,
                    step = step,
                    maxSteps = maxSteps,
                    prunedScreenText = screen.compactText,
                    previousActionSummary = lastActionSummary,
                    stepHistory = tracker.stepHistory,
                    blockedActions = tracker.blockedActionsFor(screen),
                    deviceContext = deviceContext,
                    screenshotJpegBytes = screenshotBytes,
                    requiresPlanning = step == 1,
                    isLoopRecovery = tracker.isInStallOrLoop,
                    isDeviceLocked = deviceContext.isDeviceLocked,
                    voicePersona = prefs.voicePersona.wireValue,
                    languageStyle = prefs.voiceLanguageStyle.wireValue,
                    inputMode = inputMode,
                )

                val routedResult = modelRouter.routeAndInfer(request)
                if (routedResult.isFailure) {
                    val errMsg = routedResult.exceptionOrNull()?.message ?: "Backend request failed"
                    updateState(AgentRuntimeState.Failed(errMsg))
                    taskLogSink.finishTask(taskId, "FAILED", errMsg)
                    return
                }

                val modelResult = routedResult.getOrThrow()
                var decision = modelResult.decision
                var activeProviderName = modelResult.providerUsed

                // A planner's DONE is a claim, not proof. Refresh the screen and ask
                // a separate verifier pass to confirm the requested outcome from evidence.
                if (decision.actionType == AgentActionType.DONE) {
                    screen = when (val latest = accessibilityBridge.captureScreen()) {
                        is PerceptionState.Ready -> latest.screen
                        is PerceptionState.Blocked -> {
                            updateState(AgentRuntimeState.PausedBlocked(latest.packageName, latest.message))
                            taskLogSink.finishTask(taskId, "COMPLETION_UNVERIFIED", latest.message)
                            return
                        }
                        PerceptionState.Unavailable -> {
                            val message = "Could not refresh the screen to verify task completion."
                            updateState(AgentRuntimeState.Failed(message))
                            taskLogSink.finishTask(taskId, "COMPLETION_UNVERIFIED", message)
                            return
                        }
                    }

                    val verificationRequest = request.copy(
                        prunedScreenText = screen.compactText,
                        stepHistory = tracker.stepHistory + "Completion verifier: re-check the goal against the current screen.",
                        blockedActions = tracker.blockedActionsFor(screen),
                        screenshotJpegBytes = if (screen.isEmptyOrUnclickable) {
                            request.screenshotJpegBytes ?: accessibilityBridge.captureCompressedScreenshot()
                        } else {
                            null
                        },
                        requiresPlanning = false,
                        isLoopRecovery = tracker.isInStallOrLoop,
                        isCompletionCheck = true,
                    )
                    val verificationResult = modelRouter.routeAndInfer(verificationRequest)
                    if (verificationResult.isFailure) {
                        val message = "Completion could not be independently verified: " +
                            (verificationResult.exceptionOrNull()?.message ?: "verification request failed")
                        updateState(AgentRuntimeState.Failed(message))
                        taskLogSink.finishTask(taskId, "COMPLETION_UNVERIFIED", message)
                        return
                    }

                    val proposedCompletion = decision
                    val verifier = verificationResult.getOrThrow()
                    activeProviderName = "${modelResult.providerUsed} + verifier: ${verifier.providerUsed}"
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

                // Loop-prevention safeguard before execution
                when (val loopEval = tracker.evaluateProposedAction(screen, decision)) {
                    is LoopDecision.GracefulStop -> {
                        updateState(AgentRuntimeState.Failed(loopEval.reason))
                        taskLogSink.finishTask(taskId, "STOPPED_LOOP_GUARD", loopEval.reason)
                        return
                    }
                    is LoopDecision.ForceRecovery -> {
                        if (loopEval.fallbackAction != null) {
                            decision = loopEval.fallbackAction
                        } else {
                            val recoverMsg = "Stopped gracefully: repeated stalled action on $activeAppLabel."
                            updateState(AgentRuntimeState.Failed(recoverMsg))
                            taskLogSink.finishTask(taskId, "STOPPED_LOOP_GUARD", recoverMsg)
                            return
                        }
                    }
                    LoopDecision.Proceed -> Unit
                }

                val targetNode = decision.nodeId?.let { id -> screen.nodes.firstOrNull { it.nodeId == id } }

                // 3. CHECK PERMISSION
                val strictConfirm = configSource.currentConfig().strictLevel3Confirm
                val permissionLevel = PermissionEvaluator.classify(
                    decision = decision,
                    targetNode = targetNode,
                    vipAutoApproved = vipAutoApproved,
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
                        updateState(AgentRuntimeState.Cancelled(cancelMsg))
                        taskLogSink.finishTask(taskId, "CANCELLED", cancelMsg)
                        return
                    }
                }

                // 4. ACT
                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId,
                        goal = goal,
                        step = step,
                        maxSteps = maxSteps,
                        statusLabel = "${decision.actionType.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }} in $activeAppLabel",
                        lastThought = decision.thought,
                        activeProvider = activeProviderName,
                        currentApp = activeAppLabel,
                    ),
                )

                val execution = executeDecision(decision, screen.packageName, screen.screenHash)
                var succeeded = execution.first
                var outcomeDetail = execution.second
                if (succeeded && requiresVisibleTransition(decision)) {
                    succeeded = waitForVisibleTransition(screen)
                    outcomeDetail = if (succeeded) {
                        "$outcomeDetail; visible UI transition verified"
                    } else {
                        "$outcomeDetail; no visible UI transition detected"
                    }
                }
                lastActionSummary = "${decision.actionType.name}: $outcomeDetail"
                val stepLabel = decision.shortLabel.trim().ifEmpty {
                    when (decision.actionType) {
                        AgentActionType.OPEN_APP -> "Opened ${decision.text ?: "app"}"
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
                taskLogSink.recordStep(
                    taskId = taskId,
                    step = step,
                    packageName = screen.packageName,
                    shortLabel = stepLabel,
                    thought = decision.thought,
                    action = ExecutionStateTracker.buildActionSignature(decision),
                    result = outcomeDetail,
                    provider = activeProviderName,
                )

                if (decision.actionType == AgentActionType.DONE) {
                    val summary = decision.thought.ifBlank { "Task completed" }
                    val spoken = decision.spokenResult.ifBlank { summary }
                    val capturedCount = handleLibraryCapture(goal, decision)
                    updateState(
                        AgentRuntimeState.Completed(
                            taskId = taskId,
                            goal = goal,
                            summary = summary,
                            spokenSummary = spoken,
                            summaryCards = decision.summaryCards,
                            capturedCount = capturedCount,
                        ),
                    )
                    taskLogSink.finishTask(taskId, "COMPLETED", summary)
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
                        updateState(AgentRuntimeState.Cancelled("Stopped at user prompt"))
                        taskLogSink.finishTask(taskId, "CANCELLED", "Stopped at user prompt")
                        return
                    }
                }

                val postRecord = tracker.recordOutcome(step, screen, decision, succeeded, outcomeDetail)
                if (postRecord is LoopDecision.GracefulStop) {
                    updateState(AgentRuntimeState.Failed(postRecord.reason))
                    taskLogSink.finishTask(taskId, "FAILED", postRecord.reason)
                    return
                }

                delay(STEP_SETTLE_DELAY_MS)
            }

            val capMessage = "Reached step limit ($maxSteps/$maxSteps) without completion"
            updateState(AgentRuntimeState.Failed(capMessage))
            taskLogSink.finishTask(taskId, "MAX_STEPS", capMessage)
        } catch (ce: CancellationException) {
            taskLogSink.finishTask(taskId, "CANCELLED", "Kill switch activated")
            throw ce
        } catch (t: Throwable) {
            val errMsg = t.message ?: "Unexpected agent error"
            updateState(AgentRuntimeState.Failed(errMsg))
            taskLogSink.finishTask(taskId, "FAILED", errMsg)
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
        currentPackage: String,
        expectedScreenHash: String,
    ): Pair<Boolean, String> {
        return when (decision.actionType) {
            AgentActionType.TAP -> {
                val id = decision.nodeId
                val result = when {
                    id != null -> actionExecutor.tap(id, expectedScreenHash)
                    decision.xPct != null && decision.yPct != null ->
                        actionExecutor.tapNormalizedCoordinates(decision.xPct, decision.yPct, expectedScreenHash)
                    else -> ActionResult.Failed("Missing node_id or coordinates for tap")
                }
                (result is ActionResult.Success) to result.describe()
            }
            AgentActionType.TYPE -> {
                val id = decision.nodeId ?: return false to "Missing node_id for type"
                val text = decision.text.orEmpty()
                val result = actionExecutor.typeText(
                    id,
                    text,
                    submit = decision.submit,
                    expectedScreenHash = expectedScreenHash,
                )
                (result is ActionResult.Success) to result.describe()
            }
            AgentActionType.SCROLL -> {
                val dir = if (decision.direction.equals("up", ignoreCase = true)) {
                    ScrollDirection.UP
                } else {
                    ScrollDirection.DOWN
                }
                val result = actionExecutor.scroll(
                    dir,
                    decision.nodeId,
                    expectedScreenHash = expectedScreenHash,
                )
                (result is ActionResult.Success) to result.describe()
            }
            AgentActionType.BACK -> {
                val r = actionExecutor.back()
                (r is ActionResult.Success) to r.describe()
            }
            AgentActionType.HOME -> {
                val r = actionExecutor.home()
                (r is ActionResult.Success) to r.describe()
            }
            AgentActionType.WAIT -> {
                delay(1400)
                true to "Waited for UI update"
            }
            AgentActionType.OPEN_APP -> {
                val target = decision.text.orEmpty()
                val outcome = tier0Gateway.launchApp(target)
                if (outcome.success) delay(900)
                outcome.success to outcome.detail
            }
            AgentActionType.OPEN_SETTINGS -> {
                val target = decision.text.orEmpty()
                val outcome = tier0Gateway.openSettings(target)
                if (outcome.success) delay(800)
                outcome.success to outcome.detail
            }
            AgentActionType.SHARE_FILE -> {
                val keywordOrPath = decision.text.orEmpty()
                val outcome = tier0Gateway.shareLocalFile(keywordOrPath, currentPackage, null)
                outcome.success to outcome.detail
            }
            AgentActionType.ASK_USER -> true to (decision.text ?: "Waiting for user")
            AgentActionType.DONE -> true to decision.thought
        }
    }

    private fun requiresVisibleTransition(decision: AgentDecision): Boolean {
        return when (decision.actionType) {
            AgentActionType.TAP,
            AgentActionType.SCROLL,
            AgentActionType.BACK,
            AgentActionType.HOME,
            AgentActionType.OPEN_APP,
            AgentActionType.OPEN_SETTINGS,
            AgentActionType.SHARE_FILE -> true
            AgentActionType.TYPE -> decision.submit
            else -> false
        }
    }

    private suspend fun waitForVisibleTransition(before: PrunedScreen): Boolean {
        repeat(4) { attempt ->
            delay(250L + attempt * 180L)
            when (val perception = accessibilityBridge.captureScreen()) {
                is PerceptionState.Ready -> {
                    val after = perception.screen
                    if (after.packageName != before.packageName || after.screenHash != before.screenHash) {
                        return true
                    }
                }
                is PerceptionState.Blocked -> return false
                PerceptionState.Unavailable -> Unit
            }
        }
        return false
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

    private fun shortAppLabel(packageName: String): String {
        if (packageName.isBlank()) return "phone"
        return when {
            packageName.contains("zomato", ignoreCase = true) -> "Zomato"
            packageName.contains("whatsapp", ignoreCase = true) -> "WhatsApp"
            packageName.contains("swiggy", ignoreCase = true) -> "Swiggy"
            packageName.contains("chrome", ignoreCase = true) -> "Chrome"
            else -> packageName.substringAfterLast('.')
                .replaceFirstChar { it.uppercase() }
                .take(14)
        }
    }

    companion object {
        private const val STEP_SETTLE_DELAY_MS = 550L
    }
}
