package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreErrorBanner
import com.mimore.app.ui.components.MimorePaperBackdrop
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.AuthUiState
import java.text.SimpleDateFormat
import java.util.Locale

private val PRO_PERKS = listOf(
    "Priority AI routing",
    "VIP auto-replies",
    "Faster voice & Hinglish",
)

@Composable
fun ProWaitlistScreen(
    preferences: AppPreferencesState,
    authState: AuthUiState,
    onJoinWaitlist: () -> Unit,
    onOpenAuth: () -> Unit,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    val proGreen = p.success
    val onProGreen = if (p.isDark) Color(0xFF0E1B14) else Color(0xFFFFFEFA)

    Box(modifier = Modifier.fillMaxSize()) {
        MimorePaperBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Minimal back-only header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreBackIcon(tint = p.primaryText, size = 20.dp)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(18.dp))

                MimorePorcupineMark(size = 34.dp, tint = proGreen)

                Spacer(Modifier.height(16.dp))

                Text(
                    text = "Mimore Pro",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 36.sp,
                        lineHeight = 40.sp,
                        letterSpacing = (-0.7).sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = p.primaryText,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(8.dp))

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "₹599",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = proGreen,
                    )
                    Text(
                        text = "/ month",
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.mutedText,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = "Higher limits. Cancel anytime.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.secondaryText,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(28.dp))

                // Compact centered limits card (3 rows)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = p.surface,
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    shadowElevation = if (p.isDark) 1.dp else 2.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                    ) {
                        ProLimitRow(
                            label = "Hourly",
                            freeValue = UsagePolicy.FREE_LIMITS.hourlyLimit,
                            proValue = UsagePolicy.PRO_LIMITS.hourlyLimit,
                            accentColor = proGreen,
                        )
                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                        ProLimitRow(
                            label = "Daily",
                            freeValue = UsagePolicy.FREE_LIMITS.dailyLimit,
                            proValue = UsagePolicy.PRO_LIMITS.dailyLimit,
                            accentColor = proGreen,
                        )
                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                        ProLimitRow(
                            label = "Steps",
                            freeValue = UsagePolicy.FREE_LIMITS.maxStepsPerTask,
                            proValue = UsagePolicy.PRO_LIMITS.maxStepsPerTask,
                            accentColor = proGreen,
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))

                // Three quiet centered perks (zero dots, zero filler)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PRO_PERKS.forEach { perk ->
                        Text(
                            text = perk,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontWeight = FontWeight.Medium,
                            ),
                            color = p.secondaryText,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                if (preferences.proWaitlistJoined) {
                    Spacer(Modifier.height(28.dp))
                    JoinedWaitlistCard(
                        email = preferences.profileEmail.ifBlank { preferences.effectiveDisplayName },
                        joinedAtRaw = preferences.proWaitlistJoinedAt,
                    )
                }

                AnimatedVisibility(
                    visible = preferences.proWaitlistJoined && !authState.waitlistError.isNullOrBlank(),
                    modifier = Modifier.padding(top = 14.dp),
                ) {
                    MimoreErrorBanner(message = authState.waitlistError.orEmpty())
                }

                Spacer(Modifier.height(28.dp))
            }

            // Sticky centered action dock (shown before joining)
            if (!preferences.proWaitlistJoined) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AnimatedVisibility(visible = !authState.waitlistError.isNullOrBlank()) {
                        MimoreErrorBanner(message = authState.waitlistError.orEmpty())
                    }

                    if (!preferences.isSignedIn) {
                        ProActionButton(
                            text = "Sign in to join",
                            containerColor = proGreen,
                            contentColor = onProGreen,
                            onClick = onOpenAuth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        ProActionButton(
                            text = "Join waitlist",
                            containerColor = proGreen,
                            contentColor = onProGreen,
                            loading = authState.waitlistLoading,
                            onClick = onJoinWaitlist,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Text(
                        text = "Nothing charged today.",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Normal,
                        ),
                        color = p.mutedText,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProLimitRow(
    label: String,
    freeValue: Int,
    proValue: Int,
    accentColor: Color,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = p.primaryText,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "$freeValue",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = p.mutedText,
            )
            Text(
                text = "→",
                style = MaterialTheme.typography.labelMedium,
                color = p.mutedText,
            )
            Text(
                text = "$proValue",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = accentColor,
            )
        }
    }
}

@Composable
private fun JoinedWaitlistCard(
    email: String,
    joinedAtRaw: String,
) {
    val p = MimoreTheme.palette
    val formattedDate = remember(joinedAtRaw) { formatWaitlistDate(joinedAtRaw) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = p.successSubtle,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "On the waitlist",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = p.success,
                textAlign = TextAlign.Center,
            )
            Text(
                text = email,
                style = MaterialTheme.typography.bodySmall,
                color = p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (formattedDate.isNotBlank()) {
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ProActionButton(
    text: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = !loading,
        interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = p.secondaryBackground,
            disabledContentColor = p.mutedText,
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = if (p.isDark) 0.dp else 1.dp,
            pressedElevation = 0.dp,
        ),
        shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        modifier = modifier
            .height(50.dp)
            .springyPressScale(interaction, pressedScale = 0.975f),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = contentColor,
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatWaitlistDate(raw: String): String {
    val datePart = raw.trim().take(10)
    if (datePart.length < 10) return datePart
    return runCatching {
        val input = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val parsed = input.parse(datePart) ?: return@runCatching datePart
        SimpleDateFormat("MMM d, yyyy", Locale.US).format(parsed)
    }.getOrDefault(datePart)
}
