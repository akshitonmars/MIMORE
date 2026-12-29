package com.mimore.app.perception

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.mimore.app.brain.HybridVisualCapture
import com.mimore.app.brain.ScreenPerceptionGateway
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.overlay.FloatingHudManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

enum class PerceptionUnavailableReason {
    NONE,
    SERVICE_DISCONNECTED,
    NO_ACTIVE_WINDOW,
}

sealed interface PerceptionState {
    data object Unavailable : PerceptionState
    data class Blocked(val packageName: String, val message: String) : PerceptionState
    data class Ready(val screen: PrunedScreen) : PerceptionState
}

@Singleton
class AccessibilityBridge @Inject constructor(
    private val uiTreePruner: UiTreePruner,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
    private val ocrLabelEnricher: OcrLabelEnricher = OcrLabelEnricher(PiiRedactor(), uiTreePruner),
    private val somRenderer: SomRenderer = SomRenderer(),
    private val floatingHudManager: FloatingHudManager? = null,
) : ScreenPerceptionGateway {
    @Volatile
    private var service: MimoreAccessibilityService? = null

    /**
     * Tracks whether Mimore's MainActivity is genuinely resumed in the foreground.
     * When false, any window reporting package `com.mimore.app` is our own floating HUD overlay
     * and must be ignored when resolving the target foreground app.
     */
    @Volatile
    var isMainActivityResumed: Boolean = false

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _activePackage = MutableStateFlow("")
    val activePackage: StateFlow<String> = _activePackage.asStateFlow()

    private val _blockedBanner = MutableStateFlow<String?>(null)
    val blockedBanner: StateFlow<String?> = _blockedBanner.asStateFlow()

    private val _uiEventVersion = MutableStateFlow(0L)
    private val liveNodeCache = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    @Volatile
    var lastPrunedScreen: PrunedScreen? = null
        private set

    @Volatile
    var lastCapturedDHash: Long? = null
        private set

    @Volatile
    var lastUnavailableReason: PerceptionUnavailableReason = PerceptionUnavailableReason.NONE
        private set

    fun attach(accessibilityService: MimoreAccessibilityService) {
        service = accessibilityService
        _isConnected.value = true
        lastUnavailableReason = PerceptionUnavailableReason.NONE
    }

    fun detach() {
        service = null
        _isConnected.value = false
        clearNodeCache()
    }

    private fun isTransientSystemOrOverlayPackage(pkg: String, ownPackage: String): Boolean {
        if (pkg.isBlank()) return true
        val lower = pkg.lowercase()
        if (lower == "com.android.systemui") return true
        if ((lower == ownPackage.lowercase() || lower == "com.mimore.app") && !isMainActivityResumed) {
            return true
        }
        return false
    }

    private fun resolveActiveAppRoot(svc: MimoreAccessibilityService): AccessibilityNodeInfo? {
        val activeRoot = svc.rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString().orEmpty()
        if (activeRoot != null && !isTransientSystemOrOverlayPackage(activePkg, svc.packageName)) {
            return activeRoot
        }
        return findFallbackApplicationRoot(svc) ?: activeRoot
    }

    fun onForegroundPackageChanged(packageName: String, signals: List<String> = emptyList()) {
        val ownPkg = service?.packageName ?: "com.mimore.app"
        if (isTransientSystemOrOverlayPackage(packageName, ownPkg)) {
            return
        }
        _activePackage.value = packageName
        floatingHudManager?.updateForegroundPackage(packageName)
        val check = hardBlockGuard.evaluate(
            packageName = packageName,
            screenSignals = signals,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        _blockedBanner.value = if (check.isBlocked) check.reason else null
    }

    @Volatile
    private var lastUiEventAtMs: Long = 0L

    fun notifyUiEvent() {
        lastUiEventAtMs = System.currentTimeMillis()
        _uiEventVersion.value = _uiEventVersion.value + 1L
    }

    override suspend fun awaitUiTransition(maxWaitMs: Long, minWaitMs: Long) {
        if (maxWaitMs <= 0L) return
        val startVersion = _uiEventVersion.value
        val debounceMs = 250L
        val floor = minWaitMs.coerceAtMost(maxWaitMs)
        kotlinx.coroutines.delay(floor)
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + (maxWaitMs - floor).coerceAtLeast(0L)
        val pollMs = 35L
        var sawEvent = _uiEventVersion.value > startVersion
        while (System.currentTimeMillis() < deadline) {
            if (_uiEventVersion.value > startVersion) {
                sawEvent = true
            }
            val quietFor = System.currentTimeMillis() - lastUiEventAtMs
            if (sawEvent && quietFor >= debounceMs) {
                return
            }
            kotlinx.coroutines.delay(pollMs)
        }
    }

    override fun unavailableReason(): PerceptionUnavailableReason = lastUnavailableReason

    override fun captureScreen(): PerceptionState {
        val svc = service
        if (svc == null) {
            lastUnavailableReason = PerceptionUnavailableReason.SERVICE_DISCONNECTED
            return PerceptionState.Unavailable
        }
        val root = resolveActiveAppRoot(svc)
        if (root == null) {
            lastUnavailableReason = PerceptionUnavailableReason.NO_ACTIVE_WINDOW
            return PerceptionState.Unavailable
        }
        lastUnavailableReason = PerceptionUnavailableReason.NONE
        val pkg = root.packageName?.toString().orEmpty()

        val signals = collectQuickSignals(root)
        val blockCheck = hardBlockGuard.evaluate(
            packageName = pkg,
            screenSignals = signals,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        if (blockCheck.isBlocked) {
            _blockedBanner.value = blockCheck.reason
            clearNodeCache()
            return PerceptionState.Blocked(pkg, blockCheck.reason ?: HardBlockGuard.PAUSED_MESSAGE)
        }
        _blockedBanner.value = null

        val (screenW, screenH) = getScreenDimensions()
        val appLabel = resolveAppLabel(svc, pkg)
        val rawTree = svc.snapshotNode(root, depth = 0)
        val pruned = uiTreePruner.prune(
            root = rawTree,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
            appName = appLabel,
            keyboardOpen = isImeVisible(),
        )
        lastPrunedScreen = pruned
        rebuildLiveNodeCache(root, pruned.nodeTargets)
        return PerceptionState.Ready(pruned)
    }

    override suspend fun captureCompressedScreenshot(): ByteArray? {
        val svc = service ?: return null
        val activeRoot = resolveActiveAppRoot(svc)
        val pkg = activeRoot?.packageName?.toString().orEmpty()
        val signals = activeRoot?.let(::collectQuickSignals).orEmpty()
        if (hardBlockGuard.evaluate(
                packageName = pkg,
                screenSignals = signals,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            ).isBlocked
        ) {
            _blockedBanner.value = HardBlockGuard.PAUSED_MESSAGE
            return null
        }
        val bitmap = captureBitmapWithoutHud(svc) ?: return null
        return try {
            lastPrunedScreen?.passwordBounds?.let { somRenderer.redactPasswordRegionsInPlace(bitmap, it) }
            val result = somRenderer.renderSomJpeg(
                redactedBitmap = bitmap,
                screen = lastPrunedScreen ?: PrunedScreen(
                    packageName = pkg,
                    nodes = emptyList(),
                    nodeTargets = emptyMap(),
                    compactText = "",
                    screenHash = "",
                    structuralFingerprint = "",
                    clickableCount = 0,
                    estimatedTokens = 0,
                ),
            )
            result.jpegBytes
        } finally {
            bitmap.recycle()
        }
    }

    override suspend fun captureHybridVisual(
        screen: PrunedScreen,
        renderSom: Boolean,
        runOcr: Boolean,
    ): HybridVisualCapture {
        val shouldRunOcr = runOcr && ocrLabelEnricher.needsOcr(screen)
        if (!renderSom && !shouldRunOcr) {
            return HybridVisualCapture(screen = screen, somJpegBytes = null, ocrEnriched = false)
        }
        val svc = service ?: return HybridVisualCapture(screen = screen)
        val activeRoot = resolveActiveAppRoot(svc)
        val pkg = activeRoot?.packageName?.toString().orEmpty()
        val signals = activeRoot?.let(::collectQuickSignals).orEmpty()
        if (hardBlockGuard.evaluate(
                packageName = pkg,
                screenSignals = signals,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            ).isBlocked
        ) {
            _blockedBanner.value = HardBlockGuard.PAUSED_MESSAGE
            return HybridVisualCapture(screen = screen)
        }
        val captureStartMs = System.currentTimeMillis()
        val bitmap = captureBitmapWithoutHud(svc) ?: return HybridVisualCapture(screen = screen)
        val captureMs = (System.currentTimeMillis() - captureStartMs).coerceAtLeast(1L)
        var workBitmap: android.graphics.Bitmap? = null
        return try {
            // Mandatory local password blackout BEFORE dHash, downscaling, OCR, or SoM encoding.
            somRenderer.redactPasswordRegionsInPlace(bitmap, screen.passwordBounds)
            val srcW = bitmap.width.coerceAtLeast(1)
            val scale = if (srcW > SomRenderer.TARGET_WIDTH_PX) {
                SomRenderer.TARGET_WIDTH_PX.toFloat() / srcW.toFloat()
            } else {
                1f
            }
            val ocrBitmap = if (scale < 1f) {
                val dstH = (bitmap.height * scale).toInt().coerceAtLeast(1)
                workBitmap = android.graphics.Bitmap.createScaledBitmap(bitmap, SomRenderer.TARGET_WIDTH_PX, dstH, true)
                workBitmap!!
            } else {
                bitmap
            }
            val frameHash = runCatching { ScreenDiffGuard.computeDHash(ocrBitmap) }.getOrNull()
            lastCapturedDHash = frameHash
            val ocrStartMs = System.currentTimeMillis()
            val enrichedScreen = if (shouldRunOcr) {
                ocrLabelEnricher.enrichFromBitmap(screen, ocrBitmap, coordScale = scale)
            } else {
                screen
            }
            val ocrMs = if (shouldRunOcr) (System.currentTimeMillis() - ocrStartMs).coerceAtLeast(1L) else 0L
            if (enrichedScreen !== screen) {
                lastPrunedScreen = enrichedScreen
            }
            val somBytes = if (renderSom) {
                somRenderer.renderSomJpeg(bitmap, enrichedScreen).jpegBytes
            } else {
                null
            }
            HybridVisualCapture(
                screen = enrichedScreen,
                somJpegBytes = somBytes,
                ocrEnriched = enrichedScreen.ocrEnrichedCount > screen.ocrEnrichedCount,
                captureMs = captureMs,
                ocrMs = ocrMs,
                dHash = frameHash,
            )
        } catch (_: Throwable) {
            HybridVisualCapture(screen = screen, captureMs = captureMs)
        } finally {
            workBitmap?.recycle()
            bitmap.recycle()
        }
    }

    override suspend fun captureDHash(): Long? {
        val svc = service ?: return null
        val activeRoot = resolveActiveAppRoot(svc)
        val pkg = activeRoot?.packageName?.toString().orEmpty()
        val signals = activeRoot?.let(::collectQuickSignals).orEmpty()
        if (hardBlockGuard.evaluate(
                packageName = pkg,
                screenSignals = signals,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            ).isBlocked
        ) {
            return null
        }
        val bitmap = captureBitmapWithoutHud(svc) ?: return null
        return try {
            lastPrunedScreen?.passwordBounds?.let { somRenderer.redactPasswordRegionsInPlace(bitmap, it) }
            val hash = ScreenDiffGuard.computeDHash(bitmap)
            lastCapturedDHash = hash
            hash
        } catch (_: Throwable) {
            null
        } finally {
            bitmap.recycle()
        }
    }

    override suspend fun awaitVisualStability(maxWaitMs: Long, debounceMs: Long): Long? {
        val cappedMax = maxWaitMs.coerceAtMost(2200L)
        awaitUiTransition(maxWaitMs = debounceMs.coerceAtMost(cappedMax), minWaitMs = debounceMs.coerceAtMost(120L))
        var prevHash = captureDHash() ?: return null
        var elapsed = debounceMs
        val stepDelay = 250L
        while (elapsed < cappedMax) {
            kotlinx.coroutines.delay(stepDelay)
            elapsed += stepDelay
            val nextHash = captureDHash() ?: return prevHash
            val isLoading = lastPrunedScreen?.isLoading == true
            val stillMoving = ScreenDiffGuard.hammingDistance(prevHash, nextHash) > ScreenDiffGuard.ANIMATION_HAMMING_THRESHOLD
            if (!isLoading && !stillMoving) {
                return nextHash
            }
            prevHash = nextHash
        }
        return prevHash
    }

    private suspend fun captureBitmapWithoutHud(svc: MimoreAccessibilityService): android.graphics.Bitmap? {
        val hud = floatingHudManager
        if (hud != null) {
            hud.setTemporarilyHiddenForCapture(true)
            // Wait ~80ms (2 display frames) so SurfaceFlinger flushes INVISIBLE before takeScreenshot().
            kotlinx.coroutines.delay(80L)
        }
        return try {
            svc.takeRawScreenshotBitmap()
        } finally {
            hud?.setTemporarilyHiddenForCapture(false)
        }
    }

    private fun resolveAppLabel(svc: MimoreAccessibilityService, packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            val pm = svc.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(packageName.substringAfterLast('.'))
    }

    fun getLiveNode(nodeId: Int): AccessibilityNodeInfo? {
        val cached = liveNodeCache[nodeId]
        if (cached != null && cached.refresh()) {
            return cached
        }
        val target = lastPrunedScreen?.nodeTargets?.get(nodeId) ?: return null
        val root = service?.let(::resolveActiveAppRoot) ?: return null
        return findNodeByBounds(root, target.bounds, target.className)
    }

    fun findScrollableNode(preferredNodeId: Int?): AccessibilityNodeInfo? {
        if (preferredNodeId != null) {
            val preferred = getLiveNode(preferredNodeId)
            if (preferred?.isScrollable == true) return preferred
        }
        val root = service?.let(::resolveActiveAppRoot) ?: return null
        return findFirstScrollable(root)
    }

    suspend fun dispatchTapGesture(x: Float, y: Float, durationMs: Long = 70L): Boolean {
        val svc = service ?: return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGesture(svc, GestureDescription.Builder().addStroke(stroke).build())
    }

    fun copyToClipboard(text: String) {
        val svc = service ?: return
        runCatching {
            val cm = svc.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("mimore_input", text))
        }
    }

    fun getClipboardText(): String? {
        val svc = service ?: return null
        return runCatching {
            val cm = svc.getSystemService(android.content.ClipboardManager::class.java)
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(svc)?.toString()
        }.getOrNull()
    }

    fun clearClipboard() {
        val svc = service ?: return
        runCatching {
            val cm = svc.getSystemService(android.content.ClipboardManager::class.java)
            cm?.clearPrimaryClip()
        }
    }

    suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 320L,
    ): Boolean {
        val svc = service ?: return false
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchGesture(svc, GestureDescription.Builder().addStroke(stroke).build())
    }

    fun performGlobalBack(): Boolean {
        return service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true
    }

    fun performGlobalHome(): Boolean {
        return service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true
    }

    fun getScreenDimensions(): Pair<Int, Int> {
        val metrics = service?.resources?.displayMetrics
        return (metrics?.widthPixels ?: 1080) to (metrics?.heightPixels ?: 2400)
    }

    fun isImeVisible(): Boolean {
        val svc = service ?: return false
        return runCatching {
            svc.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }.getOrDefault(false)
    }

    fun findFocusedEditableNode(): AccessibilityNodeInfo? {
        val root = service?.let(::resolveActiveAppRoot) ?: return null
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30) return null
            if (node.isEditable && node.isVisibleToUser && node.isFocused) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
    }

    fun findFirstFocusedEditableNode(): AccessibilityNodeInfo? {
        val root = service?.let(::resolveActiveAppRoot) ?: return null
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30) return null
            if (node.isEditable && node.isVisibleToUser && node.isFocused) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)?.let { return it }
            }
            return null
        }
        walk(root, 0)?.let { return it }

        fun findAnyEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 30) return null
            if (node.isEditable && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                findAnyEditable(child, depth + 1)?.let { return it }
            }
            return null
        }
        return findAnyEditable(root, 0)
    }

    private suspend fun dispatchGesture(
        svc: MimoreAccessibilityService,
        gesture: GestureDescription,
    ): Boolean = suspendCancellableCoroutine { cont ->
        val dispatched = svc.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null,
        )
        if (!dispatched && cont.isActive) {
            cont.resume(false)
        }
    }

    private fun collectQuickSignals(root: AccessibilityNodeInfo): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (out.size >= 25 || depth > 8) return
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
            node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(out::add)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    private fun rebuildLiveNodeCache(
        root: AccessibilityNodeInfo,
        targets: Map<Int, NodeTarget>,
    ) {
        clearNodeCache()
        for ((id, target) in targets) {
            findNodeByBounds(root, target.bounds, target.className)?.let { matched ->
                liveNodeCache[id] = matched
            }
        }
    }

    private fun findNodeByBounds(
        node: AccessibilityNodeInfo,
        targetBounds: NodeBounds,
        className: String,
        depth: Int = 0,
    ): AccessibilityNodeInfo? {
        if (depth > 40) return null
        val rect = android.graphics.Rect()
        node.getBoundsInScreen(rect)
        if (rect.left == targetBounds.left &&
            rect.top == targetBounds.top &&
            rect.right == targetBounds.right &&
            rect.bottom == targetBounds.bottom &&
            node.className?.toString() == className
        ) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findNodeByBounds(child, targetBounds, className, depth + 1)
            if (match != null) return match
        }
        return null
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 35) return null
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findFirstScrollable(child, depth + 1)
            if (match != null) return match
        }
        return null
    }

    private fun findFallbackApplicationRoot(svc: MimoreAccessibilityService): AccessibilityNodeInfo? {
        return runCatching {
            val windows = svc.windows.orEmpty()
            val candidates = windows
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedWith(
                    compareByDescending<AccessibilityWindowInfo> { it.isActive }
                        .thenByDescending { it.isFocused },
                )
            for (win in candidates) {
                val root = win.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                if (!isTransientSystemOrOverlayPackage(pkg, svc.packageName)) {
                    return@runCatching root
                }
            }
            candidates
                .firstOrNull { win ->
                    val p = win.root?.packageName?.toString().orEmpty().lowercase()
                    p.isNotBlank() && p != "com.android.systemui" && p != svc.packageName.lowercase() && p != "com.mimore.app"
                }
                ?.root
        }.getOrNull()
    }

    private fun clearNodeCache() {
        liveNodeCache.clear()
    }
}
