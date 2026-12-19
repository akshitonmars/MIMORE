package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreErrorBanner
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimorePrimaryButton
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.viewmodel.AuthUiState

@Composable
fun ProWaitlistScreen(
    preferences: AppPreferencesState,
    authState: AuthUiState,
    onJoinWaitlist: () -> Unit,
    onOpenAuth: () -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        MimoreSubpageHeader(title = "Mimore Pro", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Calm centred hero with tactile porcupine emblem
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MimorePorcupineMark(size = 44.dp, tint = p.accent)
                Text(
                    text = "Higher limits when you need them.",
                    style = MaterialTheme.typography.displaySmall,
                    color = p.primaryText,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "Nothing is charged today. Join the waitlist for early access when Mimore Pro opens.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.secondaryText,
                    textAlign = TextAlign.Center,
                )
            }

            // Tactile comparison card
            MimoreSurfaceCard {
                Column {
                    ComparisonRow("Limit", "Free", "Pro (planned)", isHeader = true)
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Per hour", "1 task", "3 tasks*")
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Per day", "5 tasks", "10 tasks*")
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Steps per task", "Up to 20", "Up to 30*")
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Price", "Free", "TBD")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "*Planned limits may change before launch. Current client and backend support up to 20 steps per task.",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "What to expect",
                    style = MaterialTheme.typography.labelMedium,
                    color = p.secondaryText,
                )
                BenefitBullet("More hourly and daily capacity for regular tasks.")
                BenefitBullet("Extended 30-step runs once routing and client support ship.")
                BenefitBullet("Early invites sent by email before public launch.")
            }

            AnimatedVisibility(visible = !authState.waitlistError.isNullOrBlank()) {
                MimoreErrorBanner(message = authState.waitlistError.orEmpty())
            }

            if (preferences.proWaitlistJoined) {
                Surface(
                    color = p.successSubtle,
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MimoreStatusBadge(label = "On the waitlist", tone = MimoreBadgeTone.SUCCESS)
                        Text(
                            text = authState.waitlistMessage ?: "Your spot for Mimore Pro early access is saved.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.primaryText,
                        )
                        if (preferences.proWaitlistJoinedAt.isNotBlank()) {
                            Text(
                                text = "Joined ${preferences.proWaitlistJoinedAt.take(10)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.secondaryText,
                            )
                        }
                    }
                }
            } else if (!preferences.isSignedIn) {
                MimoreSurfaceCard {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Sign in to join",
                            style = MaterialTheme.typography.titleMedium,
                            color = p.primaryText,
                        )
                        Text(
                            text = "Your account email reserves a single private entry on the waitlist.",
                            style = MaterialTheme.typography.bodySmall,
                            color = p.secondaryText,
                        )
                        MimorePrimaryButton(
                            text = "Sign in",
                            onClick = onOpenAuth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                MimorePrimaryButton(
                    text = "Join waitlist",
                    loading = authState.waitlistLoading,
                    onClick = onJoinWaitlist,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(
                text = "Waitlist entries stay private and are deleted if you remove your account.",
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ComparisonRow(
    feature: String,
    freeValue: String,
    proValue: String,
    isHeader: Boolean = false,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = feature,
            style = if (isHeader) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
            color = if (isHeader) p.mutedText else p.accent,
            modifier = Modifier.weight(1.1f),
        )
        Text(
            text = freeValue,
            style = if (isHeader) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
            color = if (isHeader) p.mutedText else p.secondaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = proValue,
            style = if (isHeader) {
                MaterialTheme.typography.labelMedium
            } else {
                MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
            },
            color = if (isHeader) p.mutedText else p.accent,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.1f),
        )
    }
}

@Composable
private fun BenefitBullet(text: String) {
    val p = MimoreTheme.palette
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 8.dp)
                .size(4.dp)
                .clip(CircleShape)
                .background(p.secondaryText),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
            modifier = Modifier.weight(1f),
        )
    }
}
