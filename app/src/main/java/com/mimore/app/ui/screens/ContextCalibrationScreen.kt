package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.unit.sp
import com.mimore.app.context.CONTEXT_CALIBRATION_PROMPTS
import com.mimore.app.context.ContextPulseState
import com.mimore.app.ui.components.ContextDualPulseMark
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.contextSageInk
import com.mimore.app.ui.components.contextSageSubtle
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

/**
 * 5-Chat Simulation Calibration + optional Paste Real Samples flow for Texting DNA.
 */
@Composable
fun ContextCalibrationScreen(
    loading: Boolean,
    errorMessage: String?,
    profileName: String? = null,
    relationshipTone: String = "friend",
    onSubmitSamples: (sampleReplies: List<String>, pastedSamples: List<String>) -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    val sage = contextSageInk(p.isDark)
    val sageSubtle = contextSageSubtle(p.isDark)

    var pasteMode by remember { mutableStateOf(false) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var currentReply by remember { mutableStateOf("") }
    val collected = remember { mutableStateListOf<String>() }
    var pastedText by remember { mutableStateOf("") }

    val total = CONTEXT_CALIBRATION_PROMPTS.size
    val prompt = CONTEXT_CALIBRATION_PROMPTS[currentIndex.coerceIn(0, total - 1)]

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header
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
                MimoreCloseIcon(tint = p.secondaryText, size = 14.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (!profileName.isNullOrBlank()) "Calibrate $profileName" else "Build your Texting DNA",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 22.sp,
                    color = p.primaryText,
                )
                Text(
                    text = if (pasteMode) "Paste 5–10 of your real WhatsApp lines" else "Quick 5-chat simulation · reply naturally",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.secondaryText,
                )
            }
            ContextDualPulseMark(
                state = if (loading) ContextPulseState.THINKING else ContextPulseState.IDLE,
                size = 22.dp,
            )
        }

        // Toggle between 5-chat simulation and paste real samples
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin)
                .background(p.secondaryBackground, RoundedCornerShape(12.dp))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(false to "5-chat simulation", true to "Paste real samples").forEach { (isPaste, label) ->
                val active = pasteMode == isPaste
                Surface(
                    color = if (active) p.elevatedSurface else Color.Transparent,
                    shape = RoundedCornerShape(9.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { pasteMode = isPaste },
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (active) p.primaryText else p.secondaryText,
                        modifier = Modifier.padding(vertical = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            Surface(
                color = p.dangerSubtle,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MimoreSpacing.screenMargin, vertical = 10.dp),
            ) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.danger,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!pasteMode) {
                // Progress pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(total) { idx ->
                        val active = idx <= currentIndex
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(if (active) sage else p.secondaryBackground),
                        )
                    }
                }

                // Completed chat preview
                collected.forEachIndexed { idx, reply ->
                    val prev = CONTEXT_CALIBRATION_PROMPTS[idx]
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = prev.sender,
                            style = MaterialTheme.typography.labelSmall,
                            color = p.mutedText,
                        )
                        Surface(color = p.secondaryBackground, shape = RoundedCornerShape(14.dp)) {
                            Text(
                                text = prev.incoming,
                                style = MaterialTheme.typography.bodySmall,
                                color = p.secondaryText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            Surface(color = sageSubtle, shape = RoundedCornerShape(14.dp)) {
                                Text(
                                    text = reply,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.primaryText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }

                // Current prompt card
                AnimatedContent(targetState = prompt, label = "calib_prompt") { active ->
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.8.dp, p.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${currentIndex + 1} of $total · ${active.sender}",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = sage,
                            )
                            Text(
                                text = active.incoming,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            Text(
                                text = active.hint,
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                            )
                        }
                    }
                }

                // Natural reply input
                Surface(
                    color = p.elevatedSurface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(0.9.dp, sage.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(modifier = Modifier.padding(14.dp)) {
                        if (currentReply.isEmpty()) {
                            Text(
                                text = "Reply like you really text (English, Hinglish, slang, lowercase…)",
                                style = MaterialTheme.typography.bodyMedium,
                                color = p.mutedText,
                            )
                        }
                        BasicTextField(
                            value = currentReply,
                            onValueChange = { currentReply = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(sage),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(0.8.dp, p.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Paste 5–10 messages you actually sent on WhatsApp (one per line).",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                        Surface(
                            color = p.elevatedSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(0.8.dp, p.hairline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                        ) {
                            Box(modifier = Modifier.padding(12.dp)) {
                                if (pastedText.isEmpty()) {
                                    Text(
                                        text = "haan bro scene sorted\nreach kar raha hu 15 min\nbhej diya check kar\nabhi meeting me hu call later",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.mutedText.copy(alpha = 0.7f),
                                    )
                                }
                                BasicTextField(
                                    value = pastedText,
                                    onValueChange = { pastedText = it },
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                                    cursorBrush = SolidColor(sage),
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // Primary bottom action
        val parsedPasted = pastedText.lines().map { it.trim() }.filter { it.isNotBlank() }
        val isLastStep = currentIndex >= total - 1
        val canProceed = if (pasteMode) {
            parsedPasted.size >= 3 && !loading
        } else {
            currentReply.isNotBlank() && !loading
        }

        Surface(
            color = if (canProceed) sage else p.secondaryBackground,
            shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp)
                .height(50.dp)
                .clickable(enabled = canProceed) {
                    if (pasteMode) {
                        onSubmitSamples(emptyList(), parsedPasted)
                    } else {
                        val trimmed = currentReply.trim()
                        collected.add(trimmed)
                        currentReply = ""
                        if (isLastStep) {
                            onSubmitSamples(collected.toList(), emptyList())
                        } else {
                            currentIndex += 1
                        }
                    }
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (loading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA),
                        )
                        Text(
                            text = "Reading your texting voice…",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (p.isDark) Color(0xFF101916) else Color(0xFFFFFEFA),
                        )
                    }
                } else {
                    Text(
                        text = when {
                            pasteMode -> "Build Texting DNA (${parsedPasted.size} lines)"
                            isLastStep -> "Build Texting DNA"
                            else -> "Next chat (${currentIndex + 1}/$total)"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = if (canProceed) {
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
