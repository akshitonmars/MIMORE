package com.mimore.app.perception

import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Aggressively strips non-interactive layout wrappers from an Accessibility tree,
 * applies mandatory PII redaction, harvests icon labels from descendants and cleaned
 * resource IDs, flags [PARENT_CLICKABLE] ancestry (up to 3 levels), and emits
 * concise screen-state headers while strictly respecting the token budget.
 */
@Singleton
class UiTreePruner @Inject constructor(
    private val piiRedactor: PiiRedactor,
    private val semanticUiAnalyzer: SemanticUiAnalyzer = SemanticUiAnalyzer(),
) {
    private val wrapperClasses = setOf(
        "FrameLayout",
        "LinearLayout",
        "RelativeLayout",
        "ConstraintLayout",
        "CoordinatorLayout",
        "ViewGroup",
        "ComposeView",
        "AndroidComposeView",
        "ScrollView",
        "NestedScrollView",
        "HorizontalScrollView",
        "CardView",
        "MaterialCardView",
        "AppBarLayout",
        "Toolbar",
        "View",
    )

    private val resourceNoiseTokens = setOf(
        "btn",
        "button",
        "ic",
        "icon",
        "iv",
        "img",
        "image",
        "tv",
        "ll",
        "fl",
        "rl",
        "id",
        "action",
        "menu",
        "nav",
        "view",
        "container",
        "wrapper",
        "layout",
        "bar",
        "row",
        "item",
        "holder",
    )

    private val vagueResourceLabels = setOf(
        "root",
        "content",
        "item",
        "card",
        "main",
        "bg",
        "background",
        "image",
        "text",
        "title",
        "subtitle",
        "label",
        "value",
        "icon",
        "btn",
        "button",
        "view",
        "frame",
        "container",
        "wrapper",
        "toolbar",
        "header",
        "footer",
        "list",
        "recycler",
        "scroll",
        "layout",
        "click",
        "row",
    )

    fun prune(
        root: RawUiNode?,
        maxNodes: Int = DEFAULT_MAX_NODES,
        maxChars: Int = DEFAULT_MAX_CHARS,
        screenHeightPx: Int = 2400,
        appName: String = "",
        keyboardOpen: Boolean = false,
        screenWidthPx: Int = 1080,
    ): PrunedScreen {
        if (root == null) {
            return PrunedScreen(
                packageName = "",
                nodes = emptyList(),
                nodeTargets = emptyMap(),
                compactText = "PKG:unknown\nEMPTY_SCREEN",
                screenHash = sha256("EMPTY_SCREEN"),
                structuralFingerprint = sha256("EMPTY_SCREEN"),
                clickableCount = 0,
                estimatedTokens = 4,
                appName = appName,
                keyboardOpen = keyboardOpen,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
            )
        }

        val redactedRoot = piiRedactor.redactNode(root)
        val candidates = mutableListOf<CandidateNode>()
        val passwordBounds = mutableListOf<NodeBounds>()
        var hasProgressSpinner = false
        var scrollableUp = false
        var scrollableDown = false

        val ancestorStack = ArrayDeque<RawUiNode>()

        fun scan(node: RawUiNode, clickableAncestorDistance: Int) {
            if (!node.isVisibleToUser) return
            if (node.isPassword && node.bounds.isValidArea) {
                passwordBounds += node.bounds
            }
            val shortCls = shortenClassName(node.className)
            if (shortCls.contains("ProgressBar", ignoreCase = true) ||
                shortCls.contains("CircularProgress", ignoreCase = true)
            ) {
                hasProgressSpinner = true
            }
            if (node.isScrollable) {
                if (node.canScrollUp) scrollableUp = true
                if (node.canScrollDown) scrollableDown = true
                if (!node.canScrollUp && !node.canScrollDown) {
                    // Older/custom widgets report isScrollable without scroll action flags.
                    scrollableDown = true
                }
            }

            val hasText = !node.text.isNullOrBlank()
            val hasDesc = !node.contentDescription.isNullOrBlank()
            val hasHint = !node.hintText.isNullOrBlank()
            val cleanedIdLabel = cleanResourceId(node.viewIdResourceName)
            val isInteractive = node.isClickable || node.isEditable || node.isScrollable || node.isCheckable
            val hasParentClickable = !node.isClickable && clickableAncestorDistance in 1..3
            val isPureWrapper = shortCls in wrapperClasses &&
                !isInteractive &&
                !hasText &&
                !hasDesc &&
                !hasHint &&
                cleanedIdLabel == null
            val resIdLower = node.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
            val isFullScreenShellWrapper = isFullScreenWrapperId(resIdLower) &&
                !hasText && !hasDesc && !hasHint &&
                node.bounds.width > (screenWidthPx * 0.85f) &&
                node.bounds.height > (screenHeightPx * 0.85f)
            val isStepperContainer = resIdLower.contains("stepper")
            val isListRowRollup = node.isClickable && !hasText && !hasDesc && (
                resIdLower.contains("contact_row_container") ||
                    resIdLower.contains("row_container") ||
                    node.bounds.width > (screenWidthPx * 0.70f)
                )
            val isAvatar = isAvatarNode(node, shortCls, resIdLower)

            // Drop redundant [PARENT_CLICKABLE] child TextView/ImageView when its clickable parent
            // already carries text (or rolls it up) — eliminates Blinkit sidebar double-badging (#17/#18..#24).
            val clickableAncestor = if (hasParentClickable) {
                ancestorStack.asReversed().take(3).firstOrNull { it.isClickable }
            } else {
                null
            }
            val redundantParentClickableChild = clickableAncestor != null &&
                !isAvatar &&
                !isStepperContainer &&
                (shortCls == "TextView" || shortCls == "ImageView") &&
                !isShortCommerceActionLabel(node.text ?: node.contentDescription) &&
                run {
                    val parentLabel = listOfNotNull(
                        clickableAncestor.text?.takeIf { it.isNotBlank() },
                        clickableAncestor.contentDescription?.takeIf { it.isNotBlank() },
                    ).joinToString(" ")
                    val childLabel = (node.text ?: node.contentDescription).orEmpty().trim()
                    val parentWillRollUp = clickableAncestor.viewIdResourceName.orEmpty().lowercase().contains("contact_row_container") ||
                        (shortenClassName(clickableAncestor.className) in wrapperClasses &&
                            clickableAncestor.bounds.width > (screenWidthPx * 0.70f) &&
                            parentLabel.isBlank())
                    (childLabel.isBlank() && shortCls == "ImageView") ||
                        (childLabel.isNotBlank() && parentLabel.contains(childLabel, ignoreCase = true)) ||
                        (parentWillRollUp && shortCls == "TextView")
                }

            if (node.bounds.isValidArea && !isPureWrapper && !isFullScreenShellWrapper && !redundantParentClickableChild &&
                (isInteractive || hasText || hasDesc || hasHint || (hasParentClickable && cleanedIdLabel != null))
            ) {
                val rawActionLabel = node.text?.takeIf { it.isNotBlank() }
                    ?: node.contentDescription?.takeIf { it.isNotBlank() }
                    ?: extractChildLabel(node, maxDepth = 2)
                val boundProductTitle = if (isShortCommerceActionLabel(rawActionLabel)) {
                    findCardProductTitle(
                        actionNode = node,
                        ancestors = ancestorStack.toList(),
                        screenHeightPx = screenHeightPx,
                    )
                } else {
                    null
                }
                val isProductCardContainer = isInteractive &&
                    node.bounds.height < (screenHeightPx * CARD_MAX_HEIGHT_RATIO) &&
                    node.bounds.height >= (screenHeightPx * 0.08f) &&
                    containsShortCommerceActionDescendant(node, maxDepth = 4) &&
                    !isShortCommerceActionLabel(rawActionLabel)

                val rolledUpLabel = when {
                    isStepperContainer -> extractStepperLabel(node)
                    isListRowRollup -> extractRowDescendantText(node, maxDepth = 7)
                    else -> null
                }

                candidates += CandidateNode(
                    raw = node,
                    shortClass = shortCls,
                    isInteractive = isInteractive,
                    parentClickable = hasParentClickable && (hasText || hasDesc || hasHint || cleanedIdLabel != null),
                    cleanedResLabel = cleanedIdLabel,
                    boundProductTitle = boundProductTitle,
                    isProductCardContainer = isProductCardContainer,
                    isAvatar = isAvatar,
                    rolledUpLabel = rolledUpLabel,
                )
            }

            val nextDistance = when {
                node.isClickable -> 1
                clickableAncestorDistance in 1..2 -> clickableAncestorDistance + 1
                else -> 0
            }
            ancestorStack.addLast(node)
            for (child in node.children) {
                scan(child, nextDistance)
            }
            ancestorStack.removeLast()
        }
        scan(redactedRoot, clickableAncestorDistance = 0)

        val limitedCandidates = if (candidates.size > maxNodes) {
            // Reserve XML budget for commerce actions (ADD, stepper, View Cart, Search) before
            // generic wrappers or side-rail tabs.
            val commercePriority = candidates.filter { isCommercePriorityCandidate(it) }
            val otherInteractive = candidates.filter { it.isInteractive && !isCommercePriorityCandidate(it) }
            val passive = candidates.filterNot { it.isInteractive }
            val keep = (commercePriority + otherInteractive + passive).take(maxNodes)
            val keepSet = keep.toSet()
            candidates.filter { it in keepSet }
        } else {
            candidates
        }

        val prunedNodes = mutableListOf<PrunedUiNode>()
        val targets = linkedMapOf<Int, NodeTarget>()
        val lineBuilder = StringBuilder("PKG:${redactedRoot.packageName}\n")
        val structureBuilder = StringBuilder(redactedRoot.packageName).append('|')

        val priorityRoles = setOf(
            UiSemanticRole.CART_BUTTON,
            UiSemanticRole.CHECKOUT_CTA,
            UiSemanticRole.SEARCH_INPUT,
            UiSemanticRole.SEARCH_TRIGGER,
            UiSemanticRole.DIALOG_DISMISS,
            UiSemanticRole.CONFIRMATION_CTA,
            UiSemanticRole.SEND_ACTION,
        )
        val preClassified = limitedCandidates.map { candidate ->
            val role = semanticUiAnalyzer.classifyNodeRole(
                node = candidate.raw,
                shortClass = candidate.shortClass,
                packageName = redactedRoot.packageName,
                screenHeightPx = screenHeightPx,
            )
            candidate to role
        }
        val reservedPriorityChars = preClassified
            .filter { (_, role) -> role in priorityRoles }
            .sumOf { (cand, role) ->
                (cand.raw.text?.length ?: cand.raw.contentDescription?.length ?: cand.cleanedResLabel?.length ?: 12)
                    .coerceAtMost(60) + role.wireValue.length + 58
            }
            .coerceAtMost(maxChars / 3)

        var nextId = 1
        var nextStaticId = -1
        var clickableCount = 0
        var hasLoadingCopy = false
        var remainingPriorityChars = reservedPriorityChars

        for ((candidate, role) in preClassified) {
            val isNumberedTarget = candidate.raw.isClickable || candidate.raw.isEditable || candidate.raw.isCheckable
            val nodeId = if (isNumberedTarget) nextId else nextStaticId
            val flags = buildFlags(
                clickable = candidate.raw.isClickable,
                parentClickable = candidate.parentClickable,
                editable = candidate.raw.isEditable,
                scrollable = candidate.raw.isScrollable,
                enabled = candidate.raw.isEnabled,
                selected = candidate.raw.isSelected,
                checkable = candidate.raw.isCheckable,
                checked = candidate.raw.isChecked,
            )

            val directText = candidate.raw.text?.normalizeWhitespace(MAX_TEXT_LEN)
            val directDesc = candidate.raw.contentDescription?.normalizeWhitespace(MAX_DESC_LEN)
            val hintSnippet = candidate.raw.hintText?.normalizeWhitespace(MAX_HINT_LEN)
            val harvestedLabel = if (
                candidate.raw.isClickable &&
                directText.isNullOrBlank() &&
                directDesc.isNullOrBlank() &&
                hintSnippet.isNullOrBlank()
            ) {
                extractChildLabel(candidate.raw, maxDepth = 2)?.normalizeWhitespace(MAX_DESC_LEN)
            } else {
                null
            }
            val resourceFallback = if (
                candidate.isInteractive &&
                directText.isNullOrBlank() &&
                directDesc.isNullOrBlank() &&
                hintSnippet.isNullOrBlank() &&
                harvestedLabel.isNullOrBlank()
            ) {
                candidate.cleanedResLabel
            } else {
                null
            }

            val rawTextSnippet = directText
            val rawDescSnippet = directDesc?.takeIf { it != directText }
                ?: candidate.rolledUpLabel
                ?: harvestedLabel
                ?: resourceFallback

            // Strict same-card ADD binder ONLY (never fall back spatially to adjacent cards,
            // which previously bound "Increase quantity" from a neighboring stepper).
            val effectiveProductTitle = candidate.boundProductTitle
                ?.normalizeWhitespace(36)

            val textSnippet = if (effectiveProductTitle != null && !rawTextSnippet.isNullOrBlank() &&
                isShortCommerceActionLabel(rawTextSnippet) &&
                !rawTextSnippet.contains(effectiveProductTitle, ignoreCase = true)
            ) {
                "$rawTextSnippet ($effectiveProductTitle)"
            } else {
                rawTextSnippet
            }
            val descSnippet = if (effectiveProductTitle != null && rawTextSnippet.isNullOrBlank() &&
                !rawDescSnippet.isNullOrBlank() &&
                isShortCommerceActionLabel(rawDescSnippet) &&
                !rawDescSnippet.contains(effectiveProductTitle, ignoreCase = true)
            ) {
                "$rawDescSnippet ($effectiveProductTitle)"
            } else {
                rawDescSnippet?.takeIf { it != textSnippet }
            }
            val shortResId = candidate.raw.viewIdResourceName
                ?.substringAfterLast("/")
                ?.takeIf { it.isNotBlank() && it.length <= 28 }

            if (textSnippet?.contains("loading", ignoreCase = true) == true ||
                textSnippet?.contains("fetching", ignoreCase = true) == true
            ) {
                hasLoadingCopy = true
            }

            val pruned = PrunedUiNode(
                nodeId = nodeId,
                cls = candidate.shortClass,
                text = textSnippet,
                desc = descSnippet?.takeIf { it != textSnippet },
                hint = hintSnippet?.takeIf { it != textSnippet && it != descSnippet },
                resId = shortResId,
                bounds = candidate.raw.bounds.toCompactString(),
                clickable = candidate.raw.isClickable,
                parentClickable = candidate.parentClickable,
                editable = candidate.raw.isEditable,
                scrollable = candidate.raw.isScrollable,
                enabled = candidate.raw.isEnabled,
                selected = candidate.raw.isSelected,
                semanticRole = when {
                    effectiveProductTitle != null -> UiSemanticRole.ADD_TO_CART.wireValue
                    else -> role.wireValue
                },
            )

            val extraFlags = buildList {
                if (flags.isNotEmpty()) add(flags)
                if (candidate.isAvatar) add("AVATAR")
                if (candidate.isProductCardContainer) add("PRODUCT_CARD")
            }.joinToString(",")

            val formattedLine = if (isNumberedTarget) {
                formatCompactLine(
                    pruned,
                    extraFlags,
                    if (effectiveProductTitle != null) UiSemanticRole.ADD_TO_CART else role,
                )
            } else {
                val label = (pruned.text ?: pruned.desc ?: pruned.hint)?.trim().orEmpty()
                if (label.isEmpty()) continue
                "TEXT: \"$label\""
            }
            val isPriority = role in priorityRoles
            val effectiveMax = if (isPriority) maxChars else (maxChars - remainingPriorityChars)
            if (lineBuilder.length + formattedLine.length + 1 > effectiveMax) {
                continue
            }
            if (isPriority) {
                remainingPriorityChars = (remainingPriorityChars - (formattedLine.length + 1)).coerceAtLeast(0)
            }

            if (isNumberedTarget) {
                nextId++
                if (pruned.clickable && pruned.enabled) clickableCount++
                targets[nodeId] = NodeTarget(
                    nodeId = nodeId,
                    bounds = candidate.raw.bounds,
                    viewIdResourceName = candidate.raw.viewIdResourceName,
                    rawText = candidate.raw.text,
                    contentDescription = candidate.raw.contentDescription
                        ?: effectiveProductTitle?.let { "${rawDescSnippet ?: "ADD"} ($it)" }
                        ?: candidate.rolledUpLabel
                        ?: resourceFallback,
                    className = candidate.raw.className,
                    semanticRole = if (effectiveProductTitle != null) UiSemanticRole.ADD_TO_CART else role,
                )
            } else {
                nextStaticId--
            }
            prunedNodes += pruned
            lineBuilder.append(formattedLine).append('\n')

            structureBuilder
                .append(pruned.cls).append(':')
                .append(pruned.resId ?: "").append(':')
                .append(flags).append(':')
                .append((pruned.text ?: pruned.desc ?: "").replace(Regex("""\d+"""), "#"))
                .append(';')
        }

        val isLoadingState = (hasProgressSpinner || hasLoadingCopy) && clickableCount <= 2
        val assessment = semanticUiAnalyzer.assessScreen(
            packageName = redactedRoot.packageName,
            nodes = prunedNodes,
            isLoading = isLoadingState,
            keyboardOpen = keyboardOpen,
            screenHeightPx = screenHeightPx,
        )
        val rawBody = lineBuilder.toString().trimEnd()
        val resolvedAppName = appName.ifBlank {
            redactedRoot.packageName.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() }
        }
        val stateHeader = buildString {
            append("APP_NAME=").append(resolvedAppName)
            append(" PACKAGE=").append(redactedRoot.packageName.ifBlank { "unknown" })
            append(" KEYBOARD_OPEN=").append(keyboardOpen)
            append(" SCROLLABLE_UP=").append(scrollableUp)
            append(" SCROLLABLE_DOWN=").append(scrollableDown)
            append(" SCREEN_SIZE=").append(screenWidthPx).append('x').append(screenHeightPx)
            append("\nSTATE:").append(assessment.semanticSummary)
            append('\n')
        }
        val semanticsHeader = "STATE:${assessment.semanticSummary}\n"
        val combinedText = when {
            stateHeader.length + rawBody.length <= maxChars -> stateHeader + rawBody
            semanticsHeader.length + rawBody.length <= maxChars -> semanticsHeader + rawBody
            else -> rawBody
        }
        return PrunedScreen(
            packageName = redactedRoot.packageName,
            nodes = prunedNodes,
            nodeTargets = targets,
            compactText = combinedText,
            screenHash = sha256(rawBody),
            structuralFingerprint = sha256(structureBuilder.toString()),
            clickableCount = clickableCount,
            estimatedTokens = (combinedText.length + 3) / 4,
            isLoading = isLoadingState,
            navigationState = assessment.navigationState,
            dialogKind = assessment.dialogKind,
            semanticSummary = assessment.semanticSummary,
            appName = resolvedAppName,
            keyboardOpen = keyboardOpen,
            scrollableUp = scrollableUp,
            scrollableDown = scrollableDown,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            passwordBounds = passwordBounds,
        )
    }

    /**
     * Re-formats a pruned screen after local ML Kit OCR labels are attached to
     * unlabeled clickable nodes (and optionally appends sparse-screen OCR lines).
     */
    fun applyOcrEnrichment(
        screen: PrunedScreen,
        ocrByNodeId: Map<Int, String>,
        sparseOcrLines: List<String> = emptyList(),
        virtualOcrNodes: List<OcrTextElement> = emptyList(),
        maxChars: Int = DEFAULT_MAX_CHARS,
    ): PrunedScreen {
        if (ocrByNodeId.isEmpty() && sparseOcrLines.isEmpty() && virtualOcrNodes.isEmpty()) return screen
        val updatedNodes = screen.nodes.map { node ->
            val ocr = ocrByNodeId[node.nodeId]?.takeIf { it.isNotBlank() }
            if (ocr != null) node.copy(ocrLabel = ocr) else node
        }.toMutableList()
        val updatedTargets = screen.nodeTargets.toMutableMap()
        ocrByNodeId.forEach { (nodeId, ocr) ->
            val existing = updatedTargets[nodeId] ?: return@forEach
            if (existing.rawText.isNullOrBlank() && existing.contentDescription.isNullOrBlank()) {
                updatedTargets[nodeId] = existing.copy(contentDescription = ocr)
            }
        }

        // Synthesize [OCR_VIRTUAL] nodes for Blinkit/Flutter/Canvas/WebView screens
        // or OCR text blocks that don't overlap any XML node.
        var nextId = (updatedNodes.maxOfOrNull { it.nodeId } ?: 0) + 1
        var virtualCount = 0
        for (el in virtualOcrNodes) {
            if (!el.bounds.isValidArea || el.text.isBlank()) continue
            val nodeId = nextId++
            val vNode = PrunedUiNode(
                nodeId = nodeId,
                cls = "OcrText",
                text = el.text,
                bounds = el.bounds.toCompactString(),
                clickable = true,
                enabled = true,
                isVirtualOcr = true,
                semanticRole = UiSemanticRole.UNKNOWN.wireValue,
            )
            updatedNodes += vNode
            updatedTargets[nodeId] = NodeTarget(
                nodeId = nodeId,
                bounds = el.bounds,
                viewIdResourceName = null,
                rawText = el.text,
                contentDescription = el.text,
                className = "OcrText",
                semanticRole = UiSemanticRole.UNKNOWN,
                isVirtualOcr = true,
            )
            virtualCount++
        }

        val header = buildString {
            append("APP_NAME=").append(screen.appName.ifBlank { screen.packageName })
            append(" PACKAGE=").append(screen.packageName.ifBlank { "unknown" })
            append(" KEYBOARD_OPEN=").append(screen.keyboardOpen)
            append(" SCROLLABLE_UP=").append(screen.scrollableUp)
            append(" SCROLLABLE_DOWN=").append(screen.scrollableDown)
            append(" SCREEN_SIZE=").append(screen.screenWidthPx).append('x').append(screen.screenHeightPx)
            if (screen.semanticSummary.isNotBlank()) {
                append("\nSTATE:").append(screen.semanticSummary)
            }
            append("\nPKG:").append(screen.packageName)
        }
        val builder = StringBuilder(header)
        for (node in updatedNodes) {
            val isNumbered = node.nodeId > 0 && (node.clickable || node.editable || node.isVirtualOcr)
            val line = if (isNumbered) {
                val role = UiSemanticRole.entries.firstOrNull { it.wireValue == node.semanticRole } ?: UiSemanticRole.UNKNOWN
                val flags = buildFlags(
                    clickable = node.clickable,
                    parentClickable = node.parentClickable,
                    editable = node.editable,
                    scrollable = node.scrollable,
                    enabled = node.enabled,
                    selected = node.selected,
                    checkable = false,
                    checked = false,
                    isVirtualOcr = node.isVirtualOcr,
                )
                formatCompactLine(node, flags, role)
            } else {
                val label = (node.text ?: node.desc ?: node.hint)?.trim().orEmpty()
                if (label.isEmpty()) continue
                "TEXT: \"$label\""
            }
            if (builder.length + line.length + 1 <= maxChars) {
                builder.append('\n').append(line)
            }
        }
        if (sparseOcrLines.isNotEmpty() && virtualCount == 0) {
            val ocrBlock = "\nOCR_TEXT:\n" + sparseOcrLines.joinToString("\n") { "- $it" }
            if (builder.length + ocrBlock.length <= maxChars) {
                builder.append(ocrBlock)
            }
        }
        val combined = builder.toString()
        val totalClickables = updatedNodes.count { it.clickable && it.enabled }
        return screen.copy(
            nodes = updatedNodes,
            nodeTargets = updatedTargets,
            compactText = combined,
            clickableCount = totalClickables,
            estimatedTokens = (combined.length + 3) / 4,
            ocrEnrichedCount = ocrByNodeId.size + virtualCount + if (virtualCount == 0) sparseOcrLines.size else 0,
        )
    }

    /**
     * Turns raw Android resource IDs like `com.app:id/btn_close` or `search_icon`
     * into readable fallback labels (`"close"`, `"search"`). Returns null for vague IDs.
     */
    fun cleanResourceId(viewIdResourceName: String?): String? {
        val raw = viewIdResourceName?.substringAfterLast("/")?.trim().orEmpty()
        if (raw.isBlank() || raw.length > 48) return null
        val camelSplit = raw.replace(Regex("([a-z])([A-Z])"), "$1_$2")
        val tokens = camelSplit
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotBlank() && it !in resourceNoiseTokens && !it.all(Char::isDigit) }
        if (tokens.isEmpty()) return null
        val joined = tokens.take(3).joinToString(" ")
        if (joined in vagueResourceLabels || joined.length < 2) return null
        return joined
    }

    private fun buildFlags(
        clickable: Boolean,
        parentClickable: Boolean,
        editable: Boolean,
        scrollable: Boolean,
        enabled: Boolean,
        selected: Boolean,
        checkable: Boolean,
        checked: Boolean,
        isVirtualOcr: Boolean = false,
    ): String = buildList {
        if (isVirtualOcr) add("OCR_VIRTUAL")
        if (clickable) add("CLICKABLE")
        if (parentClickable) add("PARENT_CLICKABLE")
        if (editable) add("EDITABLE")
        if (scrollable) add("SCROLLABLE")
        if (!enabled) add("DISABLED")
        if (selected) add("SELECTED")
        if (checkable) add(if (checked) "CHECKED" else "UNCHECKED")
    }.joinToString(",")

    private fun formatCompactLine(node: PrunedUiNode, flags: String, role: UiSemanticRole): String {
        val roleTag = when (role) {
            UiSemanticRole.SEARCH_INPUT,
            UiSemanticRole.SEARCH_TRIGGER,
            UiSemanticRole.LOCATION_SELECTOR,
            UiSemanticRole.ADDRESS_INPUT,
            UiSemanticRole.CART_BUTTON,
            UiSemanticRole.CHECKOUT_CTA,
            UiSemanticRole.SEND_ACTION,
            UiSemanticRole.ATTACHMENT_BUTTON,
            UiSemanticRole.FILE_PICKER_OPTION,
            UiSemanticRole.MEDIA_OR_GALLERY,
            UiSemanticRole.FILTER_SORT_CONTROL,
            UiSemanticRole.CONFIRMATION_CTA,
            UiSemanticRole.DIALOG_DISMISS,
            -> "|role=${role.wireValue}"
            else -> ""
        }
        return buildString {
            append('#').append(node.nodeId).append(' ').append(node.cls)
            if (flags.isNotEmpty() || roleTag.isNotEmpty()) {
                append(" [").append(flags).append(roleTag).append(']')
            }
            node.text?.let { append(" \"").append(it).append('"') }
            node.desc?.let { append(" desc=\"").append(it).append('"') }
            node.ocrLabel?.let { append(" [OCR: \"").append(it).append("\"]") }
            node.hint?.let { append(" hint=\"").append(it).append('"') }
            node.resId?.let { append(" id=").append(it) }
            append(' ').append(node.bounds)
        }
    }

    fun shortenClassName(fullClassName: String): String {
        val raw = fullClassName.substringAfterLast('.').ifBlank { "View" }
        return when {
            raw.startsWith("AppCompat") && raw.length > 9 -> raw.removePrefix("AppCompat")
            raw.startsWith("Material") && raw.endsWith("Button") -> "Button"
            raw == "TextInputEditText" -> "EditText"
            else -> raw
        }
    }

    private fun extractChildLabel(node: RawUiNode, maxDepth: Int): String? {
        if (maxDepth <= 0) return null
        val collected = mutableListOf<String>()
        fun walk(current: RawUiNode, depth: Int) {
            if (depth > maxDepth || collected.size >= 2) return
            for (child in current.children) {
                if (!child.isVisibleToUser || child.isClickable) continue
                val label = child.text?.takeIf { it.isNotBlank() }
                    ?: child.contentDescription?.takeIf { it.isNotBlank() }
                if (label != null) {
                    collected += label.trim()
                    if (collected.size >= 2) return
                } else {
                    walk(child, depth + 1)
                }
            }
        }
        walk(node, 1)
        return collected.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun String.normalizeWhitespace(maxLen: Int): String {
        val cleaned = trim().replace(Regex("\\s+"), " ")
        return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen - 1) + "…"
    }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }.take(16)
    }

    private data class CandidateNode(
        val raw: RawUiNode,
        val shortClass: String,
        val isInteractive: Boolean,
        val parentClickable: Boolean,
        val cleanedResLabel: String?,
        val boundProductTitle: String? = null,
        val isProductCardContainer: Boolean = false,
        val isAvatar: Boolean = false,
        val rolledUpLabel: String? = null,
    )

    private fun isCommercePriorityCandidate(cand: CandidateNode): Boolean {
        val label = "${cand.raw.text.orEmpty()} ${cand.raw.contentDescription.orEmpty()} ${cand.rolledUpLabel.orEmpty()} ${cand.raw.viewIdResourceName.orEmpty()}".lowercase()
        return cand.boundProductTitle != null ||
            isShortCommerceActionLabel(cand.raw.text ?: cand.raw.contentDescription) ||
            label.contains("stepper") ||
            label.contains("view cart") ||
            label.contains("add to cart") ||
            label.contains("search")
    }

    private fun isAvatarNode(node: RawUiNode, shortCls: String, resIdLower: String): Boolean {
        val descLower = node.contentDescription.orEmpty().lowercase()
        val textLower = node.text.orEmpty().lowercase()
        if (resIdLower.contains("contact_photo") || resIdLower.contains("avatar")) return true
        if (descLower.contains("profile icon") || descLower.contains("group icon") || descLower.contains("profile picture")) return true
        if (shortCls == "ImageView" && (descLower.contains("picture") || textLower.contains("picture") || descLower.contains("photo"))) return true
        return false
    }

    private fun isFullScreenWrapperId(resIdLower: String): Boolean {
        return resIdLower == "coordinator" ||
            resIdLower == "touch_outside" ||
            resIdLower == "container" ||
            resIdLower == "root"
    }

    private fun extractStepperLabel(node: RawUiNode): String? {
        val tokens = mutableListOf<String>()
        fun walk(n: RawUiNode, depth: Int) {
            if (depth > 4 || tokens.size >= 4) return
            n.text?.trim()?.takeIf { it.isNotEmpty() }?.let(tokens::add)
                ?: n.contentDescription?.trim()?.takeIf { it.isNotEmpty() }?.let(tokens::add)
            for (c in n.children) walk(c, depth + 1)
        }
        walk(node, 0)
        return tokens.distinct().takeIf { it.isNotEmpty() }?.joinToString(" ")?.take(40)
    }

    private fun extractRowDescendantText(node: RawUiNode, maxDepth: Int): String? {
        val texts = mutableListOf<String>()
        fun walk(n: RawUiNode, depth: Int) {
            if (depth > maxDepth || texts.size >= 4 || !n.isVisibleToUser) return
            val cls = shortenClassName(n.className)
            val candidate = when {
                cls == "TextView" -> n.text?.trim()
                cls != "ImageView" -> n.text?.trim()?.takeIf { it.isNotEmpty() }
                    ?: n.contentDescription?.trim()?.takeIf { it.isNotEmpty() }
                else -> null
            }
            if (!candidate.isNullOrBlank()) {
                val lower = candidate.lowercase()
                if (!lower.contains("group profile icon") && !lower.contains("profile icon") && !lower.contains("profile picture")) {
                    texts += candidate
                }
            }
            for (c in n.children) walk(c, depth + 1)
        }
        walk(node, 1)
        return texts.distinct().takeIf { it.isNotEmpty() }?.joinToString(" · ")?.take(80)
    }

    private fun findCardProductTitle(
        actionNode: RawUiNode,
        ancestors: List<RawUiNode>,
        screenHeightPx: Int,
    ): String? {
        val maxCardHeight = (screenHeightPx * CARD_MAX_HEIGHT_RATIO).toInt().coerceAtLeast(1)
        // Walk up to 3 ancestor containers smaller than 45% of screen height.
        // Prefer the ancestor card container's own contentDescription when it looks like a product title
        // (e.g. Blinkit "Coca-Cola Diet Coke Soft Drink, 330 ml").
        for (card in ancestors.asReversed().take(3)) {
            if (card.bounds.height >= maxCardHeight) break
            val cardDesc = card.contentDescription?.trim()
            if (looksLikeProductTitle(cardDesc)) {
                return cardDesc
            }
            val texts = mutableListOf<String>()
            collectProductTextCandidates(card, skipNode = actionNode, out = texts, depth = 0)
            val best = pickBestProductTitle(texts)
            if (best != null) return best
        }
        return null
    }

    private fun collectProductTextCandidates(
        node: RawUiNode,
        skipNode: RawUiNode,
        out: MutableList<String>,
        depth: Int,
    ) {
        if (depth > 6 || node === skipNode || !node.isVisibleToUser) return
        val shortCls = shortenClassName(node.className)
        // Ignore ImageView descriptions ("View nutritional information", decorative icons)
        if (shortCls != "ImageView") {
            val label = node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription?.takeIf { it.isNotBlank() }
            if (label != null) {
                out += label.trim()
            }
        }
        for (child in node.children) {
            collectProductTextCandidates(child, skipNode, out, depth + 1)
        }
    }

    private fun findSpatialProductTitle(
        actionBounds: NodeBounds,
        candidates: List<CandidateNode>,
        screenWidthPx: Int,
        screenHeightPx: Int,
    ): String? {
        val maxDy = (screenHeightPx * 0.25f).toInt().coerceAtLeast(160)
        val maxDx = (screenWidthPx * 0.55f).toInt().coerceAtLeast(240)
        return candidates
            .mapNotNull { cand ->
                val rawLabel = cand.raw.text?.takeIf { it.isNotBlank() } ?: cand.raw.contentDescription?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                if (!looksLikeProductTitle(rawLabel)) return@mapNotNull null
                val b = cand.raw.bounds
                if (!b.isValidArea) return@mapNotNull null
                val above = b.bottom <= actionBounds.bottom + 24 &&
                    (actionBounds.top - b.centerY) in -24..maxDy &&
                    kotlin.math.abs(b.centerX - actionBounds.centerX) <= (actionBounds.width + maxDx / 2)
                val left = kotlin.math.abs(b.centerY - actionBounds.centerY) <= actionBounds.height.coerceAtLeast(60) &&
                    b.right <= actionBounds.left + 40 &&
                    (actionBounds.left - b.centerX) in 0..maxDx
                if (!above && !left) return@mapNotNull null
                val dist = kotlin.math.abs(actionBounds.centerY - b.centerY) +
                    kotlin.math.abs(actionBounds.centerX - b.centerX)
                Triple(rawLabel.trim(), dist, rawLabel.trim().length)
            }
            .sortedWith(compareBy<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })
            .firstOrNull()
            ?.first
    }

    private fun containsShortCommerceActionDescendant(node: RawUiNode, maxDepth: Int, depth: Int = 0): Boolean {
        if (depth > maxDepth) return false
        if (depth > 0) {
            val label = node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription?.takeIf { it.isNotBlank() }
            if (isShortCommerceActionLabel(label)) return true
        }
        return node.children.any { containsShortCommerceActionDescendant(it, maxDepth, depth + 1) }
    }

    companion object {
        const val DEFAULT_MAX_NODES = 60
        const val DEFAULT_MAX_CHARS = 3200
        private const val MAX_TEXT_LEN = 80
        private const val MAX_DESC_LEN = 60
        private const val MAX_HINT_LEN = 40
        private const val CARD_MAX_HEIGHT_RATIO = 0.45f

        private val SHORT_COMMERCE_ACTION_REGEX = Regex(
            """^(?:add(?:\s+(?:to\s+(?:cart|bag)|item))?|\+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val NON_PRODUCT_TITLE_REGEX = Regex(
            """^(?:₹\s*\d[\d,.]*|rs\.?\s*\d[\d,.]*|\d+(?:\.\d+)?\s*(?:g|gm|gms|kg|ml|l|ltr|pc|pcs|pack|packs|mins?|hrs?|%)(?:\s+off)?|mrp.*|save\s+.*|off|bestseller|ad|sponsored|\+|-|add|buy|customisable|out\s+of\s+stock|\d+\s+options?|chilled|zero\s+sugar|sugar\s+free|no\s+added\s+sugar|veg|non[- ]?veg|trending|new|popular|view\s+nutritional\s+information.*|nutritional\s+info.*|increase\s+quantity.*|decrease\s+quantity.*|quantity\s*\d*.*|qty.*|remove\s+item.*)$""",
            RegexOption.IGNORE_CASE,
        )

        fun isShortCommerceActionLabel(label: String?): Boolean {
            val trimmed = label?.trim().orEmpty()
            return trimmed.isNotEmpty() && SHORT_COMMERCE_ACTION_REGEX.matches(trimmed)
        }

        fun looksLikeProductTitle(label: String?): Boolean {
            val cleaned = label?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
            if (cleaned.length < 4) return false
            if (isShortCommerceActionLabel(cleaned)) return false
            if (NON_PRODUCT_TITLE_REGEX.matches(cleaned)) return false
            if (cleaned.count(Char::isLetter) < 3) return false
            return true
        }

        fun pickBestProductTitle(candidates: List<String>): String? {
            return candidates
                .map { it.trim().replace(Regex("\\s+"), " ") }
                .filter(::looksLikeProductTitle)
                .distinct()
                .maxByOrNull { it.length }
        }
    }
}
