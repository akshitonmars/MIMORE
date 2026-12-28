package com.mimore.app.perception

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.content.Intent
import android.os.Build
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.mimore.app.context.MimoreContextEngine
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlin.coroutines.resume

@AndroidEntryPoint
class MimoreAccessibilityService : AccessibilityService() {

    @Inject
    lateinit var accessibilityBridge: AccessibilityBridge

    @Inject
    lateinit var mimoreContextEngine: MimoreContextEngine

    override fun onServiceConnected() {
        super.onServiceConnected()
        accessibilityBridge.attach(this)
        mimoreContextEngine.attachAccessibilityService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!accessibilityBridge.isConnected.value) {
            accessibilityBridge.attach(this)
        }
        mimoreContextEngine.attachAccessibilityService(this)
        val pkg = event?.packageName?.toString()
            ?: rootInActiveWindow?.packageName?.toString()
            ?: return
        mimoreContextEngine.onAccessibilityEvent(pkg)
        val signals = buildList {
            event?.text?.forEach { cs ->
                cs?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
            }
            event?.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(::add)
        }
        accessibilityBridge.onForegroundPackageChanged(pkg, signals)
        val eventType = event?.eventType ?: 0
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        ) {
            accessibilityBridge.notifyUiEvent()
        }
    }

    override fun onInterrupt() {
        // Keep connection clean; orchestrator listens to isConnected state.
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event != null &&
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0
        ) {
            if (mimoreContextEngine.onVolumeDownPressed()) {
                return true
            }
        }
        return super.onKeyEvent(event)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        mimoreContextEngine.detachAccessibilityService()
        accessibilityBridge.detach()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        mimoreContextEngine.detachAccessibilityService()
        accessibilityBridge.detach()
        super.onDestroy()
    }

    fun snapshotNode(node: AccessibilityNodeInfo, depth: Int): RawUiNode {
        val rect = Rect()
        node.getBoundsInScreen(rect)

        val children = if (depth < MAX_TREE_DEPTH) {
            buildList {
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    add(snapshotNode(child, depth + 1))
                }
            }
        } else {
            emptyList()
        }

        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()
        } else {
            null
        }

        val actionIds = node.actionList?.mapTo(hashSetOf()) { it.id }.orEmpty()
        val canScrollUp = node.isScrollable &&
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD.id in actionIds
        val canScrollDown = node.isScrollable &&
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id in actionIds

        return RawUiNode(
            packageName = node.packageName?.toString().orEmpty(),
            className = node.className?.toString().orEmpty(),
            viewIdResourceName = node.viewIdResourceName,
            text = node.text?.toString(),
            contentDescription = node.contentDescription?.toString(),
            hintText = hint,
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            isScrollable = node.isScrollable,
            canScrollUp = canScrollUp,
            canScrollDown = canScrollDown,
            isCheckable = node.isCheckable,
            isChecked = node.isChecked,
            isPassword = node.isPassword,
            isEnabled = node.isEnabled,
            isVisibleToUser = node.isVisibleToUser,
            bounds = NodeBounds(rect.left, rect.top, rect.right, rect.bottom),
            children = children,
        )
    }

    suspend fun takeRawScreenshotBitmap(): Bitmap? {
        return suspendCancellableCoroutine { cont ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hardwareBuffer = screenshot.hardwareBuffer
                        var hwBitmap: Bitmap? = null
                        try {
                            hwBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                            if (hwBitmap == null) {
                                if (cont.isActive) cont.resume(null)
                                return
                            }
                            val swBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, true)
                            if (cont.isActive) {
                                cont.resume(swBitmap)
                            } else {
                                swBitmap?.recycle()
                            }
                        } catch (_: Throwable) {
                            if (cont.isActive) cont.resume(null)
                        } finally {
                            hwBitmap?.recycle()
                            hardwareBuffer.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                },
            )
        }
    }

    suspend fun takeCompressedScreenshotBytes(maxWidthPx: Int = 720, quality: Int = 70): ByteArray? {
        val swBitmap = takeRawScreenshotBitmap() ?: return null
        var scaledBitmap: Bitmap? = null
        return try {
            val targetBitmap = if (swBitmap.width > maxWidthPx) {
                val ratio = maxWidthPx.toFloat() / swBitmap.width.toFloat()
                val targetHeight = (swBitmap.height * ratio).toInt().coerceAtLeast(1)
                scaledBitmap = Bitmap.createScaledBitmap(swBitmap, maxWidthPx, targetHeight, true)
                scaledBitmap
            } else {
                swBitmap
            }
            val output = ByteArrayOutputStream()
            targetBitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            output.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            scaledBitmap?.recycle()
            swBitmap.recycle()
        }
    }

    companion object {
        private const val MAX_TREE_DEPTH = 40
    }
}
