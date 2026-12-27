package com.mimore.app.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.VoicePersona
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.data.prefs.WakeWordMode
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.voice.ui.MimoreVoiceOrb
import com.mimore.app.voice.ui.VoiceOrbState
import com.mimore.app.voice.wake.EnrollmentUiState
import com.mimore.app.voice.wake.VoicePacksStatus

/**
 * Clean, decluttered Voice Settings containing only the essential user controls:
 * 1. Hands-free "Hey Mimore" toggle (requests RECORD_AUDIO only when needed).
 * 2. Voice Selector with live per-voice halftone MimoreVoiceOrb preview & one-tap playback.
 * 3. Spoken Replies toggle.
 *
 * The bundled voice engine is pre-installed automatically (no add-on download prompts).
 * Advanced tuning controls live inside the Debugging Sheet.
 */
@Composable
fun VoiceSettingsScreen(
    preferences: AppPreferencesState,
    permissions: MimorePermissionsSnapshot,
    enrollment: EnrollmentUiState,
    packsStatus: VoicePacksStatus,
    wakeStatusText: String,
    previewingProfile: VoiceProfile? = null,
    onClose: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onRequestDefaultAssistant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onTestWakeWord: () -> Unit,
    onDeleteVoiceprint: () -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
    onTestAssistSheet: () -> Unit,
    onDownloadVoicePack: () -> Unit,
    onClearVoicePacks: () -> Unit,
    onOpenExtendUnlock: () -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
) {
    val p = MimoreTheme.palette
    val handsFreeEnabled = preferences.wakeWordMode != WakeWordMode.OFF && permissions.recordAudioEnabled
    val spokenRepliesEnabled = preferences.voicePersona != VoicePersona.QUIET_MODE

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onRefreshPermissions()
        if (granted) {
            onUpdatePreferences { it.copy(wakeWordMode = WakeWordMode.SCREEN_ON_ONLY) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        MimoreSubpageHeader(
            title = "Voice",
            onBack = onClose,
            trailing = {
                Text(
                    text = "Done",
                    style = MaterialTheme.typography.labelLarge,
                    color = p.primaryText,
                    modifier = Modifier
                        .clickable(onClick = onClose)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            },
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = MimoreSpacing.screenMargin),
            contentPadding = PaddingValues(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 1. Hands-free "Hey Mimore" + Spoken Replies
            item {
                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Hands-free \"Hey Mimore\"",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                Text(
                                    text = if (!permissions.recordAudioEnabled) {
                                        "Needs microphone access to listen"
                                    } else if (handsFreeEnabled) {
                                        wakeStatusText.ifBlank { "Listening when screen is on" }
                                    } else {
                                        "Off"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            Switch(
                                checked = handsFreeEnabled,
                                onCheckedChange = { enabled ->
                                    if (enabled && !permissions.recordAudioEnabled) {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        onUpdatePreferences {
                                            it.copy(
                                                wakeWordMode = if (enabled) {
                                                    WakeWordMode.SCREEN_ON_ONLY
                                                } else {
                                                    WakeWordMode.OFF
                                                },
                                            )
                                        }
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = p.onAccent,
                                    checkedTrackColor = p.accent,
                                    uncheckedThumbColor = p.mutedText,
                                    uncheckedTrackColor = p.secondaryBackground,
                                    uncheckedBorderColor = p.hairline,
                                ),
                            )
                        }

                        MimoreGroupDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Spoken replies",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                Text(
                                    text = if (spokenRepliesEnabled) "Mimore answers aloud" else "Visual sheet only",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            Switch(
                                checked = spokenRepliesEnabled,
                                onCheckedChange = { enabled ->
                                    onUpdatePreferences {
                                        it.copy(
                                            voicePersona = if (enabled) {
                                                VoicePersona.WARM_FRIEND
                                            } else {
                                                VoicePersona.QUIET_MODE
                                            },
                                        )
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = p.onAccent,
                                    checkedTrackColor = p.accent,
                                    uncheckedThumbColor = p.mutedText,
                                    uncheckedTrackColor = p.secondaryBackground,
                                    uncheckedBorderColor = p.hairline,
                                ),
                            )
                        }
                    }
                }
            }

            // 2. Voice Selector with unique flat MimoreVoiceOrb preview per voice
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "VOICE",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = p.mutedText,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                    MimoreSurfaceCard {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            VoiceProfile.entries.forEach { profile ->
                                val isSelected = preferences.voiceProfile == profile
                                val isPlaying = previewingProfile == profile
                                val cardBg by animateColorAsState(
                                    targetValue = if (isSelected) p.secondaryBackground else p.elevatedSurface,
                                    animationSpec = tween(180),
                                    label = "voice_row_bg",
                                )
                                val borderColor by animateColorAsState(
                                    targetValue = if (isSelected) p.accent.copy(alpha = 0.55f) else p.hairline,
                                    animationSpec = tween(180),
                                    label = "voice_row_border",
                                )
                                val interaction = remember { MutableInteractionSource() }

                                Surface(
                                    color = cardBg,
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(if (isSelected) 1.2.dp else 0.7.dp, borderColor),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .springyPressScale(interaction, pressedScale = 0.985f)
                                        .clickable(interactionSource = interaction, indication = null) {
                                            onUpdatePreferences { it.copy(voiceProfile = profile) }
                                            onPreviewVoice(profile)
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        MimoreVoiceOrb(
                                            voiceProfile = profile,
                                            orbState = when {
                                                isPlaying -> VoiceOrbState.SPEAKING
                                                isSelected -> VoiceOrbState.IDLE
                                                else -> VoiceOrbState.IDLE
                                            },
                                            amplitudeNorm = if (isPlaying) 0.55f else 0.06f,
                                            size = 44.dp,
                                            compactPreview = true,
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(1.dp),
                                        ) {
                                            Text(
                                                text = profile.label,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = p.primaryText,
                                                maxLines = 1,
                                            )
                                            Text(
                                                text = profile.tagline,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = p.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = when {
                                                isPlaying -> "Playing"
                                                isSelected -> "Active"
                                                else -> "Tap"
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = when {
                                                isPlaying -> p.accent
                                                isSelected -> p.primaryText
                                                else -> p.mutedText
                                            },
                                            modifier = Modifier.padding(end = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}
