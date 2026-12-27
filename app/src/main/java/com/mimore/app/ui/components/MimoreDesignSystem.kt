package com.mimore.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

object MimoreSpacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val section = 28.dp
    val screenMargin = 16.dp
    val cardRadius = 20.dp
    val fieldRadius = 14.dp
    val buttonRadius = 14.dp
    val chipRadius = 100.dp
    val sheetRadius = 24.dp
}

/**
 * Checks Android's system reduced-motion setting (ANIMATOR_DURATION_SCALE == 0).
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Warm, unclipped stationery shadow that avoids harsh black Android RenderNode clipping.
 */
fun Modifier.mimoreSoftShadow(
    shape: Shape,
    elevation: Dp,
    isDark: Boolean,
    tint: Color,
): Modifier = if (elevation <= 0.dp) {
    this
} else {
    shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = tint.copy(alpha = if (isDark) 0.28f else 0.08f),
        spotColor = tint.copy(alpha = if (isDark) 0.36f else 0.12f),
    )
}

/**
 * Tactile stationery card with soft unclipped warm elevation and hairline edge.
 * Pass borderColor only when explicit emphasis (warning, selection, error) is needed.
 */
@Composable
fun MimoreSurfaceCard(
    modifier: Modifier = Modifier,
    elevated: Boolean = false,
    subtle: Boolean = false,
    onClick: (() -> Unit)? = null,
    cornerRadius: Dp = MimoreSpacing.cardRadius,
    borderColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = MimoreTheme.palette
    val container = when {
        elevated -> p.elevatedSurface
        subtle -> p.secondaryBackground
        else -> p.surface
    }
    val elevation = when {
        subtle -> 0.dp
        p.isDark -> if (elevated) 2.dp else 1.dp
        else -> if (elevated) 6.dp else 4.dp
    }
    val shape = RoundedCornerShape(cornerRadius)
    val effectiveBorder = borderColor?.let { BorderStroke(0.8.dp, it) }
        ?: if (!subtle) BorderStroke(0.6.dp, if (p.isDark) p.hairline else p.border) else null
    val interaction = remember { MutableInteractionSource() }
    val clickModifier = if (onClick != null) {
        Modifier
            .springyPressScale(interaction, pressedScale = 0.985f)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(clickModifier)
            .mimoreSoftShadow(shape = shape, elevation = elevation, isDark = p.isDark, tint = p.primaryText),
        color = container,
        shape = shape,
        shadowElevation = 0.dp,
        border = effectiveBorder,
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun MimorePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    useAccent: Boolean = true,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (useAccent) p.accent else p.primaryText,
            contentColor = if (useAccent) p.onAccent else p.background,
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
                color = if (useAccent) p.onAccent else p.background,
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
fun MimoreSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        border = BorderStroke(0.8.dp, if (danger) p.danger.copy(alpha = 0.38f) else p.border),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (danger) p.dangerSubtle else p.surface,
            contentColor = if (danger) p.danger else p.primaryText,
            disabledContentColor = p.mutedText,
        ),
        shape = RoundedCornerShape(MimoreSpacing.buttonRadius),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier
            .height(48.dp)
            .springyPressScale(interaction, pressedScale = 0.975f),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun MimoreTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 4,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = MimoreTheme.palette
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!label.isNullOrBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = p.secondaryText,
            )
        }
        Surface(
            color = if (p.isDark) p.secondaryBackground else p.surface,
            shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
            border = BorderStroke(0.8.dp, p.border),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.mutedText,
                            maxLines = if (singleLine) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = enabled,
                        singleLine = singleLine,
                        minLines = minLines,
                        maxLines = maxLines,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                        cursorBrush = SolidColor(p.accent),
                        keyboardOptions = keyboardOptions,
                        visualTransformation = visualTransformation,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
        }
    }
}

@Composable
fun MimoreAvatar(
    displayName: String,
    photoUriOrUrl: String?,
    size: Dp = 34.dp,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // Delegate to the single unified UserAvatar component (no raw URL().openStream()).
    UserAvatar(
        user = com.mimore.app.data.auth.UserSession(
            uid = "",
            displayName = displayName,
            photoUrl = photoUriOrUrl,
        ),
        size = size,
        displayNameOverride = displayName,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
fun MimoreUsageProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    highlightColor: Color? = null,
) {
    val p = MimoreTheme.palette
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "usage_bar",
    )
    val fillColor by animateColorAsState(
        targetValue = highlightColor ?: when {
            progress >= 1f -> p.danger
            progress >= 0.8f -> p.warning
            else -> p.accent
        },
        animationSpec = tween(200),
        label = "usage_bar_color",
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(CircleShape)
            .background(p.secondaryBackground),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(animatedProgress.coerceAtLeast(if (progress > 0f) 0.03f else 0f))
                .height(height)
                .clip(CircleShape)
                .background(fillColor),
        )
    }
}

@Composable
fun MimoreStatusBadge(
    label: String,
    tone: MimoreBadgeTone = MimoreBadgeTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val (bg, fg) = when (tone) {
        MimoreBadgeTone.ACCENT -> p.accentSubtle to p.accent
        MimoreBadgeTone.SUCCESS -> p.successSubtle to p.success
        MimoreBadgeTone.WARNING -> p.warningSubtle to p.warning
        MimoreBadgeTone.DANGER -> p.dangerSubtle to p.danger
        MimoreBadgeTone.NEUTRAL -> p.secondaryBackground to p.secondaryText
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = CircleShape,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

enum class MimoreBadgeTone { NEUTRAL, ACCENT, SUCCESS, WARNING, DANGER }

/**
 * Calm, tactile inline notice card for Pro early access — zero sparkles or hype.
 */
@Composable
fun MimorePromoBanner(
    title: String,
    subtitle: String,
    ctaLabel: String,
    onExplore: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.985f)
            .clickable(interactionSource = interaction, indication = null, onClick = onExplore),
        color = p.surface,
        shape = RoundedCornerShape(18.dp),
        shadowElevation = if (p.isDark) 1.dp else 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(p.successSubtle),
                contentAlignment = Alignment.Center,
            ) {
                MimoreDiamondGemIcon(tint = p.success, size = 16.dp)
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = ctaLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = p.success,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                MimoreCloseIcon(tint = p.mutedText, size = 13.dp)
            }
        }
    }
}

/**
 * Tactile grouped settings card with sentence-case header and soft elevation.
 */
@Composable
fun MimoreSettingsGroup(
    header: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = MimoreTheme.palette
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = p.secondaryText,
            modifier = Modifier.padding(start = 6.dp),
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = p.surface,
            shape = RoundedCornerShape(MimoreSpacing.cardRadius),
            shadowElevation = if (p.isDark) 0.dp else 1.5.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun MimoreGroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.6.dp,
        color = MimoreTheme.palette.hairline,
    )
}

@Composable
fun MimoreSettingsRow(
    title: String,
    subtitle: String? = null,
    trailing: String? = null,
    trailingTone: MimoreBadgeTone? = null,
    leadingIcon: (@Composable (Color) -> Unit)? = null,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            leadingIcon(if (danger) p.danger else p.secondaryText)
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = if (danger) p.danger else p.primaryText,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!trailing.isNullOrBlank()) {
                val trailingColor = when (trailingTone) {
                    MimoreBadgeTone.SUCCESS -> p.success
                    MimoreBadgeTone.WARNING -> p.warning
                    MimoreBadgeTone.DANGER -> p.danger
                    MimoreBadgeTone.ACCENT -> p.accent
                    else -> p.secondaryText
                }
                Text(
                    text = trailing,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = if (trailingTone != null && trailingTone != MimoreBadgeTone.NEUTRAL) {
                            FontWeight.Medium
                        } else {
                            FontWeight.Normal
                        },
                    ),
                    color = trailingColor,
                    maxLines = 1,
                )
            }
            ChevronRightIcon(tint = p.mutedText, size = 14.dp)
        }
    }
}

@Composable
fun MimoreSettingsToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = p.secondaryText,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = p.onAccent,
                checkedTrackColor = p.accent,
                uncheckedThumbColor = p.secondaryText,
                uncheckedTrackColor = p.secondaryBackground,
                uncheckedBorderColor = p.border,
            ),
        )
    }
}

@Composable
fun MimorePermissionRow(
    title: String,
    explanation: String,
    granted: Boolean,
    needsAttentionLabel: String? = null,
    actionLabel: String = "Allow",
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
            )
            Text(
                text = explanation,
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )
        }
        when {
            needsAttentionLabel != null -> {
                MimoreStatusBadge(label = needsAttentionLabel, tone = MimoreBadgeTone.WARNING)
            }
            granted -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(p.success),
                    )
                    Text(
                        text = "On",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.success,
                    )
                }
            }
            else -> {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.accent,
                )
            }
        }
    }
}

@Composable
fun MimoreEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = MimoreTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = p.secondaryBackground.copy(alpha = 0.72f),
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = p.primaryText,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = p.secondaryText,
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = p.accent,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clickable(onClick = onAction),
                )
            }
        }
    }
}

@Composable
fun MimoreLoadingState(
    message: String = "Loading…",
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = p.accent,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = p.secondaryText,
        )
    }
}

@Composable
fun MimoreErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val p = MimoreTheme.palette
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = p.dangerSubtle,
        shape = RoundedCornerShape(MimoreSpacing.fieldRadius),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = p.primaryText,
                modifier = Modifier.weight(1f),
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.danger,
                    modifier = Modifier
                        .clickable(onClick = onAction)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
fun MimoreConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String = "Cancel",
    dangerous: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        titleContentColor = p.primaryText,
        textContentColor = p.secondaryText,
        shape = RoundedCornerShape(MimoreSpacing.cardRadius),
        title = {
            Text(title, style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Text(message, style = MaterialTheme.typography.bodyMedium)
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = confirmLabel,
                    color = if (dangerous) p.danger else p.accent,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
        dismissButton = {
            if (dismissLabel.isNotBlank()) {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = dismissLabel,
                        color = p.secondaryText,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        },
    )
}

@Composable
fun MimoreSubpageHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = MimoreTheme.palette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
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
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = p.primaryText,
            modifier = Modifier.align(Alignment.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                trailing()
            }
        }
    }
}

@Composable
fun MimoreBreathingDot(
    color: Color = MimoreTheme.palette.accent,
    active: Boolean = true,
    size: Dp = 7.dp,
) {
    val reduced = rememberReducedMotion()
    val alpha = if (active && !reduced) {
        val transition = rememberInfiniteTransition(label = "breath_dot")
        val value by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1300, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "breath_dot_alpha",
        )
        value
    } else {
        1f
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(color.copy(alpha = alpha)),
    )
}

/* ------------------------------------------------------------------
 * Unified Line Vector Icons (1.65.dp stroke, zero sparkles or emoji)
 * ------------------------------------------------------------------ */

@Composable
fun MimoreMenuHistoryIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.65.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.16f, h * 0.30f), Offset(w * 0.84f, h * 0.30f), strokeWidth = s, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.16f, h * 0.50f), Offset(w * 0.68f, h * 0.50f), strokeWidth = s, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.16f, h * 0.70f), Offset(w * 0.50f, h * 0.70f), strokeWidth = s, cap = StrokeCap.Round)
    }
}

@Composable
fun MimoreBackIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.7.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.62f, h * 0.22f), Offset(w * 0.34f, h * 0.50f), strokeWidth = s, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.34f, h * 0.50f), Offset(w * 0.62f, h * 0.78f), strokeWidth = s, cap = StrokeCap.Round)
    }
}

@Composable
fun MimoreCloseIcon(tint: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.65.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.24f, h * 0.24f), Offset(w * 0.76f, h * 0.76f), strokeWidth = s, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.76f, h * 0.24f), Offset(w * 0.24f, h * 0.76f), strokeWidth = s, cap = StrokeCap.Round)
    }
}

@Composable
fun MimorePlusIcon(tint: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.7.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.50f, h * 0.22f), Offset(w * 0.50f, h * 0.78f), strokeWidth = s, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), strokeWidth = s, cap = StrokeCap.Round)
    }
}

@Composable
fun MimoreShieldIcon(tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.65.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.13f)
            lineTo(w * 0.82f, h * 0.25f)
            lineTo(w * 0.82f, h * 0.50f)
            cubicTo(w * 0.82f, h * 0.72f, w * 0.67f, h * 0.82f, w * 0.50f, h * 0.89f)
            cubicTo(w * 0.33f, h * 0.82f, w * 0.18f, h * 0.72f, w * 0.18f, h * 0.50f)
            lineTo(w * 0.18f, h * 0.25f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = s, join = StrokeJoin.Round))
    }
}

@Composable
fun MimoreClockIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.5.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawCircle(tint, radius = w * 0.36f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = s))
        drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.5f, h * 0.30f), strokeWidth = s, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.65f, h * 0.56f), strokeWidth = s, cap = StrokeCap.Round)
    }
}

@Composable
fun MimoreSearchIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.55.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawCircle(tint, radius = w * 0.27f, center = Offset(w * 0.44f, h * 0.44f), style = Stroke(width = s))
        drawLine(tint, Offset(w * 0.64f, h * 0.64f), Offset(w * 0.84f, h * 0.84f), strokeWidth = s, cap = StrokeCap.Round)
    }
}

@Composable
fun MimoreTagIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.5.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.20f, h * 0.20f)
            lineTo(w * 0.50f, h * 0.20f)
            lineTo(w * 0.84f, h * 0.54f)
            lineTo(w * 0.54f, h * 0.84f)
            lineTo(w * 0.20f, h * 0.50f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = s, join = StrokeJoin.Round))
        drawCircle(tint, radius = w * 0.055f, center = Offset(w * 0.36f, h * 0.36f))
    }
}

@Composable
fun MimoreFolderIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.5.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.14f, h * 0.28f)
            lineTo(w * 0.40f, h * 0.28f)
            lineTo(w * 0.48f, h * 0.38f)
            lineTo(w * 0.86f, h * 0.38f)
            lineTo(w * 0.86f, h * 0.76f)
            lineTo(w * 0.14f, h * 0.76f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = s, join = StrokeJoin.Round))
    }
}

@Composable
fun MimoreImageIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.5.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.20f),
            size = Size(w * 0.72f, h * 0.60f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = Stroke(width = s),
        )
        drawCircle(tint, radius = w * 0.07f, center = Offset(w * 0.34f, h * 0.40f))
        val mountain = Path().apply {
            moveTo(w * 0.20f, h * 0.74f)
            lineTo(w * 0.46f, h * 0.50f)
            lineTo(w * 0.62f, h * 0.64f)
            lineTo(w * 0.72f, h * 0.54f)
            lineTo(w * 0.82f, h * 0.74f)
        }
        drawPath(mountain, color = tint, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun MimorePinIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.5.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.86f)
            cubicTo(w * 0.24f, h * 0.58f, w * 0.22f, h * 0.42f, w * 0.22f, h * 0.38f)
            cubicTo(w * 0.22f, h * 0.22f, w * 0.35f, h * 0.14f, w * 0.50f, h * 0.14f)
            cubicTo(w * 0.65f, h * 0.14f, w * 0.78f, h * 0.22f, w * 0.78f, h * 0.38f)
            cubicTo(w * 0.78f, h * 0.42f, w * 0.76f, h * 0.58f, w * 0.50f, h * 0.86f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = s, join = StrokeJoin.Round))
        drawCircle(tint, radius = w * 0.085f, center = Offset(w * 0.50f, h * 0.39f), style = Stroke(width = s))
    }
}

@Composable
fun MimoreSlidersIcon(tint: Color, size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val s = 1.55.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.16f, h * 0.34f), Offset(w * 0.84f, h * 0.34f), strokeWidth = s, cap = StrokeCap.Round)
        drawCircle(tint, radius = 2.6.dp.toPx(), center = Offset(w * 0.36f, h * 0.34f), style = Stroke(width = s))
        drawLine(tint, Offset(w * 0.16f, h * 0.66f), Offset(w * 0.84f, h * 0.66f), strokeWidth = s, cap = StrokeCap.Round)
        drawCircle(tint, radius = 2.6.dp.toPx(), center = Offset(w * 0.64f, h * 0.66f), style = Stroke(width = s))
    }
}

/**
 * Crisp faceted flat-top gem / diamond vector icon denoting Mimore Pro.
 */
@Composable
fun MimoreDiamondGemIcon(
    tint: Color,
    size: Dp = 18.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokeWidth = (w * 0.085f).coerceAtLeast(1.35.dp.toPx())
        val stroke = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        val crownTopLeft = Offset(w * 0.27f, h * 0.18f)
        val crownTopRight = Offset(w * 0.73f, h * 0.18f)
        val girdleLeft = Offset(w * 0.09f, h * 0.42f)
        val girdleRight = Offset(w * 0.91f, h * 0.42f)
        val culet = Offset(w * 0.50f, h * 0.85f)

        val outline = Path().apply {
            moveTo(crownTopLeft.x, crownTopLeft.y)
            lineTo(crownTopRight.x, crownTopRight.y)
            lineTo(girdleRight.x, girdleRight.y)
            lineTo(culet.x, culet.y)
            lineTo(girdleLeft.x, girdleLeft.y)
            close()
        }
        drawPath(path = outline, color = tint, style = stroke)

        drawLine(
            color = tint,
            start = girdleLeft,
            end = girdleRight,
            strokeWidth = strokeWidth * 0.88f,
            cap = StrokeCap.Round,
        )

        val innerLeft = Offset(w * 0.34f, h * 0.42f)
        val innerRight = Offset(w * 0.66f, h * 0.42f)
        drawLine(color = tint, start = crownTopLeft, end = innerLeft, strokeWidth = strokeWidth * 0.82f, cap = StrokeCap.Round)
        drawLine(color = tint, start = crownTopRight, end = innerRight, strokeWidth = strokeWidth * 0.82f, cap = StrokeCap.Round)
        drawLine(color = tint, start = innerLeft, end = culet, strokeWidth = strokeWidth * 0.82f, cap = StrokeCap.Round)
        drawLine(color = tint, start = innerRight, end = culet, strokeWidth = strokeWidth * 0.82f, cap = StrokeCap.Round)
    }
}

@Composable
fun MimoreGoogleGIcon(size: Dp = 18.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
        val inset = this.size.width * 0.12f
        val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
        val topLeft = Offset(inset, inset)
        // Google G color order: blue right, green bottom, yellow left, red top.
        drawArc(Color(0xFF4285F4), -45f, 86f, false, topLeft, arcSize, style = stroke)
        drawArc(Color(0xFF34A853), 45f, 86f, false, topLeft, arcSize, style = stroke)
        drawArc(Color(0xFFFBBC05), 135f, 86f, false, topLeft, arcSize, style = stroke)
        drawArc(Color(0xFFEA4335), 225f, 86f, false, topLeft, arcSize, style = stroke)
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(this.size.width * 0.49f, this.size.height * 0.50f),
            end = Offset(this.size.width * 0.91f, this.size.height * 0.50f),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}
