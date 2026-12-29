package com.example.newsapp.data

import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities

private val markdownSyntax = Regex(
    """(?m)^ {0,3}(?:#{1,6}\s|[-*+]\s|\d+[.)]\s|>\s|```|~~~|[^\n]{1,500}\|[^\n]{0,500}\n\s*\|?:?-{3})|""" +
        """(?:\*\*|__|~~)\S.{0,800}?(?:\*\*|__|~~)|!?\[[^\n\]]*\]\([^)]+\)|`[^`\n]+`|(?<!\w)[*_]\S[^*_\n]*[*_](?!\w)"""
)
private val htmlBlock = Regex("""(?i)<(?:p|div|section|article|h[1-6]|ul|ol|li|pre|blockquote|table|figure|video|iframe|style|br)\b""")
private val htmlTag = Regex("""(?i)</?[a-z][\w-]*(?:\s[^<>]*|/?)>""")
private val paragraphMarkup = Regex("""(?i)</?(?:p|div)\s*>|<br\s*/?>""")

private object Markdown {
    private val extensions = listOf(TablesExtension.create(), StrikethroughExtension.create())
    private val parser = Parser.builder().extensions(extensions).build()
    private val renderer = HtmlRenderer.builder().extensions(extensions).build()
    fun render(source: String): String = renderer.render(parser.parse(source))
}

internal fun formatFeedBody(raw: String, markdown: Boolean = false): String {
    if (markdown) return Markdown.render(raw)
    if (htmlBlock.containsMatchIn(raw)) {
        // Some RSS bridges wrap Markdown lines in bare paragraphs or replace newlines with <br>.
        val lines = raw.replace(paragraphMarkup) {
            if (it.value.startsWith("<br", ignoreCase = true)) "\n" else "\n\n"
        }
        if (!htmlTag.containsMatchIn(lines) && markdownSyntax.containsMatchIn(lines)) {
            return Markdown.render(lines.trim())
        }
        return raw
    }
    if (markdownSyntax.containsMatchIn(raw)) return Markdown.render(raw)
    if ('\n' !in raw || htmlTag.containsMatchIn(raw)) return raw
    return raw.lineSequence().filter { it.isNotBlank() }
        .joinToString("") { "<p>" + Entities.escape(it) + "</p>" }
}

enum class BlockKind { Text, Caption, Code, Divider, Table }

data class BlockFormat(
    val kind: BlockKind = BlockKind.Text,
    val headingLevel: Int = 0,
    val quote: Boolean = false,
    val marker: String = "",
    val depth: Int = 0,
    val alignment: String = "",
    val indent: Float? = null
)

data class RunStyle(
    val boldness: Int? = null,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val highlight: Boolean = false,
    val code: Boolean = false,
    val baseline: Int = 0,
    val color: String? = null,
    val family: String? = null,
    val scale: Float = 1f,
    val link: String? = null
)

data class TextRun(val text: String, val style: RunStyle = RunStyle())

data class Paragraph(
    val text: String = "",
    val image: String? = null,
    val heading: Boolean = false,
    val format: BlockFormat = BlockFormat(),
    val runs: List<TextRun> = emptyList(),
    val video: ArticleVideo? = null,
    val table: List<List<String>> = emptyList()
)

private val cssRule = Regex("""([^{}]{1,200})\{([^{}]{1,600})\}""")
private val simpleSelector = Regex("""[a-zA-Z0-9_.# -]{1,80}""")
private val readableStyle = Regex("""(?i)(?:font-|color\s*:|text-(?:indent|align|decoration)|display\s*:)""")

// Only import typography for simple selectors. Never evaluate scripts, remote CSS or CSS URLs.
internal fun applyArticleStyles(doc: Document) {
    val styles = doc.select("style")
    if (styles.isEmpty()) return
    val css = styles.take(12).joinToString("\n") { it.data().take(24_000) }.take(64_000)
    val inherited = mutableMapOf<Element, String>()
    var remaining = 80
    for (rule in cssRule.findAll(css)) {
        val declarations = rule.groupValues[2].trim()
        if (!readableStyle.containsMatchIn(declarations)) continue
        for (raw in rule.groupValues[1].split(',')) {
            val selector = raw.trim()
            if (!simpleSelector.matches(selector) || selector.count { it == ' ' } > 3) continue
            if (remaining-- <= 0) break
            val matches = runCatching { doc.select(selector) }.getOrNull() ?: continue
            for (element in matches.take(800)) {
                inherited[element] = (inherited[element].orEmpty() + declarations + ";").takeLast(1200)
            }
        }
        if (remaining <= 0) break
    }
    inherited.forEach { (element, declarations) ->
        element.attr("style", declarations + element.attr("style"))
    }
}

internal fun Element.declarations(): Map<String, String> {
    if (!hasAttr("style")) return emptyMap()
    return attr("style").split(';').mapNotNull { part ->
        val key = part.substringBefore(':').trim().lowercase()
        val value = part.substringAfter(':', "").substringBefore("!important").trim().lowercase()
        if (value.isBlank()) null else key to value
    }.toMap()
}

private fun String.em(parent: Float, default: Float): Float {
    val number = takeWhile { it.isDigit() || it == '.' || it == '-' }.toFloatOrNull()
    if (number == null) return when (this) {
        "smaller", "small" -> parent * 0.85f
        "larger", "large" -> parent * 1.18f
        "x-large" -> parent * 1.4f
        else -> default
    }
    return when {
        endsWith("rem") -> number
        endsWith("em") -> number * parent
        endsWith("%") -> number * parent / 100f
        endsWith("pt") -> number / 12f
        else -> number / 16f
    }
}

internal fun BlockFormat.child(tag: Element, css: Map<String, String>): BlockFormat {
    val name = tag.normalName()
    val level = when (name) {
        "h1", "h2", "h3", "h4", "h5", "h6" -> name.last().digitToInt()
        else -> headingLevel
    }
    val kind = when (name) {
        "pre" -> BlockKind.Code
        "figcaption", "caption" -> BlockKind.Caption
        else -> kind
    }
    val align = css["text-align"] ?: tag.attr("align").lowercase().ifBlank { alignment }
    val inset = css["text-indent"]?.em(1f, 0f)?.coerceIn(0f, 5f) ?: indent
    return copy(kind = kind, headingLevel = level, quote = quote || name == "blockquote",
        alignment = align, indent = inset, depth = depth + if (name == "ol" || name == "ul") 1 else 0)
}

internal fun RunStyle.child(tag: Element, css: Map<String, String>, base: String): RunStyle {
    val name = tag.normalName()
    val weight = when (val value = css["font-weight"]) {
        "bold", "bolder" -> 700
        "normal" -> 400
        "lighter" -> 300
        else -> value?.toIntOrNull()?.coerceIn(100, 900) ?: when (name) {
            "b", "strong", "th" -> 700
            else -> boldness
        }
    }
    val relative = when (name) {
        "big" -> scale * 1.2f
        "small", "sup", "sub" -> scale * 0.82f
        "font" -> tag.attr("size").toIntOrNull()?.let { (0.55f + 0.15f * it) } ?: scale
        else -> scale
    }
    val decoration = css["text-decoration"].orEmpty()
    val font = css["font-family"] ?: tag.attr("face").takeIf { it.isNotBlank() }?.lowercase() ?: family
    return copy(
        boldness = weight,
        italic = when (css["font-style"]) {
            "normal" -> false
            "italic", "oblique" -> true
            else -> italic || name in setOf("i", "em", "cite")
        },
        underline = underline || name == "u" || "underline" in decoration,
        strike = strike || name in setOf("del", "strike", "s") || "line-through" in decoration,
        highlight = highlight || name == "mark",
        code = code || name in setOf("code", "kbd", "samp", "tt"),
        baseline = when (name) { "sup" -> 1; "sub" -> -1; else -> baseline },
        color = css["color"] ?: tag.attr("color").takeIf { it.isNotBlank() } ?: color,
        family = font,
        scale = (css["font-size"]?.em(scale, relative) ?: relative).coerceIn(0.72f, 2f),
        link = if (name == "a") tag.attr("href").webUrl(base) else link
    )
}
