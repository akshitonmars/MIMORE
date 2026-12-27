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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import com.mimore.app.data.prefs.VoiceProfile
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.KeyboardOutlineIcon
import com.mimore.app.ui.components.MicOutlineIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MuteSpeakerIcon
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.voice.VoiceOverlayState

/**
 * Floating Voice Assistant sheet shown over any foreground app or lock screen.
 */
@Composable
fun VoiceAssistantSheet(
    state: VoiceOverlayState,
    voiceProfile: VoiceProfile = VoiceProfile.ARIA,
    onSubmitText: (String) -> Unit,
    onRestartVoice: () -> Unit,
    onSwitchKeyboard: () -> Unit,
    onMuteSpeak: () -> Unit,
    onCancel: () -> Unit,
    onDismissScrim: () -> Unit,
) {
    val p = MimoreTheme.palette
    var draft by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val scrimInteraction = remember { MutableInteractionSource() }
    val cardInteraction = remember { MutableInteractionSource() }

    LaunchedEffect(Unit) {
        visible = true
    }

    val scrimAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (visible && state != VoiceOverlayState.Hidden) 0.36f else 0f,
        animationSpec = tween(200),
        label = "scrim_alpha",
    )

    val breathTransition = rememberInfiniteTransition(label = "voice_sheet_breath")
    val breathPulse by breathTransition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breath_amp",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.scrim.copy(alpha = scrimAlpha))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismissScrim),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible && state != VoiceOverlayState.Hidden,
            enter = slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
            ) + fadeIn(tween(180)),
            exit = slideOutVertically(
                targetOffsetY = { it / 2 },
                animationSpec = tween(150),
            ) + fadeOut(tween(130)),
        ) {
            val topShape = RoundedCornerShape(
                topStart = MimoreSpacing.sheetRadius,
                topEnd = MimoreSpacing.sheetRadius,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .clickable(interactionSource = cardInteraction, indication = null, onClick = {})
                    .clip(topShape)
                    .background(p.surface)
                    .navigationBarsPadding()
                    .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                    .padding(horizontal = MimoreSpacing.screenMargin, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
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
                            is VoiceOverlayState.Listening -> if (!state.keyboardMode) 1f + state.amplitudeNorm * 0.08f else 1f
                            is VoiceOverlayState.SpeakingResult -> if (state.isSpeaking) 1f + state.amplitudeNorm * 0.08f else 1f
                            else -> 1f
                        }
                        MimorePorcupineMark(
                            size = 22.dp,
                            tint = p.accent,
                            modifier = Modifier.graphicsLayer {
                                scaleX = markScale
                                scaleY = markScale
                            },
                        )

                        val amplitude = when (state) {
                            is VoiceOverlayState.Listening ->
                                if (state.keyboardMode) 0.04f else maxOf(state.amplitudeNorm, breathPulse * 0.65f)
                            is VoiceOverlayState.SpeakingResult ->
                                if (state.isSpeaking) maxOf(state.amplitudeNorm, breathPulse) else 0.04f
                            is VoiceOverlayState.Understanding -> breathPulse + 0.14f
                            else -> 0.04f
                        }
                        InkEqualizerBars(amplitudeNorm = amplitude)

                        val isLiveActive = (state is VoiceOverlayState.Listening && state.isLiveMode && !state.keyboardMode) ||
                            (state is VoiceOverlayState.SpeakingResult && state.isSpeaking)
                        if (isLiveActive) {
                            MimorePulseDot(active = true, color = p.success)
                        }

                        val rawStatus = when (state) {
                            is VoiceOverlayState.Listening ->
                                if (state.isDeviceLocked) "Lock screen · ${state.statusLabel}" else state.statusLabel
                            is VoiceOverlayState.Understanding -> state.statusLabel
                            is VoiceOverlayState.SpeakingResult -> state.statusLabel
                            is VoiceOverlayState.WaitingUnlock -> state.statusLabel
                            is VoiceOverlayState.RunningTask -> state.statusLabel
                            is VoiceOverlayState.Error -> state.statusLabel
                            VoiceOverlayState.Hidden -> "Idle"
                        }
                        val statusText = rawStatus.lowercase().replaceFirstChar { it.uppercase() }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = p.secondaryText,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(MimoreSpacing.chipRadius))
                            .clickable(onClick = onCancel),
                        contentAlignment = Alignment.Center,
                    ) {
                        MimoreCloseIcon(tint = p.secondaryText, size = 16.dp)
                    }
                }

                // Prominent flat, fluid halftone MimoreVoiceOrb (hidden in compact keyboard typing mode)
                val showProminentOrb = !(state is VoiceOverlayState.Listening && state.keyboardMode)
                val orbState = when (state) {
                    is VoiceOverlayState.Listening -> VoiceOrbState.LISTENING
                    is VoiceOverlayState.Understanding -> VoiceOrbState.THINKING
                    is VoiceOverlayState.SpeakingResult -> if (state.isSpeaking) VoiceOrbState.SPEAKING else VoiceOrbState.IDLE
                    is VoiceOverlayState.RunningTask -> VoiceOrbState.THINKING
                    else -> VoiceOrbState.IDLE
                }
                val orbAmp = when (state) {
                    is VoiceOverlayState.Listening -> state.amplitudeNorm
                    is VoiceOverlayState.SpeakingResult -> if (state.isSpeaking) state.amplitudeNorm else 0f
                    is VoiceOverlayState.Understanding -> 0.25f
                    else -> 0.06f
                }
                AnimatedVisibility(
                    visible = showProminentOrb && visible && state != VoiceOverlayState.Hidden,
                    enter = scaleIn(
                        initialScale = 0.72f,
                        animationSpec = spring(dampingRatio = 0.74f, stiffness = 280f),
                    ) + fadeIn(tween(220)),
                    exit = scaleOut(targetScale = 0.80f, animationSpec = tween(140)) + fadeOut(tween(120)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        MimoreVoiceOrb(
                            voiceProfile = voiceProfile,
                            orbState = orbState,
                            amplitudeNorm = orbAmp,
                            size = 136.dp,
                        )
                    }
                }

                AnimatedContent(
                    targetState = state::class,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 10 }) togetherWith
                            (fadeOut(tween(130)) + slideOutVertically(tween(130)) { -it / 12 })
                    },
                    label = "voice_state_transition",
                ) { _ ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (state) {
                            is VoiceOverlayState.Listening -> {
                                val promptText = state.partialTranscript.ifBlank {
                                    if (state.keyboardMode) "Type a command" else "Listening…"
                                }
                                Text(
                                    text = promptText,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = p.primaryText,
                                )
                                if (!state.keyboardMode && state.lastAssistantReply.isNotBlank() && state.partialTranscript.isBlank()) {
                                    Text(
                                        text = state.lastAssistantReply,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.secondaryText,
                                        maxLines = 3,
                                    )
                                }
                                if (state.keyboardMode) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(MimoreSpacing.fieldRadius))
                                            .background(p.secondaryBackground)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(modifier = Modifier.weight(1f)) {
                                            if (draft.isEmpty()) {
                                                Text(
                                                    text = "Ask Mimore to run a task…",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = p.mutedText,
                                                )
                                            }
                                            BasicTextField(
                                                value = draft,
                                                onValueChange = { draft = it },
                                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                                                cursorBrush = SolidColor(p.primaryText),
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
                                                .size(34.dp)
                                                .alpha(if (canSend) 1f else 0.30f)
                                                .clip(RoundedCornerShape(MimoreSpacing.chipRadius))
                                                .background(p.accent)
                                                .clickable(enabled = canSend) {
                                                    val q = draft
                                                    draft = ""
                                                    onSubmitText(q)
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            ArrowUpwardIcon(tint = p.onAccent, size = 16.dp)
                                        }
                                    }
                                }
                            }
                            is VoiceOverlayState.Understanding -> {
                                Text(
                                    text = state.transcript,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "Processing…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            is VoiceOverlayState.SpeakingResult -> {
                                Text(
                                    text = state.displayTitle,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = state.transcript,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.mutedText,
                                )
                            }
                            is VoiceOverlayState.WaitingUnlock -> {
                                Text(
                                    text = state.spokenPrompt,
                                    style = MaterialTheme.typography.headlineMedium,
                                    color = p.primaryText,
                                )
                                Text(
                                    text = "Next: ${state.goal}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            is VoiceOverlayState.RunningTask -> {
                                Text(
                                    text = "Starting: ${state.goal}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = p.primaryText,
                                )
                            }
                            is VoiceOverlayState.Error -> {
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = p.primaryText,
                                )
                            }
                            VoiceOverlayState.Hidden -> Unit
                        }
                    }
                }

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
                            SheetActionChip(
                                label = "Voice",
                                onClick = onRestartVoice,
                                leading = { MicOutlineIcon(tint = p.primaryText, size = 15.dp) },
                            )
                        } else if (state !is VoiceOverlayState.WaitingUnlock) {
                            SheetActionChip(
                                label = "Type",
                                onClick = onSwitchKeyboard,
                                leading = { KeyboardOutlineIcon(tint = p.primaryText, size = 15.dp) },
                            )
                        }

                        if (state is VoiceOverlayState.SpeakingResult || state is VoiceOverlayState.Error) {
                            SheetActionChip(
                                label = "Ask again",
                                onClick = onRestartVoice,
                                leading = { MicOutlineIcon(tint = p.primaryText, size = 15.dp) },
                            )
                        }
                    }

                    if (state is VoiceOverlayState.SpeakingResult && state.isSpeaking) {
                        SheetActionChip(
                            label = "Mute",
                            onClick = onMuteSpeak,
                            leading = { MuteSpeakerIcon(tint = p.primaryText, size = 15.dp) },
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
    val p = MimoreTheme.palette
    val clamped = amplitudeNorm.coerceIn(0f, 1f)
    val weights = listOf(0.55f, 0.90f, 1.00f, 0.85f, 0.60f)

    Row(
        modifier = modifier.height(20.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        weights.forEachIndexed { idx, w ->
            val targetHeight = (4f + clamped * 15f * w).dp
            val animHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = tween(durationMillis = 90),
                label = "eq_bar_$idx",
            )
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(animHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(p.primaryText),
            )
        }
    }
}

@Composable
private fun SheetActionChip(
    label: String,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .springyPressScale(interaction, pressedScale = 0.95f)
            .clip(RoundedCornerShape(MimoreSpacing.chipRadius))
            .background(p.secondaryBackground)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leading()
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = p.primaryText,
        )
    }
}
