package com.mimore.app.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.mimore.app.MainActivity
import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.HudGateway
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.tier0.IntentExecutor
import com.mimore.app.web.InternalBrowserAgent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Manages Mimore's 120fps overlay HUD using a One-Shot WindowManager Resize + Pure GPU
 * Compose Morph pattern:
 *  - Never animates WindowManager.LayoutParams per frame.
 *  - Expands window ONCE to MATCH_PARENT × WRAP_CONTENT (y = 0, flush bottom) before morphing.
 *  - Collapses window ONCE back to tight WRAP_CONTENT pill (with 18dp shadow bleed padding)
 *    only after the GPU spring collapse animation finishes settling.
 */
@Singleton
class FloatingHudManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val intentExecutor: IntentExecutor,
    private val configSource: BackendConfigSource,
    private val collisionController: HudCollisionController,
    private val internalBrowserAgent: InternalBrowserAgent,
    private val appLabelResolver: AppLabelResolver,
) : HudGateway {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val hudState = MutableStateFlow<AgentRuntimeState>(AgentRuntimeState.Idle)
    private val _liveData = MutableStateFlow(HudLiveOverlayData())
    val liveData: StateFlow<HudLiveOverlayData> = _liveData.asStateFlow()

    @Volatile
    private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    @Volatile
    private var activeTaskId: Long = -1L

    @Volatile
    private var isWindowExpanded: Boolean = false

    private var overlayView: ComposeView? = null
    private var overlayOwner: OverlayViewTreeOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var hideFallbackJob: Job? = null
    private var isTemporarilyHiddenForCapture: Boolean = false

    private val urlRegex = Regex("""https?://[^\s<>"')\]]+""", RegexOption.IGNORE_CASE)

    fun getHudScreenRect(): Rect = collisionController.getHudScreenRect()

    override fun showHud() {
        mainScope.launch {
            hideFallbackJob?.cancel()
            attachOverlayIfAllowed()
            val targetNeedsExpanded = isExpandedState(_liveData.value.hudState)
            if (targetNeedsExpanded && !isWindowExpanded) {
                resizeWindowOneShot(expanded = true, dodgedToTop = false)
            } else if (isWindowExpanded == targetNeedsExpanded) {
                // Re-apply focusability / dodge gravity only when needed (no per-frame resize).
                applyFocusOrGravityOneShot()
            }
        }
    }

    override fun hideHud() {
        mainScope.launch {
            if (overlayView == null) {
                resetToHiddenState()
                return@launch
            }
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HIDDEN,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                    isPaused = false,
                    orbMode = HudOrbMode.IDLE,
                )
            }
            // Safety fallback in case Compose frame callbacks are suspended (e.g., screen off).
            hideFallbackJob?.cancel()
            hideFallbackJob = mainScope.launch {
                delay(320L)
                if (_liveData.value.hudState == MimoreHudState.HIDDEN) {
                    finalizeDetach()
                }
            }
        }
    }

    private fun finalizeDetach() {
        hideFallbackJob?.cancel()
        hideFallbackJob = null
        collisionController.clearCallbacks()
        isWindowExpanded = false
        detachOverlay()
    }

    private fun resetToHiddenState() {
        _liveData.update {
            it.copy(
                hudState = MimoreHudState.HIDDEN,
                isKeyboardInputMode = false,
                isDodgedToTop = false,
                isPaused = false,
                orbMode = HudOrbMode.IDLE,
            )
        }
        finalizeDetach()
    }

    /**
     * Temporarily hides Mimore's floating overlay (INVISIBLE + alpha=0f) so takeScreenshot()
     * never obscures target app headers or gets boxed by SoM/OCR.
     */
    suspend fun setTemporarilyHiddenForCapture(hidden: Boolean) {
        withContext(Dispatchers.Main.immediate) {
            isTemporarilyHiddenForCapture = hidden
            overlayView?.let { view ->
                view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
                view.alpha = if (hidden) 0f else 1f
            }
        }
    }

    fun updateForegroundPackage(packageName: String) {
        if (packageName.isBlank() || packageName == context.packageName) return
        val humanLabel = appLabelResolver.resolve(packageName)
        _liveData.update { current ->
            if (current.foregroundPackage == packageName && current.currentAppLabel == humanLabel) {
                current
            } else {
                current.copy(
                    foregroundPackage = packageName,
                    currentAppLabel = if (current.hudState == MimoreHudState.HUD_WAKE || current.currentAppLabel.isBlank()) {
                        humanLabel
                    } else {
                        current.currentAppLabel
                    },
                )
            }
        }
    }

    fun openWakeSheet(
        transcript: String = "",
        micAmplitude: Float = 0.08f,
        keyboardMode: Boolean = false,
    ) {
        mainScope.launch {
            hideFallbackJob?.cancel()
            collisionController.returnToBottomNow()
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HUD_WAKE,
                    orbMode = if (keyboardMode) HudOrbMode.IDLE else HudOrbMode.LISTENING,
                    transcript = transcript,
                    micAmplitude = micAmplitude.coerceIn(0f, 1f),
                    isKeyboardInputMode = keyboardMode,
                    isDodgedToTop = false,
                )
            }
            attachOverlayIfAllowed()
            // Step A: Instant one-shot expand before GPU spring animation runs.
            resizeWindowOneShot(expanded = true, dodgedToTop = false)
        }
    }

    fun updateWakeTranscript(transcript: String, micAmplitude: Float) {
        _liveData.update { current ->
            if (current.hudState != MimoreHudState.HUD_WAKE && current.hudState != MimoreHudState.HUD_STEER_SHEET) {
                current
            } else {
                current.copy(
                    transcript = transcript,
                    micAmplitude = micAmplitude.coerceIn(0f, 1f),
                    orbMode = if (current.isKeyboardInputMode) HudOrbMode.IDLE else HudOrbMode.LISTENING,
                )
            }
        }
    }

    fun setKeyboardInputMode(enabled: Boolean) {
        mainScope.launch {
            _liveData.update { current ->
                current.copy(
                    isKeyboardInputMode = enabled,
                    orbMode = when {
                        current.hudState == MimoreHudState.HUD_STEER_SHEET ->
                            if (current.isPaused) HudOrbMode.WAITING else HudOrbMode.THINKING
                        enabled -> HudOrbMode.IDLE
                        else -> HudOrbMode.LISTENING
                    },
                )
            }
            applyFocusOrGravityOneShot()
        }
    }

    fun expandToSteerSheet() {
        mainScope.launch {
            hideFallbackJob?.cancel()
            collisionController.returnToBottomNow()
            // Step A: One-shot WindowManager expansion to MATCH_PARENT × WRAP_CONTENT (y = 0, flush bottom).
            resizeWindowOneShot(expanded = true, dodgedToTop = false)
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HUD_STEER_SHEET,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
        }
    }

    fun collapseToPill() {
        mainScope.launch {
            val runtime = hudState.value
            if (runtime is AgentRuntimeState.Running) {
                // Step A: Keep expanded window intact while Compose runs the 120fps GPU collapse morph.
                _liveData.update {
                    it.copy(
                        hudState = MimoreHudState.HUD_ACTIVE_PILL,
                        isKeyboardInputMode = false,
                    )
                }
                applyFocusOrGravityOneShot()
            } else {
                dismissHud()
            }
        }
    }

    /**
     * Step B of Collapse: called by Compose ONLY after the spring collapse transition settles.
     * Shrinks WindowManager bounds back to the tight pill window in ONE single updateViewLayout() call.
     */
    private fun onCollapseWindowSettled() {
        mainScope.launch {
            val current = _liveData.value
            if (current.hudState == MimoreHudState.HUD_ACTIVE_PILL && isWindowExpanded) {
                resizeWindowOneShot(expanded = false, dodgedToTop = current.isDodgedToTop)
            }
        }
    }

    fun togglePause() {
        mainScope.launch {
            val nextPaused = !_liveData.value.isPaused
            _liveData.update {
                it.copy(
                    isPaused = nextPaused,
                    orbMode = if (nextPaused) HudOrbMode.WAITING else HudOrbMode.THINKING,
                    tickerText = if (nextPaused) "Paused" else "Resuming…",
                )
            }
            if (nextPaused) {
                MimoreAgentForegroundService.pauseAgent(context)
            } else {
                MimoreAgentForegroundService.resumeAgent(context)
            }
        }
    }

    fun submitSteering(instruction: String) {
        val trimmed = instruction.trim()
        if (trimmed.isEmpty()) return
        val runtime = hudState.value
        if (runtime is AgentRuntimeState.Running) {
            mainScope.launch {
                _liveData.update { current ->
                    val nextStep = (current.currentStep).coerceAtLeast(1)
                    val entry = HudStepEntry(
                        stepNumber = nextStep,
                        label = "Hint: ${trimmed.take(36)}",
                        appLabel = current.currentAppLabel,
                        isCurrent = true,
                    )
                    val updated = current.stepTimeline.map { it.copy(isCurrent = false) } + entry
                    current.copy(
                        isPaused = false,
                        isKeyboardInputMode = false,
                        orbMode = HudOrbMode.THINKING,
                        tickerText = "Adjusting: ${trimmed.take(28)}",
                        tickerKey = "steer:${System.currentTimeMillis()}",
                        stepTimeline = updated.takeLast(12),
                        stepHistory = (current.stepHistory + "Hint: $trimmed").takeLast(12),
                    )
                }
                applyFocusOrGravityOneShot()
                MimoreAgentForegroundService.steerAgent(context, trimmed)
            }
        } else {
            submitFromHud(trimmed)
        }
    }

    fun submitFromHud(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        if (!configSource.currentConfig().isSignedIn) {
            mainScope.launch {
                _liveData.update {
                    it.copy(
                        hudState = MimoreHudState.HUD_RESULT,
                        isKeyboardInputMode = false,
                        orbMode = HudOrbMode.IDLE,
                        resultTitle = "Sign in required",
                        resultBody = "Open Mimore and sign in to run tasks.",
                        resultUrl = null,
                    )
                }
                attachOverlayIfAllowed()
                resizeWindowOneShot(expanded = true, dodgedToTop = false)
            }
            return
        }
        mainScope.launch {
            val wasVoice = _liveData.value.transcript.isNotBlank() && !_liveData.value.isKeyboardInputMode
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HUD_ACTIVE_PILL,
                    orbMode = HudOrbMode.THINKING,
                    tickerText = "Starting…",
                    tickerKey = "start:${System.currentTimeMillis()}",
                    currentStep = 1,
                    goalText = trimmed,
                    taskStartedAtMs = System.currentTimeMillis(),
                    isPaused = false,
                    stepTimeline = listOf(HudStepEntry(1, "Starting task", "", isCurrent = true)),
                    stepHistory = listOf(trimmed),
                    transcript = "",
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
            attachOverlayIfAllowed()
            applyFocusOrGravityOneShot()
            MimoreAgentForegroundService.startGoal(
                context = context,
                goal = trimmed,
                inputMode = if (wasVoice) "voice" else "text",
            )
        }
    }

    fun openInDesk(url: String?) {
        val cleanUrl = url?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (cleanUrl != null) {
            internalBrowserAgent.openUrlManually(cleanUrl)
        }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(launchIntent) }
        dismissHud()
    }

    fun dismissHud() {
        hudState.value = AgentRuntimeState.Idle
        pendingConfirmation?.complete(false)
        pendingConfirmation = null
        activeTaskId = -1L
        hideHud()
    }

    override fun publishState(state: AgentRuntimeState) {
        hudState.value = state
        when (state) {
            AgentRuntimeState.Idle,
            is AgentRuntimeState.Cancelled -> {
                pendingConfirmation?.complete(false)
                pendingConfirmation = null
                activeTaskId = -1L
                hideHud()
                return
            }

            is AgentRuntimeState.Running -> {
                val isNewTask = state.taskId != activeTaskId
                if (isNewTask) activeTaskId = state.taskId

                val rawApp = state.currentApp.trim()
                val cleanApp = if (rawApp.contains('.')) {
                    appLabelResolver.resolve(rawApp)
                } else {
                    AppLabelResolver.sanitizeLabelText(rawApp)
                }
                val rawLabel = state.statusLabel.ifBlank { state.lastThought.ifBlank { "Working…" } }
                val cleanLabel = AppLabelResolver.sanitizeLabelText(rawLabel).ifBlank {
                    if (cleanApp.isNotBlank()) "Working in $cleanApp" else "Working…"
                }
                val orbMode = if (_liveData.value.isPaused) {
                    HudOrbMode.WAITING
                } else {
                    resolveOrbMode(cleanLabel, state.lastThought)
                }

                _liveData.update { current ->
                    val startMs = if (isNewTask || current.taskStartedAtMs == 0L) {
                        System.currentTimeMillis()
                    } else {
                        current.taskStartedAtMs
                    }
                    val stepNum = state.step.coerceAtLeast(1)
                    val baseTimeline = if (isNewTask) emptyList() else current.stepTimeline
                    val nextTimeline = appendOrUpdateTimeline(baseTimeline, stepNum, cleanLabel, cleanApp)
                    val nextHistory = if (isNewTask) {
                        listOf(cleanLabel)
                    } else if (current.stepHistory.lastOrNull() == cleanLabel) {
                        current.stepHistory
                    } else {
                        (current.stepHistory + cleanLabel).takeLast(12)
                    }
                    val nextHudState = if (current.hudState == MimoreHudState.HUD_STEER_SHEET) {
                        MimoreHudState.HUD_STEER_SHEET
                    } else {
                        MimoreHudState.HUD_ACTIVE_PILL
                    }
                    current.copy(
                        hudState = nextHudState,
                        orbMode = orbMode,
                        tickerText = cleanLabel,
                        tickerKey = "${state.taskId}:$stepNum:$cleanLabel",
                        currentStep = stepNum,
                        maxSteps = state.maxSteps.coerceAtLeast(1),
                        taskStartedAtMs = startMs,
                        goalText = state.goal.ifBlank { current.goalText },
                        currentAppLabel = cleanApp.ifBlank { current.currentAppLabel },
                        stepTimeline = nextTimeline,
                        stepHistory = nextHistory,
                        isKeyboardInputMode = if (nextHudState == MimoreHudState.HUD_STEER_SHEET) {
                            current.isKeyboardInputMode
                        } else {
                            false
                        },
                    )
                }
                showHud()
            }

            is AgentRuntimeState.WaitingConfirmation -> {
                collisionController.returnToBottomNow()
                _liveData.update { current ->
                    current.copy(
                        hudState = MimoreHudState.HUD_CONFIRM,
                        orbMode = HudOrbMode.WAITING,
                        confirmPrompt = AppLabelResolver.sanitizeLabelText(state.prompt),
                        confirmDetail = AppLabelResolver.sanitizeLabelText(state.detail),
                        currentStep = state.step.coerceAtLeast(current.currentStep),
                        maxSteps = state.maxSteps.coerceAtLeast(current.maxSteps),
                        isKeyboardInputMode = false,
                        isDodgedToTop = false,
                    )
                }
                showHud()
            }

            is AgentRuntimeState.Completed -> {
                collisionController.returnToBottomNow()
                val detectedUrl = urlRegex.find(state.summary)?.value
                    ?: state.summaryCards.firstOrNull()?.meta?.let { urlRegex.find(it)?.value }
                _liveData.update { current ->
                    current.copy(
                        hudState = MimoreHudState.HUD_RESULT,
                        orbMode = HudOrbMode.IDLE,
                        isPaused = false,
                        resultTitle = "Done",
                        resultBody = AppLabelResolver.sanitizeLabelText(state.summary).ifBlank { "Task completed." },
                        resultUrl = detectedUrl,
                        isKeyboardInputMode = false,
                        isDodgedToTop = false,
                    )
                }
                showHud()
            }

            is AgentRuntimeState.PausedBlocked -> {
                collisionController.returnToBottomNow()
                val label = appLabelResolver.resolve(state.packageName)
                _liveData.update { current ->
                    current.copy(
                        hudState = MimoreHudState.HUD_RESULT,
                        orbMode = HudOrbMode.WAITING,
                        isPaused = false,
                        resultTitle = "Protected screen",
                        resultBody = "Paused on $label. Nothing was sent.",
                        resultUrl = null,
                        foregroundPackage = state.packageName.ifBlank { current.foregroundPackage },
                        currentAppLabel = label,
                        isKeyboardInputMode = false,
                        isDodgedToTop = false,
                    )
                }
                showHud()
            }

            is AgentRuntimeState.Failed -> {
                collisionController.returnToBottomNow()
                _liveData.update { current ->
                    current.copy(
                        hudState = MimoreHudState.HUD_RESULT,
                        orbMode = HudOrbMode.IDLE,
                        isPaused = false,
                        resultTitle = "Stopped",
                        resultBody = AppLabelResolver.sanitizeLabelText(state.message)
                            .ifBlank { "Couldn't complete that task." },
                        resultUrl = null,
                        isKeyboardInputMode = false,
                        isDodgedToTop = false,
                    )
                }
                showHud()
            }
        }
    }

    override suspend fun requestUserConfirmation(
        prompt: String,
        detail: String,
        decision: AgentDecision,
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingConfirmation?.complete(false)
        pendingConfirmation = deferred
        withContext(Dispatchers.Main.immediate) {
            hideFallbackJob?.cancel()
            collisionController.returnToBottomNow()
            _liveData.update { current ->
                current.copy(
                    hudState = MimoreHudState.HUD_CONFIRM,
                    orbMode = HudOrbMode.WAITING,
                    confirmPrompt = AppLabelResolver.sanitizeLabelText(prompt),
                    confirmDetail = AppLabelResolver.sanitizeLabelText(detail),
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
            attachOverlayIfAllowed()
            resizeWindowOneShot(expanded = true, dodgedToTop = false)
        }
        return try {
            deferred.await()
        } finally {
            if (pendingConfirmation === deferred) {
                pendingConfirmation = null
            }
        }
    }

    fun resolveConfirmation(approved: Boolean) {
        pendingConfirmation?.complete(approved)
        pendingConfirmation = null
    }

    fun handleCardAction(card: SummaryCard) {
        val pkg = card.targetPackage?.takeIf { it.isNotBlank() } ?: card.title
        intentExecutor.launchApp(pkg)
    }

    private fun appendOrUpdateTimeline(
        existing: List<HudStepEntry>,
        stepNumber: Int,
        label: String,
        appLabel: String,
    ): List<HudStepEntry> {
        val last = existing.lastOrNull()
        val updated = if (last != null && last.stepNumber == stepNumber) {
            existing.dropLast(1) + last.copy(label = label, appLabel = appLabel, isCurrent = true)
        } else {
            existing.map { it.copy(isCurrent = false) } + HudStepEntry(stepNumber, label, appLabel, isCurrent = true)
        }
        return updated.takeLast(14)
    }

    private fun resolveOrbMode(statusLabel: String, lastThought: String): HudOrbMode {
        val combined = "$statusLabel $lastThought".lowercase()
        return when {
            combined.contains("wait") || combined.contains("listening") ||
                combined.contains("pause") || combined.contains("confirm") -> HudOrbMode.WAITING
            combined.contains("tap") || combined.contains("scroll") ||
                combined.contains("typ") || combined.contains("open") ||
                combined.contains("add") || combined.contains("swipe") ||
                combined.contains("search") || combined.contains("brows") -> HudOrbMode.ACTING
            else -> HudOrbMode.THINKING
        }
    }

    private fun isExpandedState(state: MimoreHudState): Boolean = when (state) {
        MimoreHudState.HUD_WAKE,
        MimoreHudState.HUD_STEER_SHEET,
        MimoreHudState.HUD_RESULT,
        MimoreHudState.HUD_CONFIRM -> true
        MimoreHudState.HUD_ACTIVE_PILL,
        MimoreHudState.HIDDEN -> false
    }

    private fun attachOverlayIfAllowed() {
        if (!Settings.canDrawOverlays(context)) return
        if (overlayView != null) return

        collisionController.setDodgeCallbacks(
            dodgeToTop = {
                mainScope.launch {
                    if (_liveData.value.hudState == MimoreHudState.HUD_ACTIVE_PILL && !isWindowExpanded) {
                        _liveData.update { it.copy(isDodgedToTop = true) }
                        resizeWindowOneShot(expanded = false, dodgedToTop = true)
                    }
                }
            },
            returnToBottom = {
                mainScope.launch {
                    if (_liveData.value.isDodgedToTop && !isWindowExpanded) {
                        _liveData.update { it.copy(isDodgedToTop = false) }
                        resizeWindowOneShot(expanded = false, dodgedToTop = false)
                    }
                }
            },
        )

        val expanded = isExpandedState(_liveData.value.hudState)
        isWindowExpanded = expanded
        val params = buildLayoutParams(
            expanded = expanded,
            wantsKeyboardFocus = shouldRequestKeyboardFocus(_liveData.value),
            dodgedToTop = _liveData.value.isDodgedToTop,
        )
        val owner = OverlayViewTreeOwner().apply { onCreate() }
        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val live by _liveData.collectAsState()
                val runtime by hudState.collectAsState()
                val prefs by configSource.configFlow.collectAsState()

                FloatingHudOverlay(
                    data = live,
                    runtimeState = runtime,
                    themeMode = prefs.themeMode,
                    onKillSwitch = {
                        resolveConfirmation(false)
                        MimoreAgentForegroundService.stopAgent(context)
                        dismissHud()
                    },
                    onExpandSteer = { expandToSteerSheet() },
                    onCollapseToPill = { collapseToPill() },
                    onCollapseWindowSettled = { onCollapseWindowSettled() },
                    onHiddenSettled = {
                        if (_liveData.value.hudState == MimoreHudState.HIDDEN) {
                            finalizeDetach()
                        }
                    },
                    onTogglePause = { togglePause() },
                    onToggleKeyboardMode = { setKeyboardInputMode(!live.isKeyboardInputMode) },
                    onRequestKeyboardFocus = { setKeyboardInputMode(true) },
                    onSubmitSteering = { submitSteering(it) },
                    onSubmitPrompt = { submitFromHud(it) },
                    onConfirm = { resolveConfirmation(true) },
                    onCancelConfirm = { resolveConfirmation(false) },
                    onOpenCardTarget = { card -> handleCardAction(card) },
                    onOpenInDesk = { url -> openInDesk(url) },
                    onDismiss = { dismissHud() },
                    onSurfaceBoundsInWindow = { left, top, right, bottom ->
                        reportExactSurfaceBounds(this@apply, left, top, right, bottom)
                    },
                )
            }
        }

        runCatching {
            windowManager.addView(composeView, params)
            owner.onResume()
            overlayView = composeView
            overlayOwner = owner
            layoutParams = params
            composeView.visibility = if (isTemporarilyHiddenForCapture) View.INVISIBLE else View.VISIBLE
            composeView.alpha = if (isTemporarilyHiddenForCapture) 0f else 1f
        }
    }

    private fun reportExactSurfaceBounds(view: ComposeView, left: Int, top: Int, right: Int, bottom: Int) {
        if (!view.isAttachedToWindow || view.visibility != View.VISIBLE) return
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val screenRect = Rect(loc[0] + left, loc[1] + top, loc[0] + right, loc[1] + bottom)
        if (!screenRect.isEmpty) {
            collisionController.updateHudBounds(screenRect)
        }
    }

    private fun shouldRequestKeyboardFocus(data: HudLiveOverlayData): Boolean {
        return data.isKeyboardInputMode &&
            (data.hudState == MimoreHudState.HUD_WAKE || data.hudState == MimoreHudState.HUD_STEER_SHEET)
    }

    private fun resizeWindowOneShot(expanded: Boolean, dodgedToTop: Boolean) {
        val view = overlayView ?: return
        if (!view.isAttachedToWindow) return
        isWindowExpanded = expanded
        val next = buildLayoutParams(
            expanded = expanded,
            wantsKeyboardFocus = expanded && shouldRequestKeyboardFocus(_liveData.value),
            dodgedToTop = !expanded && dodgedToTop,
        )
        layoutParams = next
        runCatching { windowManager.updateViewLayout(view, next) }
    }

    private fun applyFocusOrGravityOneShot() {
        val view = overlayView ?: return
        if (!view.isAttachedToWindow) return
        val currentParams = layoutParams ?: return
        val wantsFocus = isWindowExpanded && shouldRequestKeyboardFocus(_liveData.value)
        val desiredFlags = computeFlags(wantsFocus)
        val desiredSoftInput = computeSoftInputMode(wantsFocus)
        if (currentParams.flags != desiredFlags || currentParams.softInputMode != desiredSoftInput) {
            currentParams.flags = desiredFlags
            currentParams.softInputMode = desiredSoftInput
            runCatching { windowManager.updateViewLayout(view, currentParams) }
        }
    }

    private fun computeFlags(wantsKeyboardFocus: Boolean): Int {
        return if (wantsKeyboardFocus) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
    }

    private fun computeSoftInputMode(wantsKeyboardFocus: Boolean): Int {
        return if (wantsKeyboardFocus) {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }
    }

    private fun buildLayoutParams(
        expanded: Boolean,
        wantsKeyboardFocus: Boolean,
        dodgedToTop: Boolean,
    ): WindowManager.LayoutParams {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val bleedPx = dp(SHADOW_BLEED_DP)
        val navBarInsetPx = getBottomInsetPx()
        val statusBarInsetPx = getStatusBarHeightPx()

        val (width, height, gravity, yOffset) = if (expanded) {
            // Flush to very bottom edge — zero peeking gap beneath the docked deck.
            LayoutSpec(
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                y = 0,
            )
        } else if (dodgedToTop) {
            LayoutSpec(
                width = WindowManager.LayoutParams.WRAP_CONTENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL,
                y = (statusBarInsetPx + dp(10) - bleedPx).coerceAtLeast(0),
            )
        } else {
            // Visible pill sits cleanly 10dp above gesture bar while 18dp bottom bleed holds shadow.
            LayoutSpec(
                width = WindowManager.LayoutParams.WRAP_CONTENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                y = (navBarInsetPx + dp(10) - bleedPx).coerceAtLeast(0),
            )
        }

        return WindowManager.LayoutParams(
            width,
            height,
            overlayType,
            computeFlags(wantsKeyboardFocus),
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            this.x = 0
            this.y = yOffset
            this.softInputMode = computeSoftInputMode(wantsKeyboardFocus)
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        if (view.isAttachedToWindow) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        overlayOwner?.onDestroy()
        overlayView = null
        overlayOwner = null
        layoutParams = null
    }

    private fun getBottomInsetPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.navigationBars() or WindowInsets.Type.systemGestures(),
            )
            insets.bottom
        } else {
            val resId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
        }
    }

    private fun getStatusBarHeightPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout(),
            )
            insets.top
        } else {
            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private data class LayoutSpec(
        val width: Int,
        val height: Int,
        val gravity: Int,
        val y: Int,
    )

    private class OverlayViewTreeOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val store = ViewModelStore()
        private val savedStateController = SavedStateRegistryController.create(this)

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val viewModelStore: ViewModelStore get() = store
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

        fun onCreate() {
            savedStateController.performRestore(null)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }

        fun onResume() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDestroy() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }

    companion object {
        const val SHADOW_BLEED_DP = 18
    }
}
