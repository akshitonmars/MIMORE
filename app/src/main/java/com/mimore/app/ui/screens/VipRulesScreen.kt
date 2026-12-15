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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.mimore.app.data.db.VipRuleEntity
import com.mimore.app.ui.theme.MimoreColors

@Composable
fun VipRulesScreen(
    rules: List<VipRuleEntity>,
    onBack: () -> Unit,
    onAddRule: (sender: String, trigger: String, reply: String, fileKeyword: String, autoSend: Boolean) -> Unit,
    onToggleEnabled: (VipRuleEntity) -> Unit,
    onToggleAutoSend: (VipRuleEntity) -> Unit,
    onDeleteRule: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var sender by remember { mutableStateOf("") }
    var trigger by remember { mutableStateOf("") }
    var reply by remember { mutableStateOf("Okay, finding it") }
    var fileKeyword by remember { mutableStateOf("") }
    var autoSend by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "VIP AUTO-ACT RULES",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.GraphiteGray,
                    )
                    Text(
                        text = "Quiet WhatsApp shortcuts.",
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
        }

        item {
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
                        text = "NEW VIP RULE",
                        style = MaterialTheme.typography.labelMedium,
                        color = MimoreColors.GraphiteGray,
                    )
                    VipTextField(
                        value = sender,
                        onValueChange = { sender = it },
                        label = "Sender name (e.g. Mom)",
                    )
                    VipTextField(
                        value = trigger,
                        onValueChange = { trigger = it },
                        label = "Message trigger keyword (e.g. ticket)",
                    )
                    VipTextField(
                        value = reply,
                        onValueChange = { reply = it },
                        label = "Silent RemoteInput reply",
                    )
                    VipTextField(
                        value = fileKeyword,
                        onValueChange = { fileKeyword = it },
                        label = "PDF search keyword (optional)",
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Act when unlocked",
                                style = MaterialTheme.typography.titleSmall,
                                color = MimoreColors.InkBlack,
                            )
                            Text(
                                text = "Level 2 skips confirm sheet; off stays Level 3.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.GraphiteGray,
                            )
                        }
                        Switch(
                            checked = autoSend,
                            onCheckedChange = { autoSend = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MimoreColors.PaperWhite,
                                checkedTrackColor = MimoreColors.InkBlack,
                                uncheckedThumbColor = MimoreColors.InkBlack,
                                uncheckedTrackColor = MimoreColors.CardStock,
                            ),
                        )
                    }

                    Button(
                        onClick = {
                            onAddRule(sender, trigger, reply, fileKeyword, autoSend)
                            sender = ""
                            trigger = ""
                            fileKeyword = ""
                            autoSend = false
                        },
                        enabled = sender.isNotBlank() && trigger.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MimoreColors.InkBlack,
                            contentColor = MimoreColors.PaperWhite,
                        ),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("Save VIP Rule", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }

        items(rules, key = { it.id }) { rule ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MimoreColors.CardStock,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (rule.enabled) MimoreColors.InkBlack else MimoreColors.SubtleInkBorder),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${rule.senderPattern} · \"${rule.triggerKeyword}\"",
                                style = MaterialTheme.typography.titleMedium,
                                color = MimoreColors.InkBlack,
                            )
                            Text(
                                text = "Reply: \"${rule.quickReplyTemplate}\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MimoreColors.GraphiteGray,
                            )
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { onToggleEnabled(rule) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MimoreColors.PaperWhite,
                                checkedTrackColor = MimoreColors.InkBlack,
                            ),
                        )
                    }

                    HorizontalDivider(color = MimoreColors.SubtleInkBorder)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (rule.autoSendWhenUnlocked) "LEVEL 2 · AUTO-ACT" else "LEVEL 3 · CONFIRM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.InkBlack,
                            modifier = Modifier.clickable { onToggleAutoSend(rule) },
                        )
                        Text(
                            text = "DELETE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MimoreColors.GraphiteGray,
                            modifier = Modifier.clickable { onDeleteRule(rule.id) },
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun VipTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MimoreColors.InkBlack,
            unfocusedBorderColor = MimoreColors.SubtleInkBorder,
            focusedLabelColor = MimoreColors.InkBlack,
            unfocusedLabelColor = MimoreColors.GraphiteGray,
        ),
        shape = RoundedCornerShape(8.dp),
    )
}
