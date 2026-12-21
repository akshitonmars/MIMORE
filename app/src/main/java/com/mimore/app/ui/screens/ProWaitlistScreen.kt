package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.MimoreBadgeTone
import com.mimore.app.ui.components.MimoreErrorBanner
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.MimoreStatusBadge
import com.mimore.app.ui.components.MimoreSubpageHeader
import com.mimore.app.ui.components.MimoreSurfaceCard
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.AuthUiState

private val ProEmeraldDeep = Color(0xFF064E3B)
private val ProEmeraldDark = Color(0xFF065F46)
private val ProEmeraldMid = Color(0xFF047857)
private val ProEmeraldPrimary = Color(0xFF059669)
private val ProEmeraldBright = Color(0xFF10B981)

private data class ProBenefit(
    val title: String,
    val description: String,
)

private val ProBenefits = listOf(
    ProBenefit(
        title = "Priority & smarter AI responses",
        description = "Faster priority routing and sharper reasoning on every command.",
    ),
    ProBenefit(
        title = "Higher daily & hourly limits",
        description = "Run significantly more automated tasks each day without interruptions.",
    ),
    ProBenefit(
        title = "Extended multi-step workflows",
        description = "Unlock higher step caps for complex multi-app automations.",
    ),
    ProBenefit(
        title = "Priority VIP auto-replies",
        description = "Instant smart responses and file matching for your VIP contacts.",
    ),
    ProBenefit(
        title = "Faster voice & Hinglish understanding",
        description = "Lower-latency voice recognition across English, Hindi, and Hinglish.",
    ),
    ProBenefit(
        title = "Extended history & cloud sync",
        description = "Keep a longer searchable log of past actions synced to your profile.",
    ),
    ProBenefit(
        title = "Early access to new capabilities",
        description = "Try new agent models and upcoming automation tools first.",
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
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Emerald green gradient showcase hero card
            Surface(
                shape = RoundedCornerShape(24.dp),
                shadowElevation = 0.dp,
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            brush = Brush.linearGradient(
                                colors = listOf(ProEmeraldDeep, ProEmeraldMid, ProEmeraldBright),
                                start = Offset.Zero,
                                end = Offset(900f, 900f),
                            ),
                        )
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ProSparkEmblem(size = 60.dp)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Mimore Pro",
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontFamily = NewsreaderFontFamily,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color.White.copy(alpha = 0.2f),
                                border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.35f)),
                                shadowElevation = 0.dp,
                            ) {
                                Text(
                                    text = "PRO",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.sp,
                                    ),
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                        }

                        Text(
                            text = "Higher limits, faster priority AI, and extended workflows when you need them most.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.9f),
                            textAlign = TextAlign.Center,
                        )

                        Spacer(Modifier.height(2.dp))

                        // Pricing block
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "₹599",
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontFamily = NewsreaderFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 36.sp,
                                ),
                                color = Color.White,
                            )
                            Text(
                                text = "/ month",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.padding(bottom = 5.dp),
                            )
                        }

                        Text(
                            text = "Priority AI · Cancel anytime",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.82f),
                        )
                    }
                }
            }

            // Expanded 7-benefit card
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = p.elevatedSurface,
                shadowElevation = 0.dp,
                border = BorderStroke(0.8.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = "What's included in Pro",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.primaryText,
                    )
                    ProBenefits.forEachIndexed { index, benefit ->
                        ProBenefitRow(benefit = benefit)
                        if (index < ProBenefits.lastIndex) {
                            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                        }
                    }
                }
            }

            // Comparison card
            MimoreSurfaceCard {
                Column {
                    ComparisonRow("Limit", "Free", "Pro", isHeader = true)
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Per hour", "3 tasks", "5 tasks")
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Per day", "10 tasks", "30 tasks")
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Steps per task", "Up to 15", "Up to 30")
                    HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
                    ComparisonRow("Price", "Free", "₹599/month")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Nothing is charged today. Join the waitlist for early access when Mimore Pro opens.",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
            }

            AnimatedVisibility(visible = !authState.waitlistError.isNullOrBlank()) {
                MimoreErrorBanner(message = authState.waitlistError.orEmpty())
            }

            if (preferences.proWaitlistJoined) {
                Surface(
                    color = ProEmeraldBright.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(MimoreSpacing.cardRadius),
                    border = BorderStroke(0.8.dp, ProEmeraldPrimary.copy(alpha = 0.35f)),
                    shadowElevation = 0.dp,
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
                        EmeraldPrimaryButton(
                            text = "Sign in",
                            onClick = onOpenAuth,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                EmeraldPrimaryButton(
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
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ProSparkEmblem(
    size: Dp = 60.dp,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
        modifier = Modifier.size(size),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(ProEmeraldDark, ProEmeraldPrimary, ProEmeraldBright),
                    ),
                ),
        ) {
            Canvas(modifier = Modifier.size(size * 0.56f)) {
                val w = this.size.width
                val h = this.size.height
                val cx = w / 2f
                val cy = h / 2f
                val outer = minOf(w, h) * 0.48f
                val inner = outer * 0.24f

                val path = Path().apply {
                    moveTo(cx, cy - outer)
                    quadraticBezierTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + outer, cy)
                    quadraticBezierTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + outer)
                    quadraticBezierTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - outer, cy)
                    quadraticBezierTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - outer)
                    close()
                }
                drawPath(path = path, color = Color.White)
            }
        }
    }
}

@Composable
private fun ProBenefitRow(benefit: ProBenefit) {
    val p = MimoreTheme.palette
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(ProEmeraldBright.copy(alpha = 0.16f)),
        ) {
            Canvas(modifier = Modifier.size(11.dp)) {
                val w = size.width
                val h = size.height
                val checkPath = Path().apply {
                    moveTo(w * 0.15f, h * 0.52f)
                    lineTo(w * 0.42f, h * 0.78f)
                    lineTo(w * 0.85f, h * 0.24f)
                }
                drawPath(
                    path = checkPath,
                    color = ProEmeraldPrimary,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = benefit.title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = p.primaryText,
            )
            Text(
                text = benefit.description,
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )
        }
    }
}

@Composable
private fun EmeraldPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = !loading,
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = ProEmeraldPrimary,
            contentColor = Color.White,
            disabledContainerColor = ProEmeraldPrimary.copy(alpha = 0.6f),
            disabledContentColor = Color.White.copy(alpha = 0.85f),
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
        ),
        modifier = modifier.height(52.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                color = Color.White,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        )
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
            color = if (isHeader) p.mutedText else p.primaryText,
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
                MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            },
            color = if (isHeader) p.mutedText else ProEmeraldPrimary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.1f),
        )
    }
}
