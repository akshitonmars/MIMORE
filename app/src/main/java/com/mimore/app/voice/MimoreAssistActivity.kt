package com.mimore.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.KeyboardOutlineIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MuteSpeakerIcon
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Floating bottom-sheet Activity invoked via System Assistant shortcut,
 * Power-button / corner swipe, Bluetooth assist, or "Hey Mimore" wake word.
 * Supports displaying directly over the lock screen cleanly without PIN bypass.
 */
@AndroidEntryPoint
class MimoreAssistActivity : ComponentActivity() {

    @Inject
    lateinit var handoffController: LockScreenHandoffController

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )

        handoffController.attachHostActivity(this)
        handleIncomingIntent(intent)

        setContent {
            MimoreTheme {
                val state by handoffController.overlayState.collectAsStateWithLifecycle()

                LaunchedEffect(state) {
                    when (state) {
                        VoiceOverlayState.Hidden -> finish()
                        is VoiceOverlayState.RunningTask -> {
                            if ((state as VoiceOverlayState.RunningTask).collapseToHud) {
                                finish()
                            }
                        }
                        else -> Unit
                    }
                }

                AssistOverlayHost(
                    state = state,
                    onSubmitText = handoffController::submitTypedCommand,
                    onSwitchKeyboard = handoffController::switchToKeyboard,
                    onMuteSpeak = handoffController::stopSpeakingOnly,
                    onCancel = {
                        handoffController.cancelSession()
                        finish()
                    },
                    onDismissScrim = {
                        handoffController.cancelSession()
                        finish()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handoffController.attachHostActivity(this)
        handleIncomingIntent(intent)
    }

    override fun onStop() {
        releaseWakeLock()
        super.onStop()
    }

    override fun onDestroy() {
        releaseWakeLock()
        handoffController.detachHostActivity(this)
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val source = intent?.getStringExtra(EXTRA_TRIGGER_SOURCE) ?: TRIGGER_SYSTEM_ASSIST
        val initialTranscript = intent?.getStringExtra(EXTRA_INITIAL_TRANSCRIPT)
        val postWakePcm = intent?.getByteArrayExtra(EXTRA_POST_WAKE_PCM)

        if (source == TRIGGER_WAKE_WORD || handoffController.isDeviceLocked()) {
            acquireShortWakeLock()
        }

        handoffController.startSession(
            triggerSource = source,
            activity = this,
            initialTranscript = initialTranscript,
            postWakePcm = postWakePcm,
        )
    }

    @Suppress("DEPRECATION")
    private fun acquireShortWakeLock() {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "mimore:assist_wake",
        ).apply {
            setReferenceCounted(false)
            acquire(20_000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
        const val EXTRA_INITIAL_TRANSCRIPT = "extra_initial_transcript"
        const val EXTRA_POST_WAKE_PCM = "extra_post_wake_pcm"

        const val TRIGGER_SYSTEM_ASSIST = "system_assist"
        const val TRIGGER_WAKE_WORD = "wake_word"
        const val TRIGGER_APP_SHORTCUT = "app_shortcut"
    }
}

@Composable
private fun AssistOverlayHost(
    state: VoiceOverlayState,
    onSubmitText: (String) -> Unit,
    onSwitchKeyboard: () -> Unit,
    onMuteSpeak: () -> Unit,
    onCancel: () -> Unit,
    onDismissScrim: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismissScrim),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val topRounded = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .clickable(interactionSource = cardInteraction, indication = null, onClick = {})
                .shadow(elevation = 16.dp, shape = topRounded)
                .clip(topRounded)
                .background(MimoreColors.SurfaceCard)
                .border(0.8.dp, MimoreColors.CardBorder, topRounded)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Top bar: Porcupine mark + Mono state label + Close button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MimorePorcupineMark(size = 24.dp)
                    Spacer(Modifier.width(10.dp))
                    val status = when (state) {
                        is VoiceOverlayState.Listening -> state.statusLabel
                        is VoiceOverlayState.Understanding -> state.statusLabel
                        is VoiceOverlayState.SpeakingResult -> state.statusLabel
                        is VoiceOverlayState.WaitingUnlock -> state.statusLabel
                        is VoiceOverlayState.RunningTask -> state.statusLabel
                        is VoiceOverlayState.Error -> state.statusLabel
                        VoiceOverlayState.Hidden -> "IDLE"
                    }
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = MimoreColors.InkMuted,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state is VoiceOverlayState.SpeakingResult && state.isSpeaking) {
                        IconButton(onClick = onMuteSpeak, modifier = Modifier.size(34.dp)) {
                            MuteSpeakerIcon(
                                tint = MimoreColors.InkSecondary,
                                size = 18.dp,
                            )
                        }
                    }
                    IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel",
                            tint = MimoreColors.InkPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Primary Editorial Content
            when (state) {
                is VoiceOverlayState.Listening -> {
                    val line = state.partialTranscript.ifBlank {
                        if (state.keyboardMode) "Type a command for Mimore" else "Listening…"
                    }
                    Text(
                        text = line,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MimoreColors.InkPrimary,
                    )
                    if (state.keyboardMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MimoreColors.SurfaceWell)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "Check bread on Zepto, or ask anything…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MimoreColors.InkMuted,
                                    )
                                }
                                BasicTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MimoreColors.InkPrimary),
                                    cursorBrush = SolidColor(MimoreColors.InkPrimary),
                                    maxLines = 3,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                    keyboardActions = KeyboardActions(onSend = {
                                        if (draft.isNotBlank()) {
                                            val q = draft
                                            draft = ""
                                            onSubmitText(q)
                                        }
                                    }),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            val canSend = draft.isNotBlank()
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (canSend) MimoreColors.InkPrimary else MimoreColors.InkMuted.copy(alpha = 0.35f))
                                    .clickable(enabled = canSend) {
                                        val q = draft
                                        draft = ""
                                        onSubmitText(q)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                ArrowUpwardIcon(tint = MimoreColors.SurfaceCard, size = 18.dp)
                            }
                        }
                    }
                }
                is VoiceOverlayState.Understanding -> {
                    Text(
                        text = state.transcript,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = "Thinking…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkSecondary,
                    )
                }
                is VoiceOverlayState.SpeakingResult -> {
                    Text(
                        text = state.displayTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = state.transcript,
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkMuted,
                    )
                }
                is VoiceOverlayState.WaitingUnlock -> {
                    Text(
                        text = state.spokenPrompt,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = "Task ready: ${state.goal}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkSecondary,
                    )
                }
                is VoiceOverlayState.RunningTask -> {
                    Text(
                        text = "Starting: ${state.goal}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MimoreColors.InkPrimary,
                    )
                }
                is VoiceOverlayState.Error -> {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MimoreColors.InkPrimary,
                    )
                }
                VoiceOverlayState.Hidden -> Unit
            }

            // Bottom subtle bar
            if (state is VoiceOverlayState.Listening && !state.keyboardMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onSwitchKeyboard, modifier = Modifier.size(36.dp)) {
                        KeyboardOutlineIcon(
                            tint = MimoreColors.InkSecondary,
                            size = 20.dp,
                        )
                    }
                }
            }
        }
    }
}
