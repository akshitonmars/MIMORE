package com.mimore.app.brain

import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.ActionExecutor
import com.mimore.app.perception.ActionResult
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
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Core Observe -> Think -> Check Permission -> Act loop.
 * Enforces maxSteps = 15, Level 4 hard-block protection, Level 3 confirmations,
 * loop detection with screenshot escalation, and an instant kill switch.
 */
@Singleton
class AgentOrchestrator @Inject constructor(
    private val accessibilityBridge: AccessibilityBridge,
    private val actionExecutor: ActionExecutor,
    private val modelRouter: ModelRouter,
    private val piiRedactor: PiiRedactor,
    private val tier0Gateway: Tier0Gateway,
    private val hudGateway: HudGateway,
    private val taskLogSink: TaskLogSink,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow<AgentRuntimeState>(AgentRuntimeState.Idle)
    val state: StateFlow<AgentRuntimeState> = _state.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    fun startTask(
        goal: String,
        vipAutoApproved: Boolean = false,
        maxSteps: Int = DEFAULT_MAX_STEPS,
    ) {
        val trimmedGoal = goal.trim()
        if (trimmedGoal.isEmpty()) return

        activeJob?.cancel()
        val cappedSteps = maxSteps.coerceIn(1, DEFAULT_MAX_STEPS)

        activeJob = scope.launch {
            runTaskLoop(
                goal = trimmedGoal,
                vipAutoApproved = vipAutoApproved,
                maxSteps = cappedSteps,
            )
        }
    }

    fun killSwitch() {
        activeJob?.cancel()
        activeJob = null
        val cancelled = AgentRuntimeState.Cancelled("Kill switch activated")
        updateState(cancelled)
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
    ) {
        val taskId = taskLogSink.startTask(goal)
        hudGateway.showHud()

        var lastScreenHash: String? = null
        var sameScreenCount = 0
        var lastActionSignature = ""
        var sameActionCount = 0
        var lastActionSummary = ""

        try {
            // Tier 0 deterministic launch shortcut if goal explicitly targets a known app on step 0.
            tier0Gateway.resolvePackageHint(goal)?.let { pkg ->
                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId,
                        goal = goal,
                        step = 1,
                        maxSteps = maxSteps,
                        statusLabel = "OPENING ${shortAppLabel(pkg)}",
                        lastThought = "Launching target app via Tier 0 intent",
                    ),
                )
                val launched = tier0Gateway.launchApp(pkg)
                lastActionSummary = launched.detail
                taskLogSink.recordStep(taskId, 0, pkg, "Tier 0 app launch", "open_app", launched.detail, "Tier0")
                if (launched.success) {
                    delay(1200)
                }
            }

            for (step in 1..maxSteps) {
                if (!scope.isActive) break

                // 1. OBSERVE
                val perception = accessibilityBridge.captureScreen()
                val screen: PrunedScreen = when (perception) {
                    is PerceptionState.Blocked -> {
                        val blockedState = AgentRuntimeState.PausedBlocked(
                            packageName = perception.packageName,
                            message = perception.message,
                        )
                        updateState(blockedState)
                        taskLogSink.recordStep(
                            taskId,
                            step,
                            perception.packageName,
                            "HardBlockGuard triggered",
                            "blocked",
                            perception.message,
                            "Guard",
                        )
                        taskLogSink.finishTask(taskId, "PAUSED_BLOCKED", perception.message)
                        return
                    }
                    PerceptionState.Unavailable -> {
                        val msg = "Accessibility service not connected. Enable Mimore OS Agent in Settings."
                        updateState(AgentRuntimeState.Failed(msg))
                        taskLogSink.finishTask(taskId, "FAILED", msg)
                        return
                    }
                    is PerceptionState.Ready -> perception.screen
                }

                // Loop detection
                if (screen.screenHash == lastScreenHash) {
                    sameScreenCount++
                } else {
                    sameScreenCount = 0
                }
                lastScreenHash = screen.screenHash

                val needsScreenshot = screen.isEmptyOrUnclickable || sameScreenCount >= 2 || sameActionCount >= 2
                val screenshotBytes = if (needsScreenshot) {
                    accessibilityBridge.captureCompressedScreenshot()
                } else {
                    null
                }

                // Fast deterministic popup-dismissal reflex before spending an LLM call if a known promo modal blocks screen.
                val popupDismissNode = detectBlockingPromoDismissNode(screen)
                if (popupDismissNode != null && sameScreenCount < 2) {
                    updateState(
                        AgentRuntimeState.Running(
                            taskId = taskId,
                            goal = goal,
                            step = step,
                            maxSteps = maxSteps,
                            statusLabel = "DISMISSING POPUP",
                            lastThought = "Clearing promo overlay (${popupDismissNode.text ?: popupDismissNode.desc})",
                            activeProvider = "Tier0-Reflex",
                        ),
                    )
                    val dismissResult = actionExecutor.tap(popupDismissNode.nodeId)
                    lastActionSummary = "Dismissed popup #${popupDismissNode.nodeId}: $dismissResult"
                    taskLogSink.recordStep(
                        taskId,
                        step,
                        screen.packageName,
                        "Auto-dismissed promo dialog",
                        "tap(${popupDismissNode.nodeId})",
                        lastActionSummary,
                        "Tier0-Reflex",
                    )
                    delay(750)
                    continue
                }

                val activeAppLabel = shortAppLabel(screen.packageName)
                updateState(
                    AgentRuntimeState.Running(
                        taskId = taskId,
                        goal = goal,
                        step = step,
                        maxSteps = maxSteps,
                        statusLabel = "THINKING · $activeAppLabel",
                        lastThought = lastActionSummary.ifBlank { "Inspecting screen" },
                    ),
                )

                // 2. THINK
                val safeGoal = piiRedactor.redactText(goal)
                val request = ModelRequest(
                    goal = safeGoal,
                    step = step,
                    maxSteps = maxSteps,
                    prunedScreenText = screen.compactText,
                    previousActionSummary = lastActionSummary,
                    screenshotJpegBytes = screenshotBytes,
                    requiresPlanning = step == 1,
                    isLoopRecovery = sameScreenCount >= 2 || sameActionCount >= 2,
                )

                val routedResult = modelRouter.routeAndInfer(request)
                if (routedResult.isFailure) {
                    val errMsg = routedResult.exceptionOrNull()?.message ?: "Model inference failed"
                    updateState(AgentRuntimeState.Failed(errMsg))
                    taskLogSink.finishTask(taskId, "FAILED", errMsg)
                    return
                }

                val modelResult = routedResult.getOrThrow()
                val decision = modelResult.decision
                val targetNode = decision.nodeId?.let { id -> screen.nodes.firstOrNull { it.nodeId == id } }

                val actionSignature = "${decision.actionType}:${decision.nodeId}:${decision.text}:${decision.direction}"
                if (actionSignature == lastActionSignature) {
                    sameActionCount++
                } else {
                    sameActionCount = 0
                }
                lastActionSignature = actionSignature

                // 3. CHECK PERMISSION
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

                if (permissionLevel == PermissionLevel.LEVEL_3_CONFIRM) {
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
                        statusLabel = "${decision.actionType.name} · $activeAppLabel",
                        lastThought = decision.thought,
                        activeProvider = modelResult.providerUsed,
                    ),
                )

                val stepOutcome = executeDecision(decision, screen.packageName)
                lastActionSummary = "${decision.actionType.name}: $stepOutcome"
                taskLogSink.recordStep(
                    taskId = taskId,
                    step = step,
                    packageName = screen.packageName,
                    thought = decision.thought,
                    action = actionSignature,
                    result = stepOutcome,
                    provider = modelResult.providerUsed,
                )

                when (decision.actionType) {
                    AgentActionType.DONE -> {
                        val summary = decision.thought.ifBlank { "Task completed" }
                        updateState(
                            AgentRuntimeState.Completed(
                                taskId = taskId,
                                goal = goal,
                                summary = summary,
                                summaryCards = decision.summaryCards,
                            ),
                        )
                        taskLogSink.finishTask(taskId, "COMPLETED", summary)
                        return
                    }
                    AgentActionType.ASK_USER -> {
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
                    else -> Unit
                }

                delay(STEP_SETTLE_DELAY_MS)
            }

            val capMessage = "Reached max step limit ($maxSteps/$maxSteps)"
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

    private suspend fun executeDecision(decision: AgentDecision, currentPackage: String): String {
        return when (decision.actionType) {
            AgentActionType.TAP -> {
                val id = decision.nodeId ?: return "Missing node_id for tap"
                when (val r = actionExecutor.tap(id)) {
                    is ActionResult.Success -> r.detail
                    is ActionResult.Blocked -> r.reason
                    is ActionResult.Failed -> r.reason
                }
            }
            AgentActionType.TYPE -> {
                val id = decision.nodeId ?: return "Missing node_id for type"
                val text = decision.text.orEmpty()
                when (val r = actionExecutor.typeText(id, text)) {
                    is ActionResult.Success -> r.detail
                    is ActionResult.Blocked -> r.reason
                    is ActionResult.Failed -> r.reason
                }
            }
            AgentActionType.SCROLL -> {
                val dir = if (decision.direction.equals("up", ignoreCase = true)) {
                    ScrollDirection.UP
                } else {
                    ScrollDirection.DOWN
                }
                when (val r = actionExecutor.scroll(dir, decision.nodeId)) {
                    is ActionResult.Success -> r.detail
                    is ActionResult.Blocked -> r.reason
                    is ActionResult.Failed -> r.reason
                }
            }
            AgentActionType.BACK -> when (val r = actionExecutor.back()) {
                is ActionResult.Success -> r.detail
                is ActionResult.Blocked -> r.reason
                is ActionResult.Failed -> r.reason
            }
            AgentActionType.HOME -> when (val r = actionExecutor.home()) {
                is ActionResult.Success -> r.detail
                is ActionResult.Blocked -> r.reason
                is ActionResult.Failed -> r.reason
            }
            AgentActionType.OPEN_APP -> {
                val target = decision.text.orEmpty()
                val outcome = tier0Gateway.launchApp(target)
                if (outcome.success) delay(800)
                outcome.detail
            }
            AgentActionType.SHARE_FILE -> {
                val keywordOrPath = decision.text.orEmpty()
                val outcome = tier0Gateway.shareLocalFile(keywordOrPath, currentPackage, null)
                outcome.detail
            }
            AgentActionType.ASK_USER -> decision.text ?: "Waiting for user"
            AgentActionType.DONE -> decision.thought
        }
    }

    private fun detectBlockingPromoDismissNode(screen: PrunedScreen): PrunedUiNode? {
        val dismissLabels = setOf("skip", "not now", "maybe later", "no thanks", "dismiss")
        return screen.nodes.firstOrNull { node ->
            if (!node.clickable) return@firstOrNull false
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
        if (packageName.isBlank()) return "PHONE"
        return when {
            packageName.contains("zomato", ignoreCase = true) -> "ZOMATO"
            packageName.contains("whatsapp", ignoreCase = true) -> "WHATSAPP"
            packageName.contains("swiggy", ignoreCase = true) -> "SWIGGY"
            else -> packageName.substringAfterLast('.').uppercase().take(12)
        }
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 15
        private const val STEP_SETTLE_DELAY_MS = 900L
    }
}
