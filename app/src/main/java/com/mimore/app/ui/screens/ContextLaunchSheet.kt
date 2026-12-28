package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.context.ContextLaunchRequest
import com.mimore.app.context.ContextMode
import com.mimore.app.context.ContextProfileRecord
import com.mimore.app.context.ContextPulseState
import com.mimore.app.context.ContextStatusSnapshot
import com.mimore.app.context.ContextTone
import com.mimore.app.ui.components.ContextDualPulseMark
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.contextSageSubtle
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContextLaunchSheet(
    status: ContextStatusSnapshot,
    profiles: List<ContextProfileRecord>,
    initialContactHint: String? = null,
    initialGoal: String = "",
    defaultUseOpenChat: Boolean = false,
    onStart: (ContextLaunchRequest) -> Unit,
    onEditDna: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val sage = contextSageInk(p.isDark)
    val sageSubtle = contextSageSubtle(p.isDark)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var goal by remember(initialGoal) { mutableStateOf(initialGoal) }
    var useOpenChat by remember(defaultUseOpenChat, initialContactHint) {
        mutableStateOf(defaultUseOpenChat || initialContactHint.isNullOrBlank())
    }
    var contactName by remember(initialContactHint) { mutableStateOf(initialContactHint.orEmpty()) }
    var selectedTone by remember { mutableStateOf(ContextTone.FRIEND) }
    var selectedProfileId by remember { mutableStateOf<String?>(null) }
    var selectedMode by remember { mutableStateOf(ContextMode.WHISPER) }

    val namedProfiles = remember(profiles) { profiles.filter { !it.isDefault } }
    val quotaExhausted = !status.isPro && status.syncedWithServer && status.sessionsRemaining <= 0

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = p.elevatedSurface,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header row with dual-pulse emblem + quota pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContextDualPulseMark(state = ContextPulseState.IDLE, size = 24.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mimore Context",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Medium,
                        color = p.primaryText,
                    )
                    Text(
                        text = "WhatsApp stand-in in your voice",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.secondaryText,
                    )
                }
                Surface(
                    color = if (quotaExhausted) p.warningSubtle else sageSubtle,
                    shape = CircleShape,
                ) {
                    Text(
                        text = status.quotaLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (quotaExhausted) p.warning else sage,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            // 1. Goal input
            MimoreTextField(
                value = goal,
                onValueChange = { goal = it },
                label = "What should Mimore handle?",
                placeholder = "e.g., Shift Saturday's plan to Sunday 6 PM",
            )

            // 2. Who?
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Who?",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.secondaryText,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.secondaryBackground, RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val options = listOf(true to "Currently open chat", false to "Specific contact")
                    options.forEach { (isOpen, label) ->
                        val active = useOpenChat == isOpen
                        Surface(
                            color = if (active) p.elevatedSurface else Color.Transparent,
                            shape = RoundedCornerShape(9.dp),
                            border = if (active) BorderStroke(0.7.dp, p.hairline) else null,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { useOpenChat = isOpen },
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (active) p.primaryText else p.secondaryText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                            )
                        }
                    }
                }
                if (!useOpenChat) {
                    MimoreTextField(
                        value = contactName,
                        onValueChange = { contactName = it },
                        label = "Contact name",
                        placeholder = "Rohan, Mom…",
                    )
                }
            }

            // 3. Tone chips (plus saved Pro Relationship Profiles)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Tone",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.secondaryText,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ContextTone.entries.forEach { tone ->
                        val selected = selectedProfileId == null && selectedTone == tone
                        Surface(
                            color = if (selected) sageSubtle else p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, if (selected) sage else p.hairline),
                            modifier = Modifier.clickable {
                                selectedProfileId = null
                                selectedTone = tone
                            },
                        ) {
                            Text(
                                text = tone.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) sage else p.secondaryText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                    namedProfiles.forEach { prof ->
                        val selected = selectedProfileId == prof.profileId
                        Surface(
                            color = if (selected) sageSubtle else p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, if (selected) sage else p.hairline),
                            modifier = Modifier.clickable {
                                selectedProfileId = prof.profileId
                                selectedTone = ContextTone.fromWire(prof.relationshipTone)
                            },
                        ) {
                            Text(
                                text = prof.name,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                color = if (selected) sage else p.secondaryText,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }

            // 4. Mode toggle: Whisper vs Stand-In
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Mode",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.secondaryText,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ContextMode.entries.forEach { mode ->
                        val active = selectedMode == mode
                        Surface(
                            color = if (active) sageSubtle else p.surface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.9.dp, if (active) sage else p.hairline),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { selectedMode = mode },
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (active) sage else p.primaryText,
                                )
                                Text(
                                    text = if (mode == ContextMode.WHISPER) "Approve replies" else "Live auto",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.secondaryText,
                                )
                            }
                        }
                    }
                }
            }

            // 5. Footer: Edit DNA + Start CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Edit DNA",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = sage,
                    modifier = Modifier
                        .clickable(onClick = onEditDna)
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                )
                Text(
                    text = if (quotaExhausted) "Resets at midnight" else "Only charged once sent",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
            }

            Surface(
                color = if (quotaExhausted) p.secondaryBackground else sage,
                shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clickable(enabled = !quotaExhausted) {
                        onStart(
                            ContextLaunchRequest(
                                goal = goal.trim().ifBlank { "Reply briefly in my own voice" },
                                contactName = if (useOpenChat) null else contactName.trim().takeIf { it.isNotBlank() },
                                useOpenChat = useOpenChat,
                                relationshipTone = selectedTone,
                                relationshipProfileId = selectedProfileId,
                                mode = selectedMode,
                            ),
                        )
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = if (quotaExhausted) "Daily limit reached" else "Start in WhatsApp",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = if (quotaExhausted) {
                            p.mutedText
                        } else if (p.isDark) {
                            Color(0xFF101916)
                        } else {
                            Color(0xFFFFFEFA)
                        },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
