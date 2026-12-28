package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.context.CONTEXT_REFINEMENT_CHIPS
import com.mimore.app.context.ContextProfileRecord
import com.mimore.app.context.ContextPulseState
import com.mimore.app.context.ContextStatusSnapshot
import com.mimore.app.context.ContextTone
import com.mimore.app.context.TextingStyleProfile
import com.mimore.app.data.db.ContextSandboxMessageEntity
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.ContextDualPulseMark
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.contextSageSubtle
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ContextStudioScreen(
    contextEnabled: Boolean,
    status: ContextStatusSnapshot,
    profiles: List<ContextProfileRecord>,
    sandboxMessages: List<ContextSandboxMessageEntity>,
    loading: Boolean,
    sandboxLoading: Boolean,
    errorMessage: String?,
    onToggleEnabled: (Boolean) -> Unit,
    onStartCalibration: (profileName: String?, relationshipTone: String) -> Unit,
    onRefine: (refinement: String, existing: TextingStyleProfile) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onSendSandbox: (String) -> Unit,
    onClearSandbox: () -> Unit,
    onOpenLaunchSheet: () -> Unit,
    onOpenPro: () -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    val sage = contextSageInk(p.isDark)
    val sageSubtle = contextSageSubtle(p.isDark)

    val defaultRecord = remember(profiles) {
        profiles.firstOrNull { it.isDefault } ?: profiles.firstOrNull()
    }
    val namedProfiles = remember(profiles) { profiles.filter { !it.isDefault } }

    var showProUpsell by remember { mutableStateOf(false) }
    var showNewProfileSheet by remember { mutableStateOf(false) }
    var newProfileName by remember { mutableStateOf("") }
    var newProfileTone by remember { mutableStateOf(ContextTone.FRIEND) }

    if (showProUpsell) {
        AlertDialog(
            onDismissRequest = { showProUpsell = false },
            containerColor = p.elevatedSurface,
            title = {
                Text(
                    text = "Relationship Profiles",
                    fontFamily = NewsreaderFontFamily,
                    color = p.primaryText,
                )
            },
            text = {
                Text(
                    text = "Free includes 1 unified Texting DNA plus Friend, Family, Formal, and Stranger tone chips. Mimore Pro unlocks custom named profiles like Best Friends, Family, and Work / Class.",
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showProUpsell = false
                        onOpenPro()
                    },
                ) {
                    Text("Explore Pro", color = p.success, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showProUpsell = false }) {
                    Text("Not now", color = p.secondaryText)
                }
            },
        )
    }

    if (showNewProfileSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNewProfileSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "New Relationship Profile",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 22.sp,
                    color = p.primaryText,
                )
                MimoreTextField(
                    value = newProfileName,
                    onValueChange = { newProfileName = it },
                    label = "Profile name",
                    placeholder = "e.g., Best Friends, Family, Work / Class",
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ContextTone.entries.forEach { tone ->
                        val active = newProfileTone == tone
                        Surface(
                            color = if (active) sageSubtle else p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, if (active) sage else p.hairline),
                            modifier = Modifier.clickable { newProfileTone = tone },
                        ) {
                            Text(
                                text = tone.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) sage else p.secondaryText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                Surface(
                    color = if (newProfileName.isNotBlank()) sage else p.secondaryBackground,
                    shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable(enabled = newProfileName.isNotBlank()) {
                            val name = newProfileName.trim()
                            newProfileName = ""
                            showNewProfileSheet = false
                            onStartCalibration(name, newProfileTone.wireValue)
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "Calibrate profile",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (newProfileName.isNotBlank()) {
                                if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA)
                            } else {
                                p.mutedText
                            },
                        )
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(p.surface)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Text("‹", fontSize = 22.sp, color = p.primaryText)
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                ContextDualPulseMark(
                    state = if (contextEnabled) ContextPulseState.IDLE else ContextPulseState.COMPLETED,
                    size = 22.dp,
                )
                Column {
                    Text(
                        text = "Mimore Context",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 23.sp,
                        color = p.primaryText,
                    )
                    Text(
                        text = "Texting DNA Studio",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.secondaryText,
                    )
                }
            }
            if (defaultRecord != null && contextEnabled) {
                Surface(
                    color = sageSubtle,
                    shape = CircleShape,
                    modifier = Modifier.clickable(onClick = onOpenLaunchSheet),
                ) {
                    Text(
                        text = "Launch",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = sage,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Control Row: Enable Toggle + Server Quota Pill
            Surface(
                color = p.surface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(0.7.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Enable Mimore Context",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.primaryText,
                            )
                            Text(
                                text = "Foreground WhatsApp stand-in using XML only.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                            )
                        }
                        Switch(
                            checked = contextEnabled,
                            onCheckedChange = onToggleEnabled,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA),
                                checkedTrackColor = sage,
                                uncheckedThumbColor = p.mutedText,
                                uncheckedTrackColor = p.secondaryBackground,
                            ),
                        )
                    }
                    Surface(
                        color = sageSubtle,
                        shape = CircleShape,
                    ) {
                        Text(
                            text = status.studioQuotaLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = sage,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    color = p.dangerSubtle,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.danger,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            // Signature Texting DNA Card (or setup prompt)
            if (defaultRecord == null) {
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(0.8.dp, sage.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Teach Mimore how you text",
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 21.sp,
                            color = p.primaryText,
                        )
                        Text(
                            text = "Answer 5 quick WhatsApp prompts (or paste real lines) so every reply sounds genuinely like you—lowercase, Hinglish, short bursts, and all.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                        Surface(
                            color = sage,
                            shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clickable { onStartCalibration(null, "friend") },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Start 5-chat calibration",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA),
                                )
                            }
                        }
                    }
                }
            } else {
                val dna = defaultRecord.profile
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(0.7.dp, p.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Texting DNA",
                                fontFamily = NewsreaderFontFamily,
                                fontSize = 21.sp,
                                color = p.primaryText,
                            )
                            Text(
                                text = "Re-calibrate",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = sage,
                                modifier = Modifier
                                    .clickable { onStartCalibration(null, "friend") }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            dna.traitChips().forEach { chip ->
                                Surface(
                                    color = sageSubtle,
                                    shape = CircleShape,
                                ) {
                                    Text(
                                        text = chip,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = sage,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }

                        if (dna.signatureWords.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    text = "Signature words",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.mutedText,
                                )
                                Text(
                                    text = dna.signatureWords.joinToString(" · "),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                            }
                        }

                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (loading) "Updating voice…" else "Quick tweaks",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                CONTEXT_REFINEMENT_CHIPS.forEach { chip ->
                                    Surface(
                                        color = p.secondaryBackground,
                                        shape = CircleShape,
                                        modifier = Modifier.clickable(enabled = !loading) {
                                            onRefine(chip, dna)
                                        },
                                    ) {
                                        Text(
                                            text = chip,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                            color = p.primaryText,
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Live Test Sandbox directly below DNA card
                ContextSandboxCard(
                    messages = sandboxMessages,
                    loading = sandboxLoading,
                    onSendIncoming = onSendSandbox,
                    onClear = onClearSandbox,
                )
            }

            // Relationship Profiles (Free vs. Pro)
            Surface(
                color = p.surface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(0.7.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Relationship profiles",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.primaryText,
                            )
                            Text(
                                text = if (status.isPro) {
                                    "Distinct voice profiles for different chats."
                                } else {
                                    "Free uses 1 unified DNA + standard tone chips."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = p.secondaryText,
                            )
                        }
                        Surface(
                            color = if (status.isPro) sageSubtle else p.successSubtle,
                            shape = CircleShape,
                            modifier = Modifier.clickable {
                                if (status.isPro) showNewProfileSheet = true else showProUpsell = true
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (!status.isPro) MimoreDiamondGemIcon(tint = p.success, size = 11.dp)
                                Text(
                                    text = if (status.isPro) "+ New" else "Pro",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (status.isPro) sage else p.success,
                                )
                            }
                        }
                    }

                    if (namedProfiles.isNotEmpty()) {
                        namedProfiles.forEach { prof ->
                            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onStartCalibration(prof.name, prof.relationshipTone)
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prof.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = p.primaryText,
                                    )
                                    Text(
                                        text = prof.relationshipTone.replaceFirstChar { it.uppercase() },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.mutedText,
                                    )
                                }
                                Text(
                                    text = "Delete",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.danger,
                                    modifier = Modifier
                                        .clickable { onDeleteProfile(prof.profileId) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                                ChevronRightIcon(tint = p.mutedText, size = 13.dp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
