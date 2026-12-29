package com.example.newsapp.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.example.newsapp.data.*
import com.example.newsapp.ui.*

private val rgbValues = Regex("""rgba?\(\s*(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})(?:\s*,\s*[\d.]+)?\s*\)""")
private val chineseText = Regex("""[\u3400-\u9fff]""")

private fun String.readableColor(background: Color, foreground: Color): Color {
    val rgb = rgbValues.matchEntire(this)?.groupValues
    val source = when {
        rgb != null -> android.graphics.Color.rgb(rgb[1].toInt().coerceAtMost(255),
            rgb[2].toInt().coerceAtMost(255), rgb[3].toInt().coerceAtMost(255))
        startsWith('#') && length in 4..5 -> runCatching {
            android.graphics.Color.parseColor("#" + substring(1, 4).map { "$it$it" }.joinToString(""))
        }.getOrNull()
        else -> runCatching { android.graphics.Color.parseColor(if (startsWith('#')) take(7) else this) }.getOrNull()
    } ?: return Color.Unspecified
    // Preserve the hue of editorial emphasis while keeping it legible on both themes.
    for (step in 0..10) {
        val adjusted = ColorUtils.blendARGB(source, foreground.toArgb(), step / 10f)
        if (ColorUtils.calculateContrast(adjusted, background.toArgb()) >= 4.5) return Color(adjusted)
    }
    return foreground
}

private fun RunStyle.font(): FontFamily? {
    val family = family.orEmpty()
    return when {
        code || "mono" in family || "courier" in family || "consolas" in family -> FontFamily.Monospace
        "sans-serif" in family.substringBefore(',') || "黑体" in family || "雅黑" in family -> FontFamily.SansSerif
        "cursive" in family || "手写" in family -> FontFamily.Cursive
        "serif" in family || "times" in family || "georgia" in family || "宋" in family ||
            "楷" in family || "simsun" in family || "kaiti" in family -> FontFamily.Serif
        family.isNotEmpty() -> FontFamily.SansSerif
        else -> null
    }
}

private fun RunStyle.span(fg: Color, bg: Color, tint: Color, shade: Color): SpanStyle {
    val underlineText = underline || link != null
    return SpanStyle(
        color = color?.readableColor(bg, fg) ?: if (link != null) tint else Color.Unspecified,
        background = when {
            code -> shade
            highlight -> gold.copy(alpha = 0.28f)
            else -> Color.Unspecified
        },
        fontSize = scale.em,
        fontFamily = font(),
        fontWeight = boldness?.let { FontWeight(it) },
        fontStyle = if (italic) FontStyle.Italic else null,
        textDecoration = when {
            strike && underlineText -> TextDecoration.Underline + TextDecoration.LineThrough
            strike -> TextDecoration.LineThrough
            underlineText -> TextDecoration.Underline
            else -> null
        },
        baselineShift = when (baseline) {
            1 -> BaselineShift.Superscript
            -1 -> BaselineShift.Subscript
            else -> null
        }
    )
}

@Composable
internal fun ArticleText(block: Paragraph, prefs: ReadingPrefs, openLink: (String) -> Unit) {
    val format = block.format
    val gap = prefs.paragraphSpacingPx.coerceIn(6, 32).dp
    val base = prefs.fontSizePx.coerceIn(14, 28)
    val size = when {
        format.kind == BlockKind.Caption -> base * 0.83f
        format.kind == BlockKind.Code -> base * 0.86f
        block.heading -> base * when (format.headingLevel) {
            1 -> 1.35f
            2 -> 1.22f
            else -> 1.10f
        }
        else -> base.toFloat()
    }
    val fg = ink
    val bg = paper
    val tint = accent
    val shade = soft
    val open = rememberUpdatedState(openLink)
    val content = remember(block, fg, bg, tint, shade) {
        buildAnnotatedString {
            if (block.runs.isEmpty()) append(block.text)
            for (run in block.runs) {
                val start = length
                append(run.text)
                addStyle(run.style.span(fg, bg, tint, shade), start, length)
                run.style.link?.let { url ->
                    addLink(LinkAnnotation.Clickable(url) { open.value(url) }, start, length)
                }
            }
        }
    }
    val align = when (format.alignment) {
        "center" -> TextAlign.Center
        "right", "end" -> TextAlign.End
        "justify" -> TextAlign.Justify
        else -> TextAlign.Start
    }
    val indent = when {
        block.heading || format.kind != BlockKind.Text || format.quote || format.depth > 0 -> 0f
        format.indent != null -> format.indent
        align == TextAlign.Center || align == TextAlign.End -> 0f
        block.text.length >= 16 && chineseText.containsMatchIn(block.text.take(18)) -> 2f
        else -> 0f
    }
    val spacing = if (block.heading) 1.42 else prefs.lineHeight.coerceIn(1.3, 2.3)
    val tallest = block.runs.maxOfOrNull { it.style.scale } ?: 1f
    val lineHeight = (size * maxOf(spacing, 1.24 * tallest)).sp
    val padding = Modifier.fillMaxWidth().padding(top = if (block.heading) 7.dp else 0.dp, bottom = gap)
    when (format.kind) {
        BlockKind.Divider -> HorizontalDivider(padding)
        BlockKind.Table -> ArticleTable(block.table, base, padding)
        BlockKind.Code -> SelectionContainer {
            Text(block.text, padding.background(shade).horizontalScroll(rememberScrollState()).padding(14.dp),
                fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = lineHeight, softWrap = false)
        }
        else -> {
            val quote = if (format.quote) Modifier.drawBehind {
                drawRect(gold, size = Size(2.dp.toPx(), this.size.height))
            }.padding(start = 15.dp, end = 5.dp) else Modifier
            Row(padding.then(quote).padding(start = (format.depth - 1).coerceIn(0, 5).times(15).dp)) {
                if (format.depth > 0) {
                    Text(format.marker, Modifier.widthIn(min = 23.dp).padding(end = 7.dp),
                        color = tint, lineHeight = lineHeight, fontSize = size.sp)
                }
                SelectionContainer(Modifier.weight(1f)) {
                    Text(content, Modifier.fillMaxWidth(), fontSize = size.sp, lineHeight = lineHeight,
                        textAlign = align, style = LocalTextStyle.current.copy(textIndent = TextIndent(firstLine = indent.em)),
                        fontWeight = if (block.heading) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = if (format.quote) FontFamily.Serif else FontFamily.Default,
                        color = if (format.kind == BlockKind.Caption) muted else fg)
                }
            }
        }
    }
}

@Composable
private fun ArticleTable(rows: List<List<String>>, size: Int, modifier: Modifier) {
    val widths = remember(rows, size) {
        List(rows.maxOfOrNull { it.size } ?: 0) { col ->
            val count = rows.maxOf { it.getOrNull(col).orEmpty().length }.coerceIn(4, 12)
            (count * size * 0.87 + 24).dp
        }
    }
    BoxWithConstraints(modifier) {
        val width = widths.fold(0.dp) { total, col -> total + col }
        val extra = (maxWidth - width).coerceAtLeast(0.dp) / widths.size.coerceAtLeast(1)
        SelectionContainer(Modifier.horizontalScroll(rememberScrollState())) {
            Column(Modifier.width(maxOf(width, maxWidth))) {
                rows.forEachIndexed { index, cells ->
                    Row(Modifier.fillMaxWidth().background(if (index == 0) soft else paper)) {
                        widths.forEachIndexed { col, columnWidth ->
                            Text(cells.getOrNull(col).orEmpty(), Modifier.width(columnWidth + extra).padding(9.dp),
                                fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Normal,
                                fontSize = (size * 0.87).sp, lineHeight = (size * 1.32).sp)
                        }
                    }
                    Rule(false)
                }
            }
        }
    }
}
