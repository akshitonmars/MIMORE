package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.MimoreAvatar
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.springyPressScale
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily
import com.mimore.app.ui.viewmodel.TaskSessionUi
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val drawerSectionOrder = listOf("Today", "Yesterday", "Previous 7 days", "Earlier")
private val drawerStarterPrompts = listOf(
    "Find a PDF in Downloads",
    "Compare prices for headphones",
    "Summarise my latest notifications",
)

@Composable
fun ActionsHistoryDrawer(
    sessions: List<TaskSessionUi>,
    preferences: AppPreferencesState,
    onNewCommand: (String?) -> Unit,
    onClose: () -> Unit,
    onOpenTask: (TaskSessionUi) -> Unit,
    onClearHistory: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPro: () -> Unit,
) {
    val p = MimoreTheme.palette
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }

    val filtered = remember(sessions, searchQuery) {
        val base = sessions.filter { !it.goal.startsWith("VIP Notification", ignoreCase = true) }
        if (searchQuery.isBlank()) base
        else base.filter {
            it.goal.contains(searchQuery, ignoreCase = true) ||
                it.summary.contains(searchQuery, ignoreCase = true)
        }
    }
    val groupedSessions = remember(filtered) {
        val now = System.currentTimeMillis()
        val today = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val weekAgo = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }

        filtered
            .sortedByDescending { it.startedAtMs }
            .groupBy { session ->
                when {
                    session.startedAtMs >= today.timeInMillis -> "Today"
                    session.startedAtMs >= yesterday.timeInMillis -> "Yesterday"
                    session.startedAtMs >= weekAgo.timeInMillis -> "Previous 7 days"
                    else -> "Earlier"
                }
            }
    }

    val searchBorderColor by animateColorAsState(
        targetValue = if (isSearchFocused) p.accent.copy(alpha = 0.58f) else p.hairline,
        animationSpec = tween(160),
        label = "drawer_search_border",
    )
    val searchIconTint by animateColorAsState(
        targetValue = if (isSearchFocused) p.accent else p.mutedText,
        animationSpec = tween(160),
        label = "drawer_search_icon",
    )

    val closeInteraction = remember { MutableInteractionSource() }
    val proInteraction = remember { MutableInteractionSource() }
    val profileInteraction = remember { MutableInteractionSource() }
    val settingsInteraction = remember { MutableInteractionSource() }

    ModalDrawerSheet(
        modifier = Modifier
            .fillMaxHeight()
            .widthIn(max = 316.dp),
        drawerContainerColor = p.background,
        drawerContentColor = p.primaryText,
        drawerShape = RoundedCornerShape(
            topEnd = 28.dp,
            bottomEnd = 28.dp,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = MimoreSpacing.screenMargin, vertical = 14.dp),
        ) {
            // Editorial brand header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MimorePorcupineMark(size = 36.dp, tint = p.accent)
                    Text(
                        text = "Mimore",
                        fontFamily = NewsreaderFontFamily,
                        fontWeight = FontWeight.Medium,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontSize = 24.sp,
                            letterSpacing = (-0.3).sp,
                        ),
                        color = p.primaryText,
                    )
                }

                Surface(
                    color = p.surface,
                    shape = CircleShape,
                    border = BorderStroke(0.75.dp, p.hairline),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(36.dp)
                        .springyPressScale(closeInteraction, pressedScale = 0.90f)
                        .clickable(
                            interactionSource = closeInteraction,
                            indication = null,
                            onClick = onClose,
                        ),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        SidebarCollapseIcon(tint = p.secondaryText, size = 16.dp)
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Elevated focus-aware search field
            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(0.9.dp, searchBorderColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    MimoreSearchIcon(tint = searchIconTint, size = 15.dp)
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Search history",
                                style = MaterialTheme.typography.bodyMedium,
                                color = p.mutedText,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { isSearchFocused = it.isFocused },
                        )
                    }
                    AnimatedVisibility(
                        visible = searchQuery.isNotEmpty(),
                        enter = fadeIn(tween(140)) + scaleIn(initialScale = 0.85f, animationSpec = tween(140)),
                        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.85f, animationSpec = tween(120)),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(p.secondaryBackground)
                                .clickable { searchQuery = "" },
                            contentAlignment = Alignment.Center,
                        ) {
                            MimoreCloseIcon(tint = p.secondaryText, size = 11.dp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // History header with live count pill + quiet clear action
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = "History",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.secondaryText,
                    )
                    if (filtered.isNotEmpty()) {
                        Surface(
                            color = p.secondaryBackground,
                            shape = CircleShape,
                        ) {
                            Text(
                                text = filtered.size.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.mutedText,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                if (searchQuery.isBlank() && filtered.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                        color = p.mutedText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onClearHistory)
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Scrollable grouped command history
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (filtered.isEmpty() && searchQuery.isBlank()) {
                    item(key = "empty-state") {
                        Column(
                            modifier = Modifier.padding(start = 2.dp, end = 8.dp, top = 16.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "A fresh start.",
                                fontFamily = NewsreaderFontFamily,
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            Text(
                                text = "Try one of these commands to get going.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.mutedText,
                            )
                        }
                    }
                    items(drawerStarterPrompts, key = { "starter-$it" }) { prompt ->
                        DrawerSuggestionRow(
                            prompt = prompt,
                            onClick = { onNewCommand(prompt) },
                        )
                    }
                } else if (filtered.isEmpty()) {
                    item(key = "no-results") {
                        Column(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "No matching commands",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                            )
                            Text(
                                text = "Try a different keyword or clear the search.",
                                style = MaterialTheme.typography.bodySmall,
                                color = p.mutedText,
                            )
                        }
                    }
                } else {
                    drawerSectionOrder.forEach { section ->
                        val sectionSessions = groupedSessions[section].orEmpty()
                        if (sectionSessions.isNotEmpty()) {
                            item(key = "section-$section") {
                                Text(
                                    text = section,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.3.sp,
                                    ),
                                    color = p.mutedText,
                                    modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                                )
                            }
                            items(sectionSessions, key = { it.taskId }) { session ->
                                DrawerTaskRow(
                                    session = session,
                                    onClick = { onOpenTask(session) },
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(thickness = 0.7.dp, color = p.hairline)
            Spacer(Modifier.height(10.dp))

            // Unified Account & Pro Dock
            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(0.75.dp, p.hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        color = p.accentSubtle,
                        shape = RoundedCornerShape(13.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(proInteraction, pressedScale = 0.97f)
                            .clickable(
                                interactionSource = proInteraction,
                                indication = null,
                                onClick = onOpenPro,
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                color = p.accent,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = "PRO",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp,
                                    ),
                                    color = p.onAccent,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                )
                            }
                            Text(
                                text = if (preferences.proWaitlistJoined) "You're on the waitlist" else "Explore Mimore Pro",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            ChevronRightIcon(tint = p.accent, size = 12.dp)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(13.dp))
                                .springyPressScale(profileInteraction, pressedScale = 0.98f)
                                .clickable(
                                    interactionSource = profileInteraction,
                                    indication = null,
                                    onClick = onOpenProfile,
                                )
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MimoreAvatar(
                                displayName = preferences.effectiveDisplayName,
                                photoUriOrUrl = preferences.profilePhotoUri.ifBlank { null },
                                size = 36.dp,
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(
                                    text = preferences.effectiveDisplayName,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (preferences.isSignedIn) "Signed in" else "Local profile",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = p.mutedText,
                                    maxLines = 1,
                                )
                            }
                        }

                        Surface(
                            color = p.secondaryBackground,
                            shape = CircleShape,
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier
                                .size(38.dp)
                                .springyPressScale(settingsInteraction, pressedScale = 0.90f)
                                .clickable(
                                    interactionSource = settingsInteraction,
                                    indication = null,
                                    onClick = onOpenSettings,
                                ),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                MimoreGearIcon(tint = p.secondaryText, size = 18.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarCollapseIcon(
    tint: Color,
    size: Dp = 16.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = Stroke(
            width = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        val w = this.size.width
        val h = this.size.height
        val cy = h * 0.5f
        val halfChevron = h * 0.24f
        val dx = w * 0.20f

        val rightPath = Path().apply {
            moveTo(w * 0.72f, cy - halfChevron)
            lineTo(w * 0.72f - dx, cy)
            lineTo(w * 0.72f, cy + halfChevron)
        }
        drawPath(path = rightPath, color = tint, style = stroke)

        val leftPath = Path().apply {
            moveTo(w * 0.44f, cy - halfChevron)
            lineTo(w * 0.44f - dx, cy)
            lineTo(w * 0.44f, cy + halfChevron)
        }
        drawPath(path = leftPath, color = tint, style = stroke)
    }
}

@Composable
private fun MimoreGearIcon(
    tint: Color,
    size: Dp = 18.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val strokeWidth = 1.7.dp.toPx()
        val stroke = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val center = Offset(cx, cy)
        val r = minOf(cx, cy)
        val outerRingRadius = r * 0.62f
        val innerHoleRadius = r * 0.25f
        val tickStart = r * 0.66f
        val tickEnd = r * 0.88f
        val tickCount = 8

        drawCircle(
            color = tint,
            radius = outerRingRadius,
            center = center,
            style = stroke,
        )
        drawCircle(
            color = tint,
            radius = innerHoleRadius,
            center = center,
            style = stroke,
        )
        for (i in 0 until tickCount) {
            val angleRad = (i * 2.0 * PI) / tickCount
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            drawLine(
                color = tint,
                start = Offset(cx + cosA * tickStart, cy + sinA * tickStart),
                end = Offset(cx + cosA * tickEnd, cy + sinA * tickEnd),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun DrawerSuggestionRow(
    prompt: String,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    Surface(
        color = p.elevatedSurface.copy(alpha = 0.72f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.65.dp, p.hairline),
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.97f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(p.accent.copy(alpha = 0.85f)),
            )
            Text(
                text = prompt,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ChevronRightIcon(tint = p.mutedText, size = 12.dp)
        }
    }
}

@Composable
private fun DrawerTaskRow(
    session: TaskSessionUi,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    val timeText = remember(session.startedAtMs) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(session.startedAtMs))
    }
    val statusDotColor = when (session.status) {
        "COMPLETED" -> p.success
        "RUNNING" -> p.accent
        "CANCELLED" -> p.warning
        else -> p.danger
    }

    Surface(
        color = p.elevatedSurface.copy(alpha = 0.45f),
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.98f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = session.goal,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$timeText · ${session.steps.size} steps",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
            }
            ChevronRightIcon(tint = p.mutedText.copy(alpha = 0.55f), size = 12.dp)
        }
    }
}
