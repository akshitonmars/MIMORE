package com.mimore.app.context

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.mimore.app.perception.NodeBounds
import com.mimore.app.perception.RawUiNode
import java.security.MessageDigest

enum class WhatsAppPresence {
    TYPING,
    RECORDING,
    ONLINE,
    IDLE,
}

data class WhatsAppThreadSnapshot(
    val packageName: String,
    val isActiveChatThread: Boolean,
    val contactName: String,
    val presence: WhatsAppPresence,
    val messages: List<ContextTranscriptMessage>,
    val latestThemFingerprint: String,
    val latestSpeaker: String, // "ME" | "THEM" | ""
    val isComposerFocused: Boolean,
    val canScrollForward: Boolean,
) {
    val latestMessageText: String get() = messages.lastOrNull()?.text.orEmpty()
}

/**
 * Pure Accessibility XML parser for WhatsApp & WhatsApp Business (zero screenshots/OCR/vision).
 * Supports both live AccessibilityNodeInfo trees and RawUiNode trees for deterministic JVM unit tests.
 */
object WhatsAppChatParser {
    val SUPPORTED_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")

    private val TIME_ONLY_RE = Regex("""^\d{1,2}:\d{2}(?:\s?[ap]m)?$""", RegexOption.IGNORE_CASE)
    private val TRAILING_TIME_RE = Regex("""\s+\d{1,2}:\d{2}(?:\s?[ap]m)?$""", RegexOption.IGNORE_CASE)
    private val DATE_BANNER_RE = Regex(
        """^(today|yesterday|monday|tuesday|wednesday|thursday|friday|saturday|sunday|\d{1,2}\s+[a-z]+\s+\d{2,4}|\d{1,2}/\d{1,2}/\d{2,4})$""",
        RegexOption.IGNORE_CASE,
    )
    private val SYSTEM_BANNER_RE = Regex(
        """(end-to-end encrypted|messages and calls are|security code changed|missed voice call|missed video call|you deleted this message|unread messages)""",
        RegexOption.IGNORE_CASE,
    )
    private val ME_TICK_RE = Regex("""\b(sent|delivered|read|played|pending)\b""", RegexOption.IGNORE_CASE)

    fun isSupportedPackage(packageName: String?): Boolean =
        packageName != null && packageName in SUPPORTED_PACKAGES

    fun parseFromRawTree(
        root: RawUiNode,
        screenWidthPx: Int,
        screenHeightPx: Int,
        isComposerFocused: Boolean = false,
    ): WhatsAppThreadSnapshot {
        val pkg = root.packageName
        if (!isSupportedPackage(pkg)) {
            return emptySnapshot(pkg)
        }
        val width = screenWidthPx.coerceAtLeast(1)
        val height = screenHeightPx.coerceAtLeast(1)

        val composer = findComposerNode(root, height)
        val listNode = findMessageListNode(root)
        val (contactName, presence) = extractHeader(root, height)

        // Must have a real chat header + message list + bottom composer EditText to be considered an active thread.
        val isActiveThread = composer != null && listNode != null && contactName.isNotBlank()
        if (!isActiveThread) {
            return WhatsAppThreadSnapshot(
                packageName = pkg,
                isActiveChatThread = false,
                contactName = contactName,
                presence = presence,
                messages = emptyList(),
                latestThemFingerprint = "",
                latestSpeaker = "",
                isComposerFocused = isComposerFocused,
                canScrollForward = false,
            )
        }

        val extracted = mutableListOf<ContextTranscriptMessage>()
        val rows = listNode.children.sortedBy { it.bounds.top }
        for (row in rows) {
            val parsed = parseMessageRow(row, width) ?: continue
            extracted.add(parsed)
        }

        val trimmed = extracted.takeLast(MAX_VISIBLE_MESSAGES)
        val fingerprint = computeLatestThemFingerprint(trimmed)
        val lastSpeaker = trimmed.lastOrNull()?.speaker.orEmpty()

        return WhatsAppThreadSnapshot(
            packageName = pkg,
            isActiveChatThread = true,
            contactName = contactName,
            presence = presence,
            messages = trimmed,
            latestThemFingerprint = fingerprint,
            latestSpeaker = lastSpeaker,
            isComposerFocused = isComposerFocused,
            canScrollForward = listNode.canScrollDown,
        )
    }

    fun parseLive(
        service: com.mimore.app.perception.MimoreAccessibilityService,
        root: AccessibilityNodeInfo,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): WhatsAppThreadSnapshot {
        val pkg = root.packageName?.toString().orEmpty()
        if (!isSupportedPackage(pkg)) return emptySnapshot(pkg)
        val composerFocused = isComposerFocusedByUser(root)
        val raw = service.snapshotNode(root, depth = 0)
        return parseFromRawTree(raw, screenWidthPx, screenHeightPx, isComposerFocused = composerFocused)
    }

    fun readLiveContactHeader(root: AccessibilityNodeInfo, screenHeightPx: Int): String {
        val maxHeaderY = (screenHeightPx * 0.16f).toInt().coerceAtLeast(160)
        val byId = findFirstByIdSuffix(root, "conversation_contact_name")
        val idText = byId?.text?.toString()?.trim().orEmpty()
        if (idText.isNotBlank()) return idText

        // Fallback: first visible non-status text in the top toolbar band.
        val candidates = mutableListOf<Pair<Int, String>>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 14 || candidates.size >= 8) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.top < maxHeaderY && rect.bottom <= maxHeaderY + 80) {
                val t = node.text?.toString()?.trim().orEmpty()
                if (t.isNotBlank() && !isStatusText(t) && t.length <= 60) {
                    candidates.add(rect.top to t)
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return candidates.minByOrNull { it.first }?.second.orEmpty()
    }

    fun findComposerEditable(root: AccessibilityNodeInfo, screenHeightPx: Int): AccessibilityNodeInfo? {
        findFirstByIdSuffix(root, ":id/entry")?.let { node ->
            if (node.isEditable && node.isVisibleToUser) return node
        }
        val minTop = (screenHeightPx * 0.45f).toInt()
        fun walk(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 25) return null
            if (node.isEditable && node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.top >= minTop) return node
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)?.let { return it }
            }
            return null
        }
        return walk(root, 0)
    }

    fun isComposerFocusedByUser(root: AccessibilityNodeInfo): Boolean {
        val entry = findFirstByIdSuffix(root, ":id/entry")
        if (entry != null && entry.isFocused) return true
        fun walk(node: AccessibilityNodeInfo, depth: Int): Boolean {
            if (depth > 24) return false
            if (node.isEditable && node.isFocused) return true
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                if (walk(child, depth + 1)) return true
            }
            return false
        }
        return walk(root, 0)
    }

    /**
     * CRITICAL SAFETY GUARD:
     * Returns true ONLY when the button explicitly identifies as a text "Send" action.
     * Always rejects Voice Message / Microphone / Record / Camera / Attach buttons.
     */
    fun isSendButtonSafe(
        viewId: String?,
        contentDescription: String?,
        text: String?,
    ): Boolean {
        val id = viewId.orEmpty().lowercase()
        val desc = contentDescription.orEmpty().trim().lowercase()
        val label = text.orEmpty().trim().lowercase()

        val forbiddenTokens = listOf(
            "voice", "mic", "microphone", "record", "audio", "camera", "attach", "emoji", "sticker", "gif",
        )
        if (forbiddenTokens.any { id.contains(it) || desc.contains(it) || label.contains(it) }) {
            return false
        }

        val idLooksLikeSend = id.endsWith(":id/send") || id.endsWith("/send")
        val descLooksLikeSend = desc == "send" || desc.startsWith("send ") || label == "send"
        return (idLooksLikeSend && descLooksLikeSend) || desc == "send"
    }

    fun findVerifiedSendButton(
        root: AccessibilityNodeInfo,
        screenWidthPx: Int,
        screenHeightPx: Int,
        composerTopPx: Int,
    ): AccessibilityNodeInfo? {
        val minLeft = (screenWidthPx * 0.65f).toInt()
        val minTop = (composerTopPx - 120).coerceAtLeast((screenHeightPx * 0.40f).toInt())

        val candidates = mutableListOf<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 28) return
            if (node.isVisibleToUser && node.isClickable && node.isEnabled) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.left >= minLeft && rect.top >= minTop) {
                    if (isSendButtonSafe(
                            viewId = node.viewIdResourceName,
                            contentDescription = node.contentDescription?.toString(),
                            text = node.text?.toString(),
                        )
                    ) {
                        candidates.add(node)
                    }
                }
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                walk(child, depth + 1)
            }
        }
        walk(root, 0)
        // Prefer explicit :id/send node when present.
        return candidates.firstOrNull {
            it.viewIdResourceName.orEmpty().lowercase().endsWith(":id/send")
        } ?: candidates.firstOrNull()
    }

    internal fun parseMessageRow(row: RawUiNode, screenWidthPx: Int): ContextTranscriptMessage? {
        val flat = mutableListOf<RawUiNode>()
        flattenNode(row, flat, maxNodes = 80)

        val allTexts = flat.mapNotNull { it.text?.trim()?.takeIf(String::isNotBlank) }
        val allDescs = flat.mapNotNull { it.contentDescription?.trim()?.takeIf(String::isNotBlank) }
        val allIds = flat.mapNotNull { it.viewIdResourceName?.lowercase() }
        val joinedLower = (allTexts + allDescs).joinToString(" ").lowercase()

        if (SYSTEM_BANNER_RE.containsMatchIn(joinedLower)) return null
        if (allTexts.size == 1 && DATE_BANNER_RE.matches(allTexts.first())) return null

        // Determine content bounds from visible non-row-container inner nodes when possible.
        val bubbleBounds = findBubbleBounds(row, flat, screenWidthPx)
        val hasMeTick = allDescs.any { ME_TICK_RE.containsMatchIn(it) } ||
            allIds.any { it.endsWith(":id/status") }

        val speaker = when {
            hasMeTick -> "ME"
            isRightAligned(bubbleBounds, screenWidthPx) -> "ME"
            isLeftAligned(bubbleBounds, screenWidthPx) -> "THEM"
            else -> return null // Centered system chip / date divider
        }

        val timestamp = allTexts.lastOrNull { TIME_ONLY_RE.matches(it) }.orEmpty()
        val mediaTag = detectMediaTag(allIds, allDescs, allTexts)

        val bodyText = allTexts
            .filterNot { TIME_ONLY_RE.matches(it) }
            .filterNot { DATE_BANNER_RE.matches(it) }
            .map { stripTrailingTimestamp(it) }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()

        val finalText = when {
            mediaTag != null && bodyText.isBlank() -> mediaTag
            mediaTag != null && !bodyText.contains(mediaTag) -> "$mediaTag $bodyText"
            else -> bodyText
        }.trim()

        if (finalText.isBlank()) return null
        return ContextTranscriptMessage(
            speaker = speaker,
            text = finalText,
            timestamp = timestamp,
        )
    }

    internal fun stripTrailingTimestamp(raw: String): String =
        raw.replace(TRAILING_TIME_RE, "").trim()

    internal fun computeLatestThemFingerprint(messages: List<ContextTranscriptMessage>): String {
        val trailingThem = mutableListOf<String>()
        for (i in messages.lastIndex downTo 0) {
            val m = messages[i]
            if (m.speaker == "ME") break
            trailingThem.add(0, "${m.text}|${m.timestamp}")
        }
        if (trailingThem.isEmpty()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(trailingThem.joinToString("\n").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun extractHeader(root: RawUiNode, screenHeightPx: Int): Pair<String, WhatsAppPresence> {
        val flat = mutableListOf<RawUiNode>()
        flattenNode(root, flat, maxNodes = 120)
        val maxHeaderY = (screenHeightPx * 0.16f).toInt().coerceAtLeast(160)

        val nameNode = flat.firstOrNull {
            it.viewIdResourceName.orEmpty().lowercase().endsWith("conversation_contact_name") &&
                !it.text.isNullOrBlank()
        } ?: flat.firstOrNull {
            it.bounds.top < maxHeaderY &&
                it.bounds.bottom <= maxHeaderY + 80 &&
                !it.text.isNullOrBlank() &&
                !isStatusText(it.text.orEmpty()) &&
                it.text.orEmpty().length <= 60
        }

        val statusNode = flat.firstOrNull {
            it.viewIdResourceName.orEmpty().lowercase().endsWith("conversation_contact_status") &&
                !it.text.isNullOrBlank()
        } ?: flat.firstOrNull {
            it.bounds.top < maxHeaderY + 80 &&
                it.bounds.bottom <= maxHeaderY + 120 &&
                !it.text.isNullOrBlank() &&
                isStatusText(it.text.orEmpty())
        }

        val name = nameNode?.text?.trim().orEmpty()
        val presence = classifyPresence(statusNode?.text.orEmpty())
        return name to presence
    }

    private fun classifyPresence(statusRaw: String): WhatsAppPresence {
        val lower = statusRaw.trim().lowercase()
        return when {
            lower.contains("typing") -> WhatsAppPresence.TYPING
            lower.contains("recording") -> WhatsAppPresence.RECORDING
            lower.contains("online") -> WhatsAppPresence.ONLINE
            else -> WhatsAppPresence.IDLE
        }
    }

    private fun isStatusText(raw: String): Boolean {
        val l = raw.trim().lowercase()
        return l.contains("typing") ||
            l.contains("recording") ||
            l == "online" ||
            l.startsWith("last seen") ||
            l.contains("tap here for")
    }

    private fun findComposerNode(root: RawUiNode, screenHeightPx: Int): RawUiNode? {
        val minTop = (screenHeightPx * 0.45f).toInt()
        val flat = mutableListOf<RawUiNode>()
        flattenNode(root, flat, maxNodes = 260)
        return flat.firstOrNull {
            it.isEditable && it.viewIdResourceName.orEmpty().lowercase().endsWith(":id/entry")
        } ?: flat.firstOrNull { it.isEditable && it.bounds.top >= minTop }
    }

    private fun findMessageListNode(root: RawUiNode): RawUiNode? {
        val flat = mutableListOf<RawUiNode>()
        flattenNode(root, flat, maxNodes = 260)
        return flat.firstOrNull { node ->
            val id = node.viewIdResourceName.orEmpty().lowercase()
            (id.endsWith(":id/list") || id.contains("conversation_list")) && node.children.isNotEmpty()
        } ?: flat.firstOrNull { node ->
            val cls = node.className.lowercase()
            (cls.contains("recyclerview") || cls.contains("listview")) && node.children.isNotEmpty()
        }
    }

    private fun findBubbleBounds(row: RawUiNode, flat: List<RawUiNode>, screenWidthPx: Int): NodeBounds {
        val idMatch = flat.firstOrNull { node ->
            val id = node.viewIdResourceName.orEmpty().lowercase()
            id.contains("main_layout") || id.contains("bubble") || id.contains("message_text")
        }
        if (idMatch != null && idMatch.bounds.right > idMatch.bounds.left) {
            return idMatch.bounds
        }
        val narrow = flat.filter {
            it.bounds.right > it.bounds.left &&
                (it.bounds.right - it.bounds.left) < (screenWidthPx * 0.88f).toInt() &&
                (!it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
        }
        if (narrow.isEmpty()) return row.bounds
        return NodeBounds(
            left = narrow.minOf { it.bounds.left },
            top = narrow.minOf { it.bounds.top },
            right = narrow.maxOf { it.bounds.right },
            bottom = narrow.maxOf { it.bounds.bottom },
        )
    }

    private fun isLeftAligned(bounds: NodeBounds, screenWidthPx: Int): Boolean {
        val leftRatio = bounds.left.toFloat() / screenWidthPx
        val rightRatio = bounds.right.toFloat() / screenWidthPx
        return leftRatio < 0.20f && rightRatio < 0.85f
    }

    private fun isRightAligned(bounds: NodeBounds, screenWidthPx: Int): Boolean {
        val leftRatio = bounds.left.toFloat() / screenWidthPx
        val rightRatio = bounds.right.toFloat() / screenWidthPx
        return leftRatio > 0.15f && rightRatio > 0.82f
    }

    private fun detectMediaTag(ids: List<String>, descs: List<String>, texts: List<String>): String? {
        val joined = (ids + descs + texts).joinToString(" ").lowercase()
        return when {
            joined.contains("deleted this message") || joined.contains("this message was deleted") -> "[DELETED_MESSAGE]"
            joined.contains("voice message") || joined.contains("voice note") || ids.any { it.contains("voice_note") } -> "[VOICE_NOTE]"
            ids.any { it.contains("sticker") } || descs.any { it.contains("sticker") } -> "[STICKER]"
            ids.any { it.contains("video_thumb") || it.contains("video_player") } || descs.any { it == "video" || it.contains("play video") } -> "[VIDEO]"
            ids.any { it.contains("document") || it.contains("pdf") } || descs.any { it.contains("document") } -> "[DOCUMENT]"
            ids.any { it.contains("image_holder") || it.contains("media_image") } || descs.any { it == "photo" || it.contains("open photo") } -> "[IMAGE]"
            else -> null
        }
    }

    private fun flattenNode(node: RawUiNode, out: MutableList<RawUiNode>, maxNodes: Int) {
        if (out.size >= maxNodes) return
        out.add(node)
        for (child in node.children) {
            flattenNode(child, out, maxNodes)
        }
    }

    private fun findFirstByIdSuffix(root: AccessibilityNodeInfo, suffix: String, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 30) return null
        val id = root.viewIdResourceName.orEmpty().lowercase()
        if (id.endsWith(suffix.lowercase())) return root
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            findFirstByIdSuffix(child, suffix, depth + 1)?.let { return it }
        }
        return null
    }

    private fun emptySnapshot(pkg: String) = WhatsAppThreadSnapshot(
        packageName = pkg,
        isActiveChatThread = false,
        contactName = "",
        presence = WhatsAppPresence.IDLE,
        messages = emptyList(),
        latestThemFingerprint = "",
        latestSpeaker = "",
        isComposerFocused = false,
        canScrollForward = false,
    )

    private const val MAX_VISIBLE_MESSAGES = 18
}
