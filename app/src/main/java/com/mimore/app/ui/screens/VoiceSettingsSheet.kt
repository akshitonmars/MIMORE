package com.mimore.app.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.voice.wake.EnrollmentUiState
import com.mimore.app.voice.wake.VoicePacksStatus

/**
 * Full-screen editorial hub for Voice, Assistant Shortcut, Voice Match,
 * ONNX model packs, and Persona configuration opened from Settings -> Voice & Shortcuts.
 */
@Composable
fun VoiceSettingsScreen(
    preferences: AppPreferencesState,
    permissions: MimorePermissionsSnapshot,
    enrollment: EnrollmentUiState,
    packsStatus: VoicePacksStatus,
    wakeStatusText: String,
    onClose: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onRequestDefaultAssistant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onTestWakeWord: () -> Unit,
    onDeleteVoiceprint: () -> Unit,
    onPreviewVoice: () -> Unit,
    onTestAssistSheet: () -> Unit,
    onDownloadVoicePack: () -> Unit,
    onClearVoicePacks: () -> Unit,
    onOpenExtendUnlock: () -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
) {
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MimoreColors.CanvasPaper)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Voice & Shortcuts",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MimoreColors.InkPrimary,
                )
                Text(
                    text = "Done",
                    style = MaterialTheme.typography.labelLarge,
                    color = MimoreColors.InkPrimary,
                    modifier = Modifier
                        .clickable(onClick = onClose)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        // System Shortcut & Quick Actions Card
        item {
            Surface(
                color = MimoreColors.SurfaceCard,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Default Digital Assistant", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                            Text(
                                if (permissions.defaultAssistantHeld) "Active on power-hold & corner swipe" else "Not yet assigned",
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                            )
                        }
                        if (permissions.defaultAssistantHeld) {
                            Text("Active", style = MaterialTheme.typography.labelMedium, color = MimoreColors.StatusGreen)
                        } else {
                            Button(
                                onClick = onRequestDefaultAssistant,
                                colors = ButtonDefaults.buttonColors(containerColor = MimoreColors.InkPrimary, contentColor = MimoreColors.SurfaceCard),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Set up", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Microphone access", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                            Text(wakeStatusText, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                        }
                        if (permissions.recordAudioEnabled) {
                            Text("Allowed", style = MaterialTheme.typography.labelMedium, color = MimoreColors.StatusGreen)
                        } else {
                            OutlinedButton(
                                onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Allow", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onTestAssistSheet,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Try Assist Sheet", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                        }
                        Button(
                            onClick = onOpenOnboarding,
                            colors = ButtonDefaults.buttonColors(containerColor = MimoreColors.InkPrimary, contentColor = MimoreColors.SurfaceCard),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Guided Setup", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }

        // Personal Voiceprint Management Card
        item {
            Surface(
                color = MimoreColors.SurfaceCard,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("\"Hey Mimore\" Voice Match", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                            Text(
                                if (preferences.hasVoiceprint) "Voiceprint saved locally" else "Not enrolled yet",
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                            )
                        }
                        Switch(
                            checked = preferences.voiceMatchEnabled,
                            onCheckedChange = { checked -> onUpdatePreferences { it.copy(voiceMatchEnabled = checked) } },
                            colors = SwitchDefaults.colors(checkedThumbColor = MimoreColors.SurfaceCard, checkedTrackColor = MimoreColors.InkPrimary),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = onOpenOnboarding,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (preferences.hasVoiceprint) "Re-record" else "Enroll", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                        }
                        if (preferences.hasVoiceprint) {
                            OutlinedButton(
                                onClick = onTestWakeWord,
                                enabled = !enrollment.isTestingWakeWord,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (enrollment.isTestingWakeWord) "Listening…" else "Test", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                            }
                            OutlinedButton(
                                onClick = onDeleteVoiceprint,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            ) {
                                Text("Delete", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkSecondary)
                            }
                        }
                    }

                    if (enrollment.testResultMessage.isNotBlank()) {
                        Surface(color = MimoreColors.SurfaceWell, shape = RoundedCornerShape(10.dp)) {
                            Text(
                                text = enrollment.testResultMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkPrimary,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
        }

        // Voice Style & Language
        item {
            VoiceStyleControlsCard(
                preferences = preferences,
                onUpdatePreferences = onUpdatePreferences,
                onPreviewVoice = onPreviewVoice,
            )
        }

        // Cloud Neural Voice Adapter Option
        item {
            Surface(
                color = MimoreColors.SurfaceCard,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Cloud neural voice", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                        Text("Uses backend TTS when configured; falls back to device TTS", style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                    }
                    Switch(
                        checked = preferences.cloudTtsEnabled,
                        onCheckedChange = { checked -> onUpdatePreferences { it.copy(cloudTtsEnabled = checked) } },
                        colors = SwitchDefaults.colors(checkedThumbColor = MimoreColors.SurfaceCard, checkedTrackColor = MimoreColors.InkPrimary),
                    )
                }
            }
        }

        // Lock-Screen & Battery Controls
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
                OutlinedButton(
                    onClick = onClearVoicePacks,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Remove downloaded voice packs", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkSecondary)
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
