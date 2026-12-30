package com.mimore.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.desk.DeskSourceLink
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.IbmPlexMonoFontFamily
import com.mimore.app.ui.theme.MimorePalette
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.delay

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class NumberedItem(val index: String, val text: String) : MarkdownBlock
    data class Callout(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Divider : MarkdownBlock
}

/**
 * Clean, Claude / ChatGPT / Google-style native Compose Markdown renderer in authentic Mimore Figtree font:
 * - No orange boxes around blockquotes or loud orange highlight slabs
 * - Full recursive inline parser (**bold**, *italic*, __underline__/<u>, ==highlight==,
 *   `code`, clickable [label](url), and centered [1] citation pill badges)
 * - Clean horizontally-scrollable GFM tables, hairline dividers, and fenced code cards with Copy
 */
@Composable
fun DeskRichMarkdown(
    markdown: String,
    sources: List<DeskSourceLink>,
    onOpenUrl: (String) -> Unit,
    animateWords: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val blockMeta = remember(blocks) {
        var cursor = 0
        blocks.map { block ->
            val count = when (block) {
                is MarkdownBlock.Heading -> countRevealUnits(block.text)
                is MarkdownBlock.Paragraph -> countRevealUnits(block.text)
                is MarkdownBlock.BulletItem -> countRevealUnits(block.text)
                is MarkdownBlock.NumberedItem -> countRevealUnits(block.text)
                is MarkdownBlock.Callout -> countRevealUnits(block.text)
                is MarkdownBlock.Table -> 4
                is MarkdownBlock.CodeBlock -> 3
                MarkdownBlock.Divider -> 1
            }.coerceAtLeast(1)
            val range = cursor to count
            cursor += count
            range
        }
    }
    val totalUnits = remember(blockMeta) {
        blockMeta.lastOrNull()?.let { it.first + it.second } ?: 0
    }
    val fadeWindow = 4.5f
    val revealAnim = remember(markdown, animateWords) {
        Animatable(if (animateWords && totalUnits > 0) 0f else (totalUnits + fadeWindow + 1f))
    }
    LaunchedEffect(markdown, animateWords, totalUnits) {
        if (animateWords && totalUnits > 0) {
            val target = totalUnits + fadeWindow + 0.5f
            val durationMs = (totalUnits * 34L).coerceIn(550L, 3800L).toInt()
            revealAnim.animateTo(
                targetValue = target,
                animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
            )
        }
    }
    val revealCursor = revealAnim.value

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        blocks.forEachIndexed { idx, block ->
            val (blockStart, blockLen) = blockMeta[idx]
            val blockFade = ((revealCursor - blockStart) / fadeWindow).coerceIn(0f, 1f)
            when (block) {
                is MarkdownBlock.Heading -> {
                    val isDisplay = block.level <= 2
                    if (idx > 0) Spacer(Modifier.height(if (isDisplay) 8.dp else 4.dp))
                    val style = TextStyle(
                        fontFamily = FigtreeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = when (block.level) {
                            1 -> 20.sp
                            2 -> 18.sp
                            3 -> 16.sp
                            else -> 15.sp
                        },
                        lineHeight = when (block.level) {
                            1 -> 26.sp
                            2 -> 24.sp
                            else -> 22.sp
                        },
                        letterSpacing = (-0.25).sp,
                    )
                    RichInlineText(
                        raw = block.text,
                        palette = p,
                        sources = sources,
                        textStyle = style,
                        textColor = p.primaryText,
                        onOpenUrl = onOpenUrl,
                        startWordIndex = blockStart,
                        wordCount = blockLen,
                        revealCursor = revealCursor,
                        fadeWindow = fadeWindow,
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    RichInlineText(
                        raw = block.text,
                        palette = p,
                        sources = sources,
                        textStyle = TextStyle(
                            fontFamily = FigtreeFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 15.sp,
                            lineHeight = 23.5.sp,
                        ),
                        textColor = p.primaryText,
                        onOpenUrl = onOpenUrl,
                        startWordIndex = blockStart,
                        wordCount = blockLen,
                        revealCursor = revealCursor,
                        fadeWindow = fadeWindow,
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indentLevel * 14).dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 9.5.dp)
                                .width(4.5.dp)
                                .height(4.5.dp)
                                .graphicsLayer { alpha = blockFade }
                                .clip(CircleShape)
                                .background(if (block.indentLevel == 0) p.secondaryText else p.mutedText),
                        )
                        RichInlineText(
                            raw = block.text,
                            palette = p,
                            sources = sources,
                            textStyle = TextStyle(
                                fontFamily = FigtreeFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 15.sp,
                                lineHeight = 23.sp,
                            ),
                            textColor = p.primaryText,
                            onOpenUrl = onOpenUrl,
                            startWordIndex = blockStart,
                            wordCount = blockLen,
                            revealCursor = revealCursor,
                            fadeWindow = fadeWindow,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "${block.index}.",
                            style = TextStyle(
                                fontFamily = FigtreeFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.5.sp,
                                lineHeight = 23.sp,
                            ),
                            color = p.secondaryText,
                            modifier = Modifier
                                .width(22.dp)
                                .graphicsLayer { alpha = blockFade },
                        )
                        RichInlineText(
                            raw = block.text,
                            palette = p,
                            sources = sources,
                            textStyle = TextStyle(
                                fontFamily = FigtreeFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 15.sp,
                                lineHeight = 23.sp,
                            ),
                            textColor = p.primaryText,
                            onOpenUrl = onOpenUrl,
                            startWordIndex = blockStart,
                            wordCount = blockLen,
                            revealCursor = revealCursor,
                            fadeWindow = fadeWindow,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Clean unboxed editorial blockquote like Claude / ChatGPT / Gemini (NO orange card!)
                is MarkdownBlock.Callout -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(vertical = 2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .fillMaxHeight()
                                .graphicsLayer { alpha = blockFade }
                                .clip(CircleShape)
                                .background(p.mutedText.copy(alpha = 0.45f)),
                        )
                        RichInlineText(
                            raw = block.text,
                            palette = p,
                            sources = sources,
                            textStyle = TextStyle(
                                fontFamily = FigtreeFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 15.sp,
                                lineHeight = 23.sp,
                            ),
                            textColor = p.secondaryText,
                            onOpenUrl = onOpenUrl,
                            startWordIndex = blockStart,
                            wordCount = blockLen,
                            revealCursor = revealCursor,
                            fadeWindow = fadeWindow,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 13.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    Box(modifier = Modifier.graphicsLayer { alpha = blockFade }) {
                        DeskMarkdownTable(
                            headers = block.headers,
                            rows = block.rows,
                            palette = p,
                            sources = sources,
                            onOpenUrl = onOpenUrl,
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Box(modifier = Modifier.graphicsLayer { alpha = blockFade }) {
                        DeskCodeCard(
                            language = block.language,
                            code = block.code,
                            palette = p,
                        )
                    }
                }

                MarkdownBlock.Divider -> {
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider(
                        thickness = 0.6.dp,
                        color = p.hairline,
                        modifier = Modifier.graphicsLayer { alpha = blockFade },
                    )
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun DeskMarkdownTable(
    headers: List<String>,
    rows: List<List<String>>,
    palette: MimorePalette,
    sources: List<DeskSourceLink>,
    onOpenUrl: (String) -> Unit,
) {
    val colCount = headers.size.coerceAtLeast(rows.maxOfOrNull { it.size } ?: 1)
    val colWidths = remember(headers, rows, colCount) {
        (0 until colCount).map { colIdx ->
            val maxLen = maxOf(
                stripInlineMarkersForWidth(headers.getOrNull(colIdx).orEmpty()).length,
                rows.maxOfOrNull { stripInlineMarkersForWidth(it.getOrNull(colIdx).orEmpty()).length } ?: 0,
            )
            (maxLen * 7.6f + 26f).coerceIn(88f, 188f).dp
        }
    }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.75.dp, palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
    ) {
        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Column {
                Row(
                    modifier = Modifier.background(palette.elevatedSurface),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    (0 until colCount).forEach { colIdx ->
                        Box(
                            modifier = Modifier
                                .width(colWidths[colIdx])
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            RichInlineText(
                                raw = headers.getOrNull(colIdx).orEmpty(),
                                palette = palette,
                                sources = sources,
                                textStyle = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                ),
                                textColor = palette.primaryText,
                                onOpenUrl = onOpenUrl,
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = palette.border)

                rows.forEachIndexed { rIdx, row ->
                    val rowBg = if (rIdx % 2 == 1) {
                        palette.secondaryBackground.copy(alpha = if (palette.isDark) 0.55f else 0.65f)
                    } else {
                        Color.Transparent
                    }
                    Row(
                        modifier = Modifier.background(rowBg),
                        verticalAlignment = Alignment.Top,
                    ) {
                        (0 until colCount).forEach { colIdx ->
                            Box(
                                modifier = Modifier
                                    .width(colWidths[colIdx])
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                RichInlineText(
                                    raw = row.getOrNull(colIdx).orEmpty(),
                                    palette = palette,
                                    sources = sources,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = if (colIdx == 0) FontWeight.Medium else FontWeight.Normal,
                                    ),
                                    textColor = if (colIdx == 0) palette.primaryText else palette.secondaryText,
                                    onOpenUrl = onOpenUrl,
                                )
                            }
                        }
                    }
                    if (rIdx < rows.lastIndex) {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.hairline)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskCodeCard(
    language: String,
    code: String,
    palette: MimorePalette,
) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    val cardBg = if (palette.isDark) Color(0xFF0E0D0C) else Color(0xFF1D1C1A)
    val headerBg = if (palette.isDark) Color(0xFF191815) else Color(0xFF282623)

    Surface(
        color = cardBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.7.dp, Color(0x22FFFFFF)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = language.ifBlank { "code" }.lowercase(),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 11.sp,
                    ),
                    color = Color(0xFFB5AFA4),
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Desk Code", code))
                            copied = true
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (copied) {
                        DeskCheckIcon(tint = palette.success, size = 12.dp)
                        Text(
                            text = "Copied",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = palette.success,
                        )
                    } else {
                        DeskCopyIcon(tint = Color(0xFFB5AFA4), size = 12.dp)
                        Text(
                            text = "Copy",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = Color(0xFFB5AFA4),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 13.dp, vertical = 12.dp),
            ) {
                Text(
                    text = code,
                    style = TextStyle(
                        fontFamily = IbmPlexMonoFontFamily,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = Color(0xFFF2EFE9),
                    ),
                )
            }
        }
    }
}

private val WORD_TOKEN_RE = Regex("""\S+""")

private fun countRevealUnits(raw: String): Int =
    WORD_TOKEN_RE.findAll(raw).count().coerceAtLeast(1)

private fun applyWordFade(
    base: AnnotatedString,
    startWordIndex: Int,
    revealCursor: Float,
    fadeWindow: Float,
    defaultColor: Color,
    wordRanges: List<IntRange>,
): AnnotatedString {
    val builder = AnnotatedString.Builder(base)
    val baseSpans = base.spanStyles
    wordRanges.forEachIndexed { localIdx, range ->
        val alpha = ((revealCursor - (startWordIndex + localIdx)) / fadeWindow).coerceIn(0f, 1f)
        if (alpha < 0.999f) {
            val overlappingColor = baseSpans.lastOrNull {
                it.start <= range.first && it.end >= range.last + 1 && it.item.color != Color.Unspecified
            }?.item?.color ?: defaultColor
            val overlappingBg = baseSpans.lastOrNull {
                it.start <= range.first && it.end >= range.last + 1 && it.item.background != Color.Unspecified
            }?.item?.background ?: Color.Unspecified
            builder.addStyle(
                SpanStyle(
                    color = overlappingColor.copy(alpha = overlappingColor.alpha * alpha),
                    background = if (overlappingBg != Color.Unspecified) {
                        overlappingBg.copy(alpha = overlappingBg.alpha * alpha)
                    } else {
                        Color.Unspecified
                    },
                ),
                start = range.first,
                end = range.last + 1,
            )
        }
    }
    return builder.toAnnotatedString()
}

@Composable
private fun RichInlineText(
    raw: String,
    palette: MimorePalette,
    sources: List<DeskSourceLink>,
    textStyle: TextStyle,
    textColor: Color,
    onOpenUrl: (String) -> Unit,
    startWordIndex: Int = 0,
    wordCount: Int = 0,
    revealCursor: Float = Float.MAX_VALUE,
    fadeWindow: Float = 4.5f,
    modifier: Modifier = Modifier,
) {
    val (annotated, inlineContent) = remember(raw, palette, sources) {
        buildRichAnnotated(raw, palette, sources, onOpenUrl)
    }
    val wordRanges = remember(annotated) {
        WORD_TOKEN_RE.findAll(annotated.text).map { it.range }.toList()
    }
    val isFullyRevealed = revealCursor >= (startWordIndex + maxOf(wordCount, wordRanges.size) + fadeWindow)
    val displayed = if (isFullyRevealed || wordRanges.isEmpty()) {
        annotated
    } else {
        applyWordFade(
            base = annotated,
            startWordIndex = startWordIndex,
            revealCursor = revealCursor,
            fadeWindow = fadeWindow,
            defaultColor = textColor,
            wordRanges = wordRanges,
        )
    }
    val blockAlpha = if (isFullyRevealed) 1f else ((revealCursor - startWordIndex) / 2.5f).coerceIn(0f, 1f)
    Text(
        text = displayed,
        style = textStyle.copy(color = textColor),
        inlineContent = inlineContent,
        modifier = if (blockAlpha < 0.999f && inlineContent.isNotEmpty()) {
            modifier.graphicsLayer { alpha = blockAlpha.coerceAtLeast(0.01f) }
        } else {
            modifier
        },
    )
}

private fun buildRichAnnotated(
    raw: String,
    palette: MimorePalette,
    sources: List<DeskSourceLink>,
    onOpenUrl: (String) -> Unit,
): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inlineMap = mutableMapOf<String, InlineTextContent>()
    val codeBg = palette.secondaryBackground

    val text = buildAnnotatedString {
        fun appendRange(str: String, offsetBase: Int, depth: Int) {
            if (depth > 4) {
                append(str)
                return
            }
            var i = 0
            while (i < str.length) {
                when {
                    // Inline `code`
                    str[i] == '`' -> {
                        val end = str.indexOf('`', i + 1)
                        if (end > i + 1) {
                            val s = length
                            append(str.substring(i + 1, end))
                            addStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    background = codeBg,
                                    color = palette.primaryText,
                                    fontSize = 12.5.sp,
                                ),
                                s,
                                length,
                            )
                            i = end + 1
                        } else {
                            append('`')
                            i += 1
                        }
                    }

                    // ==highlight== (subtle bold emphasis — no loud orange slab)
                    str.startsWith("==", i) -> {
                        val end = str.indexOf("==", i + 2)
                        if (end > i + 2) {
                            val inner = str.substring(i + 2, end)
                            val s = length
                            appendRange(inner, offsetBase + i + 2, depth + 1)
                            addStyle(
                                SpanStyle(
                                    color = palette.primaryText,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                s,
                                length,
                            )
                            i = end + 2
                        } else {
                            append("==")
                            i += 2
                        }
                    }

                    // <u>underline</u>
                    str.startsWith("<u>", i, ignoreCase = true) -> {
                        val end = str.indexOf("</u>", i + 3, ignoreCase = true)
                        if (end > i + 3) {
                            val inner = str.substring(i + 3, end)
                            val s = length
                            appendRange(inner, offsetBase + i + 3, depth + 1)
                            addStyle(SpanStyle(textDecoration = TextDecoration.Underline), s, length)
                            i = end + 4
                        } else {
                            append("<u>")
                            i += 3
                        }
                    }

                    // __underline__
                    str.startsWith("__", i) -> {
                        val end = str.indexOf("__", i + 2)
                        if (end > i + 2) {
                            val inner = str.substring(i + 2, end)
                            val s = length
                            appendRange(inner, offsetBase + i + 2, depth + 1)
                            addStyle(SpanStyle(textDecoration = TextDecoration.Underline), s, length)
                            i = end + 2
                        } else {
                            append("__")
                            i += 2
                        }
                    }

                    // ***bold italic***
                    str.startsWith("***", i) -> {
                        val end = str.indexOf("***", i + 3)
                        if (end > i + 3) {
                            val inner = str.substring(i + 3, end)
                            val s = length
                            appendRange(inner, offsetBase + i + 3, depth + 1)
                            addStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.SemiBold,
                                    fontStyle = FontStyle.Italic,
                                    color = palette.primaryText,
                                ),
                                s,
                                length,
                            )
                            i = end + 3
                        } else {
                            append('*')
                            i += 1
                        }
                    }

                    // **bold** (supports nested highlights, links, and citation pills!)
                    str.startsWith("**", i) -> {
                        val end = str.indexOf("**", i + 2)
                        if (end > i + 2) {
                            val inner = str.substring(i + 2, end)
                            val s = length
                            appendRange(inner, offsetBase + i + 2, depth + 1)
                            addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.primaryText), s, length)
                            i = end + 2
                        } else {
                            append('*')
                            i += 1
                        }
                    }

                    // *italic* (strict delimiter guards so multiplication or orphan * never break)
                    str[i] == '*' && i + 1 < str.length && !str[i + 1].isWhitespace() -> {
                        val end = findClosingSingleAsterisk(str, i + 1)
                        if (end > i + 1) {
                            val inner = str.substring(i + 1, end)
                            val s = length
                            appendRange(inner, offsetBase + i + 1, depth + 1)
                            addStyle(SpanStyle(fontStyle = FontStyle.Italic), s, length)
                            i = end + 1
                        } else {
                            append('*')
                            i += 1
                        }
                    }

                    // Clickable Markdown link [Label](https://...) OR citation pill [1]
                    str[i] == '[' -> {
                        val closeBracket = str.indexOf(']', i + 1)
                        if (closeBracket > i + 1) {
                            val label = str.substring(i + 1, closeBracket)
                            if (closeBracket + 1 < str.length && str[closeBracket + 1] == '(') {
                                val closeParen = str.indexOf(')', closeBracket + 2)
                                if (closeParen > closeBracket + 2) {
                                    val targetUrl = str.substring(closeBracket + 2, closeParen).trim()
                                    val startIdx = length
                                    if (targetUrl.startsWith("http", ignoreCase = true)) {
                                        pushLink(
                                            LinkAnnotation.Clickable(
                                                tag = "url_${offsetBase}_$startIdx",
                                                styles = TextLinkStyles(
                                                    style = SpanStyle(
                                                        color = palette.accent,
                                                        fontWeight = FontWeight.Medium,
                                                        textDecoration = TextDecoration.Underline,
                                                    ),
                                                ),
                                                linkInteractionListener = { onOpenUrl(targetUrl) },
                                            ),
                                        )
                                        append(label)
                                        pop()
                                    } else {
                                        append(label)
                                        addStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.Medium), startIdx, length)
                                    }
                                    i = closeParen + 1
                                    continue
                                }
                            }
                            val num = label.trim().toIntOrNull()
                            if (num != null && num in 1..99 && label.trim() == num.toString()) {
                                val sourceUrl = sources.getOrNull(num - 1)?.url
                                val pillId = "cite_${num}_${offsetBase}_$i"
                                inlineMap[pillId] = InlineTextContent(
                                    placeholder = Placeholder(
                                        width = if (num >= 10) 24.sp else 20.sp,
                                        height = 19.sp,
                                        placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
                                    ),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .padding(horizontal = 1.dp)
                                            .clip(CircleShape)
                                            .background(palette.accent.copy(alpha = if (palette.isDark) 0.22f else 0.14f))
                                            .clickable(enabled = !sourceUrl.isNullOrBlank()) {
                                                sourceUrl?.let(onOpenUrl)
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = num.toString(),
                                            style = TextStyle(
                                                fontFamily = FigtreeFontFamily,
                                                fontSize = 10.sp,
                                                lineHeight = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.accent,
                                                textAlign = TextAlign.Center,
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                            ),
                                        )
                                    }
                                }
                                appendInlineContent(pillId, "[$num]")
                                i = closeBracket + 1
                                continue
                            }
                        }
                        append('[')
                        i += 1
                    }

                    else -> {
                        append(str[i])
                        i += 1
                    }
                }
            }
        }

        appendRange(raw, 0, 0)
    }
    return text to inlineMap
}

private fun findClosingSingleAsterisk(str: String, start: Int): Int {
    var j = start
    while (j < str.length) {
        if (str[j] == '*') {
            val isDouble = j + 1 < str.length && str[j + 1] == '*'
            val prevIsSpace = j > start && str[j - 1].isWhitespace()
            if (!isDouble && !prevIsSpace) return j
            if (isDouble) j += 2 else j += 1
        } else {
            j += 1
        }
    }
    return -1
}

private fun stripInlineMarkersForWidth(raw: String): String = raw
    .replace(Regex("""\[([^\]]+)\]\([^)]+\)"""), "$1")
    .replace(Regex("""\[(\d+)\]"""), " ")
    .replace(Regex("""</?u>""", RegexOption.IGNORE_CASE), "")
    .replace(Regex("""[*_`=]+"""), "")
    .trim()

fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val cleanedRaw = raw
        .replace("\r\n", "\n")
        .replace(Regex("""<!--[\s\S]*?-->"""), "")
    val lines = cleanedRaw.split('\n')
    val blocks = mutableListOf<MarkdownBlock>()
    var i = 0

    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.isEmpty()) {
            i += 1
            continue
        }

        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val buf = mutableListOf<String>()
            i += 1
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                buf.add(lines[i])
                i += 1
            }
            if (i < lines.size) i += 1
            blocks.add(MarkdownBlock.CodeBlock(lang, buf.joinToString("\n")))
            continue
        }

        if (HR_RE.matches(trimmed)) {
            blocks.add(MarkdownBlock.Divider)
            i += 1
            continue
        }

        if (trimmed.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim())) {
            val headers = splitTableRow(trimmed)
            val rows = mutableListOf<List<String>>()
            i += 2
            while (i < lines.size) {
                val r = lines[i].trim()
                if (r.isEmpty() || !r.contains('|')) break
                rows.add(splitTableRow(r))
                i += 1
            }
            blocks.add(MarkdownBlock.Table(headers, rows))
            continue
        }

        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines.add(lines[i].trim().removePrefix(">").trim())
                i += 1
            }
            val joined = quoteLines.filter { it.isNotEmpty() }.joinToString(" ")
            if (joined.isNotEmpty()) blocks.add(MarkdownBlock.Callout(joined))
            continue
        }

        val headingMatch = HEADING_RE.find(trimmed)
        if (headingMatch != null) {
            blocks.add(
                MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length.coerceIn(1, 4),
                    text = headingMatch.groupValues[2].trim(),
                ),
            )
            i += 1
            continue
        }

        val leadingSpaces = line.takeWhile { it == ' ' }.length
        val bulletMatch = BULLET_RE.find(trimmed)
        if (bulletMatch != null) {
            blocks.add(
                MarkdownBlock.BulletItem(
                    text = bulletMatch.groupValues[1].trim(),
                    indentLevel = if (leadingSpaces >= 2) 1 else 0,
                ),
            )
            i += 1
            continue
        }

        val numberedMatch = NUMBERED_RE.find(trimmed)
        if (numberedMatch != null) {
            blocks.add(
                MarkdownBlock.NumberedItem(
                    index = numberedMatch.groupValues[1],
                    text = numberedMatch.groupValues[2].trim(),
                ),
            )
            i += 1
            continue
        }

        val para = mutableListOf(trimmed)
        i += 1
        while (i < lines.size) {
            val next = lines[i].trim()
            if (
                next.isEmpty() ||
                next.startsWith("```") ||
                next.startsWith(">") ||
                HEADING_RE.matches(next) ||
                BULLET_RE.matches(next) ||
                NUMBERED_RE.matches(next) ||
                HR_RE.matches(next) ||
                (next.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim()))
            ) {
                break
            }
            para.add(next)
            i += 1
        }
        blocks.add(MarkdownBlock.Paragraph(para.joinToString(" ")))
    }

    return blocks
}

private val HR_RE = Regex("""^(?:-\s*){3,}$|^(?:\*\s*){3,}$|^(?:_\s*){3,}$""")
private val HEADING_RE = Regex("""^(#{1,4})\s+(.*)$""")
private val BULLET_RE = Regex("""^(?:[-*•])\s+(.*)$""")
private val NUMBERED_RE = Regex("""^(\d{1,2})\.\s+(.*)$""")
private val TABLE_SEP_RE = Regex("""^\|?(?:\s*:?-+:?\s*\|)+\s*:?-+:?\s*\|?$""")

private fun isTableSeparator(line: String): Boolean =
    line.contains('-') && (TABLE_SEP_RE.matches(line) || line.replace(" ", "").all { it == '|' || it == '-' || it == ':' })

private fun splitTableRow(row: String): List<String> =
    row.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split('|')
        .map { it.trim() }

fun stripMarkdownForSpeech(markdown: String): String {
    return markdown
        .replace(Regex("""```[\s\S]*?```"""), " code block omitted. ")
        .replace(Regex("""<!--[\s\S]*?-->"""), "")
        .replace(Regex("""\|?\s*:?-{2,}:?\s*\|"""), " ")
        .replace(Regex("""\[(\d+)\]"""), "")
        .replace(Regex("""\[([^\]]+)\]\([^)]+\)"""), "$1")
        .replace(Regex("""</?u>""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""[*_`=#>]+"""), " ")
        .replace('|', ',')
        .replace(Regex("""\s{2,}"""), " ")
        .trim()
}
