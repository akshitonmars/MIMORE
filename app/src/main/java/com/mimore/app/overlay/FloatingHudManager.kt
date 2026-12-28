package com.mimore.app.overlay

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class FloatingHudManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val intentExecutor: IntentExecutor,
    private val configSource: BackendConfigSource,
    private val collisionController: HudCollisionController,
    private val internalBrowserAgent: InternalBrowserAgent,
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

    private var overlayView: ComposeView? = null
    private var overlayOwner: OverlayViewTreeOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var isTemporarilyHiddenForCapture: Boolean = false

    private val urlRegex = Regex("""https?://[^\s<>"')\]]+""", RegexOption.IGNORE_CASE)

    override fun showHud() {
        mainScope.launch {
            attachOverlayIfAllowed()
            applyWindowParamsForCurrentState()
        }
    }

    override fun hideHud() {
        mainScope.launch {
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HIDDEN,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                    orbMode = HudOrbMode.IDLE,
                )
            }
            collisionController.clearCallbacks()
            detachOverlay()
        }
    }

    /**
     * Temporarily hides Mimore's floating overlay (INVISIBLE + alpha=0f) so takeScreenshot()
     * never obscures target app headers (Back/Share/Close) or gets boxed by SoM/OCR.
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
        if (packageName.isBlank()) return
        if (packageName == context.packageName) return
        _liveData.update { current ->
            if (current.foregroundPackage == packageName) current
            else current.copy(foregroundPackage = packageName)
        }
    }

    fun openWakeSheet(
        transcript: String = "",
        micAmplitude: Float = 0.08f,
        keyboardMode: Boolean = false,
    ) {
        mainScope.launch {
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
            applyWindowParamsForCurrentState()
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
                        current.hudState == MimoreHudState.HUD_STEER_SHEET -> HudOrbMode.THINKING
                        enabled -> HudOrbMode.IDLE
                        else -> HudOrbMode.LISTENING
                    },
                )
            }
            applyWindowParamsForCurrentState()
        }
    }

    fun expandToSteerSheet() {
        mainScope.launch {
            collisionController.returnToBottomNow()
            _liveData.update {
                it.copy(
                    hudState = MimoreHudState.HUD_STEER_SHEET,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
            applyWindowParamsForCurrentState()
        }
    }

    fun collapseToPill() {
        mainScope.launch {
            val runtime = hudState.value
            if (runtime is AgentRuntimeState.Running) {
                _liveData.update {
                    it.copy(
                        hudState = MimoreHudState.HUD_ACTIVE_PILL,
                        isKeyboardInputMode = false,
                    )
                }
                applyWindowParamsForCurrentState()
            } else {
                dismissHud()
            }
        }
    }

    fun submitFromHud(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        if (!configSource.currentConfig().isSignedIn) {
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
            mainScope.launch { applyWindowParamsForCurrentState() }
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
                    stepHistory = listOf(trimmed),
                    transcript = "",
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
            attachOverlayIfAllowed()
            applyWindowParamsForCurrentState()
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
                val label = state.statusLabel.ifBlank {
                    state.lastThought.ifBlank { "Working…" }
                }
                val orbMode = resolveOrbMode(label, state.lastThought)
                _liveData.update { current ->
                    val nextHistory = if (isNewTask) {
                        listOf(label)
                    } else if (current.stepHistory.lastOrNull() == label) {
                        current.stepHistory
                    } else {
                        (current.stepHistory + label).takeLast(6)
                    }
                    // Keep steer sheet open if user explicitly tapped the pill to steer mid-flight.
                    val nextHudState = if (current.hudState == MimoreHudState.HUD_STEER_SHEET) {
                        MimoreHudState.HUD_STEER_SHEET
                    } else {
                        MimoreHudState.HUD_ACTIVE_PILL
                    }
                    current.copy(
                        hudState = nextHudState,
                        orbMode = orbMode,
                        tickerText = label,
                        tickerKey = "${state.taskId}:${state.step}:$label",
                        stepHistory = nextHistory,
                        foregroundPackage = state.currentApp.ifBlank { current.foregroundPackage },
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
                        confirmPrompt = state.prompt,
                        confirmDetail = state.detail,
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
                        resultTitle = "Done",
                        resultBody = state.summary.ifBlank { "Task completed." },
                        resultUrl = detectedUrl,
                        isKeyboardInputMode = false,
                        isDodgedToTop = false,
                    )
                }
                showHud()
            }

            is AgentRuntimeState.PausedBlocked -> {
                collisionController.returnToBottomNow()
                _liveData.update { current ->
                    current.copy(
                        hudState = MimoreHudState.HUD_RESULT,
                        orbMode = HudOrbMode.WAITING,
                        resultTitle = "Protected app",
                        resultBody = "Paused on ${state.packageName.ifBlank { "a protected screen" }}. Nothing was sent.",
                        resultUrl = null,
                        foregroundPackage = state.packageName.ifBlank { current.foregroundPackage },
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
                        resultTitle = "Stopped",
                        resultBody = state.message.ifBlank { "Couldn't complete that task." },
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
            collisionController.returnToBottomNow()
            _liveData.update { current ->
                current.copy(
                    hudState = MimoreHudState.HUD_CONFIRM,
                    orbMode = HudOrbMode.WAITING,
                    confirmPrompt = prompt,
                    confirmDetail = detail,
                    isKeyboardInputMode = false,
                    isDodgedToTop = false,
                )
            }
            attachOverlayIfAllowed()
            applyWindowParamsForCurrentState()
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

    private fun resolveOrbMode(statusLabel: String, lastThought: String): HudOrbMode {
        val combined = "$statusLabel $lastThought".lowercase()
        return when {
            combined.contains("wait") || combined.contains("listening") ||
                combined.contains("pause") || combined.contains("confirm") -> HudOrbMode.WAITING
            combined.contains("tap") || combined.contains("scroll") ||
                combined.contains("typ") || combined.contains("open") ||
                combined.contains("add") || combined.contains("swipe") ||
                combined.contains("search") -> HudOrbMode.ACTING
            else -> HudOrbMode.THINKING
        }
    }

    private fun attachOverlayIfAllowed() {
        if (!Settings.canDrawOverlays(context)) return
        if (overlayView != null) return

        collisionController.setDodgeCallbacks(
            dodgeToTop = {
                mainScope.launch {
                    if (_liveData.value.hudState == MimoreHudState.HUD_ACTIVE_PILL) {
                        _liveData.update { it.copy(isDodgedToTop = true) }
                        applyWindowParamsForCurrentState()
                    }
                }
            },
            returnToBottom = {
                mainScope.launch {
                    if (_liveData.value.isDodgedToTop) {
                        _liveData.update { it.copy(isDodgedToTop = false) }
                        applyWindowParamsForCurrentState()
                    }
                }
            },
        )

        val params = buildLayoutParams(_liveData.value)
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
                    voiceProfile = prefs.voiceProfile,
                    onKillSwitch = {
                        resolveConfirmation(false)
                        MimoreAgentForegroundService.stopAgent(context)
                        dismissHud()
                    },
                    onExpandSteer = { expandToSteerSheet() },
                    onCollapseToPill = { collapseToPill() },
                    onToggleKeyboardMode = { setKeyboardInputMode(!live.isKeyboardInputMode) },
                    onSubmitPrompt = { submitFromHud(it) },
                    onConfirm = { resolveConfirmation(true) },
                    onCancelConfirm = { resolveConfirmation(false) },
                    onOpenCardTarget = { card -> handleCardAction(card) },
                    onOpenInDesk = { url -> openInDesk(url) },
                    onDismiss = { dismissHud() },
                )
            }
        }

        val listener = ViewTreeObserver.OnGlobalLayoutListener {
            reportBounds(composeView)
        }
        composeView.viewTreeObserver.addOnGlobalLayoutListener(listener)

        runCatching {
            windowManager.addView(composeView, params)
            owner.onResume()
            overlayView = composeView
            overlayOwner = owner
            layoutParams = params
            layoutListener = listener
            composeView.visibility = if (isTemporarilyHiddenForCapture) View.INVISIBLE else View.VISIBLE
            composeView.alpha = if (isTemporarilyHiddenForCapture) 0f else 1f
            composeView.post { reportBounds(composeView) }
        }
    }

    private fun reportBounds(view: ComposeView) {
        if (!view.isAttachedToWindow || view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) {
            return
        }
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        collisionController.updateHudBounds(
            Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height),
        )
    }

    private fun applyWindowParamsForCurrentState() {
        val view = overlayView ?: return
        if (!view.isAttachedToWindow) return
        val next = buildLayoutParams(_liveData.value)
        layoutParams = next
        runCatching {
            windowManager.updateViewLayout(view, next)
            view.post { reportBounds(view) }
        }
    }

    private fun buildLayoutParams(data: HudLiveOverlayData): WindowManager.LayoutParams {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val wantsKeyboardFocus = data.isKeyboardInputMode &&
            (data.hudState == MimoreHudState.HUD_WAKE || data.hudState == MimoreHudState.HUD_STEER_SHEET)

        val flags = if (wantsKeyboardFocus) {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }

        val screenWidth = context.resources.displayMetrics.widthPixels
        val bottomInsetPx = getBottomInsetPx()
        val statusBarPx = getStatusBarHeightPx()

        val (width, height, gravity, yOffset) = when (data.hudState) {
            MimoreHudState.HUD_ACTIVE_PILL -> {
                val g = if (data.isDodgedToTop) {
                    Gravity.TOP or Gravity.CENTER_HORIZONTAL
                } else {
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                }
                val y = if (data.isDodgedToTop) {
                    statusBarPx + dp(12)
                } else {
                    bottomInsetPx + dp(16)
                }
                LayoutSpec(
                    width = WindowManager.LayoutParams.WRAP_CONTENT,
                    height = WindowManager.LayoutParams.WRAP_CONTENT,
                    gravity = g,
                    y = y,
                )
            }

            MimoreHudState.HUD_RESULT,
            MimoreHudState.HUD_CONFIRM -> LayoutSpec(
                width = (screenWidth - dp(28)).coerceAtLeast(dp(260)),
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                y = bottomInsetPx + dp(16),
            )

            MimoreHudState.HUD_WAKE,
            MimoreHudState.HUD_STEER_SHEET,
            MimoreHudState.HIDDEN -> LayoutSpec(
                width = WindowManager.LayoutParams.MATCH_PARENT,
                height = WindowManager.LayoutParams.WRAP_CONTENT,
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                y = 0,
            )
        }

        return WindowManager.LayoutParams(
            width,
            height,
            overlayType,
            flags,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = gravity
            this.x = 0
            this.y = yOffset
            softInputMode = if (wantsKeyboardFocus) {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            }
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        layoutListener?.let { listener ->
            runCatching {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
                }
            }
        }
        layoutListener = null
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
}
