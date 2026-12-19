package com.mimore.app.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.voice.wake.EnrollmentUiState
import com.mimore.app.voice.wake.VoicePacksStatus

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
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        MimoreSubpageHeader(
            title = "Voice & shortcuts",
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
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item {
                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Default assistant", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                                Text(
                                    if (permissions.defaultAssistantHeld) "Active on power hold & corner swipe" else "Not assigned",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            if (permissions.defaultAssistantHeld) {
                                Text("On", style = MaterialTheme.typography.labelMedium, color = p.success)
                            } else {
                                MimorePrimaryButton(text = "Set", onClick = onRequestDefaultAssistant)
                            }
                        }

                        MimoreGroupDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Microphone", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                                Text(wakeStatusText, style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                            }
                            if (permissions.recordAudioEnabled) {
                                Text("On", style = MaterialTheme.typography.labelMedium, color = p.success)
                            } else {
                                MimoreSecondaryButton(
                                    text = "Allow",
                                    onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                )
                            }
                        }

                        MimoreGroupDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MimoreSecondaryButton(
                                text = "Test sheet",
                                onClick = onTestAssistSheet,
                                modifier = Modifier.weight(1f),
                            )
                            MimorePrimaryButton(
                                text = "Guided setup",
                                onClick = onOpenOnboarding,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            item {
                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("\"Hey Mimore\" voice match", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                                Text(
                                    if (preferences.hasVoiceprint) "Saved on this device" else "Not enrolled",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                )
                            }
                            Switch(
                                checked = preferences.voiceMatchEnabled,
                                onCheckedChange = { checked -> onUpdatePreferences { it.copy(voiceMatchEnabled = checked) } },
                                colors = SwitchDefaults.colors(checkedThumbColor = p.onAccent, checkedTrackColor = p.accent),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MimoreSecondaryButton(
                                text = if (preferences.hasVoiceprint) "Re-record" else "Enroll",
                                onClick = onOpenOnboarding,
                                modifier = Modifier.weight(1f),
                            )
                            if (preferences.hasVoiceprint) {
                                MimoreSecondaryButton(
                                    text = if (enrollment.isTestingWakeWord) "Listening…" else "Test",
                                    enabled = !enrollment.isTestingWakeWord,
                                    onClick = onTestWakeWord,
                                    modifier = Modifier.weight(1f),
                                )
                                MimoreSecondaryButton(
                                    text = "Delete",
                                    danger = true,
                                    onClick = onDeleteVoiceprint,
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = enrollment.testResultMessage.isNotBlank(),
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut(),
                        ) {
                            Surface(
                                color = p.secondaryBackground,
                                shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = enrollment.testResultMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.primaryText,
                                    modifier = Modifier.padding(10.dp),
                                )
                            }
                        }
                    }
                }
            }

            item {
                VoiceStyleControlsCard(
                    preferences = preferences,
                    previewingProfile = previewingProfile,
                    onUpdatePreferences = onUpdatePreferences,
                    onPreviewVoice = onPreviewVoice,
                )
            }

            item {
                WakeControlsCard(
                    preferences = preferences,
                    packsStatus = packsStatus,
                    onUpdatePreferences = onUpdatePreferences,
                    onDownloadPack = onDownloadVoicePack,
                    onOpenExtendUnlock = onOpenExtendUnlock,
                )
            }

            if (packsStatus.downloadedIds.isNotEmpty()) {
                item {
                    MimoreSecondaryButton(
                        text = "Remove downloaded voice packs",
                        onClick = onClearVoicePacks,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}
