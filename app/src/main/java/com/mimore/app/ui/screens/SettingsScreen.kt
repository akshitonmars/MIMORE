package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mimore.app.BuildConfig
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.VoiceLanguageStyle
import com.mimore.app.data.usage.UsageSnapshot
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreConfirmDialog
import com.mimore.app.ui.components.MimoreGroupDivider
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSecondaryButton
import com.mimore.app.ui.components.MimoreSettingsGroup
import com.mimore.app.ui.components.MimoreSettingsRow
import com.mimore.app.ui.components.MimoreSettingsToggleRow
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.ThemeMode
import com.mimore.app.ui.viewmodel.BackendHealthUi
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    backendHealth: BackendHealthUi,
    permissions: MimorePermissionsSnapshot,
    usageSnapshot: UsageSnapshot,
    vipRules: List<VipRuleEntity>,
    onBack: () -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onUpdateSupabaseConfig: (url: String, anonKey: String, googleClientId: String) -> Unit,
    onCheckBackendHealth: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenAuth: () -> Unit,
    onSignOut: () -> Unit,
    onOpenUsage: () -> Unit,
    onOpenPro: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onAddVipRule: (String, String, String, String, Boolean) -> Unit,
    onToggleVipEnabled: (VipRuleEntity) -> Unit,
    onToggleVipAutoSend: (VipRuleEntity) -> Unit,
    onDeleteVipRule: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    var showServerSection by remember { mutableStateOf(false) }
    var showSupabaseSection by remember { mutableStateOf(false) }
    var showVipSheet by remember { mutableStateOf(false) }
    var showAddVip by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showAboutNote by remember { mutableStateOf<String?>(null) }

    var backendUrlInput by remember(preferences.backendBaseUrl) { mutableStateOf(preferences.backendBaseUrl) }
    var clientTokenInput by remember(preferences.clientAccessToken) { mutableStateOf(preferences.clientAccessToken) }
    var revealToken by remember { mutableStateOf(false) }

    var sbUrlInput by remember(preferences.neonAuthUrl) { mutableStateOf(preferences.neonAuthUrl) }
    var sbAnonInput by remember(preferences.supabaseAnonKey) { mutableStateOf(preferences.supabaseAnonKey) }
    var googleClientInput by remember(preferences.googleWebClientId) { mutableStateOf(preferences.googleWebClientId) }

    var vipSender by remember { mutableStateOf("") }
    var vipTrigger by remember { mutableStateOf("") }
    var vipReply by remember { mutableStateOf("Okay, finding it") }
    var vipFileKeyword by remember { mutableStateOf("") }
    var vipAutoSend by remember { mutableStateOf(false) }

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

    if (showVipSheet) {
        ModalBottomSheet(
            onDismissRequest = { showVipSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.background,
            contentColor = p.primaryText,
            shape = RoundedCornerShape(topStart = MimoreSpacing.sheetRadius, topEnd = MimoreSpacing.sheetRadius),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("VIP contacts", style = MaterialTheme.typography.headlineMedium, color = p.primaryText)
                    Text(
                        text = if (showAddVip) "Cancel" else "Add",
                        style = MaterialTheme.typography.labelLarge,
                        color = p.primaryText,
                        modifier = Modifier
                            .clickable { showAddVip = !showAddVip }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }

                AnimatedVisibility(visible = showAddVip) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MimoreTextField(value = vipSender, onValueChange = { vipSender = it }, placeholder = "Sender name (e.g., Mom)")
                        MimoreTextField(value = vipTrigger, onValueChange = { vipTrigger = it }, placeholder = "Trigger keyword (e.g., ticket)")
                        MimoreTextField(value = vipReply, onValueChange = { vipReply = it }, placeholder = "Quick reply")
                        MimoreTextField(value = vipFileKeyword, onValueChange = { vipFileKeyword = it }, placeholder = "PDF keyword (optional)")
                        MimorePrimaryButton(
                            text = "Save rule",
                            enabled = vipSender.isNotBlank() && vipTrigger.isNotBlank(),
                            onClick = {
                                onAddVipRule(vipSender, vipTrigger, vipReply, vipFileKeyword, vipAutoSend)
                                vipSender = ""
                                vipTrigger = ""
                                vipFileKeyword = ""
                                vipAutoSend = false
                                showAddVip = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (vipRules.isEmpty()) {
                    Text("No VIP contacts added yet.", style = MaterialTheme.typography.bodyMedium, color = p.secondaryText)
                } else {
                    Surface(color = p.surface, shape = RoundedCornerShape(MimoreSpacing.cardRadius)) {
                        Column {
                            vipRules.forEachIndexed { idx, rule ->
                                if (idx > 0) MimoreGroupDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("${rule.senderPattern} · \"${rule.triggerKeyword}\"", style = MaterialTheme.typography.titleSmall, color = p.primaryText)
                                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Text(
                                                text = if (rule.autoSendWhenUnlocked) "Auto-send" else "Ask first",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = p.secondaryText,
                                                modifier = Modifier.clickable { onToggleVipAutoSend(rule) },
                                            )
                                            Text(
                                                text = "Remove",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = p.mutedText,
                                                modifier = Modifier.clickable { onDeleteVipRule(rule.id) },
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { onToggleVipEnabled(rule) },
                                        colors = SwitchDefaults.colors(checkedThumbColor = p.onAccent, checkedTrackColor = p.accent),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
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
        MimoreSubpageHeader(title = "Settings", onBack = onBack)

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = MimoreSpacing.screenMargin),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Appearance
            item {
                MimoreSettingsGroup(header = "Appearance") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp)
                            .background(p.secondaryBackground, RoundedCornerShape(MimoreSpacing.fieldRadius))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = preferences.themeMode == mode
                            Surface(
                                color = if (selected) p.surface else Color.Transparent,
                                shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                                shadowElevation = if (selected && !p.isDark) 1.dp else 0.dp,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onSelectTheme(mode) },
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (selected) p.accent else p.secondaryText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 9.dp),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            // Account
            item {
                MimoreSettingsGroup(header = "Account") {
                    MimoreSettingsRow(
                        title = "Profile",
                        subtitle = if (preferences.isSignedIn) preferences.profileEmail else "Local profile",
                        trailing = preferences.effectiveDisplayName,
                        onClick = onOpenProfile,
                    )
                    MimoreGroupDivider()
                    if (preferences.isSignedIn) {
                        MimoreSettingsRow(
                            title = "Sign out",
                            danger = true,
                            onClick = { showSignOutConfirm = true },
                        )
                    } else {
                        MimoreSettingsRow(
                            title = "Sign in",
                            subtitle = "Email or Google",
                            onClick = onOpenAuth,
                        )
                    }
                }
            }

            // Plan & usage
            item {
                MimoreSettingsGroup(header = "Plan & usage") {
                    MimoreSettingsRow(
                        title = "Usage",
                        subtitle = "${usageSnapshot.dailyUsed} of ${usageSnapshot.dailyLimit} today · ${usageSnapshot.hourlyUsed} of ${usageSnapshot.hourlyLimit} this hour",
                        trailing = "Free",
                        onClick = onOpenUsage,
                    )
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Mimore Pro",
                        subtitle = if (preferences.proWaitlistJoined) "On the waitlist" else "Higher limits coming soon",
                        trailing = if (preferences.proWaitlistJoined) "Joined" else "Waitlist",
                        trailingTone = if (preferences.proWaitlistJoined) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.NEUTRAL,
                        onClick = onOpenPro,
                    )
                }
            }

            // Notifications
            item {
                MimoreSettingsGroup(header = "Notifications") {
                    MimoreSettingsToggleRow(
                        title = "Task alerts",
                        subtitle = "Completion and status notifications.",
                        checked = preferences.notificationsEnabled,
                        onCheckedChange = { enabled ->
                            onUpdatePreferences { it.copy(notificationsEnabled = enabled) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Notification access",
                        trailing = if (permissions.notificationListenerEnabled) "On" else "Set up",
                        trailingTone = if (permissions.notificationListenerEnabled) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.NEUTRAL,
                        onClick = onOpenNotificationListener,
                    )
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "VIP contacts",
                        trailing = "${vipRules.count { it.enabled }} active",
                        onClick = { showVipSheet = true },
                    )
                }
            }

            // Assistant
            item {
                MimoreSettingsGroup(header = "Assistant") {
                    MimoreSettingsRow(
                        title = "Voice & shortcuts",
                        trailing = preferences.voiceProfile.label,
                        onClick = onOpenVoiceSettings,
                    )
                    MimoreGroupDivider()
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Max steps per task",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            Text(
                                "${preferences.maxStepsCap} / 20",
                                style = MaterialTheme.typography.labelMedium,
                                color = p.secondaryText,
                            )
                        }
                        Slider(
                            value = preferences.maxStepsCap.toFloat(),
                            onValueChange = { v ->
                                onUpdatePreferences { it.copy(maxStepsCap = v.roundToInt().coerceIn(5, 20)) }
                            },
                            valueRange = 5f..20f,
                            thumb = {
                                Box(
                                    modifier = Modifier
                                        .size(16.dp)
                                        .background(p.accent, CircleShape),
                                )
                            },
                            track = { sliderState ->
                                SliderDefaults.Track(
                                    sliderState = sliderState,
                                    modifier = Modifier.height(4.dp),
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
                    MimoreGroupDivider()
                    MimoreSettingsToggleRow(
                        title = "Confirm sensitive taps",
                        subtitle = "Pause before sending, ordering, or deleting.",
                        checked = preferences.strictLevel3Confirm,
                        onCheckedChange = { checked ->
                            onUpdatePreferences { it.copy(strictLevel3Confirm = checked) }
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Privacy & permissions",
                        onClick = onOpenPrivacy,
                    )
                }
            }

            // App & developer backend
            item {
                MimoreSettingsGroup(header = "App") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Language",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = p.primaryText,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            VoiceLanguageStyle.entries.forEach { style ->
                                val selected = preferences.voiceLanguageStyle == style
                                Surface(
                                    color = if (selected) p.accent else p.secondaryBackground,
                                    shape = RoundedCornerShape(MimoreSpacing.chipRadius),
                                    modifier = Modifier.clickable {
                                        onUpdatePreferences { it.copy(voiceLanguageStyle = style) }
                                    },
                                ) {
                                    Text(
                                        text = when (style) {
                                            VoiceLanguageStyle.ENGLISH -> "EN"
                                            VoiceLanguageStyle.HINDI -> "HI"
                                            VoiceLanguageStyle.HINGLISH -> "Hinglish"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) p.onAccent else p.secondaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Server",
                        trailing = when (backendHealth) {
                            is BackendHealthUi.Connected -> "Connected"
                            BackendHealthUi.Checking -> "Checking"
                            is BackendHealthUi.Error -> "Offline"
                            BackendHealthUi.Idle -> "Default"
                        },
                        trailingTone = if (backendHealth is BackendHealthUi.Connected) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.NEUTRAL,
                        onClick = { showServerSection = !showServerSection },
                    )
                    AnimatedVisibility(visible = showServerSection) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.secondaryBackground)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MimoreTextField(value = backendUrlInput, onValueChange = { backendUrlInput = it }, label = "Server URL", placeholder = "https://...")
                            MimoreTextField(
                                value = clientTokenInput,
                                onValueChange = { clientTokenInput = it },
                                label = "Access token (optional)",
                                placeholder = "Shared secret",
                                visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                                trailing = {
                                    Text(
                                        text = if (revealToken) "Hide" else "Show",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.primaryText,
                                        modifier = Modifier.clickable { revealToken = !revealToken },
                                    )
                                },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MimorePrimaryButton(
                                    text = "Save",
                                    onClick = {
                                        onUpdatePreferences { it.copy(backendBaseUrl = backendUrlInput, clientAccessToken = clientTokenInput) }
                                        onCheckBackendHealth()
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                MimoreSecondaryButton(text = "Check", onClick = onCheckBackendHealth)
                            }
                            if (backendHealth is BackendHealthUi.Connected) {
                                val h = backendHealth.health
                                val engines = buildList {
                                    if (h.providers.gemini) add("Gemini")
                                    if (h.providers.groq) add("Groq")
                                    if (h.providers.cloudflare) add("Cloudflare")
                                    if (h.providers.nvidia) add("NIM")
                                    if (h.providers.openrouter) add("OpenRouter")
                                }.joinToString(", ")
                                Text(
                                    text = "Providers: ${engines.ifEmpty { "None" }} · Neon Auth: ${if (h.neonAuthReady) "Ready" else "Missing env vars"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.secondaryText,
                                )
                            } else if (backendHealth is BackendHealthUi.Error) {
                                Text(backendHealth.message, style = MaterialTheme.typography.bodySmall, color = p.danger)
                            }
                        }
                    }
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Neon Auth",
                        trailing = if (preferences.hasNeonAuthConfig) "Configured" else "Not set",
                        trailingTone = if (preferences.hasNeonAuthConfig) MimoreBadgeTone.SUCCESS else MimoreBadgeTone.WARNING,
                        onClick = { showSupabaseSection = !showSupabaseSection },
                    )
                    AnimatedVisibility(visible = showSupabaseSection) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(p.secondaryBackground)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MimoreTextField(value = sbUrlInput, onValueChange = { sbUrlInput = it }, label = "Neon Auth URL", placeholder = "https://...neonauth.../neondb/auth")
                            MimoreTextField(value = sbAnonInput, onValueChange = { sbAnonInput = it }, label = "Neon Auth client key", placeholder = "No public client key required")
                            MimoreTextField(value = googleClientInput, onValueChange = { googleClientInput = it }, label = "Google Web Client ID (optional)", placeholder = "xxxx.apps.googleusercontent.com")
                            MimorePrimaryButton(
                                text = "Save config",
                                onClick = {
                                    onUpdateSupabaseConfig(sbUrlInput, sbAnonInput, googleClientInput)
                                    showSupabaseSection = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Stored encrypted on-device. Never enter a service_role key.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.mutedText,
                            )
                        }
                    }
                }
            }

            // About
            item {
                MimoreSettingsGroup(header = "About") {
                    MimoreSettingsRow(
                        title = "Feedback & support",
                        onClick = {
                            showAboutNote = "No support URL is configured in this build yet. Share feedback directly with the Mimore team or repository."
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Privacy policy & terms",
                        onClick = {
                            showAboutNote = "Hosted legal pages are not linked in this build yet. Review live permissions and delete stored data anytime in the Privacy tab."
                        },
                    )
                    MimoreGroupDivider()
                    MimoreSettingsRow(
                        title = "Version",
                        trailing = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        onClick = {},
                    )
                }
            }
        }
    }
}
