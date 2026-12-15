package com.mimore.app.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.MimorePermissionsSnapshot
import com.mimore.app.ui.components.EditorialStamp
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.viewmodel.BackendHealthUi
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    preferences: AppPreferencesState,
    backendHealth: BackendHealthUi,
    permissions: MimorePermissionsSnapshot,
    vipRules: List<VipRuleEntity>,
    onUpdatePreferences: ((AppPreferencesState) -> AppPreferencesState) -> Unit,
    onCheckBackendHealth: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenNotificationListener: () -> Unit,
    onOpenAllFiles: () -> Unit,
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
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "SETTINGS · CONTROL CENTER",
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.GraphiteGray,
            )
            Text(
                text = "Backend, permissions & rules.",
                style = MaterialTheme.typography.headlineMedium,
                color = MimoreColors.InkBlack,
            )
        }

        // 1. Backend Service Connection (no provider API keys in client UI!)
        item {
            SettingsCard(title = "BACKEND AI GATEWAY") {
                Text(
                    text = "Provider keys (Gemini, Groq, NVIDIA NIM, OpenRouter) live on your server environment—never in the app or repo.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MimoreColors.GraphiteGray,
                )

                OutlinedTextField(
                    value = backendUrlInput,
                    onValueChange = { backendUrlInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Backend Service URL", style = MaterialTheme.typography.bodySmall) },
                    placeholder = { Text("https://your-mimore-backend.vercel.app") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MimoreColors.InkBlack,
                        unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                    ),
                    shape = RoundedCornerShape(8.dp),
                )

                OutlinedTextField(
                    value = clientTokenInput,
                    onValueChange = { clientTokenInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Client Access Token (optional)", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Text(
                            text = if (revealToken) "HIDE" else "SHOW",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .clickable { revealToken = !revealToken },
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MimoreColors.InkBlack,
                        unfocusedBorderColor = MimoreColors.SubtleInkBorder,
                    ),
                    shape = RoundedCornerShape(8.dp),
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
                            containerColor = MimoreColors.InkBlack,
                            contentColor = MimoreColors.PaperWhite,
                        ),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Save & Ping", style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(
                        onClick = onCheckBackendHealth,
                        border = BorderStroke(1.dp, MimoreColors.InkBlack),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Status", style = MaterialTheme.typography.labelLarge)
                    }
                }

                when (backendHealth) {
                    BackendHealthUi.Idle -> Unit
                    BackendHealthUi.Checking -> {
                        Text(
                            text = "Checking server health…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                        )
                    }
                    is BackendHealthUi.Connected -> {
                        val p = backendHealth.health.providers
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EditorialStamp("GEMINI", filled = p.gemini)
                            EditorialStamp("GROQ", filled = p.groq)
                            EditorialStamp("NVIDIA", filled = p.nvidia)
                            EditorialStamp("OPENROUTER", filled = p.openrouter)
                        }
                    }
                    is BackendHealthUi.Error -> {
                        Text(
                            text = "Gateway status: ${backendHealth.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkBlack,
                        )
                    }
                }
            }
        }

        // 2. Device Permissions & OS Switches
        item {
            SettingsCard(title = "OS PERMISSIONS & CAPABILITIES") {
                PermissionRow(
                    title = "Accessibility Service",
                    subtitle = "Screen observation, pruning & tap/type execution",
                    granted = permissions.accessibilityEnabled,
                    actionLabel = if (permissions.accessibilityEnabled) "ON" else "ENABLE",
                    onClick = onOpenAccessibility,
                )
                HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                PermissionRow(
                    title = "Floating Monochrome HUD",
                    subtitle = "Live telemetry pill and instant kill switch overlay",
                    granted = permissions.overlayEnabled,
                    actionLabel = if (permissions.overlayEnabled) "ON" else "ALLOW",
                    onClick = onOpenOverlay,
                )
                HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                PermissionRow(
                    title = "Notification Watch (VIP)",
                    subtitle = "Silent WhatsApp RemoteInput replies & PDF triggers",
                    granted = permissions.notificationListenerEnabled,
                    actionLabel = if (permissions.notificationListenerEnabled) "ON" else "GRANT",
                    onClick = onOpenNotificationListener,
                )
                HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                PermissionRow(
                    title = "Local Files & Downloads",
                    subtitle = "Direct MediaStore / folder PDF lookup without File Manager",
                    granted = permissions.filesAccessEnabled,
                    actionLabel = if (permissions.filesAccessEnabled) "READY" else "ALL FILES",
                    onClick = onOpenAllFiles,
                    secondaryLabel = "FOLDER",
                    onSecondaryClick = onPickSafFolder,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                    PermissionRow(
                        title = "Mimore Alerts",
                        subtitle = "Tap-to-send notifications while locked or busy",
                        granted = permissions.postNotificationsEnabled,
                        actionLabel = if (permissions.postNotificationsEnabled) "ON" else "ALLOW",
                        onClick = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    )
                }
            }
        }

        // 3. Execution & Privacy Safeguards
        item {
            SettingsCard(title = "EXECUTION & PRIVACY SAFEGUARDS") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Step cap per task", style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
                        EditorialStamp("${preferences.maxStepsCap} STEPS")
                    }
                    Slider(
                        value = preferences.maxStepsCap.toFloat(),
                        onValueChange = { v ->
                            onUpdatePreferences { it.copy(maxStepsCap = v.roundToInt().coerceIn(5, 20)) }
                        },
                        valueRange = 5f..20f,
                        steps = 14,
                        colors = SliderDefaults.colors(
                            thumbColor = MimoreColors.InkBlack,
                            activeTrackColor = MimoreColors.InkBlack,
                            inactiveTrackColor = MimoreColors.SubtleInkBorder,
                        ),
                    )
                }

                HorizontalDivider(color = MimoreColors.SubtleInkBorder)

                ToggleSettingRow(
                    title = "Level 3 confirmation gate",
                    subtitle = "Pause for explicit approval before Send, Pay, Order, Post, or Delete",
                    checked = preferences.strictLevel3Confirm,
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(strictLevel3Confirm = checked) }
                    },
                )

                HorizontalDivider(color = MimoreColors.SubtleInkBorder)

                ToggleSettingRow(
                    title = "Phase 3 Local Edge stub",
                    subtitle = "Attempt on-device 3B–4B stub first (falls back to backend)",
                    checked = preferences.useLocalEdgeStub,
                    onCheckedChange = { checked ->
                        onUpdatePreferences { it.copy(useLocalEdgeStub = checked) }
                    },
                )
            }
        }

        // 4. VIP Auto-Act Rules
        item {
            SettingsCard(title = "VIP WHATSAPP AUTO-ACT RULES") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${vipRules.size} configured rule(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                    )
                    EditorialStamp(
                        text = if (showAddVip) "CLOSE" else "+ ADD RULE",
                        filled = !showAddVip,
                        onClick = { showAddVip = !showAddVip },
                    )
                }

                AnimatedVisibility(visible = showAddVip) {
                    Column(
                        modifier = Modifier.padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = vipSender,
                            onValueChange = { vipSender = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Sender (e.g., Mom)") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = vipTrigger,
                            onValueChange = { vipTrigger = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Trigger keyword (e.g., ticket)") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = vipReply,
                            onValueChange = { vipReply = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Silent reply") },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = vipFileKeyword,
                            onValueChange = { vipFileKeyword = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("PDF search keyword (optional)") },
                            singleLine = true,
                        )
                        ToggleSettingRow(
                            title = "Level 2 Auto-Act when unlocked",
                            subtitle = "Skip confirmation sheet when unlocked",
                            checked = vipAutoSend,
                            onCheckedChange = { vipAutoSend = it },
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
                                containerColor = MimoreColors.InkBlack,
                                contentColor = MimoreColors.PaperWhite,
                            ),
                        ) {
                            Text("Save VIP Rule", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                vipRules.forEach { rule ->
                    HorizontalDivider(color = MimoreColors.SubtleInkBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${rule.senderPattern} · \"${rule.triggerKeyword}\"",
                                style = MaterialTheme.typography.titleSmall,
                                color = MimoreColors.InkBlack,
                            )
                            Text(
                                text = "Reply: \"${rule.quickReplyTemplate}\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.GraphiteGray,
                            )
                            Row(
                                modifier = Modifier.padding(top = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                EditorialStamp(
                                    text = if (rule.autoSendWhenUnlocked) "LEVEL 2 AUTO" else "LEVEL 3 CONFIRM",
                                    filled = rule.autoSendWhenUnlocked,
                                    onClick = { onToggleVipAutoSend(rule) },
                                )
                                Text(
                                    text = "DELETE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MimoreColors.GraphiteGray,
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .clickable { onDeleteVipRule(rule.id) },
                                )
                            }
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { onToggleVipEnabled(rule) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MimoreColors.PaperWhite,
                                checkedTrackColor = MimoreColors.InkBlack,
                            ),
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MimoreColors.PaperWhite,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MimoreColors.GraphiteGray,
            )
            content()
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.GraphiteGray)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (secondaryLabel != null && onSecondaryClick != null) {
                EditorialStamp(text = secondaryLabel, onClick = onSecondaryClick)
            }
            EditorialStamp(text = actionLabel, filled = granted, onClick = onClick)
        }
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MimoreColors.InkBlack)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MimoreColors.GraphiteGray)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MimoreColors.PaperWhite,
                checkedTrackColor = MimoreColors.InkBlack,
                uncheckedThumbColor = MimoreColors.InkBlack,
                uncheckedTrackColor = MimoreColors.CardStock,
            ),
        )
    }
}
