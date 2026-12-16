package com.mimore.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.OemRestrictedHint
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.LiveStatusDot
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.viewmodel.BackendHealthUi
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    backendHealth: BackendHealthUi,
    permissions: MimorePermissionsSnapshot,
    oemHint: OemRestrictedHint,
    vipRules: List<VipRuleEntity>,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onCheckBackendHealth: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onPickSafFolder: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onAddVipRule: (String, String, String, String, Boolean) -> Unit,
    onToggleVipEnabled: (VipRuleEntity) -> Unit,
    onToggleVipAutoSend: (VipRuleEntity) -> Unit,
    onDeleteVipRule: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var backendUrlInput by remember(preferences.backendBaseUrl) { mutableStateOf(preferences.backendBaseUrl) }
    var clientTokenInput by remember(preferences.clientAccessToken) { mutableStateOf(preferences.clientAccessToken) }
    var revealToken by remember { mutableStateOf(false) }

    var showServerSection by remember { mutableStateOf(false) }
    var showVipDrawer by remember { mutableStateOf(false) }
    var showAddVip by remember { mutableStateOf(false) }
    var vipSender by remember { mutableStateOf("") }
    var vipTrigger by remember { mutableStateOf("") }
    var vipReply by remember { mutableStateOf("Okay, finding it") }
    var vipFileKeyword by remember { mutableStateOf("") }
    var vipAutoSend by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        onRefreshPermissions()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Settings",
                style = MaterialTheme.typography.displaySmall,
                color = MimoreColors.InkPrimary,
            )
        }

        // 1. PERMISSIONS
        item {
            SettingsGroup(header = "PERMISSIONS") {
                PermissionActionRow(
                    title = "Accessibility",
                    subtitle = "Read screen elements and tap or type for you",
                    granted = permissions.accessibilityEnabled,
                    onClick = onRequestAccessibility,
                )

                if (!permissions.accessibilityEnabled) {
                    Surface(
                        color = MimoreColors.SurfaceWell,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "${oemHint.manufacturerLabel} Restricted Settings",
                                style = MaterialTheme.typography.titleSmall,
                                color = MimoreColors.InkPrimary,
                            )
                            Text(
                                text = oemHint.steps,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                            )
                            Text(
                                text = "Open App Info",
                                style = MaterialTheme.typography.labelMedium,
                                color = MimoreColors.InkPrimary,
                                modifier = Modifier.clickable(onClick = onOpenAppInfo),
                            )
                        }
                    }
                }

                GroupDivider()
                PermissionActionRow(
                    title = "Floating HUD",
                    subtitle = "Live progress pill and stop button over other apps",
                    granted = permissions.overlayEnabled,
                    onClick = onOpenOverlay,
                )

                GroupDivider()
                PermissionActionRow(
                    title = "Notifications",
                    subtitle = "Watch VIP messages and send quiet replies",
                    granted = permissions.notificationListenerEnabled,
                    onClick = onOpenNotificationListener,
                )

                GroupDivider()
                PermissionActionRow(
                    title = "Downloads Folder",
                    subtitle = "Scoped access for local PDFs (no broad storage permission)",
                    granted = permissions.filesAccessEnabled,
                    onClick = onPickSafFolder,
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    GroupDivider()
                    PermissionActionRow(
                        title = "Mimore Alerts",
                        subtitle = "Notify when a requested file is ready to send",
                        granted = permissions.postNotificationsEnabled,
                        onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    )
                }
            }
        }

        // 2. SAFETY & RULES
        item {
            SettingsGroup(header = "SAFETY & RULES") {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Max steps per task",
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = "${preferences.maxStepsCap} steps",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkSecondary,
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
                                    .size(18.dp)
                                    .background(MimoreColors.InkPrimary, CircleShape),
                            )
                        },
                        track = { sliderState ->
                            SliderDefaults.Track(
                                sliderState = sliderState,
                                modifier = Modifier.height(4.dp),
                                thumbTrackGapSize = 0.dp,
                                drawStopIndicator = null,
                                colors = SliderDefaults.colors(
                                    activeTrackColor = MimoreColors.InkPrimary,
                                    inactiveTrackColor = MimoreColors.SurfaceWell,
                                ),
                            )
                        },
                    )
                }

                GroupDivider()
                ToggleRow(
                    title = "Confirm before sensitive taps",
                    subtitle = "Pause before Send, Pay, Order, Post, or Delete",
                    checked = preferences.strictLevel3Confirm,
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(strictLevel3Confirm = checked) }
                    },
                )

                GroupDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showVipDrawer = !showVipDrawer }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VIP Auto-Act contacts",
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = "${vipRules.count { it.enabled }} active rule(s)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    ChevronRightIcon(tint = MimoreColors.InkMuted)
                }

                AnimatedVisibility(visible = showVipDrawer) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MimoreColors.SurfaceWell)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Configured contacts", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkSecondary)
                            Text(
                                text = if (showAddVip) "Cancel" else "+ Add contact",
                                style = MaterialTheme.typography.labelMedium,
                                color = MimoreColors.InkPrimary,
                                modifier = Modifier.clickable { showAddVip = !showAddVip },
                            )
                        }

                        if (showAddVip) {
                            OutlinedTextField(
                                value = vipSender,
                                onValueChange = { vipSender = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Sender name (e.g., Mom)") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = vipTrigger,
                                onValueChange = { vipTrigger = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Keyword (e.g., ticket)") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = vipReply,
                                onValueChange = { vipReply = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Quiet reply") },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = vipFileKeyword,
                                onValueChange = { vipFileKeyword = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("PDF keyword (optional)") },
                                singleLine = true,
                            )
                            Button(
                                onClick = {
                                    onAddVipRule(vipSender, vipTrigger, vipReply, vipFileKeyword, vipAutoSend)
                                    vipSender = ""
                                    vipTrigger = ""
                                    vipFileKeyword = ""
                                    vipAutoSend = false
                                    showAddVip = false
                                },
                                enabled = vipSender.isNotBlank() && vipTrigger.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MimoreColors.InkPrimary,
                                    contentColor = MimoreColors.SurfaceCard,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Save rule", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        vipRules.forEach { rule ->
                            Surface(
                                color = MimoreColors.SurfaceCard,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${rule.senderPattern} · \"${rule.triggerKeyword}\"",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MimoreColors.InkPrimary,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(
                                                text = if (rule.autoSendWhenUnlocked) "Auto-send" else "Ask first",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MimoreColors.InkSecondary,
                                                modifier = Modifier.clickable { onToggleVipAutoSend(rule) },
                                            )
                                            Text(
                                                text = "Remove",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MimoreColors.InkMuted,
                                                modifier = Modifier.clickable { onDeleteVipRule(rule.id) },
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = rule.enabled,
                                        onCheckedChange = { onToggleVipEnabled(rule) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = MimoreColors.SurfaceCard,
                                            checkedTrackColor = MimoreColors.InkPrimary,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }

                GroupDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Hard-blocked apps",
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = "Banking, UPI wallets, password managers & lock screens",
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    Text(
                        text = "Always on",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.StatusGreen,
                    )
                }
            }
        }

        // 3. APP PREFERENCES & COLLAPSIBLE SERVER CONFIG AT BOTTOM
        item {
            SettingsGroup(header = "APP PREFERENCES") {
                ToggleRow(
                    title = "Save useful info to Library",
                    subtitle = "Keep discovered prices, files, and facts locally",
                    checked = preferences.allowLibraryCapture,
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(allowLibraryCapture = checked) }
                    },
                )

                GroupDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showServerSection = !showServerSection }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Server & Engine",
                            style = MaterialTheme.typography.titleSmall,
                            color = MimoreColors.InkPrimary,
                        )
                        Text(
                            text = when (backendHealth) {
                                is BackendHealthUi.Connected -> "Connected"
                                BackendHealthUi.Checking -> "Checking..."
                                is BackendHealthUi.Error -> "Offline"
                                BackendHealthUi.Idle -> "Managed automatically"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MimoreColors.InkSecondary,
                        )
                    }
                    ChevronRightIcon(tint = MimoreColors.InkMuted)
                }

                AnimatedVisibility(visible = showServerSection) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MimoreColors.SurfaceWell)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = backendUrlInput,
                            onValueChange = { backendUrlInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Server URL") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkPrimary,
                                unfocusedBorderColor = MimoreColors.CardBorder,
                            ),
                        )
                        OutlinedTextField(
                            value = clientTokenInput,
                            onValueChange = { clientTokenInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Client access token (optional)") },
                            singleLine = true,
                            visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                Text(
                                    text = if (revealToken) "Hide" else "Show",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MimoreColors.InkSecondary,
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .clickable { revealToken = !revealToken },
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MimoreColors.InkPrimary,
                                unfocusedBorderColor = MimoreColors.CardBorder,
                            ),
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    onUpdatePreferences {
                                        it.copy(
                                            backendBaseUrl = backendUrlInput,
                                            clientAccessToken = clientTokenInput,
                                        )
                                    }
                                    onCheckBackendHealth()
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MimoreColors.InkPrimary,
                                    contentColor = MimoreColors.SurfaceCard,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Save & check", style = MaterialTheme.typography.labelLarge)
                            }
                            OutlinedButton(
                                onClick = onCheckBackendHealth,
                                border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = MimoreColors.SurfaceCard,
                                    contentColor = MimoreColors.InkPrimary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Ping", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        if (backendHealth is BackendHealthUi.Connected) {
                            val p = backendHealth.health.providers
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                ProviderDot("Gemini", p.gemini)
                                ProviderDot("Groq", p.groq)
                                ProviderDot("NIM", p.nvidia)
                                ProviderDot("OpenRouter", p.openrouter)
                            }
                        } else if (backendHealth is BackendHealthUi.Error) {
                            Text(
                                text = backendHealth.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.InkSecondary,
                            )
                        }

                        HorizontalDivider(thickness = 0.8.dp, color = MimoreColors.Hairline)

                        ToggleRow(
                            title = "On-device model stub",
                            subtitle = "Phase 3 placeholder (routes to server)",
                            checked = preferences.useLocalEdgeStub,
                            onCheckedChange = { checked ->
                                onUpdatePreferences { it.copy(useLocalEdgeStub = checked) }
                            },
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(100.dp)) }
    }
}

@Composable
private fun SettingsGroup(
    header: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = MimoreColors.InkMuted,
            modifier = Modifier.padding(start = 4.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(0.8.dp, MimoreColors.CardBorder),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.8.dp,
        color = MimoreColors.Hairline,
    )
}

@Composable
private fun PermissionActionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (granted) {
                LiveStatusDot(color = MimoreColors.StatusGreen, size = 6.dp)
                Text("Active", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkSecondary)
            } else {
                Text("Set up", style = MaterialTheme.typography.labelMedium, color = MimoreColors.InkPrimary)
                ChevronRightIcon(tint = MimoreColors.InkMuted, size = 14.dp)
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.InkSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MimoreColors.SurfaceCard,
                checkedTrackColor = MimoreColors.InkPrimary,
                uncheckedThumbColor = MimoreColors.InkSecondary,
                uncheckedTrackColor = MimoreColors.SurfaceWell,
            ),
        )
    }
}

@Composable
private fun ProviderDot(name: String, active: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LiveStatusDot(
            color = if (active) MimoreColors.StatusGreen else MimoreColors.InkMuted,
            size = 6.dp,
        )
        Text(name, style = MaterialTheme.typography.labelSmall, color = MimoreColors.InkSecondary)
    }
}
