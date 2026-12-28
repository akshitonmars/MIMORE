package com.mimore.app.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mimore.app.data.db.DeskBookmarkEntity
import com.mimore.app.data.db.DeskTabEntity
import com.mimore.app.desk.DeskBrowserController
import com.mimore.app.desk.DeskUrlHelper
import com.mimore.app.desk.DeskWatchInterval
import com.mimore.app.ui.components.ArrowUpwardIcon
import com.mimore.app.ui.components.DeskIcon
import com.mimore.app.ui.components.MimoreBackIcon
import com.mimore.app.ui.components.MimoreCloseIcon
import com.mimore.app.ui.components.MimorePlusIcon
import com.mimore.app.ui.components.MimoreTextField
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.NewsreaderFontFamily

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeskBrowserScreen(
    controller: DeskBrowserController,
    tabs: List<DeskTabEntity>,
    activeTabId: Long?,
    bookmarks: List<DeskBookmarkEntity>,
    onSelectTab: (DeskTabEntity) -> Unit,
    onCreateTab: (String) -> Unit,
    onCloseTab: (Long) -> Unit,
    onUpdateTabMeta: (tabId: Long, url: String, title: String) -> Unit,
    onToggleBookmark: (url: String, title: String, currentlyBookmarked: Boolean) -> Unit,
    onWatchCurrentUrl: (url: String, condition: String, intervalMinutes: Int) -> Unit,
    onBackToHub: () -> Unit,
) {
    val p = MimoreTheme.palette
    val pillState by controller.pillState.collectAsState()

    val activeTab = remember(tabs, activeTabId) {
        tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
    }
    val wvController = remember(activeTab?.id) {
        controller.attachTab(activeTab?.id)
    }
    val webState by wvController.state.collectAsState()

    var addressText by remember(activeTab?.id) { mutableStateOf(activeTab?.url.orEmpty()) }
    var editingAddress by remember { mutableStateOf(false) }
    var showTabSwitcher by remember { mutableStateOf(false) }
    var showAiSheet by remember { mutableStateOf(false) }
    var aiInput by remember { mutableStateOf("") }
    var showWatchSheet by remember { mutableStateOf(false) }
    var watchCondition by remember { mutableStateOf("Alert me when the price or key content changes") }
    var watchInterval by remember { mutableStateOf(DeskWatchInterval.ONE_HOUR) }

    val isBookmarked = remember(bookmarks, webState.url) {
        bookmarks.any { it.url.equals(webState.url, ignoreCase = true) }
    }

    LaunchedEffect(activeTab?.id, activeTab?.url) {
        val tab = activeTab ?: return@LaunchedEffect
        wvController.onPageMetaChanged = { u, t ->
            onUpdateTabMeta(tab.id, u, t)
        }
        if (tab.url.isNotBlank() && !tab.url.equals(webState.url, ignoreCase = true)) {
            wvController.loadUrl(tab.url)
        }
    }

    LaunchedEffect(webState.url) {
        if (!editingAddress && webState.url.isNotBlank()) {
            addressText = webState.url
        }
    }

    BackHandler(enabled = true) {
        when {
            showTabSwitcher -> showTabSwitcher = false
            showAiSheet -> showAiSheet = false
            showWatchSheet -> showWatchSheet = false
            webState.canGoBack -> wvController.goBack()
            else -> onBackToHub()
        }
    }

    if (showWatchSheet) {
        ModalBottomSheet(
            onDismissRequest = { showWatchSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Watch this page",
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 21.sp,
                    color = p.primaryText,
                )
                Text(
                    text = DeskUrlHelper.extractDomain(webState.url),
                    style = MaterialTheme.typography.labelSmall,
                    color = p.secondaryText,
                )
                MimoreTextField(
                    value = watchCondition,
                    onValueChange = { watchCondition = it },
                    label = "Condition",
                    placeholder = "e.g., Price drops under ₹25,000",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeskWatchInterval.entries.forEach { iv ->
                        val active = watchInterval == iv
                        Surface(
                            color = if (active) p.accentSubtle else p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.8.dp, if (active) p.accent else p.hairline),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { watchInterval = iv },
                        ) {
                            Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = iv.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (active) p.accent else p.secondaryText,
                                )
                            }
                        }
                    }
                }
                Text(
                    text = "Uses zero LLM tokens when the page hasn't changed.",
                    style = MaterialTheme.typography.labelSmall,
                    color = p.mutedText,
                )
                Surface(
                    color = p.accent,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clickable {
                            val target = webState.url.ifBlank { activeTab?.url.orEmpty() }
                            if (target.startsWith("http")) {
                                onWatchCurrentUrl(target, watchCondition.trim().ifBlank { "Page changed" }, watchInterval.minutes)
                            }
                            showWatchSheet = false
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "Start watching",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = p.onAccent,
                        )
                    }
                }
            }
        }
    }

    if (showTabSwitcher) {
        ModalBottomSheet(
            onDismissRequest = { showTabSwitcher = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Open tabs (${tabs.size})",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 21.sp,
                        color = p.primaryText,
                    )
                    Surface(
                        color = p.accentSubtle,
                        shape = CircleShape,
                        modifier = Modifier.clickable {
                            showTabSwitcher = false
                            onCreateTab("https://duckduckgo.com/")
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            MimorePlusIcon(tint = p.accent, size = 12.dp)
                            Text("New tab", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = p.accent)
                        }
                    }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.height(300.dp),
                ) {
                    items(tabs, key = { it.id }) { tab ->
                        val isCurrent = tab.id == activeTab?.id
                        Surface(
                            color = if (isCurrent) p.accentSubtle else p.surface,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(0.9.dp, if (isCurrent) p.accent else p.hairline),
                            modifier = Modifier
                                .height(104.dp)
                                .clickable {
                                    onSelectTab(tab)
                                    showTabSwitcher = false
                                },
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = DeskUrlHelper.extractDomain(tab.url),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isCurrent) p.accent else p.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(p.secondaryBackground)
                                            .clickable { onCloseTab(tab.id) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MimoreCloseIcon(tint = p.secondaryText, size = 8.dp)
                                    }
                                }
                                Text(
                                    text = tab.title.ifBlank { tab.url },
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAiSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAiSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = p.elevatedSurface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DeskIcon(tint = p.primaryText, size = 19.dp)
                    Text(
                        text = "Ask or act on this tab",
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 21.sp,
                        color = p.primaryText,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        "Summarize this page" to false,
                        "Extract all prices" to false,
                        "Compare my open tabs" to true,
                        "Find the 128GB variant" to false,
                    ).forEach { (prompt, multiTab) ->
                        Surface(
                            color = p.surface,
                            shape = CircleShape,
                            border = BorderStroke(0.7.dp, p.hairline),
                            modifier = Modifier.clickable {
                                showAiSheet = false
                                controller.askOrActOnActiveTab(prompt, includeAllOpenTabs = multiTab)
                            },
                        ) {
                            Text(
                                text = prompt,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                color = p.primaryText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
                Surface(
                    color = p.surface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.8.dp, p.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (aiInput.isEmpty()) {
                                Text(
                                    text = "Ask Desk to read, find, or compare…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = p.mutedText,
                                )
                            }
                            BasicTextField(
                                value = aiInput,
                                onValueChange = { aiInput = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = p.primaryText),
                                cursorBrush = SolidColor(p.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (aiInput.isNotBlank()) p.accent else p.secondaryBackground)
                                .clickable(enabled = aiInput.isNotBlank()) {
                                    val q = aiInput.trim()
                                    aiInput = ""
                                    showAiSheet = false
                                    controller.askOrActOnActiveTab(q, includeAllOpenTabs = q.contains("compare", true) && tabs.size >= 2)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            ArrowUpwardIcon(tint = if (aiInput.isNotBlank()) p.onAccent else p.mutedText, size = 14.dp)
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Minimal browser top chrome
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBackToHub),
                contentAlignment = Alignment.Center,
            ) {
                MimoreBackIcon(tint = p.primaryText, size = 16.dp)
            }

            Surface(
                color = p.elevatedSurface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(0.7.dp, p.hairline),
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (webState.url.startsWith("https://", true) && !editingAddress) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(p.success),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { editingAddress = true },
                    ) {
                        if (editingAddress) {
                            BasicTextField(
                                value = addressText,
                                onValueChange = { addressText = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.labelMedium.copy(color = p.primaryText),
                                cursorBrush = SolidColor(p.accent),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        editingAddress = false
                                        wvController.loadUrl(DeskUrlHelper.normalizeUrl(addressText))
                                    },
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Text(
                                text = DeskUrlHelper.extractDomain(webState.url.ifBlank { activeTab?.url.orEmpty() }),
                                style = MaterialTheme.typography.labelMedium,
                                color = p.primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Text(
                        text = "↻",
                        color = p.secondaryText,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { wvController.reload() }
                            .padding(horizontal = 4.dp),
                    )
                }
            }

            // Tab count badge -> opens multi-tab grid switcher
            Surface(
                color = p.surface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, p.hairline),
                modifier = Modifier
                    .size(28.dp)
                    .clickable { showTabSwitcher = true },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = tabs.size.coerceAtLeast(1).toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 11.sp),
                        color = p.primaryText,
                    )
                }
            }

            // Bookmark toggle
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable {
                        val u = webState.url.ifBlank { activeTab?.url.orEmpty() }
                        if (u.startsWith("http")) onToggleBookmark(u, webState.title, isBookmarked)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (isBookmarked) "★" else "☆",
                    fontSize = 17.sp,
                    color = if (isBookmarked) p.accent else p.secondaryText,
                )
            }

            // 1-tap Watch action
            Surface(
                color = p.secondaryBackground,
                shape = CircleShape,
                modifier = Modifier.clickable {
                    if (webState.url.startsWith("http") || activeTab?.url?.startsWith("http") == true) {
                        showWatchSheet = true
                    }
                },
            ) {
                Text(
                    text = "Watch",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                )
            }
        }

        if (webState.isLoading) {
            LinearProgressIndicator(
                progress = { (webState.progress / 100f).coerceIn(0.05f, 1f) },
                color = p.accent,
                trackColor = p.hairline,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
            )
        } else {
            HorizontalDivider(thickness = 0.6.dp, color = p.hairline)
        }

        // Live WebView + Floating "Ask / Act" AI Pill
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val webView = remember(wvController) { wvController.ensureWebView() }
            androidx.compose.runtime.key(webView) {
                AndroidView(
                    factory = {
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        webView
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                DisposableEffect(webView) {
                    onDispose {
                        (webView.parent as? ViewGroup)?.removeView(webView)
                    }
                }
            }

            // Compact docked floating "Ask / Act" AI pill
            Surface(
                color = p.elevatedSurface.copy(alpha = 0.97f),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(
                    0.9.dp,
                    if (pillState.pauseReason != null) p.warning.copy(alpha = 0.55f) else p.border,
                ),
                shadowElevation = if (p.isDark) 4.dp else 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
                    .animateContentSize(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val result = pillState.resultCard
                    val pauseReason = pillState.pauseReason
                    when {
                        pillState.isRunning -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                DeskIcon(tint = p.primaryText, size = 16.dp)
                                Text(
                                    text = pillState.statusLine.ifBlank { "Working on page…" },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    color = p.secondaryBackground,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable { controller.stop() },
                                ) {
                                    Text(
                                        text = "Take Over",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = p.primaryText,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                                Text(
                                    text = "Stop",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = p.danger,
                                    modifier = Modifier
                                        .clickable { controller.dismissPill() }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                )
                            }
                        }
                        pauseReason != null -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = pauseReason,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.warning,
                                    maxLines = 2,
                                    modifier = Modifier.weight(1f),
                                )
                                Surface(
                                    color = p.accentSubtle,
                                    shape = CircleShape,
                                    modifier = Modifier.clickable { controller.resumeAfterUserTap() },
                                ) {
                                    Text(
                                        text = "Resume",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = p.accent,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                        result != null -> {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = result.title.ifBlank { "Desk Summary" },
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = p.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    MimoreCloseIcon(
                                        tint = p.mutedText,
                                        size = 11.dp,
                                        modifier = Modifier
                                            .clickable { controller.dismissPill() }
                                            .padding(4.dp),
                                    )
                                }
                                if (result.summary.isNotBlank()) {
                                    Text(
                                        text = result.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = p.secondaryText,
                                        maxLines = 5,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                result.highlights.take(4).forEach { h ->
                                    Text("• $h", style = MaterialTheme.typography.labelSmall, color = p.primaryText)
                                }
                            }
                        }
                        else -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.clickable { showAiSheet = true },
                            ) {
                                DeskIcon(tint = p.accent, size = 16.dp)
                                Text(
                                    text = "Ask or act on this page…",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = p.primaryText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
