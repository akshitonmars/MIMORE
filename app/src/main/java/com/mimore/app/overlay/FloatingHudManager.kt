package com.mimore.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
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
import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.HudGateway
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.SummaryCard
import com.mimore.app.tier0.IntentExecutor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class FloatingHudManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val intentExecutor: IntentExecutor,
) : HudGateway {

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val hudState = MutableStateFlow<AgentRuntimeState>(AgentRuntimeState.Idle)

    @Volatile
    private var pendingConfirmation: CompletableDeferred<Boolean>? = null

    private var overlayView: ComposeView? = null
    private var overlayOwner: OverlayViewTreeOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    override fun showHud() {
        mainScope.launch {
            attachOverlayIfAllowed()
        }
    }

    override fun hideHud() {
        mainScope.launch {
            detachOverlay()
        }
    }

    /**
     * Temporarily hides Mimore's floating overlay (INVISIBLE + alpha=0f) so takeScreenshot()
     * never obscures target app headers (Back/Share/Close) or gets boxed by SoM/OCR.
     */
    suspend fun setTemporarilyHiddenForCapture(hidden: Boolean) {
        withContext(Dispatchers.Main.immediate) {
            overlayView?.let { view ->
                view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
                view.alpha = if (hidden) 0f else 1f
            }
        }
    }

    override fun publishState(state: AgentRuntimeState) {
        hudState.value = state
        if (state is AgentRuntimeState.Cancelled || state is AgentRuntimeState.Idle) {
            pendingConfirmation?.complete(false)
            pendingConfirmation = null
        }
        if (state is AgentRuntimeState.Running || state is AgentRuntimeState.PausedBlocked || state is AgentRuntimeState.Completed) {
            showHud()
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
        showHud()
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

    private fun attachOverlayIfAllowed() {
        if (!Settings.canDrawOverlays(context)) return
        if (overlayView != null) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 140
        }

        val owner = OverlayViewTreeOwner().apply { onCreate() }
        val composeView = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val state by hudState.collectAsState()
                FloatingHudOverlay(
                    state = state,
                    onDrag = { dx, dy ->
                        val p = this@FloatingHudManager.layoutParams ?: return@FloatingHudOverlay
                        p.x += dx.roundToInt()
                        p.y += dy.roundToInt()
                        runCatching { windowManager.updateViewLayout(this@apply, p) }
                    },
                    onKillSwitch = {
                        resolveConfirmation(false)
                        MimoreAgentForegroundService.stopAgent(context)
                    },
                    onConfirm = { resolveConfirmation(true) },
                    onCancelConfirm = { resolveConfirmation(false) },
                    onOpenCardTarget = { card -> handleCardAction(card) },
                    onDismiss = {
                        hudState.value = AgentRuntimeState.Idle
                        hideHud()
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
        }
    }

    private fun detachOverlay() {
        val view = overlayView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        overlayOwner?.onDestroy()
        overlayView = null
        overlayOwner = null
        layoutParams = null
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
}
