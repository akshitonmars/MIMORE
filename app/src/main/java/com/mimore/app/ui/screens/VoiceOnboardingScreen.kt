package com.mimore.app.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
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
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimoreVoiceWaveBars
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.voice.ui.InkEqualizerBars
import com.mimore.app.voice.wake.EnrollmentUiState
import com.mimore.app.voice.wake.VoicePacksStatus
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Guided 4-step editorial monochrome Voice & Assistant Shortcut setup pager.
 */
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
    val pagerState = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MimorePaperBackdrop(animated = true)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            // Header bar: Brand + Step pill + Skip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimorePorcupineMark(size = 24.dp)
                    Text(
                        text = "STEP 0${pagerState.currentPage + 1} / 04",
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.InkMuted,
                    )
                }
                Text(
                    text = "Skip",
                    style = MaterialTheme.typography.labelLarge,
                    color = MimoreColors.InkSecondary,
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
                            val scale = 1f - offsetAbs * 0.04f
                            scaleX = scale
                            scaleY = scale
                            alpha = 1f - offsetAbs * 0.35f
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

            // Bottom navigation row: Back + Next / Finish
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (pagerState.currentPage > 0) {
                    val backInteraction = remember { MutableInteractionSource() }
                    OutlinedButton(
                        onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                        interactionSource = backInteraction,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                        modifier = Modifier
                            .weight(0.38f)
                            .height(50.dp)
                            .springyPressScale(backInteraction),
                    ) {
                        Text("Back", style = MaterialTheme.typography.labelLarge, color = MimoreColors.InkPrimary)
                    }
                }
                val nextInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = {
                        if (pagerState.currentPage < 3) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        } else {
                            onFinish()
                        }
                    },
                    interactionSource = nextInteraction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MimoreColors.InkPrimary,
                        contentColor = MimoreColors.SurfaceCard,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .springyPressScale(nextInteraction),
                ) {
                    Text(
                        text = if (pagerState.currentPage < 3) "Continue" else "Finish setup",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun Step1ShortcutPage(
    permissions: MimorePermissionsSnapshot,
    onRequestMic: () -> Unit,
    onRequestAssistant: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Wake Mimore from anywhere.",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkPrimary,
        )
        Text(
            text = "Make Mimore your phone's assistant so a long-press on Power, corner swipe, or Bluetooth earbuds brings up the floating voice sheet right away.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkSecondary,
        )

        Surface(
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ShortcutCueRow("Power button hold", "Works even over the lock screen")
                HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)
                ShortcutCueRow("Corner swipe up", "Over any app without switching")
                HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)
                ShortcutCueRow("Earbud tap or hold", "Hands-free while walking")
            }
        }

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
                        Text("Microphone access", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                        Text("Needed for voice commands & local wake word", style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                    }
                    if (permissions.recordAudioEnabled) {
                        Text("Ready", style = MaterialTheme.typography.labelMedium, color = MimoreColors.StatusGreen)
                    } else {
                        OutlinedButton(onClick = onRequestMic, shape = RoundedCornerShape(10.dp)) {
                            Text("Allow", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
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
                        Text("Default digital assistant", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                        Text(
                            if (permissions.defaultAssistantHeld) "Mimore handles system assist gestures" else "Assign via Android Digital Assistant role",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    if (permissions.defaultAssistantHeld) {
                        Text("Active", style = MaterialTheme.typography.labelMedium, color = MimoreColors.StatusGreen)
                    } else {
                        Button(
                            onClick = onRequestAssistant,
                            colors = ButtonDefaults.buttonColors(containerColor = MimoreColors.InkPrimary, contentColor = MimoreColors.SurfaceCard),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Set default", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortcutCueRow(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Teach \"Hey Mimore\"",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkPrimary,
        )
        Text(
            text = "Say \"Hey Mimore\" 4 times so Mimore learns your voice. Your voiceprint never leaves this phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkSecondary,
        )

        Surface(
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                InkEqualizerBars(amplitudeNorm = enrollment.amplitudeNorm)

                // 4 tactile ink stamp circles (01..04)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    for (idx in 1..4) {
                        val filled = idx <= enrollment.collectedCount
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(if (filled) MimoreColors.InkPrimary else MimoreColors.SurfaceWell)
                                .border(
                                    width = if (!filled && idx == enrollment.collectedCount + 1) 1.2.dp else 0.8.dp,
                                    color = if (!filled && idx == enrollment.collectedCount + 1) MimoreColors.InkPrimary else MimoreColors.CardBorder,
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "0$idx",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = if (filled) MimoreColors.SurfaceCard else MimoreColors.InkSecondary,
                            )
                        }
                    }
                }

                Text(
                    text = enrollment.ambientFeedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = MimoreColors.InkSecondary,
                )

                if (!permissions.recordAudioEnabled) {
                    Button(
                        onClick = onRequestMic,
                        colors = ButtonDefaults.buttonColors(containerColor = MimoreColors.InkPrimary, contentColor = MimoreColors.SurfaceCard),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Allow Microphone First", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onRecordSample,
                            enabled = !enrollment.isRecording && !enrollment.isTestingWakeWord,
                            colors = ButtonDefaults.buttonColors(containerColor = MimoreColors.InkPrimary, contentColor = MimoreColors.SurfaceCard),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = when {
                                    enrollment.isRecording -> "Listening…"
                                    enrollment.enrollmentComplete -> "Re-record"
                                    else -> "Record sample ${enrollment.collectedCount + 1}/4"
                                },
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }

                        if (enrollment.collectedCount > 0) {
                            OutlinedButton(
                                onClick = onResetSamples,
                                enabled = !enrollment.isRecording && !enrollment.isTestingWakeWord,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            ) {
                                Text("Reset", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                            }
                        }
                    }

                    if (enrollment.enrollmentComplete) {
                        OutlinedButton(
                            onClick = onTestWakeWord,
                            enabled = !enrollment.isRecording && !enrollment.isTestingWakeWord,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (enrollment.isTestingWakeWord) "Say \"Hey Mimore\"…" else "Test my wake word",
                                style = MaterialTheme.typography.labelLarge,
                                color = MimoreColors.InkPrimary,
                            )
                        }
                    }
                }

                if (enrollment.testResultMessage.isNotBlank()) {
                    Surface(color = MimoreColors.SurfaceWell, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            text = enrollment.testResultMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkPrimary,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Step3SoundPersonaPage(
    preferences: AppPreferencesState,
    previewingProfile: VoiceProfile?,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Sound & voice",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkPrimary,
        )
        Text(
            text = "Pick an AI voice personality and tap any voice to hear how Mimore sounds in live conversation.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkSecondary,
        )

        VoiceStyleControlsCard(
            preferences = preferences,
            previewingProfile = previewingProfile,
            onUpdatePreferences = onUpdatePreferences,
            onPreviewVoice = onPreviewVoice,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceStyleControlsCard(
    preferences: AppPreferencesState,
    previewingProfile: VoiceProfile? = null,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onPreviewVoice: (VoiceProfile) -> Unit,
) {
    Surface(
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Voice personality", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text(
                        text = "Tap any personality to select & preview",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkSecondary,
                    )
                }
                val activePlaying = previewingProfile == preferences.voiceProfile
                val previewPillBg by animateColorAsState(
                    targetValue = if (activePlaying) MimoreColors.InkPrimary else MimoreColors.SurfaceWell,
                    animationSpec = tween(180),
                    label = "preview_pill_bg",
                )
                val previewPillFg by animateColorAsState(
                    targetValue = if (activePlaying) MimoreColors.SurfaceCard else MimoreColors.InkPrimary,
                    animationSpec = tween(180),
                    label = "preview_pill_fg",
                )
                val previewInteraction = remember { MutableInteractionSource() }
                Surface(
                    color = previewPillBg,
                    shape = RoundedCornerShape(100.dp),
                    modifier = Modifier
                        .springyPressScale(previewInteraction)
                        .clickable(
                            interactionSource = previewInteraction,
                            indication = null,
                        ) { onPreviewVoice(preferences.voiceProfile) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MimoreVoiceWaveBars(isPlaying = activePlaying, tint = previewPillFg)
                        Text(
                            text = if (activePlaying) "Stop" else "Preview ${preferences.voiceProfile.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = previewPillFg,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VoiceProfile.entries.forEach { profile ->
                    val isSelected = preferences.voiceProfile == profile
                    val isPlaying = previewingProfile == profile
                    val cardBg by animateColorAsState(
                        targetValue = if (isSelected) MimoreColors.InkPrimary else MimoreColors.SurfaceWell,
                        animationSpec = tween(220),
                        label = "voice_card_bg",
                    )
                    val titleColor by animateColorAsState(
                        targetValue = if (isSelected) MimoreColors.SurfaceCard else MimoreColors.InkPrimary,
                        animationSpec = tween(220),
                        label = "voice_card_title",
                    )
                    val subtitleColor by animateColorAsState(
                        targetValue = if (isSelected) MimoreColors.SurfaceWell else MimoreColors.InkSecondary,
                        animationSpec = tween(220),
                        label = "voice_card_subtitle",
                    )
                    val rowInteraction = remember { MutableInteractionSource() }

                    Surface(
                        color = cardBg,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = if (isSelected) 1.dp else 0.8.dp,
                            color = if (isSelected) MimoreColors.InkPrimary else MimoreColors.CardBorder,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(rowInteraction, pressedScale = 0.985f)
                            .clickable(
                                interactionSource = rowInteraction,
                                indication = null,
                            ) {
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
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) Color.White.copy(alpha = 0.14f) else MimoreColors.SurfaceCard,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MimoreVoiceWaveBars(
                                        isPlaying = isPlaying,
                                        tint = titleColor,
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = profile.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = titleColor,
                                    )
                                    Text(
                                        text = profile.tagline,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = subtitleColor,
                                    )
                                }
                            }
                            Surface(
                                color = if (isSelected) Color.White.copy(alpha = 0.16f) else MimoreColors.SurfaceCard,
                                shape = RoundedCornerShape(100.dp),
                            ) {
                                Text(
                                    text = when {
                                        isPlaying -> "Playing"
                                        isSelected -> "Active"
                                        else -> "Listen"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = titleColor,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

            Text("Speaking style", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
            VoicePersona.entries.forEach { persona ->
                val isSelected = preferences.voicePersona == persona
                Surface(
                    color = if (isSelected) MimoreColors.InkPrimary else MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdatePreferences { it.copy(voicePersona = persona) } },
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Text(
                            text = persona.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (isSelected) MimoreColors.SurfaceCard else MimoreColors.InkPrimary,
                        )
                        Text(
                            text = persona.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSelected) MimoreColors.SurfaceWell else MimoreColors.InkSecondary,
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

            Text("Language", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
            OptionChipGrid(
                items = VoiceLanguageStyle.entries,
                selected = preferences.voiceLanguageStyle,
                labelOf = { it.label },
                onSelect = { lang -> onUpdatePreferences { it.copy(voiceLanguageStyle = lang) } },
            )

            HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Speech speed", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                Text("${String.format("%.2f", preferences.speechRate)}x", style = MaterialTheme.typography.labelSmall, color = MimoreColors.InkSecondary)
            }
            Slider(
                value = preferences.speechRate,
                onValueChange = { rate -> onUpdatePreferences { it.copy(speechRate = (rate * 20).roundToInt() / 20f) } },
                valueRange = 0.85f..1.35f,
                colors = SliderDefaults.colors(
                    thumbColor = MimoreColors.InkPrimary,
                    activeTrackColor = MimoreColors.InkPrimary,
                    inactiveTrackColor = MimoreColors.SurfaceWell,
                ),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Tactile earcons", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text("Subtle wood-tap chimes on wake and completion", style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                }
                Switch(
                    checked = preferences.earconsEnabled,
                    onCheckedChange = { checked -> onUpdatePreferences { it.copy(earconsEnabled = checked) } },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MimoreColors.SurfaceCard,
                        checkedTrackColor = MimoreColors.InkPrimary,
                    ),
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "Lock screen & battery",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkPrimary,
        )
        Text(
            text = "Control when \"Hey Mimore\" listens passively and how strict Voice Match behaves.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkSecondary,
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
    Surface(
        color = MimoreColors.SurfaceCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Hands-free listening", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
            WakeWordMode.entries.forEach { mode ->
                val active = preferences.wakeWordMode == mode
                Surface(
                    color = if (active) MimoreColors.InkPrimary else MimoreColors.SurfaceWell,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onUpdatePreferences { it.copy(wakeWordMode = mode) } },
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (active) MimoreColors.SurfaceCard else MimoreColors.InkPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    )
                }
            }

            HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Wake sensitivity", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                Text("${(preferences.wakeSensitivity * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = MimoreColors.InkSecondary)
            }
            Slider(
                value = preferences.wakeSensitivity,
                onValueChange = { v -> onUpdatePreferences { it.copy(wakeSensitivity = v.coerceIn(0.30f, 0.90f)) } },
                valueRange = 0.30f..0.90f,
                colors = SliderDefaults.colors(
                    thumbColor = MimoreColors.InkPrimary,
                    activeTrackColor = MimoreColors.InkPrimary,
                    inactiveTrackColor = MimoreColors.SurfaceWell,
                ),
            )

            Text("Voice Match strictness", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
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
                    Text("Pocket & face-down pause", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text("Uses proximity sensor to pause mic inside pockets", style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
                }
                Switch(
                    checked = preferences.proximityPocketGuard,
                    onCheckedChange = { checked -> onUpdatePreferences { it.copy(proximityPocketGuard = checked) } },
                    colors = SwitchDefaults.colors(checkedThumbColor = MimoreColors.SurfaceCard, checkedTrackColor = MimoreColors.InkPrimary),
                )
            }

            HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

            // On-device ONNX voice pack card
            Surface(color = MimoreColors.SurfaceWell, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("On-device \"Hey Mimore\" voice pack", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text(
                        text = if (packsStatus.corePackReady) {
                            "Silero VAD & Voice Match ONNX models installed (~16 MB)."
                        } else {
                            "Optional offline ONNX neural models (~16 MB). Built-in acoustic fallback runs out of the box."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkSecondary,
                    )
                    if (packsStatus.isDownloading) {
                        LinearProgressIndicator(
                            progress = { packsStatus.progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = MimoreColors.InkPrimary,
                            trackColor = MimoreColors.SurfaceCard,
                        )
                    } else if (!packsStatus.corePackReady) {
                        OutlinedButton(
                            onClick = onDownloadPack,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                        ) {
                            Text("Download voice pack", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                        }
                    }
                    if (packsStatus.statusMessage.isNotBlank()) {
                        Text(packsStatus.statusMessage, style = MaterialTheme.typography.labelSmall, color = MimoreColors.InkMuted)
                    }
                }
            }

            // Tier C: Extend Unlock helper card
            Surface(color = MimoreColors.SurfaceWell, shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Zero-touch unlock at home or with earbuds", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
                    Text(
                        text = "Enable Android's built-in Extend Unlock (Trusted Places or Trusted Devices) so app-control commands run smoothly when wearing earbuds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkSecondary,
                    )
                    OutlinedButton(
                        onClick = onOpenExtendUnlock,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                    ) {
                        Text("Open Extend Unlock settings", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                    }
                }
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            val isSelected = item == selected
            Surface(
                color = if (isSelected) MimoreColors.InkPrimary else MimoreColors.SurfaceWell,
                shape = RoundedCornerShape(10.dp),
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
                        color = if (isSelected) MimoreColors.SurfaceCard else MimoreColors.InkPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
