package com.mimore.app.perception

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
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
    data class Failed(val reason: String) : ActionResult
}

@Singleton
class ActionExecutor @Inject constructor(
    private val accessibilityBridge: AccessibilityBridge,
    private val hardBlockGuard: HardBlockGuard,
) {
    suspend fun tap(nodeId: Int): ActionResult {
        checkBlocked()?.let { return it }

        val target = accessibilityBridge.lastPrunedScreen?.nodeTargets?.get(nodeId)
        val liveNode = accessibilityBridge.getLiveNode(nodeId)

        if (liveNode != null) {
            val clicked = performClickOrAncestor(liveNode)
            if (clicked) {
                return ActionResult.Success("Tapped node #$nodeId")
            }
        }

        if (target != null && target.bounds.isValidArea) {
            val tapped = accessibilityBridge.dispatchTapGesture(
                target.bounds.centerX.toFloat(),
                target.bounds.centerY.toFloat(),
            )
            if (tapped) {
                return ActionResult.Success("Gesture-tapped node #$nodeId")
            }
        }

        return ActionResult.Failed("Node #$nodeId not found or could not be tapped")
    }

    suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float): ActionResult {
        checkBlocked()?.let { return it }
        val (width, height) = accessibilityBridge.getScreenDimensions()
        val x = (xPct.coerceIn(0.02f, 0.98f) * width)
        val y = (yPct.coerceIn(0.02f, 0.98f) * height)
        val tapped = accessibilityBridge.dispatchTapGesture(x, y)
        return if (tapped) {
            ActionResult.Success("Tapped coordinates (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)")
        } else {
            ActionResult.Failed("Coordinate tap failed at (${(xPct * 100).toInt()}%, ${(yPct * 100).toInt()}%)")
        }
    }

    suspend fun typeText(nodeId: Int, text: String, submit: Boolean = false): ActionResult {
        checkBlocked()?.let { return it }

        var focusTarget = accessibilityBridge.getLiveNode(nodeId)
        val target = accessibilityBridge.lastPrunedScreen?.nodeTargets?.get(nodeId)

        if (focusTarget == null && target != null && target.bounds.isValidArea) {
            accessibilityBridge.dispatchTapGesture(
                target.bounds.centerX.toFloat(),
                target.bounds.centerY.toFloat(),
            )
            delay(250)
            focusTarget = accessibilityBridge.getLiveNode(nodeId) ?: accessibilityBridge.findFirstFocusedEditableNode()
        }

        if (focusTarget == null) {
            return ActionResult.Failed("Input node #$nodeId not found")
        }

        // If node is a clickable non-editable search container (common in food/e-commerce apps),
        // tap it first to reveal the actual EditText screen, then locate the focused input.
        if (!focusTarget.isEditable && findEditableChild(focusTarget) == null) {
            performClickOrAncestor(focusTarget)
            delay(420)
            focusTarget = accessibilityBridge.findFirstFocusedEditableNode() ?: focusTarget
        }

        focusTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        performClickOrAncestor(focusTarget)
        delay(150)

        val editableNode = if (focusTarget.isEditable) {
            focusTarget
        } else {
            findEditableChild(focusTarget) ?: accessibilityBridge.findFirstFocusedEditableNode()
        }

        if (editableNode == null) {
            return ActionResult.Failed("No editable input ready for node #$nodeId")
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) {
            return ActionResult.Failed("Failed to type text into node #$nodeId")
        }

        if (submit) {
            delay(180)
            editableNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }

        return ActionResult.Success(
            if (submit) "Typed '$text' and submitted" else "Typed '$text' into node #$nodeId",
        )
    }

    suspend fun scroll(direction: ScrollDirection, nodeId: Int? = null): ActionResult {
        checkBlocked()?.let { return it }

        val scrollable = accessibilityBridge.findScrollableNode(nodeId)
        if (scrollable != null) {
            val action = when (direction) {
                ScrollDirection.DOWN -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ScrollDirection.UP -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollable.performAction(action)) {
                return ActionResult.Success("Scrolled $direction")
            }
        }

        val (width, height) = accessibilityBridge.getScreenDimensions()
        val x = width * 0.5f
        val (startY, endY) = when (direction) {
            ScrollDirection.DOWN -> (height * 0.75f) to (height * 0.25f)
            ScrollDirection.UP -> (height * 0.30f) to (height * 0.80f)
        }
        val swiped = accessibilityBridge.dispatchSwipeGesture(x, startY, x, endY)
        return if (swiped) {
            ActionResult.Success("Swiped $direction")
        } else {
            ActionResult.Failed("Scroll $direction failed")
        }
    }

    fun back(): ActionResult {
        checkBlocked()?.let { return it }
        return if (accessibilityBridge.performGlobalBack()) {
            ActionResult.Success("Navigated back")
        } else {
            ActionResult.Failed("Global back action failed")
        }
    }

    fun home(): ActionResult {
        return if (accessibilityBridge.performGlobalHome()) {
            ActionResult.Success("Navigated home")
        } else {
            ActionResult.Failed("Global home action failed")
        }
    }

    private fun checkBlocked(): ActionResult.Blocked? {
        val pkg = accessibilityBridge.activePackage.value
        val guard = hardBlockGuard.evaluate(pkg)
        return if (guard.isBlocked) {
            ActionResult.Blocked(guard.reason ?: HardBlockGuard.PAUSED_MESSAGE)
        } else {
            null
        }
    }

    private fun performClickOrAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 5) {
            if (current.isClickable && current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            current = current.parent
            hops++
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
}
