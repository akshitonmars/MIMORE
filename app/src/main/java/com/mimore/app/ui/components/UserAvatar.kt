package com.mimore.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.auth.AvatarImageCache
import com.mimore.app.data.auth.AvatarUtils
import com.mimore.app.data.auth.UserSession
import com.mimore.app.ui.theme.MimoreTheme

val LocalAvatarImageCache = staticCompositionLocalOf<AvatarImageCache?> { null }

/**
 * Single reusable profile avatar composable across all Mimore screens.
 *
 * - Keyed strictly on `(user?.uid, normalizedPhotoUrl)` so Compose never reuses
 *   an outgoing account's bitmap or failed state for a newly signed-in user.
 * - Normalizes blank, `"null"`, and invalid URLs to `null`.
 * - Falls back cleanly to a high-contrast monochrome monogram (displayName -> email -> person icon).
 */
@Composable
fun UserAvatar(
    user: UserSession?,
    size: Dp = 34.dp,
    displayNameOverride: String? = null,
    backgroundColor: androidx.compose.ui.graphics.Color? = null,
    borderWidth: Dp = 0.8.dp,
    borderColor: androidx.compose.ui.graphics.Color? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val resolvedBg = backgroundColor ?: p.secondaryBackground
    val resolvedBorder = borderColor ?: p.hairline
    val imageCache = LocalAvatarImageCache.current
    val normalizedUrl = remember(user?.photoUrl) {
        AvatarUtils.normalizePhotoUrl(user?.photoUrl)
    }
    val targetPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(64) }
    val monogram = remember(displayNameOverride, user?.displayName, user?.email) {
        AvatarUtils.computeMonogram(
            displayName = displayNameOverride?.takeIf { it.isNotBlank() } ?: user?.displayName,
            email = user?.email,
        )
    }

    val interaction = remember { MutableInteractionSource() }
    val clickableMod = if (onClick != null) {
        Modifier
            .springyPressScale(interaction, pressedScale = 0.92f)
            .clickable(interactionSource = interaction, indication = ripple(bounded = true), onClick = onClick)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(resolvedBg)
            .border(borderWidth, resolvedBorder, CircleShape)
            .then(clickableMod),
        contentAlignment = Alignment.Center,
    ) {
        key(user?.uid, normalizedUrl) {
            var bitmap by remember { mutableStateOf<Bitmap?>(null) }

            LaunchedEffect(user?.uid, normalizedUrl, targetPx, imageCache) {
                if (normalizedUrl == null || imageCache == null) {
                    bitmap = null
                    return@LaunchedEffect
                }
                bitmap = imageCache.loadBitmap(
                    uid = user?.uid,
                    rawUrl = normalizedUrl,
                    targetPx = targetPx,
                )
            }

            val loaded = bitmap
            if (loaded != null && !loaded.isRecycled) {
                Image(
                    bitmap = loaded.asImageBitmap(),
                    contentDescription = "Profile photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .clip(CircleShape),
                )
            } else if (monogram != null) {
                Text(
                    text = monogram,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = (size.value * 0.40f).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = p.primaryText,
                )
            } else {
                // Monochrome person icon fallback when both displayName and email are empty.
                Canvas(modifier = Modifier.size(size * 0.50f)) {
                    val stroke = (size.value * 0.055f).coerceAtLeast(1.4f).dp.toPx()
                    val headRadius = this.size.minDimension * 0.21f
                    drawCircle(
                        color = p.primaryText,
                        radius = headRadius,
                        center = Offset(this.size.width / 2f, this.size.height * 0.30f),
                        style = Stroke(width = stroke),
                    )
                    val shoulders = Path().apply {
                        moveTo(this@Canvas.size.width * 0.16f, this@Canvas.size.height * 0.86f)
                        quadraticTo(
                            this@Canvas.size.width * 0.50f,
                            this@Canvas.size.height * 0.52f,
                            this@Canvas.size.width * 0.84f,
                            this@Canvas.size.height * 0.86f,
                        )
                    }
                    drawPath(
                        path = shoulders,
                        color = p.primaryText,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
    }
}
