package com.mimore.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.data.db.DeskThreadEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.ui.components.ChevronRightIcon
import com.mimore.app.ui.components.DeskGlobeIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimoreDiamondGemIcon
import com.mimore.app.ui.components.MimorePorcupineMark
import com.mimore.app.ui.components.MimoreSearchIcon
import com.mimore.app.ui.components.MimoreSlidersIcon
import com.mimore.app.ui.components.MimoreSpacing
import com.mimore.app.ui.components.NorthEastArrowIcon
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

private sealed interface SidebarHistoryItem {
    val sortTimeMs: Long
    val stableKey: String

    data class Command(val session: TaskSessionUi) : SidebarHistoryItem {
        override val sortTimeMs: Long get() = session.startedAtMs
        override val stableKey: String get() = "cmd-${session.taskId}"
    }

    data class Desk(val thread: DeskThreadEntity) : SidebarHistoryItem {
        override val sortTimeMs: Long get() = thread.updatedAt
        override val stableKey: String get() = "desk-${thread.id}"
    }
}

@Composable
fun ActionsHistoryDrawer(
    sessions: List<TaskSessionUi>,
    preferences: AppPreferencesState,
    sidebarOpen: Boolean = true,
    deskThreads: List<DeskThreadEntity> = emptyList(),
    deskRunning: Boolean = false,
    connectedCount: Int = 0,
    activeMonitorsCount: Int = 0,
    onOpenDesk: () -> Unit = {},
    onOpenConnectors: () -> Unit = {},
    onOpenMonitors: () -> Unit = {},
    onOpenDeskThread: (Long) -> Unit = {},
    onNewCommand: (String?) -> Unit,
    onClose: () -> Unit,
    onOpenTask: (TaskSessionUi) -> Unit,
    onClearHistory: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPro: () -> Unit,
) {
    val p = MimoreTheme.palette
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchFocused by remember { mutableStateOf(false) }

    LaunchedEffect(sidebarOpen) {
        if (!sidebarOpen) {
            searchExpanded = false
            searchQuery = ""
            isSearchFocused = false
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    LaunchedEffect(searchExpanded) {
        if (searchExpanded) {
            searchFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val filtered = remember(sessions, deskThreads, searchQuery) {
        val cmdItems = sessions
            .filter { !it.goal.startsWith("VIP Notification", ignoreCase = true) }
            .filter {
                searchQuery.isBlank() ||
                    it.goal.contains(searchQuery, ignoreCase = true) ||
                    it.summary.contains(searchQuery, ignoreCase = true)
            }
            .map { SidebarHistoryItem.Command(it) }

        val deskItems = deskThreads
            .filter {
                searchQuery.isBlank() ||
                    it.title.contains(searchQuery, ignoreCase = true) ||
                    it.summary.contains(searchQuery, ignoreCase = true)
            }
            .map { SidebarHistoryItem.Desk(it) }

        (cmdItems + deskItems).sortedByDescending { it.sortTimeMs }
    }
    val groupedHistory = remember(filtered) {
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

        filtered.groupBy { item ->
            when {
                item.sortTimeMs >= today.timeInMillis -> "Today"
                item.sortTimeMs >= yesterday.timeInMillis -> "Yesterday"
                item.sortTimeMs >= weekAgo.timeInMillis -> "Previous 7 days"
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
    val searchBtnInteraction = remember { MutableInteractionSource() }
    val proInteraction = remember { MutableInteractionSource() }
    val settingsInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(vertical = 14.dp),
        ) {
            // Morphing header: [Mimore] + [Search] [«]  <->  inline search input + [×]
            Box(modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin)) {
            AnimatedContent(
                targetState = searchExpanded,
                transitionSpec = {
                    (fadeIn(tween(170)) + scaleIn(initialScale = 0.96f, animationSpec = tween(170)))
                        .togetherWith(fadeOut(tween(120)))
                },
                label = "drawer_header_morph",
            ) { expanded ->
                if (!expanded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .padding(horizontal = 2.dp),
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

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                color = p.elevatedSurface,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, p.hairline),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .size(38.dp)
                                    .springyPressScale(searchBtnInteraction, pressedScale = 0.92f)
                                    .clickable(
                                        interactionSource = searchBtnInteraction,
                                        indication = null,
                                        onClick = { searchExpanded = true },
                                    ),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    MimoreSearchIcon(tint = p.secondaryText, size = 16.dp)
                                }
                            }

                            Surface(
                                color = p.elevatedSurface,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, p.hairline),
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .size(38.dp)
                                    .springyPressScale(closeInteraction, pressedScale = 0.92f)
                                    .clickable(
                                        interactionSource = closeInteraction,
                                        indication = null,
                                        onClick = {
                                            searchExpanded = false
                                            searchQuery = ""
                                            focusManager.clearFocus(force = true)
                                            keyboardController?.hide()
                                            onClose()
                                        },
                                    ),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    SidebarCollapseIcon(tint = p.secondaryText, size = 16.dp)
                                }
                            }
                        }
                    }
                } else {
                    Surface(
                        color = p.elevatedSurface,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(0.9.dp, searchBorderColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 13.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            MimoreSearchIcon(tint = searchIconTint, size = 15.dp)
                            Box(modifier = Modifier.weight(1f)) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Search history…",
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
                                        .focusRequester(searchFocusRequester)
                                        .onFocusChanged { isSearchFocused = it.isFocused },
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(p.secondaryBackground)
                                    .clickable {
                                        searchQuery = ""
                                        searchExpanded = false
                                        focusManager.clearFocus(force = true)
                                        keyboardController?.hide()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                MimoreCloseIcon(tint = p.secondaryText, size = 11.dp)
                            }
                        }
                    }
                }
            }
            }

            Spacer(Modifier.height(14.dp))

            // Unified Muse Sidebar (Desk IS Mimore — no redundant Desk row)
            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        searchExpanded = false
                        searchQuery = ""
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onOpenDesk()
                    }
                    .padding(horizontal = MimoreSpacing.screenMargin + 2.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                com.mimore.app.ui.components.MimorePlusIcon(tint = p.accent, size = 16.dp)
                Text(
                    text = "New chat",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    ),
                    color = p.primaryText,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        searchExpanded = false
                        searchQuery = ""
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onOpenConnectors()
                    }
                    .padding(horizontal = MimoreSpacing.screenMargin + 2.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeskGlobeIcon(tint = p.secondaryText, accentTint = p.accent, size = 16.dp)
                Text(
                    text = "Connectors",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = p.primaryText,
                    modifier = Modifier.weight(1f),
                )
                if (connectedCount > 0) {
                    Text(
                        text = "$connectedCount connected",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        searchExpanded = false
                        searchQuery = ""
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onOpenMonitors()
                    }
                    .padding(horizontal = MimoreSpacing.screenMargin + 2.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MimoreSlidersIcon(tint = p.secondaryText, size = 16.dp)
                Text(
                    text = "Monitors",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = p.primaryText,
                    modifier = Modifier.weight(1f),
                )
                if (activeMonitorsCount > 0) {
                    Text(
                        text = activeMonitorsCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
            }
            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)

            Spacer(Modifier.height(16.dp))

            // History header: "History" on left, plain numeric count on right (no Clear button, no pill)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MimoreSpacing.screenMargin + 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "History",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.secondaryText,
                )
                if (filtered.isNotEmpty()) {
                    Text(
                        text = filtered.size.toString(),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = p.mutedText,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // History list scrolls above a solid opaque footer dock with a seamless 64dp vignette
            Column(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            top = 2.dp,
                            bottom = 76.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                    if (filtered.isEmpty() && searchQuery.isBlank()) {
                        item(key = "empty-state") {
                            Column(
                                modifier = Modifier.padding(
                                    start = MimoreSpacing.screenMargin + 2.dp,
                                    end = MimoreSpacing.screenMargin + 8.dp,
                                    top = 16.dp,
                                    bottom = 10.dp,
                                ),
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
                            Box(modifier = Modifier.padding(horizontal = MimoreSpacing.screenMargin)) {
                                DrawerSuggestionRow(
                                    prompt = prompt,
                                    onClick = { onNewCommand(prompt) },
                                )
                            }
                        }
                    } else if (filtered.isEmpty()) {
                        item(key = "no-results") {
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = MimoreSpacing.screenMargin + 4.dp,
                                    vertical = 20.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "No matching history",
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
                            val sectionItems = groupedHistory[section].orEmpty()
                            if (sectionItems.isNotEmpty()) {
                                item(key = "section-$section") {
                                    Text(
                                        text = section,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = 0.3.sp,
                                        ),
                                        color = p.mutedText,
                                        modifier = Modifier.padding(
                                            start = MimoreSpacing.screenMargin + 2.dp,
                                            top = 10.dp,
                                            bottom = 2.dp,
                                        ),
                                    )
                                }
                                items(sectionItems, key = { it.stableKey }) { item ->
                                    when (item) {
                                        is SidebarHistoryItem.Command -> DrawerTaskRow(
                                            session = item.session,
                                            onClick = { onOpenTask(item.session) },
                                        )
                                        is SidebarHistoryItem.Desk -> DrawerDeskThreadRow(
                                            thread = item.thread,
                                            onClick = {
                                                searchExpanded = false
                                                searchQuery = ""
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                onOpenDeskThread(item.thread.id)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                    // Seamless 64dp vignette meeting the solid footer directly below
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(64.dp)
                            .background(
                                Brush.verticalGradient(
                                    0.00f to Color.Transparent,
                                    0.50f to p.background.copy(alpha = 0.75f),
                                    1.00f to p.background,
                                ),
                            ),
                    )
                }

                // 100% opaque footer container so scrolled history items never bleed behind Mimore Pro
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.background)
                        .padding(horizontal = MimoreSpacing.screenMargin)
                        .padding(top = 4.dp, bottom = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val onProGreen = if (p.isDark) Color(0xFF0E1B14) else Color(0xFFFFFEFA)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .springyPressScale(proInteraction, pressedScale = 0.975f)
                            .clickable(
                                interactionSource = proInteraction,
                                indication = null,
                                onClick = onOpenPro,
                            )
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MimoreDiamondGemIcon(
                            tint = p.success,
                            size = 18.dp,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            Text(
                                text = if (preferences.proWaitlistJoined) "Mimore Pro waitlist" else "Mimore Pro",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = p.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (preferences.proWaitlistJoined) "Spot reserved" else "Higher limits & faster AI",
                                style = MaterialTheme.typography.labelSmall,
                                color = p.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(
                            color = p.success,
                            shape = RoundedCornerShape(9.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                MimoreDiamondGemIcon(tint = onProGreen, size = 11.dp)
                                Text(
                                    text = if (preferences.proWaitlistJoined) "Joined" else "Upgrade",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                    ),
                                    color = onProGreen,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .springyPressScale(settingsInteraction, pressedScale = 0.975f)
                            .clickable(
                                interactionSource = settingsInteraction,
                                indication = null,
                                onClick = onOpenSettings,
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MimoreSlidersIcon(tint = p.secondaryText, size = 18.dp)
                            Text(
                                text = "Settings",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                modifier = Modifier.weight(1f),
                            )
                            ChevronRightIcon(tint = p.mutedText, size = 13.dp)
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

private fun formatRelativeTimeAgo(timestampMs: Long): String {
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val mins = diffMs / 60_000L
    val hours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        mins < 1L -> "Just now"
        mins < 60L -> "${mins}m ago"
        hours < 24L -> "${hours}h ago"
        days == 1L -> "1 day ago"
        days < 30L -> "$days days ago"
        else -> {
            val months = (days / 30L).coerceAtLeast(1L)
            if (months == 1L) "1 mo ago" else "$months mo ago"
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
    val relTime = remember(session.startedAtMs) { formatRelativeTimeAgo(session.startedAtMs) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.985f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = MimoreSpacing.screenMargin + 2.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
                text = relTime,
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
                maxLines = 1,
            )
        }
        ChevronRightIcon(tint = p.mutedText.copy(alpha = 0.65f), size = 13.dp)
    }
}

@Composable
private fun DrawerDeskThreadRow(
    thread: DeskThreadEntity,
    onClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val interaction = remember { MutableInteractionSource() }
    val relTime = remember(thread.updatedAt) { formatRelativeTimeAgo(thread.updatedAt) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springyPressScale(interaction, pressedScale = 0.985f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = MimoreSpacing.screenMargin + 2.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = thread.title.ifBlank { "Desk chat" },
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = p.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Desk · $relTime",
                style = MaterialTheme.typography.labelSmall,
                color = p.mutedText,
                maxLines = 1,
            )
        }
        NorthEastArrowIcon(tint = p.mutedText.copy(alpha = 0.65f), size = 13.dp)
    }
}
