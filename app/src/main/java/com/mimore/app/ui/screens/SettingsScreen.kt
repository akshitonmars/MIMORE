package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.BuildConfig
import com.mimore.app.brain.RunTelemetrySummary
import com.mimore.app.data.auth.UserSession
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.SensitiveTapLevel
import com.mimore.app.data.prefs.VoiceLanguageStyle
import com.mimore.app.data.prefs.VoiceMatchStrictness
import com.mimore.app.data.usage.MemoryStorageStats
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.UserAvatar
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.contextSageSubtle
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.theme.ThemeMode
import com.mimore.app.ui.viewmodel.BackendHealthUi
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    currentUser: UserSession? = null,
    backendHealth: BackendHealthUi,
    permissions: MimorePermissionsSnapshot,
    usageSnapshot: UsageSnapshot,
    usageLoading: Boolean = false,
    memoryStorage: MemoryStorageStats = MemoryStorageStats(),
    onBack: () -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onCheckBackendHealth: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenAuth: () -> Unit,
    onSignOut: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenPro: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenContextStudio: () -> Unit = {},
    contextBadgeText: String = "WhatsApp",
    onOpenNotificationListener: () -> Unit,
    onOpenMemory: () -> Unit = {},
    recentTelemetry: List<RunTelemetrySummary> = emptyList(),
    forcedPerceptionMode: String? = null,
    onSetForcedPerceptionMode: (String?) -> Unit = {},
    onClearTelemetry: () -> Unit = {},
    onClearCachedShortcuts: ((String) -> Unit) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showAboutNote by remember { mutableStateOf<String?>(null) }
    var showDebugBenchmark by remember { mutableStateOf(false) }
    var footerTapCount by remember { mutableIntStateOf(0) }

    val isPro = usageSnapshot.plan.equals("pro", ignoreCase = true)
    val maxStepsLimit = usageSnapshot.maxStepsPerTask.coerceAtLeast(10)
    val effectiveSteps = preferences.maxStepsCap.coerceIn(5, maxStepsLimit)

    val dailyRatio = if (usageSnapshot.dailyLimit > 0) {
        (usageSnapshot.dailyUsed.toFloat() / usageSnapshot.dailyLimit.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedDailyProgress by animateFloatAsState(
        targetValue = dailyRatio,
        animationSpec = tween(durationMillis = 520),
        label = "daily_usage_progress",
    )
    val animatedMemoryProgress by animateFloatAsState(
        targetValue = memoryStorage.usedRatio,
        animationSpec = tween(durationMillis = 520),
        label = "memory_usage_progress",
    )

    if (showSignOutConfirm) {
        MimoreConfirmDialog(
            title = "Sign out?",
            message = "Your local Library and task history stay on this device.",
            confirmLabel = "Sign out",
            onConfirm = {
                showSignOutConfirm = false
                onSignOut()
            },
            onDismiss = { showSignOutConfirm = false },
        )
    }

    if (showAboutNote != null) {
        MimoreConfirmDialog(
            title = "About Mimore",
            message = showAboutNote.orEmpty(),
            confirmLabel = "Close",
            dismissLabel = "",
            onConfirm = { showAboutNote = null },
            onDismiss = { showAboutNote = null },
        )
    }

    if (showDebugBenchmark) {
        val clipboardManager = LocalClipboardManager.current
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var expandedTaskId by remember { mutableStateOf<Long?>(null) }
        var copiedNotice by remember { mutableStateOf<String?>(null) }
        var draftBackendUrl by remember(preferences.backendBaseUrl) { mutableStateOf(preferences.backendBaseUrl) }
        val appVersionLabel = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        ModalBottomSheet(
            onDismissRequest = { showDebugBenchmark = false },
            sheetState = sheetState,
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Debug & Engine",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 22.sp,
                        color = p.primaryText,
                    )
                    if (recentTelemetry.isNotEmpty()) {
                        Surface(
                            color = p.accentSubtle,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.8.dp, p.accent.copy(alpha = 0.3f)),
                            modifier = Modifier.clickable {
                                val fullText = recentTelemetry.joinToString("\n\n") {
                                    it.formatDebugReport(appVersionLabel)
                                }
                                clipboardManager.setText(AnnotatedString(fullText))
                                copiedNotice = "Copied all ${recentTelemetry.size} debug logs"
                            },
                        ) {
                            Text(
                                text = "Copy all",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.accent,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                copiedNotice?.let { msg ->
                    Surface(
                        color = p.success.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = p.success,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                // SERVER Section (moved out of main Settings)
                SettingsSectionHeader("SERVER")
                SettingsCard {
                    val (healthText, healthColor, healthBg) = when (backendHealth) {
                        BackendHealthUi.Idle -> Triple("Check", p.secondaryText, p.secondaryBackground)
                        BackendHealthUi.Checking -> Triple("Checking", p.accent, p.accentSubtle)
                        is BackendHealthUi.Connected -> Triple("Online", p.success, p.success.copy(alpha = 0.14f))
                        is BackendHealthUi.Error -> Triple("Offline", p.danger, p.danger.copy(alpha = 0.12f))
                    }
                    SettingsEditorialRow(
                        title = "Server health",
                        subtitle = when (backendHealth) {
                            is BackendHealthUi.Connected -> "Connected · ${backendHealth.health.version.ifBlank { "live" }}"
                            is BackendHealthUi.Error -> backendHealth.message
                            else -> "Tap to verify /api/v1/health"
                        },
                        badgeText = healthText,
                        badgeTextColor = healthColor,
                        badgeBgColor = healthBg,
                        onClick = onCheckBackendHealth,
                    )
                    SettingsHairline()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MimoreTextField(
                            value = draftBackendUrl,
                            onValueChange = { draftBackendUrl = it },
                            label = "Backend base URL",
                            placeholder = BuildConfig.MIMORE_BACKEND_URL,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                color = p.accentSubtle,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val cleaned = draftBackendUrl.trim().trimEnd('/')
                                        if (cleaned.isNotEmpty()) {
                                            onUpdatePreferences { it.copy(backendBaseUrl = cleaned) }
                                            copiedNotice = "Saved server URL"
                                        }
                                    },
                            ) {
                                Text(
                                    text = "Save URL",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.accent,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                            Surface(
                                color = p.secondaryBackground,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val defaultUrl = BuildConfig.MIMORE_BACKEND_URL.trim().trimEnd('/')
                                        draftBackendUrl = defaultUrl
                                        onUpdatePreferences { it.copy(backendBaseUrl = defaultUrl) }
                                        copiedNotice = "Reset server URL to default"
                                    },
                            ) {
                                Text(
                                    text = "Reset default",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = p.secondaryText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                        Text(
                            text = "Env: ${if (preferences.backendBaseUrl.contains("localhost") || preferences.backendBaseUrl.contains("10.0.2.2")) "Local" else "Production"} · Endpoints: /api/v1/health, /api/v1/agent-step, /v1/voice/live-session",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                        )
                    }
                }

                // ENGINE Section (moved out of main Settings)
                SettingsSectionHeader("ENGINE")
                SettingsCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Perception mode override",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = p.primaryText,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.secondaryBackground, RoundedCornerShape(14.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(
                                null to "Auto",
                                "XML_ONLY" to "XML_ONLY",
                                "SOM_VISION" to "SOM_VISION",
                            ).forEach { (value, label) ->
                                val selected = forcedPerceptionMode == value
                                Surface(
                                    color = if (selected) p.elevatedSurface else Color.Transparent,
                                    shape = RoundedCornerShape(11.dp),
                                    border = if (selected) BorderStroke(0.8.dp, p.hairline) else null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onSetForcedPerceptionMode(value) },
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (selected) p.accent else p.secondaryText,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                    SettingsHairline()
                    SettingsEditorialToggleRow(
                        title = "Save visual trace (HTML)",
                        subtitle = "Exports SoM frames, red tap crosshairs & dHash diffs to Downloads.",
                        checked = preferences.saveVisualTraceHtml,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(saveVisualTraceHtml = enabled) }
                        },
                    )
                    SettingsHairline()
                    SettingsEditorialRow(
                        title = "Clear cached shortcuts",
                        subtitle = "Reset saved macro replay steps.",
                        onClick = {
                            onClearCachedShortcuts { msg -> copiedNotice = msg }
                        },
                    )
                }

                // Developer Voice Tuning (moved out of decluttered Voice Settings)
                SettingsSectionHeader("VOICE TUNING")
                SettingsCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Wake sensitivity", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = p.primaryText)
                            Text("${(preferences.wakeSensitivity * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = p.secondaryText)
                        }
                        Slider(
                            value = preferences.wakeSensitivity,
                            onValueChange = { v -> onUpdatePreferences { it.copy(wakeSensitivity = v.coerceIn(0.30f, 0.90f)) } },
                            valueRange = 0.30f..0.90f,
                            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Speech speed", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = p.primaryText)
                            Text("${String.format("%.2f", preferences.speechRate)}x", style = MaterialTheme.typography.labelSmall, color = p.secondaryText)
                        }
                        Slider(
                            value = preferences.speechRate,
                            onValueChange = { v -> onUpdatePreferences { it.copy(speechRate = (v * 20).roundToInt() / 20f) } },
                            valueRange = 0.85f..1.35f,
                            colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.secondaryBackground, RoundedCornerShape(12.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            VoiceMatchStrictness.entries.forEach { level ->
                                val selected = preferences.voiceMatchStrictness == level
                                Surface(
                                    color = if (selected) p.elevatedSurface else Color.Transparent,
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onUpdatePreferences { it.copy(voiceMatchStrictness = level) } },
                                ) {
                                    Text(
                                        text = level.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) p.accent else p.secondaryText,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                    SettingsHairline()
                    SettingsEditorialToggleRow(
                        title = "Pocket pause",
                        subtitle = "Pause wake mic when proximity sensor is covered.",
                        checked = preferences.proximityPocketGuard,
                        onCheckedChange = { enabled -> onUpdatePreferences { it.copy(proximityPocketGuard = enabled) } },
                    )
                    SettingsHairline()
                    SettingsEditorialToggleRow(
                        title = "Earcons",
                        subtitle = "Play subtle tones on wake and completion.",
                        checked = preferences.earconsEnabled,
                        onCheckedChange = { enabled -> onUpdatePreferences { it.copy(earconsEnabled = enabled) } },
                    )
                }

                SettingsSectionHeader("BENCHMARK RUNS")
                Text(
                    text = "Tap any run card to expand full step traces, model thinking, HTTP attempts, and failover chains. Stored in memory on-device only.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
                if (recentTelemetry.isEmpty()) {
                    Text(
                        text = "No benchmark runs recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.mutedText,
                    )
                } else {
                    recentTelemetry.take(15).forEach { run ->
                        val isExpanded = expandedTaskId == run.taskId
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.6.dp, p.hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    expandedTaskId = if (isExpanded) null else run.taskId
                                },
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "#${run.taskId % 10000} · ${run.perceptionMode} · ${run.outcome}",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = p.primaryText,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Surface(
                                        color = p.elevatedSurface,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(0.6.dp, p.hairline),
                                        modifier = Modifier.clickable {
                                            clipboardManager.setText(
                                                AnnotatedString(run.formatDebugReport(appVersionLabel)),
                                            )
                                            copiedNotice = "Copied full log for #${run.taskId % 10000}"
                                        },
                                    ) {
                                        Text(
                                            text = "Copy log",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = p.accent,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                if (run.goal.isNotBlank()) {
                                    Text(
                                        text = run.goal,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.primaryText,
                                        maxLines = if (isExpanded) 4 else 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "${run.providerUsed} · ${run.stepCount} steps · avg ${run.avgStepMs}ms · total ${run.totalMs}ms · loops ${run.loopGuardTriggers}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.secondaryText,
                                )
                                if (run.failoverReason.isNotBlank()) {
                                    Text(
                                        text = "Failover: ${run.failoverReason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.warning,
                                    )
                                }
                                if (isExpanded) {
                                    Surface(
                                        color = p.elevatedSurface,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(0.6.dp, p.hairline),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp),
                                    ) {
                                        Text(
                                            text = run.formatDebugReport(appVersionLabel),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            lineHeight = 14.sp,
                                            color = p.primaryText,
                                            modifier = Modifier.padding(8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        color = p.secondaryBackground,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                onClearCachedShortcuts { msg -> showAboutNote = msg }
                            },
                    ) {
                        Text(
                            text = "Clear shortcuts",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.primaryText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                    }
                    Surface(
                        color = p.secondaryBackground,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                expandedTaskId = null
                                copiedNotice = null
                                onClearTelemetry()
                            },
                    ) {
                        Text(
                            text = "Clear logs",
                            style = MaterialTheme.typography.labelMedium,
                            color = p.primaryText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsTopBar(
            isPro = isPro,
            onBack = onBack,
            onOpenPro = onOpenPro,
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = MimoreSpacing.screenMargin),
            contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            // Identity & Plan Hero Card
            item {
                SettingsCard {
                    val profileInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(profileInteraction)
                            .clickable(
                                interactionSource = profileInteraction,
                                indication = null,
                                onClick = onOpenProfile,
                            )
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        UserAvatar(user = currentUser, size = 50.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = currentUser?.effectiveDisplayName ?: "Signed out",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = p.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = currentUser?.email?.takeIf { it.isNotBlank() }
                                    ?: "Tap to sign in",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            color = p.secondaryBackground,
                            shape = CircleShape,
                            shadowElevation = 0.dp,
                            modifier = Modifier.size(30.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                ChevronRightIcon(size = 14.dp, tint = p.secondaryText)
                            }
                        }
                    }

                    SettingsHairline()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        val usageInteraction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .springyPressScale(usageInteraction)
                                .clickable(
                                    interactionSource = usageInteraction,
                                    indication = null,
                                    onClick = onOpenUsage,
                                ),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Today's usage",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.secondaryText,
                                )
                                Text(
                                    text = when {
                                        usageLoading && !usageSnapshot.syncedWithServer -> "…"
                                        usageSnapshot.syncedWithServer -> "${usageSnapshot.dailyUsed} / ${usageSnapshot.dailyLimit}"
                                        else -> "—"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (dailyRatio >= 0.85f) p.warning else p.primaryText,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(p.secondaryBackground),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(animatedDailyProgress)
                                        .clip(CircleShape)
                                        .background(if (dailyRatio >= 0.85f) p.warning else p.accent),
                                )
                            }
                            Text(
                                text = "${usageSnapshot.hourlyUsed}/${usageSnapshot.hourlyLimit} this hour · Tap for details",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val proInteraction = remember { MutableInteractionSource() }
                        val onProGreen = if (p.isDark) Color(0xFF0E1B14) else Color(0xFFFFFEFA)
                        val proLabel = when {
                            isPro -> "Pro"
                            preferences.proWaitlistJoined -> "Waitlist"
                            else -> "Upgrade"
                        }
                        val proTint = if (isPro || preferences.proWaitlistJoined) p.success else onProGreen
                        Surface(
                            color = if (isPro || preferences.proWaitlistJoined) p.successSubtle else p.success,
                            shape = RoundedCornerShape(12.dp),
                            border = if (isPro || preferences.proWaitlistJoined) BorderStroke(0.8.dp, p.success.copy(alpha = 0.35f)) else null,
                            shadowElevation = 0.dp,
                            modifier = Modifier
                                .springyPressScale(proInteraction)
                                .clickable(
                                    interactionSource = proInteraction,
                                    indication = null,
                                    onClick = onOpenPro,
                                ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                MimoreDiamondGemIcon(tint = proTint, size = 13.dp)
                                Text(
                                    text = proLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = proTint,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    SettingsHairline()

                    // Memory Space usage meter
                    val memoryInteraction = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(memoryInteraction)
                            .clickable(
                                interactionSource = memoryInteraction,
                                indication = null,
                                onClick = onOpenMemory,
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Memory space",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.secondaryText,
                            )
                            Text(
                                text = "${memoryStorage.usedPercent}% used",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = when {
                                    memoryStorage.usedPercent >= 95 -> p.danger
                                    memoryStorage.usedPercent >= 80 -> p.warning
                                    isPro -> p.success
                                    else -> p.primaryText
                                },
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(p.secondaryBackground),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(
                                        animatedMemoryProgress.coerceAtLeast(if (memoryStorage.usedBytes > 0L) 0.03f else 0f),
                                    )
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            memoryStorage.usedPercent >= 95 -> p.danger
                                            memoryStorage.usedPercent >= 80 -> p.warning
                                            isPro -> p.success
                                            else -> p.accent
                                        },
                                    ),
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${memoryStorage.itemCount} saved",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!isPro) {
                                Text(
                                    text = "·",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.mutedText,
                                )
                                MimoreDiamondGemIcon(tint = p.success, size = 11.dp)
                                Text(
                                    text = "More space in Pro",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.success,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (!preferences.isSignedIn) {
                        SettingsHairline(inset = 0.dp)
                        val authInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.accentSubtle.copy(alpha = 0.45f))
                                .springyPressScale(authInteraction)
                                .clickable(
                                    interactionSource = authInteraction,
                                    indication = null,
                                    onClick = onOpenAuth,
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Sign in to sync profile & limits",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                color = p.accent,
                            )
                            ChevronRightIcon(size = 14.dp, tint = p.accent)
                        }
                    }
                }
            }

            // Appearance — 3-column Visual Theme Picker
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("APPEARANCE")
                    SettingsCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                ThemePreviewTile(
                                    mode = mode,
                                    selected = preferences.themeMode == mode,
                                    onClick = { onSelectTheme(mode) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // Assistant & Autonomy
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("ASSISTANT & AUTONOMY")
                    SettingsCard {
                        SettingsEditorialRow(
                            title = "Voice & shortcuts",
                            subtitle = "Trigger phrase, tone, and quick actions.",
                            badgeText = preferences.voiceProfile.label,
                            badgeTextColor = p.secondaryText,
                            badgeBgColor = p.secondaryBackground,
                            onClick = onOpenVoiceSettings,
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Mimore Context · WhatsApp Stand-In",
                            subtitle = "Texting DNA Studio, tone profiles & live sandbox.",
                            badgeText = contextBadgeText,
                            badgeTextColor = contextSageInk(p.isDark),
                            badgeBgColor = contextSageSubtle(p.isDark),
                            onClick = onOpenContextStudio,
                        )
                        SettingsHairline()
                        // Language 3-segment pill control
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "Response language",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(p.secondaryBackground, RoundedCornerShape(14.dp))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                VoiceLanguageStyle.entries.forEach { style ->
                                    val selected = preferences.voiceLanguageStyle == style
                                    val pillBg by animateColorAsState(
                                        targetValue = if (selected) p.elevatedSurface else Color.Transparent,
                                        animationSpec = tween(180),
                                        label = "lang_pill_bg",
                                    )
                                    val pillText by animateColorAsState(
                                        targetValue = if (selected) p.accent else p.secondaryText,
                                        animationSpec = tween(180),
                                        label = "lang_pill_text",
                                    )
                                    val interaction = remember { MutableInteractionSource() }
                                    Surface(
                                        color = pillBg,
                                        shape = RoundedCornerShape(11.dp),
                                        border = if (selected) BorderStroke(0.8.dp, p.hairline) else null,
                                        shadowElevation = 0.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .springyPressScale(interaction)
                                            .clickable(
                                                interactionSource = interaction,
                                                indication = null,
                                                onClick = {
                                                    onUpdatePreferences { it.copy(voiceLanguageStyle = style) }
                                                },
                                            ),
                                    ) {
                                        Text(
                                            text = when (style) {
                                                VoiceLanguageStyle.ENGLISH -> "English"
                                                VoiceLanguageStyle.HINDI -> "Hindi"
                                                VoiceLanguageStyle.HINGLISH -> "Hinglish"
                                            },
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            ),
                                            color = pillText,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                        SettingsHairline()
                        // Max steps slider
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Max steps per task",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                                SettingsPillBadge(
                                    text = "$effectiveSteps steps",
                                    textColor = p.accent,
                                    backgroundColor = p.accentSubtle,
                                )
                            }
                            Slider(
                                value = effectiveSteps.toFloat(),
                                onValueChange = { v ->
                                    onUpdatePreferences {
                                        it.copy(maxStepsCap = v.roundToInt().coerceIn(5, maxStepsLimit))
                                    }
                                },
                                valueRange = 5f..maxStepsLimit.toFloat(),
                                thumb = {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .background(p.accent, CircleShape)
                                            .border(2.dp, p.elevatedSurface, CircleShape),
                                    )
                                },
                                track = { sliderState ->
                                    SliderDefaults.Track(
                                        sliderState = sliderState,
                                        modifier = Modifier.height(5.dp),
                                        thumbTrackGapSize = 0.dp,
                                        drawStopIndicator = null,
                                        colors = SliderDefaults.colors(
                                            activeTrackColor = p.accent,
                                            inactiveTrackColor = p.secondaryBackground,
                                        ),
                                    )
                                },
                            )
                        }
                        SettingsHairline()
                        SettingsEditorialToggleRow(
                            title = "Confirm sensitive taps",
                            subtitle = "Pause before high-impact actions on screen.",
                            checked = preferences.strictLevel3Confirm && preferences.sensitiveTapLevel != SensitiveTapLevel.OFF,
                            onCheckedChange = { checked ->
                                onUpdatePreferences { current ->
                                    current.copy(
                                        strictLevel3Confirm = checked,
                                        sensitiveTapLevel = if (checked) {
                                            if (current.sensitiveTapLevel == SensitiveTapLevel.OFF) SensitiveTapLevel.STANDARD
                                            else current.sensitiveTapLevel
                                        } else {
                                            SensitiveTapLevel.OFF
                                        },
                                    )
                                }
                            },
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Privacy & permissions",
                            subtitle = "Manage accessibility, mic, and stored data.",
                            onClick = onOpenPrivacy,
                        )
                    }
                }
            }

            // Notifications
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("NOTIFICATIONS")
                    SettingsCard {
                        SettingsEditorialToggleRow(
                            title = "Task alerts",
                            subtitle = "Completion and status notifications.",
                            checked = preferences.notificationsEnabled,
                            onCheckedChange = { enabled ->
                                onUpdatePreferences { it.copy(notificationsEnabled = enabled) }
                            },
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Notification access",
                            subtitle = "Reads notification context for supported features.",
                            badgeText = if (permissions.notificationListenerEnabled) "Active" else "Enable",
                            badgeTextColor = if (permissions.notificationListenerEnabled) p.success else p.warning,
                            badgeBgColor = if (permissions.notificationListenerEnabled) {
                                p.success.copy(alpha = 0.14f)
                            } else {
                                p.warning.copy(alpha = 0.14f)
                            },
                            onClick = onOpenNotificationListener,
                        )
                    }
                }
            }

            // About (Server & Engine controls live inside the Debugging Sheet)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSectionHeader("ABOUT")
                    SettingsCard {
                        SettingsEditorialRow(
                            title = "Feedback & support",
                            onClick = {
                                showAboutNote = "No support URL is configured in this build yet. Share feedback directly with the Mimore team or repository."
                            },
                        )
                        SettingsHairline()
                        SettingsEditorialRow(
                            title = "Privacy policy & terms",
                            onClick = {
                                showAboutNote = "Hosted legal pages are not linked in this build yet. Review live permissions and delete stored data anytime in the Privacy tab."
                            },
                        )
                        if (preferences.isSignedIn) {
                            SettingsHairline()
                            SettingsEditorialRow(
                                title = "Sign out",
                                titleColor = p.danger,
                                showChevron = false,
                                onClick = { showSignOutConfirm = true },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {
                                footerTapCount++
                                if (footerTapCount >= 5) {
                                    footerTapCount = 0
                                    showDebugBenchmark = true
                                }
                            }
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MimorePorcupineMark(24.dp, p.mutedText)
                        Text(
                            text = "Mimore · v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                            letterSpacing = 0.3.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTopBar(
    isPro: Boolean,
    onBack: () -> Unit,
    onOpenPro: () -> Unit,
) {
    val p = MimoreTheme.palette
    val backInteraction = remember { MutableInteractionSource() }
    val proInteraction = remember { MutableInteractionSource() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = p.elevatedSurface,
                shape = CircleShape,
                border = BorderStroke(0.8.dp, p.hairline),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .size(40.dp)
                    .springyPressScale(backInteraction)
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null,
                        onClick = onBack,
                    ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.size(16.dp)) {
                        val path = Path().apply {
                            moveTo(size.width * 0.65f, size.height * 0.16f)
                            lineTo(size.width * 0.28f, size.height * 0.50f)
                            lineTo(size.width * 0.65f, size.height * 0.84f)
                        }
                        drawPath(
                            path = path,
                            color = p.primaryText,
                            style = Stroke(
                                width = 1.9.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }

            Text(
                text = "Settings",
                fontFamily = NewsreaderFontFamily,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.5).sp,
                color = p.primaryText,
            )
        }

        Surface(
            color = if (isPro) p.successSubtle else p.elevatedSurface,
            shape = CircleShape,
            border = BorderStroke(
                width = 0.8.dp,
                color = if (isPro) p.success.copy(alpha = 0.35f) else p.hairline,
            ),
            shadowElevation = 0.dp,
            modifier = Modifier
                .springyPressScale(proInteraction)
                .clickable(
                    interactionSource = proInteraction,
                    indication = null,
                    onClick = onOpenPro,
                ),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (isPro) {
                    MimoreDiamondGemIcon(tint = p.success, size = 12.dp)
                }
                Text(
                    text = if (isPro) "PRO" else "FREE",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.9.sp,
                    ),
                    color = if (isPro) p.success else p.secondaryText,
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    val p = MimoreTheme.palette
    Text(
        text = title,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.1.sp,
        color = p.mutedText,
        modifier = Modifier.padding(start = 6.dp),
    )
}

@Composable
private fun SettingsCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = MimoreTheme.palette
    Surface(
        color = p.elevatedSurface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(0.8.dp, p.hairline),
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsHairline(inset: Dp = 16.dp) {
    val p = MimoreTheme.palette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = inset)
            .height(0.75.dp)
            .background(p.hairline),
    )
}

@Composable
private fun SettingsPillBadge(
    text: String,
    textColor: Color,
    backgroundColor: Color,
) {
    Surface(
        color = backgroundColor,
        shape = CircleShape,
        shadowElevation = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun SettingsEditorialRow(
    title: String,
    onClick: () -> Unit,
    subtitle: String? = null,
    titleColor: Color? = null,
    badgeText: String? = null,
    badgeTextColor: Color? = null,
    badgeBgColor: Color? = null,
    showChevron: Boolean = true,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = titleColor ?: p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!badgeText.isNullOrBlank()) {
            SettingsPillBadge(
                text = badgeText,
                textColor = badgeTextColor ?: p.secondaryText,
                backgroundColor = badgeBgColor ?: p.secondaryBackground,
            )
        }
        if (showChevron) {
            ChevronRightIcon(size = 15.dp, tint = p.mutedText)
        }
    }
}

@Composable
private fun SettingsEditorialToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = p.mutedText,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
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

@Composable
private fun ThemePreviewTile(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val borderColor by animateColorAsState(
        targetValue = if (selected) p.accent else p.hairline,
        animationSpec = tween(180),
        label = "theme_tile_border",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) p.accent else p.secondaryText,
        animationSpec = tween(180),
        label = "theme_tile_label",
    )
    val tileBg by animateColorAsState(
        targetValue = if (selected) p.accentSubtle.copy(alpha = 0.35f) else p.secondaryBackground.copy(alpha = 0.5f),
        animationSpec = tween(180),
        label = "theme_tile_bg",
    )
    val interaction = remember { MutableInteractionSource() }

    Surface(
        color = tileBg,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 1.5.dp else 0.8.dp, borderColor),
        shadowElevation = 0.dp,
        modifier = modifier
            .springyPressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(48.dp)
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .border(0.8.dp, p.hairline, RoundedCornerShape(8.dp)),
            ) {
                when (mode) {
                    ThemeMode.WARM_LIGHT -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFFF5F2EB)),
                        )
                    }
                    ThemeMode.WARM_DARK -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF1B1A18)),
                        )
                    }
                    ThemeMode.SYSTEM -> {
                        Row(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(Color(0xFFF5F2EB)),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .background(Color(0xFF1B1A18)),
                            )
                        }
                    }
                }
                // Mini terracotta accent bar at bottom
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 5.dp)
                        .width(24.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(p.accent),
                )
            }

            Text(
                text = mode.label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = labelColor,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}
