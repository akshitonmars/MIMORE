package com.mimore.app.context

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.ui.components.ContextDualPulseMark
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.contextSageSubtle
import com.mimore.app.ui.components.mimoreSoftShadow
import com.mimore.app.ui.theme.MimoreTheme
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Compact draggable floating pill docked cleanly below WhatsApp's toolbar.
 * Strictly themed to Mimore's persisted in-app ThemeMode (device_prefs) —
 * never hardcodes dark surfaces and never blindly follows OS dark mode.
 */
@Singleton
class MimoreContextOverlayManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
) {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val _overlayState = MutableStateFlow(ContextOverlaySnapshot())
    private var pillView: ComposeView? = null
    private var pillOwner: ContextOverlayOwner? = null
    private var pillParams: WindowManager.LayoutParams? = null

    var onToggleMode: (() -> Unit)? = null
    var onTogglePause: (() -> Unit)? = null
    var onResume: (() -> Unit)? = null
    var onTakeOver: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onSendDraft: ((List<String>) -> Unit)? = null
    var onSkipDraft: (() -> Unit)? = null
    var onSetEditing: ((Boolean) -> Unit)? = null

    fun render(snapshot: ContextOverlaySnapshot) {
        mainScope.launch {
            _overlayState.value = snapshot
            if (!snapshot.visible) {
                detach()
                return@launch
            }
            if (!Settings.canDrawOverlays(context)) return@launch
            attachIfNeeded()
            updateFocusableForEditing(snapshot.isEditingDraft)
        }
    }

    fun hide() {
        mainScope.launch {
            _overlayState.value = ContextOverlaySnapshot()
            detach()
        }
    }

    private fun attachIfNeeded() {
        if (pillView != null) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Dock cleanly below WhatsApp's toolbar (never covers back arrow or "typing…" subtitle).
            y = getStatusBarHeightPx() + dp(72)
            x = 0
        }
        val owner = ContextOverlayOwner().apply { onCreate() }
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val prefs by configSource.configFlow.collectAsState()
                val state by _overlayState.collectAsState()
                MimoreTheme(themeMode = prefs.themeMode) {
                    ContextFloatingPillContent(
                        state = state,
                        onDragBy = { dx, dy -> dragBy(dx, dy) },
                        onToggleMode = { onToggleMode?.invoke() },
                        onTogglePause = { onTogglePause?.invoke() },
                        onResume = { onResume?.invoke() },
                        onTakeOver = { onTakeOver?.invoke() },
                        onStop = { onStop?.invoke() },
                        onSendDraft = { msgs -> onSendDraft?.invoke(msgs) },
                        onSkipDraft = { onSkipDraft?.invoke() },
                        onSetEditing = { editing -> onSetEditing?.invoke(editing) },
                    )
                }
            }
        }
        runCatching {
            windowManager.addView(view, params)
            owner.onResume()
            pillView = view
            pillOwner = owner
            pillParams = params
        }
    }

    private fun updateFocusableForEditing(editing: Boolean) {
        val view = pillView ?: return
        val params = pillParams ?: return
        if (!view.isAttachedToWindow) return
        val currentlyFocusable = (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0
        if (editing == currentlyFocusable) return
        params.flags = if (editing) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun dragBy(dx: Float, dy: Float) {
        val view = pillView ?: return
        val params = pillParams ?: return
        if (!view.isAttachedToWindow) return
        val dm = context.resources.displayMetrics
        val minY = getStatusBarHeightPx() + dp(60)
        val maxY = (dm.heightPixels - dp(160)).coerceAtLeast(minY)
        params.x = (params.x + dx.roundToInt()).coerceIn(-dm.widthPixels / 3, dm.widthPixels / 3)
        params.y = (params.y + dy.roundToInt()).coerceIn(minY, maxY)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun detach() {
        val view = pillView ?: return
        if (view.isAttachedToWindow) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        pillOwner?.onDestroy()
        pillView = null
        pillOwner = null
        pillParams = null
    }

    private fun getStatusBarHeightPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets
                .getInsets(WindowInsets.Type.statusBars()).top
        } else {
            dp(28)
        }
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    private class ContextOverlayOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val store = ViewModelStore()
        private val savedStateController = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore: ViewModelStore get() = store
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
        fun onCreate() {
            savedStateController.performRestore(null)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        fun onResume() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        fun onDestroy() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }
}

@Composable
private fun ContextFloatingPillContent(
    state: ContextOverlaySnapshot,
    onDragBy: (Float, Float) -> Unit,
    onToggleMode: () -> Unit,
    onTogglePause: () -> Unit,
    onResume: () -> Unit,
    onTakeOver: () -> Unit,
    onStop: () -> Unit,
    onSendDraft: (List<String>) -> Unit,
    onSkipDraft: () -> Unit,
    onSetEditing: (Boolean) -> Unit,
) {
    val p = MimoreTheme.palette
    val sage = contextSageInk(p.isDark)
    val sageSubtle = contextSageSubtle(p.isDark)
    val pausedInk = if (p.isDark) Color(0xFFD69F58) else Color(0xFF9C5D17)

    var editableText by remember(state.draftMessages) {
        mutableStateOf(state.draftMessages.joinToString("\n"))
    }
    LaunchedEffect(state.draftMessages) {
        editableText = state.draftMessages.joinToString("\n")
    }

    val isDraftExpanded = state.stage == ContextEngineStage.DRAFT_READY && state.draftMessages.isNotEmpty()
    val isPausedCard = state.stage == ContextEngineStage.PAUSED_FOR_USER
    val shape = RoundedCornerShape(22.dp)

    Surface(
        color = p.elevatedSurface,
        shape = shape,
        border = BorderStroke(
            0.9.dp,
            if (isPausedCard) pausedInk.copy(alpha = 0.45f) else p.border,
        ),
        shadowElevation = 0.dp,
        modifier = Modifier
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .widthIn(min = 240.dp, max = 352.dp)
            .mimoreSoftShadow(shape = shape, elevation = if (p.isDark) 6.dp else 8.dp, isDark = p.isDark, tint = p.primaryText)
            .animateContentSize(spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f))
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDragBy(dragAmount.x, dragAmount.y)
                }
            },
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top bar (always visible)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ContextDualPulseMark(
                    state = state.pulseState,
                    size = 18.dp,
                )
                AnimatedContent(
                    targetState = state.statusText,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    modifier = Modifier.weight(1f),
                    label = "ctx_pill_status",
                ) { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = if (isPausedCard) pausedInk else p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!isPausedCard && !isDraftExpanded) {
                    // Compact mode toggle chip
                    Surface(
                        color = if (state.mode == ContextMode.STAND_IN) sageSubtle else p.secondaryBackground,
                        shape = CircleShape,
                        modifier = Modifier.clickable(onClick = onToggleMode),
                    ) {
                        Text(
                            text = if (state.mode == ContextMode.STAND_IN) "Stand-In" else "Whisper",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.sp,
                            ),
                            color = if (state.mode == ContextMode.STAND_IN) sage else p.secondaryText,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                    // Pause pill button
                    Text(
                        text = if (state.isPaused) "Resume" else "Pause",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = p.secondaryText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = if (state.isPaused) onResume else onTogglePause)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(p.secondaryBackground)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onStop,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreCloseIcon(tint = p.secondaryText, size = 10.dp)
                }
            }

            // Expanded Whisper Draft / Edit View
            AnimatedVisibility(visible = isDraftExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.isEditingDraft) {
                        Surface(
                            color = p.surface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.9.dp, sage.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            BasicTextField(
                                value = editableText,
                                onValueChange = { editableText = it },
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = p.primaryText),
                                cursorBrush = SolidColor(sage),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.draftMessages.forEach { msg ->
                                Surface(
                                    color = sageSubtle,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.primaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            color = sage,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1.2f)
                                .clickable {
                                    val msgs = if (state.isEditingDraft) {
                                        editableText.lines().map { it.trim() }.filter { it.isNotBlank() }.take(2)
                                    } else {
                                        state.draftMessages
                                    }
                                    onSetEditing(false)
                                    if (msgs.isNotEmpty()) onSendDraft(msgs)
                                },
                        ) {
                            Text(
                                text = "Send",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA),
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                            )
                        }
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onSetEditing(!state.isEditingDraft) },
                        ) {
                            Text(
                                text = if (state.isEditingDraft) "Preview" else "Edit",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                            )
                        }
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    onSetEditing(false)
                                    onSkipDraft()
                                },
                        ) {
                            Text(
                                text = "Skip",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.secondaryText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                            )
                        }
                    }
                }
            }

            // Paused / Safety Brake View
            AnimatedVisibility(visible = isPausedCard) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.pauseReason.isNotBlank()) {
                        Text(
                            text = state.pauseReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Surface(
                            color = sage,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onTakeOver),
                        ) {
                            Text(
                                text = "Take over",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA),
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                            )
                        }
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .clickable(onClick = onResume),
                        ) {
                            Text(
                                text = "Resume",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                            )
                        }
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(0.9f)
                                .clickable(onClick = onStop),
                        ) {
                            Text(
                                text = "End",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.danger,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
