package com.mimore.app.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.VoiceLanguageStyle
import com.mimore.app.data.prefs.VoiceMatchStrictness
import com.mimore.app.data.prefs.VoicePersona
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.data.prefs.WakeWordMode
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.components.MimoreVoiceWaveBars
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreMonoIndexStyle
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.voice.ui.InkEqualizerBars
import com.mimore.app.voice.wake.EnrollmentUiState
import com.mimore.app.voice.wake.VoicePacksStatus
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun VoiceOnboardingScreen(
    preferences: AppPreferencesState,
    permissions: MimorePermissionsSnapshot,
    enrollment: EnrollmentUiState,
    packsStatus: VoicePacksStatus,
    previewingProfile: VoiceProfile? = null,
    onRequestDefaultAssistant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onRecordSample: () -> Unit,
    onResetSamples: () -> Unit,
    onTestWakeWord: () -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
    onDownloadVoicePack: () -> Unit,
    onOpenExtendUnlock: () -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onFinish: () -> Unit,
    onSkip: () -> Unit,
) {
    val p = MimoreTheme.palette
    val pagerState = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()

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
            .navigationBarsPadding()
            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MimorePorcupineMark(size = 20.dp, tint = p.primaryText)
                Text(
                    text = "${pagerState.currentPage + 1} of 4",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
            }
            Text(
                text = "Skip",
                style = MaterialTheme.typography.labelLarge,
                color = p.secondaryText,
                modifier = Modifier
                    .clickable(onClick = onSkip)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }

        Spacer(Modifier.height(14.dp))

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
        ) { page ->
            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
            val offsetAbs = abs(pageOffset).coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 1f - offsetAbs * 0.25f
                    },
            ) {
                when (page) {
                    0 -> Step1ShortcutPage(
                        permissions = permissions,
                        onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRequestAssistant = onRequestDefaultAssistant,
                    )
                    1 -> Step2TeachWakePage(
                        permissions = permissions,
                        enrollment = enrollment,
                        onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRecordSample = onRecordSample,
                        onResetSamples = onResetSamples,
                        onTestWakeWord = onTestWakeWord,
                    )
                    2 -> Step3SoundPersonaPage(
                        preferences = preferences,
                        previewingProfile = previewingProfile,
                        onUpdatePreferences = onUpdatePreferences,
                        onPreviewVoice = onPreviewVoice,
                    )
                    else -> Step4BatteryLockPage(
                        preferences = preferences,
                        packsStatus = packsStatus,
                        onUpdatePreferences = onUpdatePreferences,
                        onDownloadPack = onDownloadVoicePack,
                        onOpenExtendUnlock = onOpenExtendUnlock,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (pagerState.currentPage > 0) {
                MimoreSecondaryButton(
                    text = "Back",
                    onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                    modifier = Modifier.weight(0.36f),
                )
            }
            MimorePrimaryButton(
                text = if (pagerState.currentPage < 3) "Continue" else "Finish",
                onClick = {
                    if (pagerState.currentPage < 3) {
                        scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                    } else {
                        onFinish()
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun Step1ShortcutPage(
    permissions: MimorePermissionsSnapshot,
    onRequestMic: () -> Unit,
    onRequestAssistant: () -> Unit,
) {
    val p = MimoreTheme.palette
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Open Mimore from anywhere.",
            style = MaterialTheme.typography.displaySmall,
            color = p.primaryText,
        )
        Text(
            text = "Set Mimore as your default assistant so the power button, corner swipe, or earbuds bring up voice input.",
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
        )

        MimoreSurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ShortcutCueRow("Power button hold", "Works from the lock screen")
                MimoreGroupDivider()
                ShortcutCueRow("Corner swipe", "Opens over any app")
                MimoreGroupDivider()
                ShortcutCueRow("Earbud gesture", "Hands-free control")
            }
        }

        MimoreSurfaceCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Microphone", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                        Text("For voice commands and wake word", style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                    }
                    if (permissions.recordAudioEnabled) {
                        Text("On", style = MaterialTheme.typography.labelMedium, color = p.success)
                    } else {
                        MimoreSecondaryButton(text = "Allow", onClick = onRequestMic)
                    }
                }

                MimoreGroupDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Default assistant", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                        Text(
                            if (permissions.defaultAssistantHeld) "Mimore handles assistant gestures" else "Assign in Android settings",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                    }
                    if (permissions.defaultAssistantHeld) {
                        Text("On", style = MaterialTheme.typography.labelMedium, color = p.success)
                    } else {
                        MimorePrimaryButton(text = "Set", onClick = onRequestAssistant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutCueRow(title: String, subtitle: String) {
    val p = MimoreTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = p.primaryText)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
    }
}

@Composable
private fun Step2TeachWakePage(
    permissions: MimorePermissionsSnapshot,
    enrollment: EnrollmentUiState,
    onRequestMic: () -> Unit,
    onRecordSample: () -> Unit,
    onResetSamples: () -> Unit,
    onTestWakeWord: () -> Unit,
) {
    val p = MimoreTheme.palette
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Train \"Hey Mimore\"",
            style = MaterialTheme.typography.displaySmall,
            color = p.primaryText,
        )
        Text(
            text = "Say \"Hey Mimore\" 4 times. Your voiceprint stays on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
        )

        MimoreSurfaceCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                InkEqualizerBars(amplitudeNorm = enrollment.amplitudeNorm)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    for (idx in 1..4) {
                        val filled = idx <= enrollment.collectedCount
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(if (filled) p.accent else p.secondaryBackground)
                                .border(
                                    width = if (!filled && idx == enrollment.collectedCount + 1) 1.2.dp else 0.7.dp,
                                    color = if (!filled && idx == enrollment.collectedCount + 1) p.primaryText else p.border,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "0$idx",
                                style = MimoreMonoIndexStyle,
                                color = if (filled) p.onAccent else p.secondaryText,
                            )
                        }
                    }
                }

                Text(
                    text = enrollment.ambientFeedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )

                if (!permissions.recordAudioEnabled) {
                    MimorePrimaryButton(
                        text = "Allow microphone",
                        onClick = onRequestMic,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MimorePrimaryButton(
                            text = when {
                                enrollment.isRecording -> "Listening…"
                                enrollment.enrollmentComplete -> "Re-record"
                                else -> "Record ${enrollment.collectedCount + 1}/4"
                            },
                            enabled = !enrollment.isRecording && !enrollment.isTestingWakeWord,
                            onClick = onRecordSample,
                            modifier = Modifier.weight(1f),
                        )

                        if (enrollment.collectedCount > 0) {
                            MimoreSecondaryButton(
                                text = "Reset",
                                enabled = !enrollment.isRecording && !enrollment.isTestingWakeWord,
                                onClick = onResetSamples,
                            )
                        }
                    }

                    if (enrollment.enrollmentComplete) {
                        MimoreSecondaryButton(
                            text = if (enrollment.isTestingWakeWord) "Say \"Hey Mimore\"…" else "Test wake word",
                            enabled = !enrollment.isRecording && !enrollment.isTestingWakeWord,
                            onClick = onTestWakeWord,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (enrollment.testResultMessage.isNotBlank()) {
                    Surface(
                        color = p.secondaryBackground,
                        shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = enrollment.testResultMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.primaryText,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Step3SoundPersonaPage(
    preferences: AppPreferencesState,
    previewingProfile: VoiceProfile?,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
) {
    val p = MimoreTheme.palette
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Voice & tone",
            style = MaterialTheme.typography.displaySmall,
            color = p.primaryText,
        )
        Text(
            text = "Tap any voice to select and preview it.",
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
        )

        VoiceStyleControlsCard(
            preferences = preferences,
            previewingProfile = previewingProfile,
            onUpdatePreferences = onUpdatePreferences,
            onPreviewVoice = onPreviewVoice,
        )
    }
}

@Composable
fun VoiceStyleControlsCard(
    preferences: AppPreferencesState,
    previewingProfile: VoiceProfile? = null,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
) {
    val p = MimoreTheme.palette
    MimoreSurfaceCard(modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Voice", style = MaterialTheme.typography.titleMedium, color = p.primaryText)
                val activePlaying = previewingProfile == preferences.voiceProfile
                Surface(
                    color = if (activePlaying) p.accent else p.secondaryBackground,
                    shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                    modifier = Modifier.clickable { onPreviewVoice(preferences.voiceProfile) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MimoreVoiceWaveBars(
                            isPlaying = activePlaying,
                            tint = if (activePlaying) p.onAccent else p.primaryText,
                        )
                        Text(
                            text = if (activePlaying) "Stop" else "Preview",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (activePlaying) p.onAccent else p.primaryText,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VoiceProfile.entries.forEach { profile ->
                    val isSelected = preferences.voiceProfile == profile
                    val isPlaying = previewingProfile == profile
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) p.accent else p.secondaryBackground,
                        animationSpec = tween(180),
                        label = "voice_bg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (isSelected) p.onAccent else p.primaryText,
                        animationSpec = tween(180),
                        label = "voice_fg",
                    )
                    val interaction = remember { MutableInteractionSource() }

                    Surface(
                        color = bg,
                        shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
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
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(profile.label, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), color = fg)
                                Text(
                                    text = profile.tagline,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) p.onAccent.copy(alpha = 0.72f) else p.secondaryText,
                                )
                            }
                            Text(
                                text = when {
                                    isPlaying -> "Playing"
                                    isSelected -> "Active"
                                    else -> "Listen"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) p.onAccent.copy(alpha = 0.85f) else p.mutedText,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Text("Speaking style", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                VoicePersona.entries.forEach { persona ->
                    val isSelected = preferences.voicePersona == persona
                    Surface(
                        color = if (isSelected) p.accent else p.secondaryBackground,
                        shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdatePreferences { it.copy(voicePersona = persona) } },
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(
                                text = persona.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isSelected) p.onAccent else p.primaryText,
                            )
                            Text(
                                text = persona.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) p.onAccent.copy(alpha = 0.72f) else p.secondaryText,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Text("Language", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
            OptionChipGrid(
                items = VoiceLanguageStyle.entries,
                selected = preferences.voiceLanguageStyle,
                labelOf = { it.label },
                onSelect = { lang -> onUpdatePreferences { it.copy(voiceLanguageStyle = lang) } },
            )

            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Speed", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                Text("${String.format("%.2f", preferences.speechRate)}x", style = MaterialTheme.typography.labelMedium, color = p.secondaryText)
            }
            Slider(
                value = preferences.speechRate,
                onValueChange = { rate -> onUpdatePreferences { it.copy(speechRate = (rate * 20).roundToInt() / 20f) } },
                valueRange = 0.85f..1.35f,
                colors = SliderDefaults.colors(
                    thumbColor = p.primaryText,
                    activeTrackColor = p.primaryText,
                    inactiveTrackColor = p.secondaryBackground,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Earcons", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                    Text("Subtle tones on wake and completion", style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                }
                Switch(
                    checked = preferences.earconsEnabled,
                    onCheckedChange = { checked -> onUpdatePreferences { it.copy(earconsEnabled = checked) } },
                    colors = SwitchDefaults.colors(checkedThumbColor = p.onAccent, checkedTrackColor = p.accent),
                )
            }
        }
    }
}

@Composable
private fun Step4BatteryLockPage(
    preferences: AppPreferencesState,
    packsStatus: VoicePacksStatus,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onDownloadPack: () -> Unit,
    onOpenExtendUnlock: () -> Unit,
) {
    val p = MimoreTheme.palette
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Lock screen & battery",
            style = MaterialTheme.typography.displaySmall,
            color = p.primaryText,
        )
        Text(
            text = "Choose when \"Hey Mimore\" listens and how strict voice matching is.",
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
        )

        WakeControlsCard(
            preferences = preferences,
            packsStatus = packsStatus,
            onUpdatePreferences = onUpdatePreferences,
            onDownloadPack = onDownloadPack,
            onOpenExtendUnlock = onOpenExtendUnlock,
        )
    }
}

@Composable
fun WakeControlsCard(
    preferences: AppPreferencesState,
    packsStatus: VoicePacksStatus,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onDownloadPack: () -> Unit,
    onOpenExtendUnlock: () -> Unit,
) {
    val p = MimoreTheme.palette
    MimoreSurfaceCard {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Hands-free listening", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                WakeWordMode.entries.forEach { mode ->
                    val active = preferences.wakeWordMode == mode
                    Surface(
                        color = if (active) p.accent else p.secondaryBackground,
                        shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdatePreferences { it.copy(wakeWordMode = mode) } },
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (active) p.onAccent else p.primaryText,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Sensitivity", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                Text("${(preferences.wakeSensitivity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium, color = p.secondaryText)
            }
            Slider(
                value = preferences.wakeSensitivity,
                onValueChange = { v -> onUpdatePreferences { it.copy(wakeSensitivity = v.coerceIn(0.30f, 0.90f)) } },
                valueRange = 0.30f..0.90f,
                colors = SliderDefaults.colors(
                    thumbColor = p.primaryText,
                    activeTrackColor = p.primaryText,
                    inactiveTrackColor = p.secondaryBackground,
                ),
            )

            Text("Voice match strictness", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
            OptionChipGrid(
                items = VoiceMatchStrictness.entries,
                selected = preferences.voiceMatchStrictness,
                labelOf = { it.label },
                onSelect = { strict -> onUpdatePreferences { it.copy(voiceMatchStrictness = strict) } },
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Pocket pause", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                    Text("Pause mic when covered or face-down", style = MaterialTheme.typography.bodySmall, color = p.secondaryText)
                }
                Switch(
                    checked = preferences.proximityPocketGuard,
                    onCheckedChange = { checked -> onUpdatePreferences { it.copy(proximityPocketGuard = checked) } },
                    colors = SwitchDefaults.colors(checkedThumbColor = p.onAccent, checkedTrackColor = p.accent),
                )
            }

            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Offline voice pack", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                Text(
                    text = if (packsStatus.corePackReady) {
                        "Silero VAD & Voice Match models installed (~16 MB)."
                    } else {
                        "Optional offline models (~16 MB). Built-in detection works without them."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
                if (packsStatus.isDownloading) {
                    LinearProgressIndicator(
                        progress = { packsStatus.progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = p.primaryText,
                        trackColor = p.secondaryBackground,
                    )
                } else if (!packsStatus.corePackReady) {
                    MimoreSecondaryButton(text = "Download pack", onClick = onDownloadPack)
                }
                if (packsStatus.statusMessage.isNotBlank()) {
                    Text(packsStatus.statusMessage, style = MaterialTheme.typography.labelSmall, color = p.mutedText)
                }
            }

            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Extend Unlock", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                Text(
                    text = "Use Android Trusted Places or Devices so voice commands run smoothly with earbuds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
                MimoreSecondaryButton(text = "Open Extend Unlock", onClick = onOpenExtendUnlock)
            }
        }
    }
}

@Composable
private fun <T> OptionChipGrid(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { item ->
            val isSelected = item == selected
            Surface(
                color = if (isSelected) p.accent else p.secondaryBackground,
                shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelect(item) },
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(item),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) p.onAccent else p.primaryText,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
