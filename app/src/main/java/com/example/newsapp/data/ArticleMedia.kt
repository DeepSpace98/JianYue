package com.example.newsapp.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

private val videoFile = Regex("""\.(mp4|webm|m4v|mov|m3u8|3gp|ogv)(?:$|[?#])""", RegexOption.IGNORE_CASE)

internal fun isVideoUrl(url: String) = videoFile.containsMatchIn(url)

// Older snapshots sometimes stored an RSS video enclosure as the article's only image.
internal fun NewsItem.recoverVideoEnclosure(): NewsItem {
    val url = imageUrl ?: return this
    val present = videos.any { it.url == url }
    if (!present && !isVideoUrl(url)) return this
    val media = if (present || url.webUrl() == null) videos else videos + ArticleVideo(url)
    return copy(imageUrl = media.firstNotNullOfOrNull { it.poster?.takeUnless(::isVideoUrl) }, videos = media)
}

private fun isVideoType(type: String) = type.startsWith("video/", true) || type.contains("mpegurl", true)

internal fun feedVideos(entry: Element, base: String): List<ArticleVideo> =
    entry.getAllElements().asSequence().mapNotNull { tag ->
        val type = tag.attr("type")
        val address = when (tag.normalName()) {
            "enclosure", "media:content", "media:player" -> tag.attr("url")
            "link" -> tag.attr("href").takeIf { tag.attr("rel") == "enclosure" }
            else -> null
        }?.webUrl(base)?.publisherUrl() ?: return@mapNotNull null
        if (!isVideoType(type) && tag.attr("medium") != "video" && !isVideoUrl(address) &&
            tag.normalName() != "media:player") return@mapNotNull null
        val embedded = !isVideoUrl(address) && (tag.normalName() == "media:player" || type == "text/html")
        ArticleVideo(address, embedded = embedded, mimeType = type.takeIf(::isVideoType))
    }.distinctBy { it.url }.take(8).toList()

private val videoHosts = setOf("youtube.com", "youtube-nocookie.com", "youtu.be", "vimeo.com",
    "bilibili.com", "v.qq.com", "youku.com", "player.youku.com", "dailymotion.com", "ixigua.com")

private fun isPlayer(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    val host = parsed.host
    return videoHosts.any { host == it || host.endsWith(".$it") } ||
        parsed.encodedPath.contains("/embed/") || parsed.encodedPath.contains("videoplayer", true)
}

internal fun Element.articleVideo(base: String): ArticleVideo? {
    val tag = normalName()
    val source = if (tag == "video") selectFirst("source[src], source[data-src]") else null
    val raw = when (tag) {
        "a" -> attr("href")
        "video", "iframe", "embed" -> attr("data-src").ifBlank { attr("src") }
            .ifBlank { source?.attr("src").orEmpty() }.ifBlank { source?.attr("data-src").orEmpty() }
        else -> attr("data-video-url").ifBlank { attr("data-mp4") }.ifBlank { attr("data-video-src") }
    }
    val url = raw.webUrl(base)?.publisherUrl() ?: return null
    val direct = isVideoUrl(url) || (tag == "video" && !isPlayer(url)) ||
        (tag !in setOf("iframe", "embed", "a") && !isPlayer(url))
    if (!direct && !isPlayer(url)) return null
    if (tag == "a" && !direct && selectFirst("img") == null) return null
    val poster = attr("poster").ifBlank { attr("data-poster") }.webUrl(base)
        ?: selectFirst("img")?.imageLink(base)
    val type = (source ?: this).attr("type").takeIf(::isVideoType)
    return ArticleVideo(url, poster, embedded = !direct, mimeType = type)
}

private fun structuredVideo(data: JsonElement, base: String, depth: Int = 0): ArticleVideo? {
    if (depth >= 12) return null
    if (data is JsonArray) return data.firstNotNullOfOrNull { structuredVideo(it, base, depth + 1) }
    if (data !is JsonObject) return null
    fun text(name: String): String {
        val field = data[name]
        val value = if (field is JsonArray) field.firstOrNull() else field
        return (value as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
    }
    if (text("@type").equals("VideoObject", true)) {
        val direct = text("contentUrl").webUrl(base)
        val url = direct ?: text("embedUrl").webUrl(base) ?: return null
        return ArticleVideo(url, text("thumbnailUrl").webUrl(base), embedded = direct == null && !isVideoUrl(url))
    }
    return listOf("video", "@graph", "mainEntity", "subjectOf").firstNotNullOfOrNull { key ->
        data[key]?.let { structuredVideo(it, base, depth + 1) }
    }
}

/** Some publishers expose the file only in social cards or structured metadata. */
internal fun pageVideo(doc: Document, base: String): ArticleVideo? {
    doc.select("script[type=application/ld+json]").take(8).forEach { tag ->
        val raw = tag.data().takeIf { it.length < 200_000 } ?: return@forEach
        val data = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return@forEach
        structuredVideo(data, base)?.let { return it }
    }
    fun meta(name: String) = doc.selectFirst("meta[property=$name], meta[name=$name]")?.attr("content").orEmpty()
    val url = listOf("og:video:secure_url", "og:video:url", "og:video", "twitter:player:stream", "twitter:player")
        .firstNotNullOfOrNull { meta(it).webUrl(base) } ?: return null
    val type = meta("og:video:type").takeIf(::isVideoType)
    return ArticleVideo(url, meta("og:image").webUrl(base), !isVideoUrl(url) && type == null, type)
}
