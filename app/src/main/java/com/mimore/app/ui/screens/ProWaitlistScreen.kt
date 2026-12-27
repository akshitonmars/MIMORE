package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.usage.UsagePolicy
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreDiamondGemIcon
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

private enum class ProFeatureIcon { BOLT, REPLY, VOICE, HISTORY }

private data class ProFeatureItem(
    val icon: ProFeatureIcon,
    val title: String,
    val subtitle: String,
)

private data class ProComparisonMetric(
    val label: String,
    val freeText: String,
    val proText: String,
    val freeValue: Int,
    val proValue: Int,
)

private data class ProTimelineStep(
    val step: String,
    val title: String,
    val caption: String,
)

private val PRO_META_CHIPS = listOf("Waitlist only", "Cancel anytime", "No card needed")

private val PRO_COMPARISON_METRICS = listOf(
    ProComparisonMetric(
        label = "Hourly tasks",
        freeText = "${UsagePolicy.FREE_LIMITS.hourlyLimit}",
        proText = "${UsagePolicy.PRO_LIMITS.hourlyLimit}",
        freeValue = UsagePolicy.FREE_LIMITS.hourlyLimit,
        proValue = UsagePolicy.PRO_LIMITS.hourlyLimit,
    ),
    ProComparisonMetric(
        label = "Daily tasks",
        freeText = "${UsagePolicy.FREE_LIMITS.dailyLimit}",
        proText = "${UsagePolicy.PRO_LIMITS.dailyLimit}",
        freeValue = UsagePolicy.FREE_LIMITS.dailyLimit,
        proValue = UsagePolicy.PRO_LIMITS.dailyLimit,
    ),
    ProComparisonMetric(
        label = "Steps per task",
        freeText = "${UsagePolicy.FREE_LIMITS.maxStepsPerTask}",
        proText = "${UsagePolicy.PRO_LIMITS.maxStepsPerTask}",
        freeValue = UsagePolicy.FREE_LIMITS.maxStepsPerTask,
        proValue = UsagePolicy.PRO_LIMITS.maxStepsPerTask,
    ),
    ProComparisonMetric(
        label = "Memory space",
        freeText = "1×",
        proText = "8×",
        freeValue = (UsagePolicy.FREE_LIMITS.memoryLimitBytes / 1024L).toInt(),
        proValue = (UsagePolicy.PRO_LIMITS.memoryLimitBytes / 1024L).toInt(),
    ),
)

private val PRO_FEATURE_ITEMS = listOf(
    ProFeatureItem(
        icon = ProFeatureIcon.BOLT,
        title = "Priority AI",
        subtitle = "Faster routing and sharper reasoning on commands.",
    ),
    ProFeatureItem(
        icon = ProFeatureIcon.REPLY,
        title = "VIP auto-replies",
        subtitle = "Instant smart replies and matching for VIP contacts.",
    ),
    ProFeatureItem(
        icon = ProFeatureIcon.VOICE,
        title = "Voice & Hinglish",
        subtitle = "Lower-latency speech across English, Hindi, and Hinglish.",
    ),
    ProFeatureItem(
        icon = ProFeatureIcon.HISTORY,
        title = "Extended history",
        subtitle = "Longer cloud-synced logs and early agent capabilities.",
    ),
)

private val PRO_TIMELINE_STEPS = listOf(
    ProTimelineStep("01", "Reserve", "Save your email"),
    ProTimelineStep("02", "Invite", "Sent in waves"),
    ProTimelineStep("03", "Decide", "No charge today"),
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
    val proGreenSubtle = p.successSubtle
    val onProGreen = if (p.isDark) Color(0xFF0E1B14) else Color(0xFFFFFEFA)
    val reducedMotion = rememberReducedMotion()
    var revealed by remember { mutableStateOf(reducedMotion) }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val collapseStartPx = remember(density) { with(density) { 16.dp.toPx() } }
    val collapseEndPx = remember(density) { with(density) { 112.dp.toPx() } }
    val navLiftPx = remember(density) { with(density) { 18.dp.toPx() } }
    val heroLiftPx = remember(density) { with(density) { 16.dp.toPx() } }
    val rawCollapseProgress by remember(collapseStartPx, collapseEndPx) {
        derivedStateOf {
            ((scrollState.value - collapseStartPx) / (collapseEndPx - collapseStartPx)).coerceIn(0f, 1f)
        }
    }
    val navDiamondProgress = if (reducedMotion) {
        if (rawCollapseProgress >= 0.5f) 1f else 0f
    } else {
        FastOutSlowInEasing.transform(rawCollapseProgress)
    }

    LaunchedEffect(Unit) {
        revealed = true
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MimorePaperBackdrop()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Sticky top bar — green Pro diamond glides in here as the user scrolls down
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 10.dp)
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    MimoreBackIcon(tint = p.primaryText, size = 20.dp)
                }

                // Centered Pro diamond lockup that settles into the navigation bar on scroll
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .graphicsLayer {
                            alpha = navDiamondProgress
                            translationY = (1f - navDiamondProgress) * navLiftPx
                            val s = 0.74f + 0.26f * navDiamondProgress
                            scaleX = s
                            scaleY = s
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = "Mimore",
                        fontFamily = NewsreaderFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 20.sp,
                        letterSpacing = (-0.3).sp,
                        color = p.primaryText,
                    )
                    MimoreDiamondGemIcon(
                        tint = proGreen,
                        size = 14.dp,
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.align(Alignment.BottomCenter),
                    thickness = 0.6.dp,
                    color = p.hairline.copy(alpha = navDiamondProgress),
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(6.dp))

                // Centered hero mark with subscript Pro green diamond that travels up to the nav bar on scroll
                Box(
                    modifier = Modifier.size(56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    MimorePorcupineMark(size = 42.dp, tint = proGreen)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .graphicsLayer {
                                val heroAlpha = 1f - navDiamondProgress
                                alpha = heroAlpha
                                translationY = -heroLiftPx * navDiamondProgress
                                val s = 1f - 0.42f * navDiamondProgress
                                scaleX = s
                                scaleY = s
                            }
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(p.background)
                            .border(BorderStroke(1.dp, proGreen.copy(alpha = 0.28f)), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        MimoreDiamondGemIcon(
                            tint = proGreen,
                            size = 13.dp,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = if (preferences.proWaitlistJoined) "EARLY ACCESS RESERVED" else "EARLY ACCESS",
                    style = MimoreMonoIndexStyle.copy(
                        fontSize = 10.5.sp,
                        letterSpacing = 1.1.sp,
                    ),
                    color = proGreen,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(6.dp))

                Text(
                    text = "Mimore Pro",
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 38.sp,
                        lineHeight = 42.sp,
                        letterSpacing = (-0.8).sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = p.primaryText,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "₹599",
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 30.sp,
                            lineHeight = 34.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = proGreen,
                    )
                    Text(
                        text = "/ month",
                        style = MaterialTheme.typography.bodyMedium,
                        color = p.mutedText,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }

                Spacer(Modifier.height(10.dp))

                Text(
                    text = "Higher limits, faster priority AI, and smarter voice — free to reserve while the waitlist is open.",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        lineHeight = 21.sp,
                    ),
                    color = p.secondaryText,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )

                Spacer(Modifier.height(14.dp))

                // Compact centered metadata chips
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PRO_META_CHIPS.forEach { label ->
                        Surface(
                            color = p.secondaryBackground,
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = p.secondaryText,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Joined confirmation card directly beneath hero when already on list
                if (preferences.proWaitlistJoined) {
                    Spacer(Modifier.height(22.dp))
                    JoinedWaitlistCard(
                        email = preferences.profileEmail.ifBlank { preferences.effectiveDisplayName },
                        joinedAtRaw = preferences.proWaitlistJoinedAt,
                        message = authState.waitlistMessage,
                    )
                }

                Spacer(Modifier.height(26.dp))

                // Plan comparison card with subtle proportional bars
                CenteredSectionLabel(text = "FREE VS PRO")
                Spacer(Modifier.height(10.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = p.surface,
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    shadowElevation = if (p.isDark) 1.dp else 2.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Limit",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                                modifier = Modifier.weight(1.4f),
                            )
                            Text(
                                text = "Free",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.mutedText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.6f),
                            )
                            Row(
                                modifier = Modifier.weight(0.6f),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MimoreDiamondGemIcon(tint = proGreen, size = 11.dp)
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "Pro",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = proGreen,
                                    textAlign = TextAlign.End,
                                )
                            }
                        }

                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

                        PRO_COMPARISON_METRICS.forEachIndexed { index, metric ->
                            ComparisonMetricRow(
                                metric = metric,
                                proColor = proGreen,
                                revealed = revealed,
                                staggerMs = if (reducedMotion) 0 else index * 70,
                            )
                            if (index < PRO_COMPARISON_METRICS.lastIndex) {
                                HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                            }
                        }

                        HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Monthly price",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                modifier = Modifier.weight(1.4f),
                            )
                            Text(
                                text = "₹0",
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                color = p.mutedText,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.6f),
                            )
                            Text(
                                text = "₹599",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = proGreen,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(0.6f),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Planned limits may shift slightly before launch.",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                    color = p.mutedText,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(26.dp))

                // 2x2 centered feature grid
                CenteredSectionLabel(text = "INCLUDED IN PRO")
                Spacer(Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ProFeatureCard(
                            item = PRO_FEATURE_ITEMS[0],
                            tint = proGreen,
                            badgeBg = proGreenSubtle,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        ProFeatureCard(
                            item = PRO_FEATURE_ITEMS[1],
                            tint = proGreen,
                            badgeBg = proGreenSubtle,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ProFeatureCard(
                            item = PRO_FEATURE_ITEMS[2],
                            tint = proGreen,
                            badgeBg = proGreenSubtle,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        ProFeatureCard(
                            item = PRO_FEATURE_ITEMS[3],
                            tint = proGreen,
                            badgeBg = proGreenSubtle,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }

                Spacer(Modifier.height(26.dp))

                // 3-step centered early access strip
                CenteredSectionLabel(text = "HOW IT WORKS")
                Spacer(Modifier.height(10.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = p.secondaryBackground.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.Top,
                    ) {
                        PRO_TIMELINE_STEPS.forEach { step ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = step.step,
                                    style = MimoreMonoIndexStyle.copy(fontSize = 11.sp),
                                    color = proGreen,
                                )
                                Text(
                                    text = step.title,
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
                                    color = p.primaryText,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = step.caption,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Normal,
                                    ),
                                    color = p.secondaryText,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = preferences.proWaitlistJoined && !authState.waitlistError.isNullOrBlank(),
                    modifier = Modifier.padding(top = 14.dp),
                ) {
                    MimoreErrorBanner(message = authState.waitlistError.orEmpty())
                }

                if (preferences.proWaitlistJoined) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Private entry · deleted if you remove your account.",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Normal),
                        color = p.mutedText,
                        textAlign = TextAlign.Center,
                    )
                }

                Spacer(Modifier.height(24.dp))
            }

            // Sticky centered action dock (before joining)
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
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AnimatedVisibility(visible = !authState.waitlistError.isNullOrBlank()) {
                                MimoreErrorBanner(message = authState.waitlistError.orEmpty())
                            }

                            if (!preferences.isSignedIn) {
                                Text(
                                    text = "Sign in to link your spot to your account email.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.secondaryText,
                                    textAlign = TextAlign.Center,
                                )
                                ProActionButton(
                                    text = "Sign in to join",
                                    containerColor = proGreen,
                                    contentColor = onProGreen,
                                    onClick = onOpenAuth,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                if (preferences.profileEmail.isNotBlank()) {
                                    Text(
                                        text = "Reserving as ${preferences.profileEmail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.secondaryText,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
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
                                text = "Private entry · nothing charged today.",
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
    }
}

@Composable
private fun CenteredSectionLabel(text: String) {
    val p = MimoreTheme.palette
    Text(
        text = text,
        style = MimoreMonoIndexStyle.copy(
            fontSize = 10.5.sp,
            letterSpacing = 1.sp,
        ),
        color = p.mutedText,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ComparisonMetricRow(
    metric: ProComparisonMetric,
    proColor: Color,
    revealed: Boolean,
    staggerMs: Int,
) {
    val p = MimoreTheme.palette
    val freeTarget = metric.freeValue.toFloat() / metric.proValue.coerceAtLeast(1)
    val extraTarget = 1f - freeTarget
    val progress by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (staggerMs == 0) 240 else 480,
            delayMillis = staggerMs,
            easing = FastOutSlowInEasing,
        ),
        label = "pro_cmp_bar_${metric.label}",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = metric.label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
                modifier = Modifier.weight(1.4f),
            )
            Text(
                text = metric.freeText,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = p.mutedText,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(0.6f),
            )
            Text(
                text = metric.proText,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = proColor,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(0.6f),
            )
        }

        // Thin proportional split bar (Free stone baseline + Pro green headroom)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(p.secondaryBackground),
        ) {
            val freeW = (freeTarget * progress).coerceAtLeast(0f)
            val extraW = (extraTarget * progress).coerceAtLeast(0f)
            if (freeW > 0.001f) {
                Box(
                    modifier = Modifier
                        .weight(freeW)
                        .fillMaxHeight()
                        .background(p.primaryText.copy(alpha = if (p.isDark) 0.28f else 0.20f)),
                )
            }
            if (freeW > 0.001f && extraW > 0.001f) {
                Spacer(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(p.surface),
                )
            }
            if (extraW > 0.001f) {
                Box(
                    modifier = Modifier
                        .weight(extraW)
                        .fillMaxHeight()
                        .background(proColor),
                )
            }
            val rest = (1f - freeW - extraW).coerceAtLeast(0f)
            if (rest > 0.001f) {
                Spacer(
                    modifier = Modifier
                        .weight(rest)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun ProFeatureCard(
    item: ProFeatureItem,
    tint: Color,
    badgeBg: Color,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    Surface(
        modifier = modifier,
        color = p.surface,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = if (p.isDark) 1.dp else 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                ProLineIcon(kind = item.icon, tint = tint, size = 18.dp)
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                ),
                color = p.primaryText,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.subtitle,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                ),
                color = p.secondaryText,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProLineIcon(
    kind: ProFeatureIcon,
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 1.65.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            ProFeatureIcon.BOLT -> {
                val bolt = Path().apply {
                    moveTo(w * 0.56f, h * 0.14f)
                    lineTo(w * 0.24f, h * 0.54f)
                    lineTo(w * 0.50f, h * 0.54f)
                    lineTo(w * 0.44f, h * 0.86f)
                    lineTo(w * 0.76f, h * 0.46f)
                    lineTo(w * 0.50f, h * 0.46f)
                    close()
                }
                drawPath(bolt, color = tint, style = stroke)
            }
            ProFeatureIcon.REPLY -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.22f),
                    size = Size(w * 0.72f, h * 0.50f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.30f, h * 0.72f),
                    end = Offset(w * 0.22f, h * 0.84f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.32f, h * 0.42f),
                    end = Offset(w * 0.68f, h * 0.42f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.32f, h * 0.56f),
                    end = Offset(w * 0.56f, h * 0.56f),
                    strokeWidth = sw,
                    cap = StrokeCap.Round,
                )
            }
            ProFeatureIcon.VOICE -> {
                drawLine(tint, Offset(w * 0.20f, h * 0.44f), Offset(w * 0.20f, h * 0.56f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.35f, h * 0.28f), Offset(w * 0.35f, h * 0.72f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.18f), Offset(w * 0.50f, h * 0.82f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.65f, h * 0.32f), Offset(w * 0.65f, h * 0.68f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.80f, h * 0.44f), Offset(w * 0.80f, h * 0.56f), sw, StrokeCap.Round)
            }
            ProFeatureIcon.HISTORY -> {
                drawCircle(tint, radius = w * 0.34f, center = Offset(w * 0.50f, h * 0.50f), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.50f, h * 0.30f), sw, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.50f), Offset(w * 0.64f, h * 0.56f), sw, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun JoinedWaitlistCard(
    email: String,
    joinedAtRaw: String,
    message: String?,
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
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "You're on the waitlist",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = p.success,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message?.takeIf { it.isNotBlank() }
                    ?: "We saved your spot for the first wave of Mimore Pro invites.",
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = email,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (formattedDate.isNotBlank()) {
                Text(
                    text = "Joined $formattedDate",
                    style = MimoreMonoIndexStyle.copy(fontSize = 10.sp),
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
