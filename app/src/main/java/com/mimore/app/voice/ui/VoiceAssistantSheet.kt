package com.mimore.app.voice.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.KeyboardOutlineIcon
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.MuteSpeakerIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.voice.VoiceOverlayState

/**
 * Editorial monochrome floating Voice Assistant sheet shown over any foreground app
 * or directly over the lock screen, with smooth entrance/state transitions and live wave bars.
 */
@Composable
fun VoiceAssistantSheet(
    state: VoiceOverlayState,
    onSubmitText: (String) -> Unit,
    onRestartVoice: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onMuteSpeak: () -> Unit,
    onCancel: () -> Unit,
    onDismissScrim: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    LaunchedEffect(Unit) {
        visible = true
    }

    val scrimAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (visible && state != VoiceOverlayState.Hidden) 0.22f else 0f,
        animationSpec = tween(240),
        label = "scrim_alpha",
    )

    val breathTransition = rememberInfiniteTransition(label = "voice_sheet_breath")
    val breathPulse by breathTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.26f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breath_amp",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismissScrim),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible && state != VoiceOverlayState.Hidden,
            enter = slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
            ) + fadeIn(tween(220)),
            exit = slideOutVertically(
                targetOffsetY = { it / 2 },
                animationSpec = tween(180),
            ) + fadeOut(tween(160)),
        ) {
            val topShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .clickable(interactionSource = cardInteraction, indication = null, onClick = {})
                    .shadow(elevation = 18.dp, shape = topShape)
                    .clip(topShape)
                    .background(MimoreColors.SurfaceCard)
                    .border(0.8.dp, MimoreColors.CardBorder, topShape)
                    .navigationBarsPadding()
                    .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                    .padding(horizontal = 22.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Header: Mimore Mark + 5-bar Ink Equalizer + Pulse indicator + Mono state label + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val markScale = when (state) {
                            is VoiceOverlayState.Listening -> if (!state.keyboardMode) 1f + state.amplitudeNorm * 0.12f else 1f
                            is VoiceOverlayState.SpeakingResult -> if (state.isSpeaking) 1f + state.amplitudeNorm * 0.12f else 1f
                            else -> 1f
                        }
                        MimorePorcupineMark(
                            size = 24.dp,
                            modifier = Modifier.graphicsLayer {
                                scaleX = markScale
                                scaleY = markScale
                            },
                        )

                        val amplitude = when (state) {
                            is VoiceOverlayState.Listening ->
                                if (state.keyboardMode) 0.04f else maxOf(state.amplitudeNorm, breathPulse * 0.7f)
                            is VoiceOverlayState.SpeakingResult ->
                                if (state.isSpeaking) maxOf(state.amplitudeNorm, breathPulse) else 0.04f
                            is VoiceOverlayState.Understanding -> breathPulse + 0.14f
                            else -> 0.04f
                        }
                        InkEqualizerBars(amplitudeNorm = amplitude)

                        val isLiveActive = (state is VoiceOverlayState.Listening && state.isLiveMode && !state.keyboardMode) ||
                            (state is VoiceOverlayState.SpeakingResult && state.isSpeaking)
                        if (isLiveActive) {
                            MimorePulseDot(active = true, color = MimoreColors.StatusGreen)
                        }

                        val statusText = when (state) {
                            is VoiceOverlayState.Listening ->
                                if (state.isDeviceLocked) "LOCK SCREEN · ${state.statusLabel}" else state.statusLabel
                            is VoiceOverlayState.Understanding -> state.statusLabel
                            is VoiceOverlayState.SpeakingResult -> state.statusLabel
                            is VoiceOverlayState.WaitingUnlock -> state.statusLabel
                            is VoiceOverlayState.RunningTask -> state.statusLabel
                            is VoiceOverlayState.Error -> state.statusLabel
                            VoiceOverlayState.Hidden -> "IDLE"
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MimoreColors.InkMuted,
                        )
                    }

                    IconButton(onClick = onCancel, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel",
                            tint = MimoreColors.InkPrimary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                // Editorial Content Area with smooth state transition
                AnimatedContent(
                    targetState = state::class,
                    transitionSpec = {
                        (fadeIn(tween(200)) + slideInVertically(tween(220)) { it / 8 }) togetherWith
                            (fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 10 })
                    },
                    label = "voice_state_transition",
                ) { _ ->
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        when (state) {
                            is VoiceOverlayState.Listening -> {
                                val promptText = state.partialTranscript.ifBlank {
                                    if (state.keyboardMode) "Type a command for Mimore" else "Listening…"
                                }
                                Text(
                                    text = promptText,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MimoreColors.InkPrimary,
                                )
                                if (!state.keyboardMode && state.lastAssistantReply.isNotBlank() && state.partialTranscript.isBlank()) {
                                    Text(
                                        text = state.lastAssistantReply,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MimoreColors.InkSecondary,
                                        maxLines = 3,
                                    )
                                }
                                if (state.keyboardMode) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(MimoreColors.SurfaceWell)
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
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
                                        Spacer(Modifier.width(10.dp))
                                        val canSend = draft.isNotBlank()
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .alpha(if (canSend) 1f else 0.35f)
                                                .clip(CircleShape)
                                                .background(MimoreColors.InkPrimary)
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
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MimoreColors.InkPrimary,
                                )
                                Text(
                                    text = "Understanding intent…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MimoreColors.InkSecondary,
                                )
                            }
                            is VoiceOverlayState.SpeakingResult -> {
                                Text(
                                    text = state.displayTitle,
                                    style = MaterialTheme.typography.headlineMedium,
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
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = MimoreColors.InkPrimary,
                                )
                                Text(
                                    text = "Ready to run: ${state.goal}",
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
                    }
                }

                // Bottom Action Controls: Keyboard / Mic retry / Mute speaking
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state is VoiceOverlayState.Listening && state.keyboardMode) {
                            SheetActionPill(
                                label = "Voice",
                                onClick = onRestartVoice,
                                leading = { MicOutlineIcon(tint = MimoreColors.InkPrimary, size = 15.dp) },
                            )
                        } else if (state !is VoiceOverlayState.WaitingUnlock) {
                            SheetActionPill(
                                label = "Keyboard",
                                onClick = onSwitchKeyboard,
                                leading = { KeyboardOutlineIcon(tint = MimoreColors.InkPrimary, size = 15.dp) },
                            )
                        }

                        if (state is VoiceOverlayState.SpeakingResult || state is VoiceOverlayState.Error) {
                            SheetActionPill(
                                label = "Ask again",
                                onClick = onRestartVoice,
                                leading = { MicOutlineIcon(tint = MimoreColors.InkPrimary, size = 15.dp) },
                            )
                        }
                    }

                    if (state is VoiceOverlayState.SpeakingResult && state.isSpeaking) {
                        SheetActionPill(
                            label = "Stop voice",
                            onClick = onMuteSpeak,
                            leading = { MuteSpeakerIcon(tint = MimoreColors.InkPrimary, size = 15.dp) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun InkEqualizerBars(
    amplitudeNorm: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = amplitudeNorm.coerceIn(0f, 1f)
    val weights = listOf(0.55f, 0.90f, 1.00f, 0.85f, 0.60f)

    Row(
        modifier = modifier.height(22.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        weights.forEachIndexed { idx, w ->
            val targetHeight = (5f + clamped * 16f * w).dp
            val animHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = tween(durationMillis = 90),
                label = "eq_bar_$idx",
            )
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(animHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MimoreColors.InkPrimary),
            )
        }
    }
}

@Composable
private fun SheetActionPill(
    label: String,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .springyPressScale(interaction, pressedScale = 0.94f)
            .clip(RoundedCornerShape(100.dp))
            .background(MimoreColors.SurfaceWell)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading()
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MimoreColors.InkPrimary,
        )
    }
}
