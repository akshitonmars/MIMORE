package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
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
import com.mimore.app.ui.components.rememberReducedMotion
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreMonoIndexStyle
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.AuthUiState
import java.text.SimpleDateFormat
import java.util.Locale

private data class CapacityMetric(
    val label: String,
    val freeValue: Int,
    val proValue: Int,
    val deltaTag: String,
)

private data class ProIncludedItem(
    val index: String,
    val title: String,
    val detail: String,
)

private val PLANNED_CAPACITY_METRICS = listOf(
    CapacityMetric(
        label = "Tasks per hour",
        freeValue = UsagePolicy.FREE_LIMITS.hourlyLimit,
        proValue = UsagePolicy.PRO_LIMITS.hourlyLimit,
        deltaTag = "+${UsagePolicy.PRO_LIMITS.hourlyLimit - UsagePolicy.FREE_LIMITS.hourlyLimit}",
    ),
    CapacityMetric(
        label = "Tasks per day",
        freeValue = UsagePolicy.FREE_LIMITS.dailyLimit,
        proValue = UsagePolicy.PRO_LIMITS.dailyLimit,
        deltaTag = "${UsagePolicy.PRO_LIMITS.dailyLimit / UsagePolicy.FREE_LIMITS.dailyLimit.coerceAtLeast(1)}×",
    ),
    CapacityMetric(
        label = "Steps per task",
        freeValue = UsagePolicy.FREE_LIMITS.maxStepsPerTask,
        proValue = UsagePolicy.PRO_LIMITS.maxStepsPerTask,
        deltaTag = "${UsagePolicy.PRO_LIMITS.maxStepsPerTask / UsagePolicy.FREE_LIMITS.maxStepsPerTask.coerceAtLeast(1)}×",
    ),
)

private val PRO_INCLUDED_ITEMS = listOf(
    ProIncludedItem(
        index = "01",
        title = "Priority AI routing",
        detail = "Faster priority responses and sharper reasoning on every command.",
    ),
    ProIncludedItem(
        index = "02",
        title = "Priority VIP auto-replies",
        detail = "Instant smart responses and file matching for your VIP contacts.",
    ),
    ProIncludedItem(
        index = "03",
        title = "Faster voice & Hinglish",
        detail = "Lower-latency recognition across English, Hindi, and Hinglish.",
    ),
    ProIncludedItem(
        index = "04",
        title = "Extended history & early access",
        detail = "Longer cloud-synced logs and first access to new agent capabilities.",
    ),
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
    val reducedMotion = rememberReducedMotion()
    var revealed by remember { mutableStateOf(reducedMotion) }
    val scrollState = rememberScrollState()
    val proGreen = p.success
    val proGreenSubtle = p.successSubtle
    val onProGreen = if (p.isDark) Color(0xFF0E1B14) else Color(0xFFFFFEFA)

    LaunchedEffect(Unit) {
        revealed = true
    }

    val contentAlpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 280, easing = FastOutSlowInEasing),
        label = "pro_content_alpha",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        MimorePaperBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            ProTopBar(
                isJoined = preferences.proWaitlistJoined,
                onBack = onBack,
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp)
                    .graphicsLayer { alpha = contentAlpha },
            ) {
                Spacer(Modifier.height(8.dp))

                // Asymmetric editorial masthead
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MimorePorcupineMark(size = 20.dp, tint = proGreen)
                    Text(
                        text = "Mimore Pro",
                        style = MaterialTheme.typography.titleMedium.copy(
                            letterSpacing = (-0.2).sp,
                        ),
                        color = p.primaryText,
                    )
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = "More room for\neveryday runs.",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 37.sp,
                        lineHeight = 42.sp,
                        letterSpacing = (-0.9).sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = p.primaryText,
                )

                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Higher limits, priority AI, and faster voice when you need them. Waitlist only today — nothing is charged.",
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    ),
                    color = p.secondaryText,
                )

                Spacer(Modifier.height(22.dp))

                // Quiet typographic price row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "₹599",
                            style = MaterialTheme.typography.displaySmall.copy(
                                fontFamily = NewsreaderFontFamily,
                                fontSize = 34.sp,
                                lineHeight = 36.sp,
                                letterSpacing = (-0.8).sp,
                                fontWeight = FontWeight.Medium,
                                fontFeatureSettings = "tnum",
                            ),
                            color = p.primaryText,
                        )
                        Text(
                            text = "/ month",
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.mutedText,
                            modifier = Modifier.padding(bottom = 5.dp),
                        )
                    }

                    Text(
                        text = "Cancel anytime",
                        style = MimoreMonoIndexStyle.copy(
                            fontSize = 10.5.sp,
                            letterSpacing = 0.2.sp,
                        ),
                        color = p.mutedText,
                        modifier = Modifier.padding(bottom = 7.dp),
                    )
                }

                Spacer(Modifier.height(22.dp))
                HorizontalDivider(thickness = 0.8.dp, color = p.border)
                Spacer(Modifier.height(24.dp))

                // Joined ticket placed right below the masthead when already reserved
                if (preferences.proWaitlistJoined) {
                    WaitlistPassCard(
                        email = preferences.profileEmail.ifBlank { preferences.effectiveDisplayName },
                        status = preferences.proWaitlistStatus,
                        joinedAtRaw = preferences.proWaitlistJoinedAt,
                        message = authState.waitlistMessage,
                    )
                    Spacer(Modifier.height(28.dp))
                }

                // Planned capacity bars (Free baseline vs added Pro headroom)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "LIMITS",
                        style = MimoreMonoIndexStyle.copy(
                            fontSize = 10.5.sp,
                            letterSpacing = 0.8.sp,
                        ),
                        color = p.mutedText,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LegendChip(
                            color = freeBarColor(p.primaryText, p.isDark),
                            label = "Free",
                        )
                        LegendChip(
                            color = proGreen,
                            label = "Pro adds",
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))

                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    PLANNED_CAPACITY_METRICS.forEachIndexed { index, metric ->
                        CapacityMetricRow(
                            metric = metric,
                            accentColor = proGreen,
                            accentSubtle = proGreenSubtle,
                            revealed = revealed,
                            staggerMs = if (reducedMotion) 0 else index * 70,
                        )
                    }
                }

                Spacer(Modifier.height(28.dp))
                HorizontalDivider(thickness = 0.8.dp, color = p.border)
                Spacer(Modifier.height(22.dp))

                // Numbered editorial index for remaining Pro perks
                Text(
                    text = "ALSO INCLUDED",
                    style = MimoreMonoIndexStyle.copy(
                        fontSize = 10.5.sp,
                        letterSpacing = 0.8.sp,
                    ),
                    color = p.mutedText,
                )

                Spacer(Modifier.height(12.dp))

                Column {
                    PRO_INCLUDED_ITEMS.forEachIndexed { index, item ->
                        IncludedIndexRow(item = item)
                        if (index < PRO_INCLUDED_ITEMS.lastIndex) {
                            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))

                // Quiet ledger card for practical waitlist facts
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = p.surface,
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    shadowElevation = if (p.isDark) 1.dp else 2.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                    ) {
                        SpecLedgerRow(label = "Due today", value = "Nothing · waitlist only")
                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                        SpecLedgerRow(label = "Invites", value = "Email, in waves")
                        if (preferences.isSignedIn && preferences.profileEmail.isNotBlank()) {
                            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                            SpecLedgerRow(label = "Account", value = preferences.profileEmail)
                        }
                    }
                }

                if (preferences.proWaitlistJoined) {
                    AnimatedVisibility(
                        visible = !authState.waitlistError.isNullOrBlank(),
                        modifier = Modifier.padding(top = 16.dp),
                    ) {
                        MimoreErrorBanner(message = authState.waitlistError.orEmpty())
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "No charge and no commitment. Deleting your account removes this entry automatically.",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Normal,
                        ),
                        color = p.mutedText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(28.dp))
            }

            // Sticky thumb-zone action dock (shown before joining)
            if (!preferences.proWaitlistJoined) {
                Surface(
                    color = p.background,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(thickness = 0.7.dp, color = p.border)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            AnimatedVisibility(visible = !authState.waitlistError.isNullOrBlank()) {
                                MimoreErrorBanner(message = authState.waitlistError.orEmpty())
                            }

                            if (!preferences.isSignedIn) {
                                Text(
                                    text = "Sign in to link a private waitlist spot to your email.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                ProPrimaryButton(
                                    text = "Sign in to join",
                                    containerColor = proGreen,
                                    contentColor = onProGreen,
                                    onClick = onOpenAuth,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                if (preferences.profileEmail.isNotBlank()) {
                                    Text(
                                        text = "Reserving for ${preferences.profileEmail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.secondaryText,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                ProPrimaryButton(
                                    text = "Join waitlist",
                                    containerColor = proGreen,
                                    contentColor = onProGreen,
                                    loading = authState.waitlistLoading,
                                    onClick = onJoinWaitlist,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            Text(
                                text = "Private entry · deleted if you remove your account",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Normal,
                                ),
                                color = p.mutedText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProPrimaryButton(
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

@Composable
private fun ProTopBar(
    isJoined: Boolean,
    onBack: () -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            MimoreBackIcon(tint = p.primaryText, size = 20.dp)
        }

        Surface(
            color = if (isJoined) p.successSubtle else p.secondaryBackground,
            shape = CircleShape,
            modifier = Modifier.padding(end = 10.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(p.success),
                )
                Text(
                    text = if (isJoined) "On waitlist" else "Waitlist open",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Medium,
                    ),
                    color = if (isJoined) p.success else p.secondaryText,
                )
            }
        }
    }
}

@Composable
private fun LegendChip(
    color: Color,
    label: String,
) {
    val p = MimoreTheme.palette
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 8.dp, height = 8.dp)
                .clip(RoundedCornerShape(2.5.dp))
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Normal,
            ),
            color = p.secondaryText,
        )
    }
}

@Composable
private fun CapacityMetricRow(
    metric: CapacityMetric,
    accentColor: Color,
    accentSubtle: Color,
    revealed: Boolean,
    staggerMs: Int,
) {
    val p = MimoreTheme.palette
    val freeFractionTarget = metric.freeValue.toFloat() / metric.proValue.coerceAtLeast(1)
    val extraFractionTarget = 1f - freeFractionTarget

    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (staggerMs == 0) 260 else 520,
            delayMillis = staggerMs,
            easing = FastOutSlowInEasing,
        ),
        label = "capacity_bar_${metric.label}",
    )

    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = metric.label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Medium,
                ),
                color = p.primaryText,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "${metric.freeValue}",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = p.mutedText,
                    )
                    Text(
                        text = "→",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.mutedText,
                    )
                    Text(
                        text = "${metric.proValue}",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = p.primaryText,
                    )
                }

                Surface(
                    color = accentSubtle,
                    shape = RoundedCornerShape(6.dp),
                ) {
                    Text(
                        text = metric.deltaTag,
                        style = MimoreMonoIndexStyle.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // Proportional split bar: Free baseline (muted stone) + Added Pro capacity (botanical green)
        val freeColor = freeBarColor(p.primaryText, p.isDark)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(9.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(p.secondaryBackground),
        ) {
            val currentFree = (freeFractionTarget * progress).coerceAtLeast(0f)
            val currentExtra = (extraFractionTarget * progress).coerceAtLeast(0f)

            if (currentFree > 0.001f) {
                Box(
                    modifier = Modifier
                        .weight(currentFree)
                        .fillMaxHeight()
                        .background(freeColor),
                )
            }
            if (currentFree > 0.001f && currentExtra > 0.001f) {
                Spacer(
                    modifier = Modifier
                        .width(2.5.dp)
                        .fillMaxHeight()
                        .background(p.background),
                )
            }
            if (currentExtra > 0.001f) {
                Box(
                    modifier = Modifier
                        .weight(currentExtra)
                        .fillMaxHeight()
                        .background(accentColor),
                )
            }
            val remainder = (1f - currentFree - currentExtra).coerceAtLeast(0f)
            if (remainder > 0.001f) {
                Spacer(
                    modifier = Modifier
                        .weight(remainder)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun IncludedIndexRow(
    item: ProIncludedItem,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = item.index,
            style = MimoreMonoIndexStyle.copy(fontSize = 11.sp),
            color = p.success,
            modifier = Modifier.padding(top = 3.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
            )
            Text(
                text = item.detail,
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )
        }
    }
}

@Composable
private fun SpecLedgerRow(
    label: String,
    value: String,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = p.secondaryText,
        )
        Spacer(Modifier.width(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Medium,
            ),
            color = p.primaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun WaitlistPassCard(
    email: String,
    status: String,
    joinedAtRaw: String,
    message: String?,
) {
    val p = MimoreTheme.palette
    val formattedDate = remember(joinedAtRaw) { formatJoinDate(joinedAtRaw) }
    val statusLabel = remember(status) {
        status.trim().replace('_', ' ')
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            .ifBlank { "Waitlisted" }
    }

    // Borderless elevated card so the paper notch cutouts read cleanly with no stroke artifacts
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = p.surface,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = if (p.isDark) 2.dp else 3.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(p.success),
                        )
                        Text(
                            text = "SPOT RESERVED",
                            style = MimoreMonoIndexStyle.copy(
                                fontSize = 10.5.sp,
                                letterSpacing = 0.8.sp,
                            ),
                            color = p.success,
                        )
                    }
                    if (formattedDate.isNotBlank()) {
                        Text(
                            text = formattedDate,
                            style = MimoreMonoIndexStyle.copy(fontSize = 10.5.sp),
                            color = p.mutedText,
                        )
                    }
                }

                Text(
                    text = "You're on the list.",
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 26.sp,
                        lineHeight = 31.sp,
                    ),
                    color = p.primaryText,
                )

                Text(
                    text = message?.takeIf { it.isNotBlank() }
                        ?: "We saved your email for the first round of Mimore Pro invites.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.secondaryText,
                )
            }

            TicketPerforation(
                lineColor = p.border,
                notchColor = p.background,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "ACCOUNT",
                        style = MimoreMonoIndexStyle.copy(fontSize = 9.5.sp, letterSpacing = 0.7.sp),
                        color = p.mutedText,
                    )
                    Text(
                        text = email,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "STATUS",
                        style = MimoreMonoIndexStyle.copy(fontSize = 9.5.sp, letterSpacing = 0.7.sp),
                        color = p.mutedText,
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = p.success,
                    )
                }
            }
        }
    }
}

@Composable
private fun TicketPerforation(
    lineColor: Color,
    notchColor: Color,
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp),
    ) {
        val midY = size.height / 2f
        val notchRadius = 7.dp.toPx()
        drawCircle(
            color = notchColor,
            radius = notchRadius,
            center = Offset(0f, midY),
        )
        drawCircle(
            color = notchColor,
            radius = notchRadius,
            center = Offset(size.width, midY),
        )
        drawLine(
            color = lineColor,
            start = Offset(notchRadius + 6.dp.toPx(), midY),
            end = Offset(size.width - notchRadius - 6.dp.toPx(), midY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
        )
    }
}

private fun freeBarColor(primaryText: Color, isDark: Boolean): Color {
    return primaryText.copy(alpha = if (isDark) 0.30f else 0.22f)
}

private fun formatJoinDate(raw: String): String {
    val datePart = raw.trim().take(10)
    if (datePart.length < 10) return datePart
    return runCatching {
        val input = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val parsed = input.parse(datePart) ?: return@runCatching datePart
        SimpleDateFormat("MMM d, yyyy", Locale.US).format(parsed)
    }.getOrDefault(datePart)
}
