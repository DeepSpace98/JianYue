package com.example.newsapp.data

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReaderTest {
    private val source = RssSource("报刊", "https://media.example/feed", "国际")
    private val item = NewsItem("story", "日报", "https://media.example/2026/article", source.url,
        "简介", "简介", 1234L, source.name, source.category)

    @Test fun keepsInlineFormattingAndInheritedIndentWithoutTrustingExecutableContent() {
        val full = articleFromPage(item, """
            <style>.text p {text-indent: 2em;} .highlight {color:rgb(120, 14, 90);font-size:20px;}</style>
            <article class="text"><h1>日报</h1><h2>新闻标题</h2><p>这里有
            <span class="highlight"><strong>加粗</strong></span>和<font face="Georgia"><i>斜体</i></font>。
            <a href="/context">背景</a><a href="javascript:alert(1)">文字</a></p>
            <p style="text-indent:0">另起一段</p>
            <script>不要显示</script><p style="display:none">隐藏</p><nav>不需要的导航</nav></article>
        """.trimIndent())
        val blocks = articleParagraphs(full)
        assertTrue(full.fromPage)
        assertEquals(3, blocks.size)
        assertEquals(2, blocks.first().format.headingLevel)
        val text = blocks[1]
        assertEquals(2f, text.format.indent)
        assertEquals(0f, blocks.last().format.indent)
        val strong = text.runs.single { it.text == "加粗" }.style
        assertEquals(700, strong.boldness)
        assertEquals(1.25f, strong.scale)
        assertEquals("rgb(120, 14, 90)", strong.color)
        assertTrue(text.runs.any { it.style.italic && it.style.family == "georgia" })
        assertEquals(listOf("https://media.example/context"), text.runs.mapNotNull { it.style.link })
        assertEquals(text.text, text.runs.joinToString("") { it.text })
    }

    @Test fun markdownProducesBlocksInlineStylesTablesAndLiteralCode() {
        val raw = """
            ## 发现

            这里有 **重点**、~~旧文~~、*强调*、[出处](../paper) 和 `a < b`。

            > 研究记录

            1. 早晨
            2. 夜晚

            | 站点 | 温度 |
            | --- | --- |
            | 南站 | 15 |

            ```python
            if x < 3:
                run()
            ```

            ![图](../image.png)
        """.trimIndent()
        val results = articleParagraphs(item.copy(content = raw))
        assertTrue(results.first().heading)
        val line = results[1]
        assertEquals("这里有 重点、旧文、强调、出处 和 a < b。", line.text)
        assertTrue(line.runs.single { it.text == "旧文" }.style.strike)
        assertTrue(line.runs.any { it.style.code && it.text == "a < b" })
        assertEquals("https://media.example/paper", line.runs.firstNotNullOf { it.style.link })
        assertTrue(results.single { it.text == "研究记录" }.format.quote)
        assertEquals(listOf("1.", "2."), results.map { it.format.marker }.filter { it.isNotBlank() })
        assertEquals(listOf("南站", "15"), results.single { it.table.isNotEmpty() }.table.last())
        assertEquals("if x < 3:\n    run()", results.single { it.format.kind == BlockKind.Code }.text)
        assertEquals("https://media.example/image.png", results.last().image)
    }

    @Test fun handlesTypedAtomMarkdownAndPlainTextParagraphs() {
        val atom = """<feed><entry><title>读报</title><link href="/news"/>
            <content type="text/markdown"><![CDATA[### 今日

这是一个 **加粗** 的段落。]]></content></entry></feed>"""
        val blocks = articleParagraphs(FeedParser.parse(atom, source).single())
        assertEquals(3, blocks.first().format.headingLevel)
        assertEquals("这是一个 加粗 的段落。", blocks.last().text)
        val plain = articleParagraphs(item.copy(content = "　　第一段。\n\n第二段。"))
        assertEquals(listOf("第一段。", "第二段。"), plain.map { it.text })
        assertEquals(2f, plain.first().format.indent)
        val wrapped = articleParagraphs(item.copy(content =
            "<p>## 现场</p><p>今天 **通车**</p><br/>- 甲站<br>- 乙站"))
        assertEquals(2, wrapped.first().format.headingLevel)
        assertEquals(700, wrapped[1].runs.single { it.text == "通车" }.style.boldness)
        assertEquals(listOf("甲站", "乙站"), wrapped.filter { it.format.marker == "•" }.map { it.text })
    }

    @Test fun resolvesVideoEnclosuresAndAvoidsDisplayingThePosterTwice() {
        val xml = """
            <rss><item><title>现场视频</title><link>/story</link>
              <enclosure type="video/mp4" url="/movie.mp4"/>
              <media:thumbnail url="/poster.jpg"/>
              <content:encoded><![CDATA[<p>现场</p><img src="/poster.jpg"/>
                <video poster="/poster.jpg"><source src="/movie.mp4" type="video/mp4"></video>
                <iframe src="javascript:bad"></iframe><iframe src="https://ads.example/tracker"></iframe>]]></content:encoded>
            </item></rss>
        """.trimIndent()
        val parsed = FeedParser.parse(xml, source).single()
        assertEquals("https://media.example/poster.jpg", parsed.imageUrl)
        val blocks = articleParagraphs(parsed)
        assertEquals(2, blocks.size)
        val video = blocks.mapNotNull { it.video }.single()
        assertEquals("https://media.example/movie.mp4", video.url)
        assertEquals(parsed.imageUrl, video.poster)
        assertFalse(video.embedded)
        val atom = """<feed><entry><title>视频</title><link href="/x"/>
          <link rel="enclosure" type="application/vnd.apple.mpegurl" href="/live.m3u8"/></entry></feed>"""
        val stream = FeedParser.parse(atom, source).single()
        assertNull(stream.imageUrl)
        assertEquals("https://media.example/live.m3u8", articleParagraphs(stream).single().video?.url)
    }

    @Test fun detectsPlayersAndPageMetadataWithoutReplacingLongFeedWithTeaser() {
        val longItem = item.copy(content = "<p>" + "保留原始全文".repeat(90) + "</p>")
        val page = """
            <head><script type="application/ld+json">{"@type":"NewsArticle","video":{"@type":"VideoObject",
              "contentUrl":"/broadcast.mp4","thumbnailUrl":"/poster.png"}}</script></head>
            <article><p>极短的正文</p></article>
        """.trimIndent()
        val full = articleFromPage(longItem, page)
        assertEquals(longItem.content, full.content)
        assertEquals("https://media.example/broadcast.mp4", full.videos.single().url)
        val player = item.copy(content = """<iframe src="//player.bilibili.com/player.html?aid=5"></iframe>""")
        assertTrue(articleParagraphs(player).mapNotNull { it.video }.single().embedded)
        val meta = articleFromPage(item, """<meta property="og:video" content="/clip.webm">""")
        assertEquals("https://media.example/clip.webm", meta.videos.single().url)
    }

    @Test fun legacyOfflineStoriesAndHistoryHaveSafeDefaults() {
        val legacy = Json.decodeFromString<NewsItem>("""{"id":"7","title":"旧闻","link":"https://media.example/a",
            "description":"新闻摘要","content":"<p>旧版收藏</p>","publishTime":0,"sourceName":"报刊","category":"国际"}""")
        val history = Json.decodeFromString<HistoryEntry>("""{"newsId":"7","readAt":1}""")
        assertEquals("", history.sourceUrl)
        assertTrue(legacy.videos.isEmpty())
        assertFalse(legacy.fromPage)
        assertEquals("旧版收藏", articleParagraphs(legacy).single().text)
    }

    @Test fun restoresVideoEnclosuresMisidentifiedAsImagesByOlderVersions() {
        val url = "https://media.example/film.m3u8?token=video"
        val old = item.copy(imageUrl = url)
        val restored = old.recoverVideoEnclosure()
        assertNull(restored.imageUrl)
        assertEquals(url, articleParagraphs(restored).first().video?.url)
        assertEquals(restored, restored.recoverVideoEnclosure())
        val poster = "https://media.example/photo.jpg"
        val current = old.copy(videos = listOf(ArticleVideo(url, poster)))
        assertEquals(current.copy(imageUrl = poster), current.recoverVideoEnclosure())
        val xml = """<rss><item><title>直播</title><link>/live</link>
            <enclosure type="application/vnd.apple.mpegurl" url="/playlist"/>
            <media:thumbnail url="$poster"/>
        </item></rss>"""
        val stream = FeedParser.parse(xml, source).single()
        assertEquals(poster, stream.imageUrl)
        assertEquals("https://media.example/playlist", stream.videos.single().url)
    }

    @Test fun refreshPrioritizesArrivalsRotatesUnreadAndKeepsOlderItemsAccessible() {
        val stories = (1..100).map {
            item.copy(id = "$it", title = "新闻$it", link = "https://media.example/$it",
                publishTime = 1_800_000_000_000L - it * 60_000L, imageUrl = "https://media.example/$it.jpg",
                sourceUrl = "https://media.example/feed/${it % 6}")
        }
        val read = setOf("2", "5", "8")
        val first = readingQueue(stories, read, emptySet(), emptyList(), true, true)
        val second = readingQueue(stories, read, emptySet(), first.offeredIds(), true, true)
        assertTrue(first.offeredIds().intersect(second.offeredIds().toSet()).isEmpty())
        assertEquals(read, second.read.map { it.id }.toSet())
        assertTrue(second.covers.none { it.id in read })
        assertEquals(100, (second.unread + second.covers + second.read).distinctBy { it.id }.size)
        assertEquals("100", second.unread.last().id)
        val fresh = item.copy(id = "latest")
        val next = readingQueue(listOf(fresh) + stories, read, setOf("latest"), first.offeredIds(), true, true)
        assertEquals("latest", next.unread.first().id)
        assertTrue(next.covers.isEmpty())
        assertEquals(stories, readingQueue(stories, stories.map { it.id }.toSet(), emptySet(), emptyList(), true, true).read)
    }

    @Test fun refreshIgnoresUpdatedTrackingAndSyndicatedTitles() {
        val entries = listOf(item.copy(id = "1", title = "更新的标题", link = item.link + "?utm_source=feed"),
            item.copy(id = "2", title = "新华社消息丨日报", link = "https://other.example/article"),
            item.copy(id = "3", title = "全新报道", link = "https://media.example/new"))
        assertEquals(setOf("3"), newStoryIds(entries, listOf(item)))
        assertEquals(item.id, entries.first().withPreviousDetails(item).id)
        val otherPublisher = entries.first().copy(sourceUrl = "https://other.example/feed")
        assertEquals("1", otherPublisher.withPreviousDetails(item).id)
    }

    @Test fun smallFeedsRotateEvenWhenEverythingFitsOnOneScreen() {
        val stories = (1..4).map { item.copy(id = it.toString()) }
        var offered = emptyList<String>()
        val leading = mutableListOf<String>()
        repeat(4) {
            val queue = readingQueue(stories, emptySet(), emptySet(), offered, false, false)
            leading += queue.unread.first().id
            offered = rotateOffers(offered, queue.offeredIds())
        }
        assertEquals(listOf("1", "3", "1", "3"), leading)
        assertEquals(72, rotateOffers(List(72) { "news $it" }, listOf("new")).size)
    }
}
