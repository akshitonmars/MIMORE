package com.mimore.app.perception

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.mimore.app.brain.UiActionGateway
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.overlay.HudCollisionController
import com.mimore.app.security.LocalSecretVault
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

enum class ScrollDirection {
    UP,
    DOWN,
}

sealed interface ActionResult {
    data class Success(val detail: String) : ActionResult
    data class Blocked(val reason: String) : ActionResult
    data class Failed(val reason: String, val isStaleTarget: Boolean = false) : ActionResult
}

@Singleton
class ActionExecutor @Inject constructor(
    private val accessibilityBridge: AccessibilityBridge,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
    private val localSecretVault: LocalSecretVault? = null,
    private val hudCollisionController: HudCollisionController? = null,
) : UiActionGateway {
    @Volatile
    var lastTapNormalizedXY: Pair<Float, Float>? = null
        private set

    @Volatile
    var lastDiffHamming: Int? = null
        private set

    override fun lastTapNormalizedXY(): Pair<Float, Float>? = lastTapNormalizedXY

    override fun lastDiffHamming(): Int? = lastDiffHamming

    override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
        lastTapNormalizedXY = null
        checkBlocked()?.let { return it }
        val plannedScreen = accessibilityBridge.lastPrunedScreen
        val preTarget = plannedScreen?.nodeTargets?.get(nodeId)
        val (screenW, screenH) = accessibilityBridge.getScreenDimensions()

        // Virtual OCR nodes bypass live AccessibilityNodeInfo lookup and tap center via gesture.
        if (preTarget?.isVirtualOcr == true && preTarget.bounds.isValidArea) {
            val targetRect = preTarget.bounds.toAndroidRect()
            hudCollisionController?.ensureClearForTarget(targetRect)
            val cx = preTarget.bounds.centerX.toFloat()
            val cy = preTarget.bounds.centerY.toFloat()
            lastTapNormalizedXY = (cx / screenW.coerceAtLeast(1)) to (cy / screenH.coerceAtLeast(1))
            val beforeHash = accessibilityBridge.captureDHash()
            val tapped = accessibilityBridge.dispatchTapGesture(cx, cy, durationMs = 70L)
            if (!tapped) {
                return ActionResult.Failed("Virtual OCR gesture tap failed for #$nodeId")
            }
            if (beforeHash != null) {
                delay(400)
                val afterHash = accessibilityBridge.captureDHash()
                if (afterHash != null) {
                    val dist = ScreenDiffGuard.hammingDistance(beforeHash, afterHash)
                    lastDiffHamming = dist
                    if (ScreenDiffGuard.isSameVisualFrame(beforeHash, afterHash)) {
                        // Tiny (+4px, +4px) micro-offset gesture retry for edge-sensitive Flutter/Canvas buttons
                        accessibilityBridge.dispatchTapGesture(cx + 4f, cy + 4f, durationMs = 70L)
                    }
                }
            }
            return ActionResult.Success("Gesture-tapped virtual OCR node #$nodeId")
        }

        val resolvedId = when (val check = validateAndResolveTarget(expectedScreenHash, nodeId)) {
            is TargetResolution.Ready -> check.nodeId ?: nodeId
            is TargetResolution.Abort -> return check.result
        }

        val preHash = accessibilityBridge.lastPrunedScreen?.screenHash
        val target = accessibilityBridge.lastPrunedScreen?.nodeTargets?.get(resolvedId)
        val liveNode = accessibilityBridge.getLiveNode(resolvedId)
        val beforeDHash = accessibilityBridge.lastCapturedDHash ?: if (plannedScreen?.isEmptyOrUnclickable == true) {
            accessibilityBridge.captureDHash()
        } else {
            null
        }

        if (target != null && target.bounds.isValidArea) {
            lastTapNormalizedXY = (target.bounds.centerX.toFloat() / screenW.coerceAtLeast(1)) to
                (target.bounds.centerY.toFloat() / screenH.coerceAtLeast(1))
            hudCollisionController?.ensureClearForTarget(target.bounds.toAndroidRect())
        } else if (liveNode != null) {
            val liveRect = Rect()
            liveNode.getBoundsInScreen(liveRect)
            hudCollisionController?.ensureClearForTarget(liveRect)
        }

        // Click Fallback Cascade:
        // 1) ACTION_CLICK on node
        // 2) Walk up to 3 parent levels for clickable ancestor ONLY when target is NOT a small
        //    inline action button (ADD, +, -, Buy, Share, Like, Close) or much smaller than parent.
        // 3) 70ms dispatchGesture() at center of boundsInScreen (+4px,+4px retry if dHash unchanged)
        val targetLabel = listOfNotNull(
            target?.rawText,
            target?.contentDescription,
            liveNode?.text?.toString(),
            liveNode?.contentDescription?.toString(),
        ).joinToString(" ")
        val isInlineButton = isInlineActionButton(targetLabel) ||
            (liveNode != null && isMuchSmallerThanClickableParent(liveNode))

        var actionLabel = ""
        if (liveNode != null) {
            if (liveNode.isClickable && liveNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                actionLabel = "Tapped node #$resolvedId"
            } else if (!isInlineButton && performClickAncestor(liveNode, maxHops = 3)) {
                actionLabel = "Tapped ancestor of node #$resolvedId"
            }
        }

        if (actionLabel.isEmpty() && target != null && target.bounds.isValidArea) {
            val tapped = accessibilityBridge.dispatchTapGesture(
                target.bounds.centerX.toFloat(),
                target.bounds.centerY.toFloat(),
                durationMs = 70L,
            )
            if (tapped) {
                actionLabel = if (isInlineButton) {
                    "Gesture-tapped inline button #$resolvedId"
                } else {
                    "Gesture-tapped node #$resolvedId"
                }
            }
        }

        if (actionLabel.isEmpty()) {
            return ActionResult.Failed("Node #$resolvedId not found or could not be tapped")
        }

        // Instant local post-tap verification capped tightly so exec stays <= 1400ms total.
        val execStartMs = System.currentTimeMillis()
        if (beforeDHash != null && target != null && target.bounds.isValidArea) {
            delay(250)
            val freshXmlHash = (accessibilityBridge.captureScreen() as? PerceptionState.Ready)?.screen?.screenHash
            val remainingBudgetMs = MAX_EXEC_VERIFY_MS - (System.currentTimeMillis() - execStartMs)
            if (freshXmlHash == preHash && remainingBudgetMs > 250L) {
                val afterDHash = kotlinx.coroutines.withTimeoutOrNull(remainingBudgetMs.coerceAtMost(500L)) {
                    accessibilityBridge.captureDHash()
                }
                if (afterDHash != null) {
                    val dist = ScreenDiffGuard.hammingDistance(beforeDHash, afterDHash)
                    lastDiffHamming = dist
                    if (ScreenDiffGuard.isSameVisualFrame(beforeDHash, afterDHash)) {
                        val cx = target.bounds.centerX.toFloat()
                        val cy = target.bounds.centerY.toFloat()
                        val retried = accessibilityBridge.dispatchTapGesture(cx, cy, durationMs = 70L)
                            || accessibilityBridge.dispatchTapGesture(cx + 4f, cy + 4f, durationMs = 70L)
                        if (retried) {
                            return ActionResult.Success("$actionLabel (local gesture fallback)")
                        }
                    }
                }
            }
        }

        return ActionResult.Success(actionLabel)
    }

    override suspend fun tapNormalizedCoordinates(
        xPct: Float,
        yPct: Float,
        expectedScreenHash: String?,
    ): ActionResult {
        lastTapNormalizedXY = null
        checkBlocked()?.let { return it }
        when (val check = validateAndResolveTarget(expectedScreenHash, null, allowCoordinateContinuity = true)) {
            is TargetResolution.Ready -> Unit
            is TargetResolution.Abort -> return check.result
        }
        val (width, height) = accessibilityBridge.getScreenDimensions()
        val x = (xPct.coerceIn(0.02f, 0.98f) * width)
        val y = (yPct.coerceIn(0.02f, 0.98f) * height)
        hudCollisionController?.ensureClearForTarget(
            Rect((x - 16f).toInt(), (y - 16f).toInt(), (x + 16f).toInt(), (y + 16f).toInt()),
        )
        lastTapNormalizedXY = xPct.coerceIn(0.02f, 0.98f) to yPct.coerceIn(0.02f, 0.98f)
        val tapped = accessibilityBridge.dispatchTapGesture(x, y, durationMs = 70L)
        return if (tapped) {
            ActionResult.Success("Tapped coordinates (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)")
        } else {
            ActionResult.Failed("Coordinate tap failed at (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)")
        }
    }

    override suspend fun typeText(
        nodeId: Int,
        text: String,
        submit: Boolean,
        expectedScreenHash: String?,
    ): ActionResult {
        lastTapNormalizedXY = null
        checkBlocked()?.let { return it }
        val resolvedId = when (val check = validateAndResolveTarget(expectedScreenHash, nodeId)) {
            is TargetResolution.Ready -> check.nodeId ?: nodeId
            is TargetResolution.Abort -> return check.result
        }

        val targetNode = accessibilityBridge.getLiveNode(resolvedId)
            ?: return ActionResult.Failed("Input target #$resolvedId is no longer on the observed screen")

        val inputRect = Rect()
        targetNode.getBoundsInScreen(inputRect)
        hudCollisionController?.ensureClearForTarget(inputRect)

        // A real editable descendant is acceptable only when it belongs to the selected target.
        // Otherwise open the selected search/container control and require a focused input.
        var editableNode: AccessibilityNodeInfo? = if (targetNode.isEditable) {
            targetNode
        } else {
            findEditableChild(targetNode)
        }

        if (editableNode == null) {
            // Never tap obvious microphone/voice-recording buttons when trying to type text.
            val nodeMeta = listOfNotNull(
                targetNode.text?.toString(),
                targetNode.contentDescription?.toString(),
                targetNode.viewIdResourceName?.substringAfterLast('/'),
            ).joinToString(" ").lowercase()
            val isVoiceOrMicButton = listOf("recording", "voice typing", "microphone", "dictate", "voice note", "voice search", "speak now")
                .any { nodeMeta.contains(it) }
            if (isVoiceOrMicButton) {
                return ActionResult.Failed("Refused to type into voice/recording button #$resolvedId")
            }
            if (!performClickOrAncestor(targetNode)) {
                return ActionResult.Failed("Could not open input control #$nodeId")
            }
            delay(420)
            editableNode = accessibilityBridge.findFocusedEditableNode()
                ?: return ActionResult.Failed("Input control opened, but no focused text field appeared")
        }

        if (!editableNode.isVisibleToUser || !editableNode.isEnabled || !editableNode.isEditable) {
            return ActionResult.Failed("Selected input target is not an enabled editable field")
        }

        // Resolve ephemeral local secret placeholders (e.g. {{USER_PHONE_1}}) strictly on-device
        // right before injection; never echo resolved value into returned logs/detail strings.
        val resolvedText = localSecretVault?.resolveForLocalExecution(text) ?: text

        // 2-Stage Type Cascade:
        // Stage 1: Focus + ACTION_SET_TEXT, wait 150ms, verify node.text actually stuck.
        // Stage 2: If empty/rejected, copy to ClipboardManager (cleared/restored for sensitive input),
        //          tap center of node to focus, fire ACTION_PASTE.
        editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, resolvedText)
        }
        val setOk = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        delay(150)
        editableNode.refresh()
        val currentText = editableNode.text?.toString().orEmpty()
        val needsPasteFallback = !setOk || (resolvedText.isNotBlank() && currentText.isBlank())
        var usedPasteFallback = false
        if (needsPasteFallback) {
            val isSensitive = editableNode.isPassword ||
                resolvedText != text ||
                resolvedText.matches(Regex("""^\d{4,6}$""")) ||
                resolvedText.matches(Regex("""^[6-9]\d{9}$"""))
            val prevClip = if (!isSensitive) accessibilityBridge.getClipboardText() else null
            accessibilityBridge.copyToClipboard(resolvedText)
            val rect = android.graphics.Rect()
            editableNode.getBoundsInScreen(rect)
            if (rect.width() > 0 && rect.height() > 0) {
                accessibilityBridge.dispatchTapGesture(rect.centerX().toFloat(), rect.centerY().toFloat(), durationMs = 70L)
                delay(80)
            }
            editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val pasted = editableNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            if (isSensitive) {
                accessibilityBridge.clearClipboard()
            } else if (prevClip != null) {
                accessibilityBridge.copyToClipboard(prevClip)
            }
            if (!pasted && !setOk) {
                return ActionResult.Failed("Failed to type or paste text into selected input #$resolvedId")
            }
            usedPasteFallback = pasted
        }

        if (submit) {
            delay(180)
            val submitted = editableNode.performAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id,
            )
            if (!submitted) {
                return ActionResult.Failed("Text was entered, but the input did not accept submit")
            }
        }

        val suffix = if (usedPasteFallback) " (paste fallback)" else ""
        return ActionResult.Success(
            if (submit) "Typed into selected input and submitted$suffix" else "Typed into selected input #$resolvedId$suffix",
        )
    }

    override suspend fun typeTextFocused(
        text: String,
        submit: Boolean,
        expectedScreenHash: String?,
    ): ActionResult {
        lastTapNormalizedXY = null
        checkBlocked()?.let { return it }
        val editableNode = accessibilityBridge.findFirstFocusedEditableNode()
            ?: return ActionResult.Failed("No focused or visible editable field found for type#null")
        val focusedRect = Rect()
        editableNode.getBoundsInScreen(focusedRect)
        hudCollisionController?.ensureClearForTarget(focusedRect)
        if (!editableNode.isVisibleToUser || !editableNode.isEnabled || !editableNode.isEditable) {
            return ActionResult.Failed("Focused input target is not an enabled editable field")
        }
        val resolvedText = localSecretVault?.resolveForLocalExecution(text) ?: text
        editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, resolvedText)
        }
        val setOk = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        delay(150)
        editableNode.refresh()
        val currentText = editableNode.text?.toString().orEmpty()
        var usedPasteFallback = false
        if (!setOk || (resolvedText.isNotBlank() && currentText.isBlank())) {
            val isSensitive = editableNode.isPassword ||
                resolvedText != text ||
                resolvedText.matches(Regex("""^\d{4,6}$""")) ||
                resolvedText.matches(Regex("""^[6-9]\d{9}$"""))
            val prevClip = if (!isSensitive) accessibilityBridge.getClipboardText() else null
            accessibilityBridge.copyToClipboard(resolvedText)
            val pasted = editableNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            if (isSensitive) {
                accessibilityBridge.clearClipboard()
            } else if (prevClip != null) {
                accessibilityBridge.copyToClipboard(prevClip)
            }
            if (!pasted && !setOk) {
                return ActionResult.Failed("Failed to type or paste text into focused input")
            }
            usedPasteFallback = pasted
        }
        if (submit) {
            delay(180)
            editableNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        val suffix = if (usedPasteFallback) " (paste fallback)" else ""
        return ActionResult.Success(
            if (submit) "Typed into focused input and submitted$suffix" else "Typed into focused input$suffix",
        )
    }

    override suspend fun scroll(
        direction: ScrollDirection,
        nodeId: Int?,
        expectedScreenHash: String?,
    ): ActionResult {
        lastTapNormalizedXY = null
        checkBlocked()?.let { return it }
        val resolvedScrollId = when (
            val check = validateAndResolveTarget(expectedScreenHash, nodeId, allowScrollDrift = true)
        ) {
            is TargetResolution.Ready -> check.nodeId
            is TargetResolution.Abort -> return check.result
        }

        val scrollable = accessibilityBridge.findScrollableNode(resolvedScrollId)
        if (scrollable != null) {
            val action = when (direction) {
                ScrollDirection.DOWN -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ScrollDirection.UP -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollable.performAction(action)) {
                return ActionResult.Success("Scrolled $direction")
            }
        }

        // Fallback smooth 380ms swipe in the safe center-left lane (x=45%) so we never
        // accidentally phantom-tap right-aligned ADD buttons (x=80%-95%).
        val (width, height) = accessibilityBridge.getScreenDimensions()
        val x = width * SAFE_SCROLL_LANE_X_RATIO
        val (startY, endY) = when (direction) {
            ScrollDirection.DOWN -> (height * 0.75f) to (height * 0.28f)
            ScrollDirection.UP -> (height * 0.28f) to (height * 0.75f)
        }
        hudCollisionController?.ensureClearForTarget(
            Rect((x - 24f).toInt(), (startY - 24f).toInt(), (x + 24f).toInt(), (startY + 24f).toInt()),
        )
        val swiped = accessibilityBridge.dispatchSwipeGesture(x, startY, x, endY, durationMs = SCROLL_SWIPE_DURATION_MS)
        return if (swiped) {
            ActionResult.Success("Swiped $direction")
        } else {
            ActionResult.Failed("Scroll $direction failed")
        }
    }

    override fun back(): ActionResult {
        lastTapNormalizedXY = null
        checkBlocked()?.let { return it }
        return if (accessibilityBridge.performGlobalBack()) {
            ActionResult.Success("Navigated back")
        } else {
            ActionResult.Failed("Global back action failed")
        }
    }

    override fun home(): ActionResult {
        lastTapNormalizedXY = null
        return if (accessibilityBridge.performGlobalHome()) {
            ActionResult.Success("Navigated home")
        } else {
            ActionResult.Failed("Global home action failed")
        }
    }

    private sealed interface TargetResolution {
        data class Ready(val nodeId: Int?) : TargetResolution
        data class Abort(val result: ActionResult) : TargetResolution
    }

    private suspend fun validateAndResolveTarget(
        expectedScreenHash: String?,
        plannedNodeId: Int?,
        allowScrollDrift: Boolean = false,
        allowCoordinateContinuity: Boolean = false,
    ): TargetResolution {
        if (expectedScreenHash.isNullOrBlank()) return TargetResolution.Ready(plannedNodeId)
        val plannedScreen = accessibilityBridge.lastPrunedScreen
        var perception = accessibilityBridge.captureScreen()
        if (perception is PerceptionState.Unavailable) {
            delay(140)
            perception = accessibilityBridge.captureScreen()
        }
        return when (perception) {
            is PerceptionState.Ready -> {
                when (
                    val continuity = TargetContinuityResolver.verifyAndResolve(
                        plannedScreen = plannedScreen,
                        plannedNodeId = plannedNodeId,
                        expectedScreenHash = expectedScreenHash,
                        freshScreen = perception.screen,
                        allowScrollDrift = allowScrollDrift,
                        allowCoordinateContinuity = allowCoordinateContinuity,
                    )
                ) {
                    is TargetContinuityResult.Matched -> TargetResolution.Ready(continuity.resolvedNodeId)
                    is TargetContinuityResult.Drifted -> TargetResolution.Abort(
                        ActionResult.Failed(continuity.reason, isStaleTarget = true),
                    )
                }
            }
            is PerceptionState.Blocked -> TargetResolution.Abort(ActionResult.Blocked(perception.message))
            PerceptionState.Unavailable -> TargetResolution.Abort(
                ActionResult.Failed("Could not refresh the active window before acting", isStaleTarget = true),
            )
        }
    }

    private fun NodeBounds.toAndroidRect(): Rect = Rect(left, top, right, bottom)

    private fun checkBlocked(): ActionResult.Blocked? {
        val pkg = accessibilityBridge.activePackage.value
        val guard = hardBlockGuard.evaluate(
            packageName = pkg,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        return if (guard.isBlocked) {
            ActionResult.Blocked(guard.reason ?: HardBlockGuard.PAUSED_MESSAGE)
        } else {
            null
        }
    }

    private fun isMuchSmallerThanClickableParent(node: AccessibilityNodeInfo): Boolean {
        val childRect = android.graphics.Rect()
        node.getBoundsInScreen(childRect)
        val childArea = (childRect.width().toLong() * childRect.height().toLong()).coerceAtLeast(1L)
        var current: AccessibilityNodeInfo? = node.parent
        var hops = 0
        while (current != null && hops < 3) {
            if (current.isClickable) {
                val parentRect = android.graphics.Rect()
                current.getBoundsInScreen(parentRect)
                val parentArea = (parentRect.width().toLong() * parentRect.height().toLong()).coerceAtLeast(1L)
                return isSignificantlySmallerArea(childArea, parentArea)
            }
            current = current.parent
            hops++
        }
        return false
    }

    private fun performClickAncestor(node: AccessibilityNodeInfo, maxHops: Int = 3): Boolean {
        var current: AccessibilityNodeInfo? = node.parent
        var hops = 0
        while (current != null && hops < maxHops) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            current = current.parent
            hops++
        }
        return false
    }

    private fun performClickOrAncestor(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return true
        }
        if (performClickAncestor(node, maxHops = 3)) {
            return true
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findEditableChild(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 6) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val match = findEditableChild(child, depth + 1)
            if (match != null) return match
        }
        return null
    }

    companion object {
        private const val INLINE_SMALLER_AREA_RATIO = 0.45f
        private const val SAFE_SCROLL_LANE_X_RATIO = 0.45f
        private const val SCROLL_SWIPE_DURATION_MS = 380L
        private const val MAX_EXEC_VERIFY_MS = 1400L
        private val INLINE_ACTION_WORD_REGEX = Regex(
            """\b(?:add|add\s+to\s+cart|add\s+item|buy|buy\s+now|share|like|close|remove)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val INLINE_SYMBOL_REGEX = Regex("""(?:^|\s)[+\-](?:\s|$)""")

        fun isInlineActionButton(label: String?): Boolean {
            val trimmed = label?.trim().orEmpty()
            if (trimmed.isEmpty()) return false
            return INLINE_ACTION_WORD_REGEX.containsMatchIn(trimmed) ||
                INLINE_SYMBOL_REGEX.containsMatchIn(trimmed)
        }

        fun isSignificantlySmallerArea(childArea: Long, parentArea: Long): Boolean {
            if (childArea <= 0L || parentArea <= 0L) return false
            return childArea.toFloat() < (parentArea.toFloat() * INLINE_SMALLER_AREA_RATIO)
        }
    }
}
