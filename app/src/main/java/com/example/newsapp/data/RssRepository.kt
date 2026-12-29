package com.example.newsapp.data

import com.example.newsapp.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup

private val feedClient = OkHttpClient.Builder()
    .connectTimeout(7, TimeUnit.SECONDS)
    .callTimeout(15, TimeUnit.SECONDS)
    .build()

internal suspend fun Call.readBody(maxBytes: Long = 6_000_000L): String =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val text = try {
                    response.use {
                        if (!it.isSuccessful) throw IOException("HTTP " + it.code)
                        if (it.body!!.source().request(maxBytes + 1)) throw IOException("内容过大")
                        it.body!!.string()
                    }
                } catch (e: Exception) {
                    continuation.resumeWithException(e)
                    return
                }
                continuation.resume(text)
            }
        })
    }

data class FeedResult(val source: RssSource, val items: List<NewsItem>, val error: String? = null)

class RssRepository {
    private suspend fun fetch(source: RssSource): FeedResult {
        return try {
            val url = source.url.webUrl() ?: return FeedResult(source, emptyList(), "地址无效")
            val request = Request.Builder().url(url).header("User-Agent", "JianYue/${BuildConfig.VERSION_NAME} (Android; RSS)")
                .header("Cache-Control", "no-cache")
                .header("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*")
                .build()
            // Release a worker for queued feeds even when a host never responds.
            val xml = withTimeoutOrNull(5_000L) { feedClient.newCall(request).readBody() }
                ?: return FeedResult(source, emptyList(), "请求超时")
            val items = FeedParser.parse(xml, source)
            FeedResult(source, items, if (items.isEmpty()) "没有可读的 RSS 或 Atom 条目" else null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = when {
                e.message?.startsWith("HTTP ") == true -> e.message
                e is java.io.InterruptedIOException -> "请求超时"
                e is IOException -> "连接失败"
                else -> "解析失败"
            }
            FeedResult(source, emptyList(), message)
        }
    }

    fun refresh(
        sources: List<RssSource>, previous: List<NewsItem> = emptyList(), showThumbnails: Boolean = false
    ): Flow<FeedResult> = channelFlow {
        val saved = previous.associateBy { it.canonicalLink() }
        val budget = AtomicInteger(10)
        val permits = Semaphore(3)
        val queue = sources.iterator()
        repeat(minOf(6, sources.size)) {
            launch {
                while (true) {
                    ensureActive()
                    val source = synchronized(queue) { if (queue.hasNext()) queue.next() else null } ?: break
                    val result = fetch(source)
                    val items = result.items.map { it.withPreviousDetails(saved[it.canonicalLink()]) }
                    send(result.copy(items = items))
                    val candidates = if (showThumbnails) items.filter { it.canPreview() }.take(2)
                        .filter { it.imageUrl == null && it.content.length < 380 && budget.getAndDecrement() > 0 }
                    else emptyList()
                    // Photos can improve an already visible feed without holding back the news.
                    if (candidates.isNotEmpty()) launch {
                        val previews = candidates.map { story ->
                            async { withTimeoutOrNull(3500L) { permits.withPermit { fullArticle(story) } } ?: story }
                        }.awaitAll()
                        if (previews != candidates) {
                            val byId = previews.associateBy { it.id }
                            send(result.copy(items = items.map { byId[it.id] ?: it }))
                        }
                    }
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    suspend fun fullArticle(item: NewsItem): NewsItem = withContext(Dispatchers.Default) {
        if (item.fromPage || item.link.webUrl() == null) return@withContext item
        try {
            val request = Request.Builder().url(item.link).build()
            val html = withTimeoutOrNull(8_000L) { feedClient.newCall(request).readBody() } ?: return@withContext item
            articleFromPage(item, html)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            item
        }
    }
}

internal fun NewsItem.withPreviousDetails(saved: NewsItem?): NewsItem {
    if (saved == null || saved.sourceUrl != sourceUrl) return this
    // A changed tracking code or edited headline must not reset the user's read mark.
    val current = if (id == saved.id) this else copy(id = saved.id)
    if (saved.description != description || saved.content.length < content.length) return current
    if (!saved.fromPage && saved.imageUrl == null && saved.videos.isEmpty()) return current
    return current.copy(
        content = if (saved.fromPage) saved.content else content,
        imageUrl = imageUrl ?: saved.imageUrl,
        videos = videos.ifEmpty { saved.videos },
        fromPage = fromPage || saved.fromPage
    )
}

private fun NewsItem.canPreview() = when {
    sourceUrl.startsWith("https://www.chinanews.com.cn/rss/") -> link.startsWith("https://www.chinanews.com.cn/")
    sourceUrl.startsWith("https://www.sciencenet.cn/xml/") -> link.startsWith("https://news.sciencenet.cn/")
    else -> false
}

internal fun articleFromPage(item: NewsItem, html: String): NewsItem {
    val doc = Jsoup.parse(html, item.link)
    val video = pageVideo(doc, item.link)
    val image = doc.selectFirst("meta[property=og:image]")?.attr("content")?.webUrl(item.link)
    applyArticleStyles(doc)
    doc.select("script, style, aside, nav, form, footer, .ad, .adInContent, .adEditor, .recommend, .related, " +
        ".share-buttons, .social-share, .comments, [hidden], [aria-hidden=true]").remove()
    val body = doc.selectFirst(".left_zw, #content1, .TRS_UEDITOR, .field--name-field-text-column, [itemprop=articleBody]")
        ?: doc.select("article, .content, .article-content, .article-body, .article__content, .post-content, " +
            ".article-detail, #article-content, .rich-text, .entry-content, .story-body, #article, .markdown-body, main")
            .asSequence().filter { it.select("p").isNotEmpty() || it.selectFirst("video, iframe, pre") != null }
            .maxByOrNull { it.select("p").text().length }
    val player = body?.select("video, iframe, embed, [data-video-url], [data-mp4], [data-video-src]")
        ?.firstNotNullOfOrNull { it.articleVideo(item.link) }
    val mainVideo = player ?: video ?: doc.selectFirst("video")?.articleVideo(item.link)
    val enriched = when {
        mainVideo == null -> item
        item.videos.isNotEmpty() && mainVideo.embedded -> item
        else -> item.copy(videos = (listOf(mainVideo) + item.videos).distinctBy { it.url },
            imageUrl = item.imageUrl ?: mainVideo.poster ?: image)
    }
    if (body == null) return enriched
    body.select("h1").toList().filter { it.text().trim() == item.title }.forEach { it.remove() }
    val photo = body.select("img").firstNotNullOfOrNull { it.imageLink(item.link) }
    val gallery = body.hasClass("left_zw") && photo != null && body.select(".pictext").isNotEmpty()
    val feedLength = plainText(item.content).length
    val length = body.text().length
    val rich = body.selectFirst("[style], strong, b, em, font, h2, h3, pre, table, ol, ul, blockquote, video") != null
    val longer = length > feedLength && (length >= 260 || body.select("p").size >= 2)
    val formatted = rich && length > 0 && length >= feedLength * 0.9
    if (!gallery && !longer && !formatted && !(player != null && length >= feedLength)) return enriched
    // Retain inherited type and alignment without importing the publisher's entire page.
    val wrapper = org.jsoup.nodes.Element("div").attr("style", body.attr("style"))
    wrapper.appendChildren(body.childNodesCopy())
    val content = wrapper.outerHtml().take(120_000)
    return enriched.copy(content = content, imageUrl = enriched.imageUrl ?: photo ?: image, fromPage = true)
}

/** Keep the latest version of each story across publishers and previous editions. */
fun mergeNews(groups: Collection<List<NewsItem>>): List<NewsItem> = groups.flatten()
    .sortedWith(compareByDescending<NewsItem> { it.publishTime }
        .thenBy { it.sourceUrl.endsWith("/rss/importnews.xml") })
    .distinctBy { it.canonicalLink() }
    .distinctBy { it.titleKey() }

private fun NewsItem.titleKey() = title.trim().removePrefix("新华社消息丨").lowercase()

/** A change to tracking parameters, headline or syndication partner is not a new story. */
internal fun newStoryIds(stories: List<NewsItem>, previous: List<NewsItem>): Set<String> {
    val links = previous.mapTo(hashSetOf()) { it.canonicalLink() }
    val titles = previous.mapTo(hashSetOf()) { it.titleKey() }
    return stories.filterNot { it.canonicalLink() in links || it.titleKey() in titles }
        .mapTo(mutableSetOf()) { it.id }
}
