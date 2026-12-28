package com.mimore.app.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
 * Two-Window Zero-Resize 120fps Overlay Architecture:
 *  - Window A (PillWindow): tight WRAP_CONTENT capsule with 20dp transparent shadow bleed,
 *    kept warm in memory (INVISIBLE while Deck is open) with FLAG_NOT_FOCUSABLE.
 *  - Window B (DeckWindow): full MATCH_PARENT × MATCH_PARENT translucent host attached ONLY
 *    while expanded (Control Deck / Wake / Result / Confirm), supporting native Back dismissal,
 *    real WindowInsets (navigationBars + ime), and zero WindowManager resizing during animation.
 *
 * ZERO updateViewLayout() calls ever happen during expand or collapse transitions.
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

    // Window A (PillWindow) state
    private val _pillVisibleTarget = MutableStateFlow(false)
    private val _pillReturnDelay = MutableStateFlow(false)
    private var pillView: ComposeView? = null
    private var pillOwner: OverlayViewTreeOwner? = null
    private var pillParams: WindowManager.LayoutParams? = null

    // Window B (DeckWindow) state
    private val _deckBottomInsetPx = MutableStateFlow(0)
    private val _deckCollapseSignal = MutableStateFlow(0)
    private val _deckMode = MutableStateFlow(MimoreHudState.HUD_STEER_SHEET)
    private var deckRootView: BackInterceptContainer? = null
    private var deckOwner: OverlayViewTreeOwner? = null
    private var deckDetachFallbackJob: Job? = null
    private var pillHideFallbackJob: Job? = null

    @Volatile
    private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    @Volatile
    private var activeTaskId: Long = -1L

    @Volatile
    private var isDeckAttached: Boolean = false

    @Volatile
    private var isTemporarilyHiddenForCapture: Boolean = false

    private val urlRegex = Regex("""https?://[^\s<>"')\]]+""", RegexOption.IGNORE_CASE)

    fun getHudScreenRect(): Rect = collisionController.getHudScreenRect()

    override fun showHud() {
        mainScope.launch {
            if (!Settings.canDrawOverlays(context)) return@launch
            attachPillWindowIfNeeded()
            if (!isDeckAttached) {
                pillHideFallbackJob?.cancel()
                _pillReturnDelay.value = false
                _pillVisibleTarget.value = true
                if (!isTemporarilyHiddenForCapture) {
                    pillView?.visibility = View.VISIBLE
                    pillView?.alpha = 1f
                }
            }
        }
    }

    override fun hideHud() {
        mainScope.launch {
            deckDetachFallbackJob?.cancel()
            pillHideFallbackJob?.cancel()
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HIDDEN,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                    isPaused = false,
                    orbMode = HudOrbMode.IDLE,
                )
            }
            if (isDeckAttached) {
                _deckCollapseSignal.value += 1
                deckDetachFallbackJob = mainScope.launch {
                    delay(320L)
                    detachDeckWindow()
                    detachPillWindow()
                }
            } else {
                _pillVisibleTarget.value = false
                pillHideFallbackJob = mainScope.launch {
                    delay(200L)
                    detachPillWindow()
                }
            }
            collisionController.clearCallbacks()
        }
    }

    /**
     * Temporarily hides active overlay windows during AccessibilityService takeScreenshot()
     * so target app headers never get obscured or boxed by SoM/OCR.
     */
    suspend fun setTemporarilyHiddenForCapture(hidden: Boolean) {
        withContext(Dispatchers.Main.immediate) {
            isTemporarilyHiddenForCapture = hidden
            if (hidden) {
                pillView?.let {
                    it.visibility = View.INVISIBLE
                    it.alpha = 0f
                }
                deckRootView?.let {
                    it.visibility = View.INVISIBLE
                    it.alpha = 0f
                }
            } else {
                if (isDeckAttached) {
                    deckRootView?.let {
                        it.visibility = View.VISIBLE
                        it.alpha = 1f
                    }
                    // Keep PillWindow invisible while Deck is open.
                } else if (_pillVisibleTarget.value) {
                    pillView?.let {
                        it.visibility = View.VISIBLE
                        it.alpha = 1f
                    }
                }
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
            if (!Settings.canDrawOverlays(context)) return@launch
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
            expandToDeck(MimoreHudState.HUD_WAKE)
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
    }

    fun expandToSteerSheet() {
        mainScope.launch {
            if (!Settings.canDrawOverlays(context)) return@launch
            collisionController.returnToBottomNow()
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HUD_STEER_SHEET,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
            expandToDeck(MimoreHudState.HUD_STEER_SHEET)
        }
    }

    fun collapseToPill() {
        mainScope.launch {
            val runtime = hudState.value
            if (runtime is AgentRuntimeState.Running) {
                if (isDeckAttached) {
                    _deckCollapseSignal.value += 1
                    deckDetachFallbackJob?.cancel()
                    deckDetachFallbackJob = mainScope.launch {
                        delay(340L)
                        if (isDeckAttached && _liveData.value.hudState == MimoreHudState.HUD_ACTIVE_PILL) {
                            detachDeckWindow()
                        }
                    }
                } else {
                    _liveData.update {
                        it.copy(
                            hudState = MimoreHudState.HUD_ACTIVE_PILL,
                            isKeyboardInputMode = false,
                        )
                    }
                    _pillReturnDelay.value = false
                    _pillVisibleTarget.value = true
                }
            } else {
                dismissHud()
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
                    val nextStep = current.currentStep.coerceAtLeast(1)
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
                expandToDeck(MimoreHudState.HUD_RESULT)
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
            attachPillWindowIfNeeded()
            if (isDeckAttached) {
                _deckCollapseSignal.value += 1
            } else {
                _pillReturnDelay.value = false
                _pillVisibleTarget.value = true
            }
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
                    val nextHudState = if (isDeckAttached && _deckMode.value == MimoreHudState.HUD_STEER_SHEET) {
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
                mainScope.launch {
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
                    expandToDeck(MimoreHudState.HUD_CONFIRM)
                }
            }

            is AgentRuntimeState.Completed -> {
                mainScope.launch {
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
                    expandToDeck(MimoreHudState.HUD_RESULT)
                }
            }

            is AgentRuntimeState.PausedBlocked -> {
                mainScope.launch {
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
                    expandToDeck(MimoreHudState.HUD_RESULT)
                }
            }

            is AgentRuntimeState.Failed -> {
                mainScope.launch {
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
                    expandToDeck(MimoreHudState.HUD_RESULT)
                }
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
            expandToDeck(MimoreHudState.HUD_CONFIRM)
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

    /* ---------------------------------------------------------------------- */
    /* Window A: PillWindow (WRAP_CONTENT, zero resize during expand/collapse)*/
    /* ---------------------------------------------------------------------- */

    private fun attachPillWindowIfNeeded() {
        if (!Settings.canDrawOverlays(context)) return
        if (pillView != null) return

        collisionController.setDodgeCallbacks(
            dodgeToTop = {
                mainScope.launch {
                    if (!isDeckAttached) {
                        _liveData.update { it.copy(isDodgedToTop = true) }
                        applyPillDodgeGravity(dodgedToTop = true)
                    }
                }
            },
            returnToBottom = {
                mainScope.launch {
                    if (_liveData.value.isDodgedToTop && !isDeckAttached) {
                        _liveData.update { it.copy(isDodgedToTop = false) }
                        applyPillDodgeGravity(dodgedToTop = false)
                    }
                }
            },
        )

        val params = buildPillLayoutParams(dodgedToTop = _liveData.value.isDodgedToTop)
        val owner = OverlayViewTreeOwner().apply { onCreate() }
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val live by _liveData.collectAsState()
                val visibleTarget by _pillVisibleTarget.collectAsState()
                val returnDelay by _pillReturnDelay.collectAsState()
                val prefs by configSource.configFlow.collectAsState()

                PillOverlayWindowContent(
                    data = live,
                    themeMode = prefs.themeMode,
                    visibleTarget = visibleTarget,
                    useReturnDelay = returnDelay,
                    onShowStart = {
                        if (!isTemporarilyHiddenForCapture) {
                            this@apply.visibility = View.VISIBLE
                            this@apply.alpha = 1f
                        }
                    },
                    onHiddenSettled = {
                        // Keep PillWindow warm in memory — INVISIBLE, never detached while task runs.
                        this@apply.visibility = View.INVISIBLE
                    },
                    onTapExpand = { expandToSteerSheet() },
                    onStopClick = {
                        resolveConfirmation(false)
                        MimoreAgentForegroundService.stopAgent(context)
                        dismissHud()
                    },
                    onSurfaceBoundsInWindow = { l, t, r, b ->
                        reportExactPillBounds(this@apply, l, t, r, b)
                    },
                )
            }
        }

        runCatching {
            windowManager.addView(view, params)
            owner.onResume()
            pillView = view
            pillOwner = owner
            pillParams = params
            if (isTemporarilyHiddenForCapture) {
                view.visibility = View.INVISIBLE
                view.alpha = 0f
            }
        }
    }

    /**
     * Collision-dodge repositions ONLY PillWindow's anchor gravity/y (never during expand/collapse).
     */
    private fun applyPillDodgeGravity(dodgedToTop: Boolean) {
        val view = pillView ?: return
        if (!view.isAttachedToWindow) return
        val params = pillParams ?: return
        val navPx = getExactNavBarHeightPx()
        val statusPx = getStatusBarHeightPx()
        val bleedPx = dp(PILL_SHADOW_BLEED_DP)
        if (dodgedToTop) {
            params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            params.y = (statusPx + dp(10) - bleedPx).coerceAtLeast(0)
        } else {
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.y = (navPx + dp(12) - bleedPx).coerceAtLeast(0)
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun reportExactPillBounds(view: ComposeView, left: Int, top: Int, right: Int, bottom: Int) {
        if (!view.isAttachedToWindow || view.visibility != View.VISIBLE) return
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val rect = Rect(loc[0] + left, loc[1] + top, loc[0] + right, loc[1] + bottom)
        if (!rect.isEmpty) {
            collisionController.updateHudBounds(rect)
        }
    }

    private fun detachPillWindow() {
        pillHideFallbackJob?.cancel()
        pillHideFallbackJob = null
        val view = pillView ?: return
        if (view.isAttachedToWindow) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        pillOwner?.onDestroy()
        pillView = null
        pillOwner = null
        pillParams = null
    }

    /* ---------------------------------------------------------------------- */
    /* Window B: DeckWindow (MATCH_PARENT × MATCH_PARENT, zero resize!)       */
    /* ---------------------------------------------------------------------- */

    private fun expandToDeck(mode: MimoreHudState) {
        if (!Settings.canDrawOverlays(context)) return
        deckDetachFallbackJob?.cancel()
        _deckMode.value = mode

        // Start PillWindow exit animation simultaneously (keeps PillWindow warm in memory).
        _pillReturnDelay.value = false
        _pillVisibleTarget.value = false

        if (isDeckAttached && deckRootView != null) {
            // Deck already attached (e.g., switching Wake -> Result/Confirm): just swap content inside.
            return
        }

        _deckBottomInsetPx.value = getExactNavBarHeightPx()
        val params = buildDeckLayoutParams()
        val owner = OverlayViewTreeOwner().apply { onCreate() }

        val container = BackInterceptContainer(context) {
            val activeMode = _deckMode.value
            if (activeMode == MimoreHudState.HUD_STEER_SHEET) {
                collapseToPill()
            } else if (activeMode != MimoreHudState.HUD_CONFIRM) {
                dismissHud()
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(container) { _, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val safeNav = maxOf(navBottom, getExactNavBarHeightPx())
            _deckBottomInsetPx.value = maxOf(safeNav, imeBottom)
            insets
        }

        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val live by _liveData.collectAsState()
                val runtime by hudState.collectAsState()
                val modeState by _deckMode.collectAsState()
                val bottomInsetPx by _deckBottomInsetPx.collectAsState()
                val collapseSignal by _deckCollapseSignal.collectAsState()
                val prefs by configSource.configFlow.collectAsState()

                DeckOverlayWindowContent(
                    data = live,
                    runtimeState = runtime,
                    deckMode = modeState,
                    themeMode = prefs.themeMode,
                    bottomInsetPx = bottomInsetPx,
                    collapseSignal = collapseSignal,
                    onCollapseStarted = {
                        // Immediately show warm PillWindow and trigger 50ms delayed spring-in concurrently.
                        val runtimeActive = hudState.value is AgentRuntimeState.Running &&
                            _liveData.value.hudState != MimoreHudState.HIDDEN
                        if (runtimeActive) {
                            _liveData.update {
                                it.copy(
                                    hudState = MimoreHudState.HUD_ACTIVE_PILL,
                                    isKeyboardInputMode = false,
                                )
                            }
                            _pillReturnDelay.value = true
                            _pillVisibleTarget.value = true
                        }
                    },
                    onCollapseFinished = {
                        // ONLY detach DeckWindow AFTER slide-down animation completes.
                        detachDeckWindow()
                    },
                    onRequestCollapse = {
                        if (_deckMode.value == MimoreHudState.HUD_STEER_SHEET) {
                            collapseToPill()
                        } else if (_deckMode.value != MimoreHudState.HUD_CONFIRM) {
                            dismissHud()
                        }
                    },
                    onStop = {
                        resolveConfirmation(false)
                        MimoreAgentForegroundService.stopAgent(context)
                        dismissHud()
                    },
                    onTogglePause = { togglePause() },
                    onToggleKeyboardMode = { setKeyboardInputMode(!live.isKeyboardInputMode) },
                    onSubmitSteering = { submitSteering(it) },
                    onSubmitPrompt = { submitFromHud(it) },
                    onConfirm = { resolveConfirmation(true) },
                    onCancelConfirm = { resolveConfirmation(false) },
                    onOpenCardTarget = { card -> handleCardAction(card) },
                    onOpenInDesk = { url -> openInDesk(url) },
                    onDismiss = { dismissHud() },
                )
            }
        }

        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        container.setViewTreeLifecycleOwner(owner)
        container.setViewTreeViewModelStoreOwner(owner)
        container.setViewTreeSavedStateRegistryOwner(owner)

        runCatching {
            windowManager.addView(container, params)
            owner.onResume()
            deckRootView = container
            deckOwner = owner
            isDeckAttached = true
            ViewCompat.requestApplyInsets(container)
            if (isTemporarilyHiddenForCapture) {
                container.visibility = View.INVISIBLE
                container.alpha = 0f
            }
        }
    }

    private fun detachDeckWindow() {
        deckDetachFallbackJob?.cancel()
        deckDetachFallbackJob = null
        val view = deckRootView ?: run {
            isDeckAttached = false
            return
        }
        if (view.isAttachedToWindow) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        deckOwner?.onDestroy()
        deckRootView = null
        deckOwner = null
        isDeckAttached = false
    }

    private fun buildPillLayoutParams(dodgedToTop: Boolean): WindowManager.LayoutParams {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val bleedPx = dp(PILL_SHADOW_BLEED_DP)
        val navPx = getExactNavBarHeightPx()
        val statusPx = getStatusBarHeightPx()

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = if (dodgedToTop) {
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            x = 0
            y = if (dodgedToTop) {
                (statusPx + dp(10) - bleedPx).coerceAtLeast(0)
            } else {
                // Positions visible pill cleanly at exactNavBarHeightPx + 12dp while 20dp padding bleeds shadow.
                (navPx + dp(12) - bleedPx).coerceAtLeast(0)
            }
        }
    }

    private fun buildDeckLayoutParams(): WindowManager.LayoutParams {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            // Do NOT set FLAG_NOT_FOCUSABLE so native Back dismissal and keyboard input work cleanly.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            x = 0
            y = 0
            @Suppress("DEPRECATION")
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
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

    private fun getExactNavBarHeightPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            metrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
                .takeIf { it > 0 }
                ?: metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
        } else {
            val resId = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
        }
    }

    private fun getStatusBarHeightPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets
                .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
        } else {
            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) context.resources.getDimensionPixelSize(resId) else 0
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private class BackInterceptContainer(
        context: Context,
        private val onBackPressed: () -> Unit,
    ) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK &&
                event.action == KeyEvent.ACTION_UP &&
                !event.isCanceled
            ) {
                onBackPressed()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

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
        const val PILL_SHADOW_BLEED_DP = 20
    }
}
