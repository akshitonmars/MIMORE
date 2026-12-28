package com.mimore.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mimore.app.context.CONTEXT_SANDBOX_QUICK_PROMPTS
import com.mimore.app.context.ContextPulseState
import com.mimore.app.data.db.ContextSandboxMessageEntity
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.ContextDualPulseMark
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.contextSageSubtle
import com.mimore.app.ui.theme.MimoreTheme

/**
 * Embedded "Try your twin" live simulation sandbox inside Texting DNA Studio.
 * Zero live WhatsApp session quota is ever deducted.
 */
@Composable
fun ContextSandboxCard(
    messages: List<ContextSandboxMessageEntity>,
    loading: Boolean,
    onSendIncoming: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val sage = contextSageInk(p.isDark)
    val sageSubtle = contextSageSubtle(p.isDark)
    val pausedInk = if (p.isDark) Color(0xFFD69F58) else Color(0xFF9C5D17)
    var draft by remember { mutableStateOf("") }

    Surface(
        color = p.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(0.7.dp, p.hairline),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ContextDualPulseMark(
                        state = if (loading) ContextPulseState.THINKING else ContextPulseState.IDLE,
                        size = 18.dp,
                    )
                    Column {
                        Text(
                            text = "Try your twin",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = p.primaryText,
                        )
                        Text(
                            text = "Sandbox preview · doesn't use daily sessions",
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                        )
                    }
                }
                if (messages.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = p.mutedText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClear)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }

            // Quick test chips (including money/UPI & voice note safety brake tests)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CONTEXT_SANDBOX_QUICK_PROMPTS.forEach { chip ->
                    Surface(
                        color = p.secondaryBackground,
                        shape = CircleShape,
                        modifier = Modifier.clickable(enabled = !loading) { onSendIncoming(chip) },
                    ) {
                        Text(
                            text = if (chip == "[VOICE_NOTE]") "Voice note" else chip,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = p.secondaryText,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Conversation preview bubbles
            if (messages.isEmpty()) {
                Surface(
                    color = p.secondaryBackground.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Tap a chip or send a fake incoming text to hear how your twin responds.",
                        style = MaterialTheme.typography.bodySmall,
                        color = p.mutedText,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    messages.takeLast(12).forEach { msg ->
                        when (msg.speaker) {
                            "THEM" -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Start,
                                ) {
                                    Surface(
                                        color = p.secondaryBackground,
                                        shape = RoundedCornerShape(14.dp),
                                    ) {
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = p.primaryText,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                            "ME" -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    Surface(
                                        color = sageSubtle,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(0.6.dp, sage.copy(alpha = 0.35f)),
                                    ) {
                                        Text(
                                            text = msg.text,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = p.primaryText,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                            else -> {
                                Surface(
                                    color = pausedInk.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        text = msg.text,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = pausedInk,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (loading) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.6.dp,
                                color = sage,
                            )
                            Text(
                                text = "Drafting in your voice…",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                            )
                        }
                    }
                }
            }

            // Input bar
            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(0.8.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "Simulate an incoming text…",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.mutedText,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = p.primaryText),
                            cursorBrush = SolidColor(sage),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(if (draft.isNotBlank() && !loading) sage else p.secondaryBackground)
                            .clickable(enabled = draft.isNotBlank() && !loading) {
                                val text = draft.trim()
                                draft = ""
                                onSendIncoming(text)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        ArrowUpwardIcon(
                            tint = if (draft.isNotBlank() && !loading) {
                                if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA)
                            } else {
                                p.mutedText
                            },
                            size = 14.dp,
                        )
                    }
                }
            }
        }
    }
}
