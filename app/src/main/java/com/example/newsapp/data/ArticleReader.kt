package com.example.newsapp.data

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

private val spaces = Regex("""[ \t\n\r\u00a0]+""")
private val firstIndent = Regex("""^(?:\s*　{1,2}|\u00a0{2,})""")
private val defaultStyle = RunStyle()
private val videoTags = setOf("a", "video", "iframe", "embed")
private val inlineTags = setOf("del", "ins", "mark", "a", "span", "strong", "b", "i", "em", "s",
    "u", "strike", "font", "code", "sup", "sub", "small", "big", "cite", "time", "abbr")

/** Typed, non-executable content shared by the reader, narration, translation and summaries. */
fun articleParagraphs(item: NewsItem): List<Paragraph> {
    val source = formatFeedBody(item.content.ifBlank { item.description })
    val doc = Jsoup.parseBodyFragment(source, item.link)
    applyArticleStyles(doc)
    doc.select("script, style, noscript, form, nav, footer, aside, button, svg, template, [hidden], " +
        "[aria-hidden=true], .card.main-site, [data-ncid], .ad, .advertisement, .related, .recommend").remove()
    return ArticleReader(item).read(doc.body())
}

private class ArticleReader(private val item: NewsItem) {
    private val blocks = mutableListOf<Paragraph>()
    private val images = mutableSetOf<String>()
    private val videos = mutableSetOf<String>()
    private val line = mutableListOf<TextRun>()
    private var layout = BlockFormat()
    private var marker = ""

    fun read(body: Element): List<Paragraph> {
        visit(body, BlockFormat(), defaultStyle, 0)
        flush()
        if (blocks.none { it.text.isNotBlank() } && item.description.isNotBlank()) {
            val description = plainText(item.description)
            if (description.isNotBlank() && description != item.title) blocks.add(0, Paragraph(description))
        }
        val extra = item.videos.filter { it.url.webUrl() != null && videos.add(it.url) }
        blocks.addAll(0, extra.map { Paragraph(video = it) })
        val posters = blocks.mapNotNull { it.video?.poster }.toMutableSet()
        if (videos.isNotEmpty()) item.imageUrl?.let { posters.add(it) }
        return blocks.filterNot { it.image != null && it.image in posters }
    }

    private fun flush() {
        if (line.isEmpty()) return
        val last = line.last()
        if (last.text.isBlank()) line.removeAt(line.lastIndex)
        else line[line.lastIndex] = last.copy(text = last.text.trimEnd())
        val text = line.joinToString("") { it.text }
        if (text.isNotBlank() && text != item.title && text != "查看全文" && !text.startsWith("更多精彩内容，关注")) {
            val rich = if (line.any { it.style != defaultStyle }) line.toList() else emptyList()
            blocks += Paragraph(text, heading = layout.headingLevel > 0, format = layout.copy(marker = marker), runs = rich)
            marker = ""
        }
        line.clear()
    }

    private fun append(raw: String, format: BlockFormat, style: RunStyle) {
        val atStart = line.isEmpty()
        var text = raw.replace(spaces, " ")
        if (atStart) {
            text = text.trimStart()
            if (text.isEmpty()) return
            layout = if (format.indent == null && firstIndent.containsMatchIn(raw)) format.copy(indent = 2f) else format
        } else if (line.last().text.endsWith(' ')) text = text.trimStart()
        if (text.isNotEmpty()) line += TextRun(text, style)
    }

    private fun visit(tag: Element, parent: BlockFormat, inherited: RunStyle, depth: Int) {
        if (depth > 64) return
        val name = tag.normalName()
        val css = tag.declarations()
        if (css["display"] == "none" || css["visibility"] == "hidden") return
        if (name in videoTags || tag.hasAttr("data-video-url") || tag.hasAttr("data-mp4") || tag.hasAttr("data-video-src")) {
            val video = tag.articleVideo(item.link)
            if (video != null) {
                flush()
                if (videos.add(video.url)) blocks += Paragraph(video = video)
                return
            }
            if (name == "iframe" || name == "embed") return
        }
        val format = parent.child(tag, css)
        when (name) {
            "img" -> {
                val url = tag.imageLink(item.link) ?: return
                if (images.add(url)) {
                    flush()
                    blocks += Paragraph(image = url)
                }
                return
            }
            "pre" -> {
                flush()
                val code = tag.wholeText().trimEnd('\n', '\r')
                if (code.isNotBlank()) blocks += Paragraph(text = code, format = format)
                return
            }
            "hr" -> {
                flush()
                blocks += Paragraph(format = BlockFormat(kind = BlockKind.Divider))
                return
            }
            "table" -> {
                val rows = tag.select("tr").map { row ->
                    row.children().toList().filter { it.normalName() in setOf("th", "td") }.map { it.text() }
                }.filter { it.isNotEmpty() }
                if (rows.isNotEmpty() && tag.selectFirst("img, video") == null) {
                    flush()
                    val caption = tag.selectFirst("caption")?.text()
                    if (!caption.isNullOrBlank()) blocks += Paragraph(caption, format = BlockFormat(BlockKind.Caption))
                    blocks += tableParagraph(rows)
                    return
                }
            }
        }
        val block = name == "br" || tag.isBlock && name !in inlineTags
        if (block) flush()
        if (name == "li") {
            val list = tag.parent()
            marker = if (list?.normalName() == "ol") {
                val start = list.attr("start").toIntOrNull() ?: 1
                val number = tag.attr("value").toIntOrNull() ?: (start + tag.elementSiblingIndex())
                "$number."
            } else "•"
        }
        val style = inherited.child(tag, css, item.link)
        for (child in tag.childNodes()) {
            when (child) {
                is TextNode -> append(child.wholeText, format, style)
                is Element -> visit(child, format, style, depth + 1)
            }
        }
        if (block) flush()
        if (name == "li") marker = ""
    }
}

internal fun tableParagraph(rows: List<List<String>>): Paragraph = Paragraph(
    text = rows.joinToString("\n") { it.joinToString(" · ") },
    format = BlockFormat(kind = BlockKind.Table), table = rows
)
