package com.example.newsapp.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun String.sourceKey(): String = trim().trimEnd('/').toHttpUrlOrNull()?.toString()?.trimEnd('/') ?: trim()

fun String.webUrl(base: String = ""): String? {
    val raw = trim()
    if (raw.isEmpty()) return null
    val url = raw.toHttpUrlOrNull() ?: base.toHttpUrlOrNull()?.resolve(raw) ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.toString()
}

fun NewsItem.canonicalLink(): String {
    val url = link.toHttpUrlOrNull() ?: return link
    val clean = url.newBuilder().fragment(null)
    url.queryParameterNames.filter { it.startsWith("utm_") }.forEach(clean::removeAllQueryParameters)
    return clean.build().toString().trimEnd('/')
}

private val dates = listOf(
    DateTimeFormatter.RFC_1123_DATE_TIME,
    DateTimeFormatter.ISO_DATE_TIME,
    DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", Locale.US),
    DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss z", Locale.US),
    DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss Z", Locale.US)
)
private val scienceDate = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm[:ss]")
private val beijing = ZoneId.of("Asia/Shanghai")
private val repeatedSpace = Regex("\\s{2,}")

private fun parseTime(raw: String, source: RssSource): Long {
    val value = raw.replace(repeatedSpace, " ")
    if (source.url.startsWith("https://www.sciencenet.cn/xml/")) {
        val local = runCatching { LocalDateTime.parse(value, scienceDate) }.getOrNull()
        if (local != null) return local.atZone(beijing).toInstant().toEpochMilli()
    }
    for (format in dates) {
        val time = runCatching { Instant.from(format.parse(value)).toEpochMilli() }.getOrNull()
        if (time != null) return time
    }
    return 0
}

private fun Element.payload(): String =
    if (childrenSize() == 0) wholeText().trim() else html().trim()

// Some publishers still send HTTP permalinks and photographs in an HTTPS feed.
internal fun String.publisherUrl(): String {
    if (!startsWith("http://")) return this
    val url = toHttpUrlOrNull() ?: return this
    return when (url.host) {
        "news.sciencenet.cn", "www.news.cn", "www.chinanews.com.cn", "i2.chinanews.com.cn" ->
            url.newBuilder().scheme("https").port(443).build().toString()
        else -> this
    }
}

internal fun Element.imageLink(base: String): String? {
    val size = listOf("width", "height").mapNotNull { attr(it).toIntOrNull() }
    if (size.any { it in 1..30 }) return null
    return listOf("data-original", "data-src", "data-lazy-src", "src", "url")
        .firstNotNullOfOrNull { attr(it).webUrl(base) }
        ?.takeUnless { "/tkrss/" in it || "article_default_pic" in it }
        ?.publisherUrl()
}

fun plainText(html: String): String = Jsoup.parseBodyFragment(html).text().trim()

object FeedParser {
    fun parse(xml: String, source: RssSource): List<NewsItem> {
        val doc = Jsoup.parse(xml, source.url, Parser.xmlParser())
        val publisher = featuredByUrl[source.url.sourceKey()]?.publisherHost
        return doc.select("item, entry").asSequence()
            .mapNotNull { parseItem(it, source, publisher) }.distinctBy { it.link }.take(40).toList()
    }

    private fun parseItem(entry: Element, source: RssSource, publisher: String?): NewsItem? {
        val fields = entry.children().groupBy { it.tagName().lowercase() }
        fun field(vararg keys: String): String = keys.firstNotNullOfOrNull {
            fields[it]?.firstOrNull()?.payload()?.takeIf(String::isNotBlank)
        }.orEmpty()

        val title = plainText(field("title")).ifBlank { return null }
        val alternate = fields["link"]?.firstOrNull { it.attr("rel") in listOf("", "alternate") }
        val rawLink = alternate?.let { it.attr("href").ifBlank { it.text() } }.orEmpty()
        // ScienceNet sometimes prefixes an already absolute link to a CAS release.
        val address = when {
            rawLink.isBlank() -> field("guid", "id").webUrl()
            rawLink.startsWith("http://news.sciencenet.cnhttps://") ->
                rawLink.removePrefix("http://news.sciencenet.cn").webUrl()
            else -> rawLink.webUrl(source.url)
        } ?: return null
        val link = address.publisherUrl()
        val host = link.toHttpUrlOrNull()?.host ?: return null
        if (publisher != null && host != publisher && !host.endsWith(".$publisher")) return null
        if (publisher == "thepaper.cn" && fields["category"].orEmpty().any { it.text() == "上直播" }) return null

        val summary = field("description", "summary")
        val raw = field("content:encoded", "content", "content:markdown").ifBlank { summary }.take(120_000)
        val markdown = entry.children().any {
            it.tagName().equals("content:markdown", true) || it.attr("type").contains("markdown", true)
        }
        val content = formatFeedBody(raw, markdown)
        val body = Jsoup.parseBodyFragment(content, link)
        val videos = feedVideos(entry, link)
        val thumbnail = entry.getAllElements().asSequence().firstNotNullOfOrNull {
            when (it.tagName().lowercase()) {
                "media:thumbnail", "media:content", "enclosure" -> {
                    if (it.attr("type").startsWith("audio") || it.attr("type").startsWith("video") ||
                        it.attr("type").contains("mpegurl", true) ||
                        it.attr("medium") in listOf("video", "audio") ||
                        isVideoUrl(it.attr("url"))) null else it.attr("url").webUrl(link)?.publisherUrl()
                }
                "thumbnail" -> it.text().webUrl(link)?.takeUnless { url -> "default_pic" in url }
                else -> null
            }
        } ?: body.select("img").firstNotNullOfOrNull { it.imageLink(link) }
            ?: body.selectFirst("video[poster]")?.attr("poster")?.webUrl(link)

        val description = if (summary.isBlank() || summary == content) body.text() else plainText(summary)
        if (publisher != null && description.isBlank() && body.text().isBlank() &&
            videos.isEmpty() && body.selectFirst("video, iframe") == null) return null
        // Keep the original identifier for existing read marks and bookmarks.
        val id = MessageDigest.getInstance("SHA-1")
            .digest((source.url + "|" + address + "|" + title).toByteArray())
            .joinToString("") { "%02x".format(it) }
        return NewsItem(
            id, title, link, source.url, description.removeSuffix("查看全文").trim().take(500),
            content, parseTime(field("pubdate", "published", "dc:date", "updated"), source),
            source.name, source.category, thumbnail, videos
        ).recoverVideoEnclosure()
    }
}

fun parseOpml(xml: String): List<RssSource> =
    Jsoup.parse(xml, "", Parser.xmlParser()).select("outline[xmlUrl]").mapNotNull {
        val url = it.attr("xmlUrl").webUrl() ?: return@mapNotNull null
        val name = it.attr("title").ifBlank { it.attr("text") }.ifBlank { url.toHttpUrlOrNull()!!.host }
        val category = it.attr("category").ifBlank { it.parent()?.attr("text").orEmpty() }.ifBlank { "其他" }
        RssSource(name, url, category)
    }.distinctBy { it.url.sourceKey() }

fun exportOpml(sources: List<RssSource>): String {
    val doc = Jsoup.parse("""<?xml version="1.0" encoding="UTF-8"?><opml version="2.0"><body/></opml>""", "", Parser.xmlParser())
    val body = doc.selectFirst("body")!!
    for (source in sources) {
        body.appendElement("outline").attr("type", "rss").attr("text", source.name)
            .attr("title", source.name).attr("xmlUrl", source.url).attr("category", source.category)
    }
    return doc.outerHtml()
}
