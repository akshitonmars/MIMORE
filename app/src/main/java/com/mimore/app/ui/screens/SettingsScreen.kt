package com.mimore.app.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import com.mimore.app.data.prefs.ModelRouterConfig
import com.mimore.app.ui.theme.MimoreColors

@Composable
fun SettingsScreen(
    config: ModelRouterConfig,
    onSaveConfig: (ModelRouterConfig) -> Unit,
    onPickSafFolder: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var geminiApiKey by remember(config) { mutableStateOf(config.geminiApiKey) }
    var geminiModel by remember(config) { mutableStateOf(config.geminiModel) }
    var fastBaseUrl by remember(config) { mutableStateOf(config.fastBaseUrl) }
    var fastApiKey by remember(config) { mutableStateOf(config.fastApiKey) }
    var fastModel by remember(config) { mutableStateOf(config.fastModel) }
    var backupBaseUrl by remember(config) { mutableStateOf(config.backupBaseUrl) }
    var backupApiKey by remember(config) { mutableStateOf(config.backupApiKey) }
    var backupModel by remember(config) { mutableStateOf(config.backupModel) }
    var preferFast by remember(config) { mutableStateOf(config.preferFastTextProvider) }
    var useLocalStub by remember(config) { mutableStateOf(config.useLocalEdgeStub) }
    var savedNotice by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "MODEL ROUTER & KEYS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MimoreColors.GraphiteGray,
                )
                Text(
                    text = "Encrypted on device.",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MimoreColors.InkBlack,
                )
            }
            Surface(
                color = MimoreColors.CardStock,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
                modifier = Modifier.clickable(onClick = onBack),
            ) {
                Text(
                    text = "BACK",
                    style = MaterialTheme.typography.labelMedium,
                    color = MimoreColors.InkBlack,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        SectionPaperCard(title = "GEMINI · PLANNING & VISION ESCALATION") {
            ConfigField(
                value = geminiApiKey,
                onValueChange = { geminiApiKey = it; savedNotice = false },
                label = "Gemini API Key",
                isSecret = true,
            )
            ConfigField(
                value = geminiModel,
                onValueChange = { geminiModel = it; savedNotice = false },
                label = "Gemini Model",
            )
        }

        SectionPaperCard(title = "FAST XML TEXT PROVIDER (OPENAI-COMPATIBLE)") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Route XML steps to fast provider",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MimoreColors.InkBlack,
                )
                Switch(
                    checked = preferFast,
                    onCheckedChange = { preferFast = it; savedNotice = false },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MimoreColors.PaperWhite,
                        checkedTrackColor = MimoreColors.InkBlack,
                    ),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetPill("Groq Preset") {
                    fastBaseUrl = "https://api.groq.com/openai/v1/"
                    fastModel = "openai/gpt-oss-120b"
                    savedNotice = false
                }
                PresetPill("NVIDIA NIM Preset") {
                    fastBaseUrl = "https://integrate.api.nvidia.com/v1/"
                    fastModel = "qwen/qwen3-235b-a22b"
                    savedNotice = false
                }
            }

            ConfigField(
                value = fastBaseUrl,
                onValueChange = { fastBaseUrl = it; savedNotice = false },
                label = "Base URL",
            )
            ConfigField(
                value = fastApiKey,
                onValueChange = { fastApiKey = it; savedNotice = false },
                label = "API Key",
                isSecret = true,
            )
            ConfigField(
                value = fastModel,
                onValueChange = { fastModel = it; savedNotice = false },
                label = "Model ID",
            )
        }

        SectionPaperCard(title = "OPTIONAL 429 BACKUP PROVIDER") {
            ConfigField(
                value = backupBaseUrl,
                onValueChange = { backupBaseUrl = it; savedNotice = false },
                label = "Backup Base URL",
            )
            ConfigField(
                value = backupApiKey,
                onValueChange = { backupApiKey = it; savedNotice = false },
                label = "Backup API Key",
                isSecret = true,
            )
            ConfigField(
                value = backupModel,
                onValueChange = { backupModel = it; savedNotice = false },
                label = "Backup Model ID",
            )
        }

        SectionPaperCard(title = "PHASE 3 EDGE STUB & SCOPED STORAGE") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Try LocalEdgeProvider first (Phase 3 Stub)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MimoreColors.InkBlack,
                    )
                    Text(
                        text = "Returns NotImplemented and automatically falls back to cloud.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MimoreColors.GraphiteGray,
                    )
                }
                Switch(
                    checked = useLocalStub,
                    onCheckedChange = { useLocalStub = it; savedNotice = false },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MimoreColors.PaperWhite,
                        checkedTrackColor = MimoreColors.InkBlack,
                    ),
                )
            }

            OutlinedButton(
                onClick = onPickSafFolder,
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, MimoreColors.InkBlack),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MimoreColors.InkBlack),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text("Select Downloads / Documents Folder (SAF)", style = MaterialTheme.typography.labelMedium)
            }
        }

        Button(
            onClick = {
                onSaveConfig(
                    ModelRouterConfig(
                        geminiApiKey = geminiApiKey,
                        geminiModel = geminiModel,
                        fastBaseUrl = fastBaseUrl,
                        fastApiKey = fastApiKey,
                        fastModel = fastModel,
                        backupBaseUrl = backupBaseUrl,
                        backupApiKey = backupApiKey,
                        backupModel = backupModel,
                        preferFastTextProvider = preferFast,
                        useLocalEdgeStub = useLocalStub,
                    ),
                )
                savedNotice = true
            },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = MimoreColors.InkBlack,
                contentColor = MimoreColors.PaperWhite,
            ),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text(
                text = if (savedNotice) "Saved Encrypted Config" else "Save Router Config",
                style = MaterialTheme.typography.labelLarge,
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun SectionPaperCard(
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
private fun PresetPill(label: String, onClick: () -> Unit) {
    Surface(
        color = MimoreColors.CardStock,
        shape = RoundedCornerShape(100.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MimoreColors.InkBlack,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun ConfigField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    isSecret: Boolean = false,
) {
    var revealed by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        visualTransformation = if (isSecret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (isSecret) {
            {
                Text(
                    text = if (revealed) "HIDE" else "SHOW",
                    style = MaterialTheme.typography.labelSmall,
                    color = MimoreColors.GraphiteGray,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .clickable { revealed = !revealed },
                )
            }
        } else {
            null
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MimoreColors.InkBlack,
            unfocusedBorderColor = MimoreColors.SubtleInkBorder,
            focusedLabelColor = MimoreColors.InkBlack,
            unfocusedLabelColor = MimoreColors.GraphiteGray,
        ),
        shape = RoundedCornerShape(8.dp),
    )
}
