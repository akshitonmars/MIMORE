package com.mimore.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePulseDot
import com.mimore.app.ui.components.MimoreVoiceWaveBars
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 3-screen pre-app onboarding flow:
 * 1) Welcome
 * 2) What is Mimore
 * 3) All Permissions setup before entering the workspace
 */
@Composable
fun AppOnboardingScreen(
    permissions: MimorePermissionsSnapshot,
    oemHint: OemRestrictedHint,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onPickSafFolder: () -> Unit,
    onRequestDefaultAssistant: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onComplete: () -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()

    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        onRefreshPermissions()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    val alertsPermissionLauncher = rememberLauncherForActivityResult(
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
            // Top bar: emblem + segmented progress dots + jump to permissions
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
                        text = when (pagerState.currentPage) {
                            0 -> "WELCOME"
                            1 -> "ABOUT MIMORE"
                            else -> "PERMISSIONS"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.InkMuted,
                    )
                }

                // Animated page indicator dots
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(3) { index ->
                        val active = pagerState.currentPage == index
                        val width by animateFloatAsState(
                            targetValue = if (active) 22f else 7f,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "dot_width",
                        )
                        val color by animateColorAsState(
                            targetValue = if (active) MimoreColors.InkPrimary else MimoreColors.CardBorder,
                            animationSpec = tween(200),
                            label = "dot_color",
                        )
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(width.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f),
            ) { page ->
                val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction)
                val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val scale = 1f - absOffset * 0.04f
                            scaleX = scale
                            scaleY = scale
                            alpha = 1f - absOffset * 0.35f
                        },
                ) {
                    when (page) {
                        0 -> WelcomeOnboardingPage()
                        1 -> WhatIsMimorePage()
                        else -> PermissionsOnboardingPage(
                            permissions = permissions,
                            oemHint = oemHint,
                            onRequestRuntimeAll = {
                                val toRequest = buildList {
                                    if (!permissions.recordAudioEnabled) add(Manifest.permission.RECORD_AUDIO)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permissions.postNotificationsEnabled) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                                if (toRequest.isNotEmpty()) {
                                    runtimePermissionLauncher.launch(toRequest.toTypedArray())
                                }
                            },
                            onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            onRequestAlerts = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    alertsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onRequestDefaultAssistant = onRequestDefaultAssistant,
                            onRequestAccessibility = onRequestAccessibility,
                            onOpenAppInfo = onOpenAppInfo,
                            onOpenOverlay = onOpenOverlay,
                            onOpenNotificationListener = onOpenNotificationListener,
                            onPickSafFolder = onPickSafFolder,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Footer navigation bar
            val backInteraction = remember { MutableInteractionSource() }
            val nextInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (pagerState.currentPage > 0) {
                    OutlinedButton(
                        onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                        interactionSource = backInteraction,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                        modifier = Modifier
                            .weight(0.36f)
                            .height(52.dp)
                            .springyPressScale(backInteraction),
                    ) {
                        Text("Back", style = MaterialTheme.typography.labelLarge, color = MimoreColors.InkPrimary)
                    }
                }

                Button(
                    onClick = {
                        if (pagerState.currentPage < 2) {
                            scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) }
                        } else {
                            onComplete()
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
                        .height(52.dp)
                        .springyPressScale(nextInteraction),
                ) {
                    Text(
                        text = when (pagerState.currentPage) {
                            0 -> "Get started"
                            1 -> "Set up permissions"
                            else -> if (permissions.coreReady && permissions.recordAudioEnabled) {
                                "Enter Mimore"
                            } else {
                                "Continue to Mimore"
                            }
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeOnboardingPage() {
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }

    val pulseTransition = rememberInfiniteTransition(label = "welcome_halo")
    val haloScale by pulseTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo_scale",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Spacer(Modifier.height(16.dp))

        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .graphicsLayer {
                        scaleX = haloScale
                        scaleY = haloScale
                    }
                    .clip(CircleShape)
                    .background(MimoreColors.SurfaceWell.copy(alpha = 0.72f)),
            )
            Surface(
                color = MimoreColors.SurfaceCard,
                shape = CircleShape,
                border = BorderStroke(1.dp, MimoreColors.CardBorder),
                shadowElevation = 4.dp,
                modifier = Modifier.size(96.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MimorePorcupineMark(size = 50.dp)
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        AnimatedVisibility(
            visible = appeared,
            enter = fadeIn(tween(420)) + slideInVertically(tween(420)) { it / 4 },
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Welcome to Mimore",
                    style = MaterialTheme.typography.displayMedium,
                    color = MimoreColors.InkPrimary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Your calm, natural-voiced companion that talks like a real person and works smoothly across your phone.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MimoreColors.InkSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }

        Spacer(Modifier.height(28.dp))

        AnimatedVisibility(
            visible = appeared,
            enter = fadeIn(tween(580, delayMillis = 120)) + slideInVertically(tween(520, delayMillis = 120)) { it / 3 },
        ) {
            Surface(
                color = MimoreColors.SurfaceCard,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Conversational & alive",
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = "Natural voice personalities with instant interruption",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    MimoreVoiceWaveBars(isPlaying = true, tint = MimoreColors.InkPrimary)
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WhatIsMimorePage() {
    var visibleCards by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        visibleCards = 1
        delay(90)
        visibleCards = 2
        delay(90)
        visibleCards = 3
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            text = "What is Mimore?",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkPrimary,
        )
        Text(
            text = "Unlike chatbots that stop at answers, Mimore pairs human-like voice conversation with direct, safe action on your Android device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkSecondary,
        )

        Spacer(Modifier.height(2.dp))

        FeatureRevealCard(
            visible = visibleCards >= 1,
            badge = "01 · VOICE FIRST",
            title = "Real-time conversation, no robotic pauses",
            body = "Choose from named voice personalities, interrupt naturally mid-sentence, and stay in a continuous conversation without repeating wake words.",
            showWaves = true,
        )

        FeatureRevealCard(
            visible = visibleCards >= 2,
            badge = "02 · ACTION ACROSS APPS",
            title = "Navigates apps & files on your behalf",
            body = "Ask Mimore to find a PDF in Downloads, message a VIP contact, summarize your screen, or run multi-step tasks while you watch every step live.",
            showWaves = false,
        )

        FeatureRevealCard(
            visible = visibleCards >= 3,
            badge = "03 · PRIVATE & SAFE",
            title = "You keep the keys and final confirmation",
            body = "Sensitive banking and payment apps stay protected automatically. Confirmation prompts pause before sensitive taps, and notes live in your local Library.",
            showWaves = false,
        )
    }
}

@Composable
private fun FeatureRevealCard(
    visible: Boolean,
    badge: String,
    title: String,
    body: String,
    showWaves: Boolean,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(340)) + slideInVertically(tween(340)) { it / 5 },
    ) {
        Surface(
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MimoreColors.InkMuted,
                    )
                    if (showWaves) {
                        MimoreVoiceWaveBars(isPlaying = true, tint = MimoreColors.InkSecondary)
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MimoreColors.InkPrimary,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MimoreColors.InkSecondary,
                )
            }
        }
    }
}

@Composable
private fun PermissionsOnboardingPage(
    permissions: MimorePermissionsSnapshot,
    oemHint: OemRestrictedHint,
    onRequestRuntimeAll: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestAlerts: () -> Unit,
    onRequestDefaultAssistant: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onPickSafFolder: () -> Unit,
) {
    val needsAlerts = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val grantedStates = buildList {
        add(permissions.recordAudioEnabled)
        if (needsAlerts) add(permissions.postNotificationsEnabled)
        add(permissions.defaultAssistantHeld)
        add(permissions.accessibilityEnabled)
        add(permissions.overlayEnabled)
        add(permissions.notificationListenerEnabled)
        add(permissions.filesAccessEnabled)
    }
    val grantedCount = grantedStates.count { it }
    val totalCount = grantedStates.size
    val progress by animateFloatAsState(
        targetValue = if (totalCount == 0) 1f else grantedCount.toFloat() / totalCount.toFloat(),
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "perm_progress",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Allow permissions",
            style = MaterialTheme.typography.displaySmall,
            color = MimoreColors.InkPrimary,
        )
        Text(
            text = "Grant access below so Mimore can hear you cleanly, respond over any screen, and automate tasks safely.",
            style = MaterialTheme.typography.bodyMedium,
            color = MimoreColors.InkSecondary,
        )

        // Live progress summary card
        Surface(
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MimorePulseDot(
                            active = grantedCount < totalCount,
                            color = if (grantedCount == totalCount) MimoreColors.StatusGreen else MimoreColors.InkPrimary,
                        )
                        Text(
                            text = if (grantedCount == totalCount) {
                                "All permissions ready"
                            } else {
                                "$grantedCount of $totalCount permissions enabled"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                    }
                    if (!permissions.recordAudioEnabled || (needsAlerts && !permissions.postNotificationsEnabled)) {
                        val quickInteraction = remember { MutableInteractionSource() }
                        Surface(
                            color = MimoreColors.InkPrimary,
                            shape = RoundedCornerShape(100.dp),
                            modifier = Modifier
                                .springyPressScale(quickInteraction)
                                .clickable(
                                    interactionSource = quickInteraction,
                                    indication = null,
                                    onClick = onRequestRuntimeAll,
                                ),
                        ) {
                            Text(
                                text = "Allow Mic & Alerts",
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.SurfaceCard,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (grantedCount == totalCount) MimoreColors.StatusGreen else MimoreColors.InkPrimary,
                    trackColor = MimoreColors.SurfaceWell,
                )
            }
        }

        PermissionSetupRow(
            title = "Microphone",
            description = "Required for natural voice conversations and \"Hey Mimore\" wake word.",
            granted = permissions.recordAudioEnabled,
            actionLabel = "Allow",
            onClick = onRequestMic,
        )

        if (needsAlerts) {
            PermissionSetupRow(
                title = "Alerts & Foreground Service",
                description = "Shows live task progress cleanly while Mimore runs.",
                granted = permissions.postNotificationsEnabled,
                actionLabel = "Allow",
                onClick = onRequestAlerts,
            )
        }

        PermissionSetupRow(
            title = "Default Digital Assistant",
            description = "Summon Mimore with power-button hold or corner swipe.",
            granted = permissions.defaultAssistantHeld,
            actionLabel = "Set default",
            onClick = onRequestDefaultAssistant,
        )

        PermissionSetupRow(
            title = "Accessibility Service",
            description = "Reads screen structure and executes taps for automated workflows.",
            granted = permissions.accessibilityEnabled,
            actionLabel = "Enable",
            onClick = onRequestAccessibility,
            helperLinkText = if (!permissions.accessibilityEnabled) {
                "Restricted settings on ${oemHint.manufacturerLabel}? Open App Info"
            } else {
                null
            },
            onHelperLinkClick = onOpenAppInfo,
        )

        PermissionSetupRow(
            title = "Floating HUD Overlay",
            description = "Displays live control & progress cards smoothly over active apps.",
            granted = permissions.overlayEnabled,
            actionLabel = "Allow",
            onClick = onOpenOverlay,
        )

        PermissionSetupRow(
            title = "Notification Access",
            description = "Lets Mimore recognize incoming messages for your VIP rules.",
            granted = permissions.notificationListenerEnabled,
            actionLabel = "Allow",
            onClick = onOpenNotificationListener,
        )

        PermissionSetupRow(
            title = "Downloads Folder",
            description = "Lets Mimore locate PDFs and files you ask it to inspect or send.",
            granted = permissions.filesAccessEnabled,
            actionLabel = "Choose",
            onClick = onPickSafFolder,
        )

        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun PermissionSetupRow(
    title: String,
    description: String,
    granted: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
    helperLinkText: String? = null,
    onHelperLinkClick: (() -> Unit)? = null,
) {
    val bgColor by animateColorAsState(
        targetValue = if (granted) MimoreColors.SurfaceCard else MimoreColors.SurfaceCard,
        animationSpec = tween(200),
        label = "perm_row_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (granted) MimoreColors.StatusGreen.copy(alpha = 0.35f) else MimoreColors.CardBorder,
        animationSpec = tween(200),
        label = "perm_row_border",
    )

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(0.8.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MimoreColors.InkPrimary,
                    )
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.InkSecondary,
                    )
                }

                if (granted) {
                    Surface(
                        color = MimoreColors.StatusGreen.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(100.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MimorePulseDot(active = false, color = MimoreColors.StatusGreen)
                            Text(
                                text = "Ready",
                                style = MaterialTheme.typography.labelSmall,
                                color = MimoreColors.StatusGreen,
                            )
                        }
                    }
                } else {
                    val btnInteraction = remember { MutableInteractionSource() }
                    Surface(
                        color = MimoreColors.InkPrimary,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .springyPressScale(btnInteraction)
                            .clickable(
                                interactionSource = btnInteraction,
                                indication = null,
                                onClick = onClick,
                            ),
                    ) {
                        Text(
                            text = actionLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MimoreColors.SurfaceCard,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            if (helperLinkText != null && onHelperLinkClick != null) {
                Text(
                    text = helperLinkText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.InkSecondary,
                    modifier = Modifier.clickable(onClick = onHelperLinkClick),
                )
            }
        }
    }
}
