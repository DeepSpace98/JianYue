package com.example.newsapp.data

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import org.junit.Assert.*
import org.junit.Test

class FeedTest {
    private val source = RssSource("中文 & RSS", "https://edition.example/feed.xml", "国际")
    private val xml = """
        <rss><channel><item>
          <title><![CDATA[显示器 21.5 英寸]]></title>
          <link>https://edition.example/story?a=1&amp;b=2</link>
          <pubDate>Sun, 27 Dec 2026 19:04:28 +0800</pubDate>
          <description>简介</description>
          <content:encoded><![CDATA[<p>发布的 21.5 英寸显示器已开启预售，色域覆盖 99.8% sRGB。</p>
            <img src="/media/photo.jpg"><a data-ncid="4">促销广告直达链接</a>]]></content:encoded>
        </item></channel></rss>
    """.trimIndent()

    @Test fun parsesRichRssAndKeepsDecimalsInExtract() {
        val item = FeedParser.parse(xml, source).single()
        assertEquals("https://edition.example/story?a=1&b=2", item.link)
        assertEquals("https://edition.example/media/photo.jpg", item.imageUrl)
        assertEquals(Instant.parse("2026-12-27T11:04:28Z").toEpochMilli(), item.publishTime)
        assertEquals("发布的 21.5 英寸显示器已开启预售，色域覆盖 99.8% sRGB。", localHighlights(item).single())
        assertEquals(2, articleParagraphs(item).size)
    }

    @Test fun localHighlightsPreferFactsAndKeepQuotesWithTheSpeaker() {
        val question = "今年的跨江大桥通车后会给两岸居民带来哪些新变化？"
        val fact = "跨江大桥于12月27日开通，全长约3.6公里。"
        val quote = "“过去坐船要等半小时。现在骑车十分钟就到了。”附近居民说。"
        val item = FeedParser.parse(xml, source).single().copy(
            title = "跨江大桥通车，两岸居民出行有哪些新变化？",
            content = "<p>$question$fact</p><p>$quote</p>"
        )
        assertEquals(listOf(fact, quote), localHighlights(item))
    }

    @Test fun readsAtomAndIgnoresIneligibleEntries() {
        val atom = """
            <feed xmlns="http://www.w3.org/2005/Atom"><entry>
              <title>开放科学</title><link rel="self" href="feed/1"/>
              <link rel="alternate" href="/article"/><updated>2026-01-01T00:30:00Z</updated>
              <content type="html">&lt;p&gt;原文&lt;/p&gt;</content>
              <media:thumbnail url="//cdn.example/picture.jpg"/>
            </entry><entry><title>没有地址</title></entry>
            <entry><title>无效</title><link href="javascript:bad"/></entry></feed>
        """.trimIndent()
        val item = FeedParser.parse(atom, source).single()
        assertEquals("https://edition.example/article", item.link)
        assertEquals("https://cdn.example/picture.jpg", item.imageUrl)
        assertEquals("原文", item.description)
        assertTrue(item.publishTime > 0)
    }

    @Test fun scienceNetDatesUseBeijingTimeAndTheHttpsArticle() {
        val science = starterSources.single { it.name == "科学网" }
        val item = FeedParser.parse("""
            <rss><channel><item><title>一次科学考察</title>
            <link><![CDATA[http://news.sciencenet.cn/htmlnews/2026/12/1.shtm]]></link>
            <description>考察记录</description><pubDate>2026-12-27 00:17</pubDate></item></channel></rss>
        """.trimIndent(), science).single()
        assertEquals(Instant.parse("2026-12-26T16:17:00Z").toEpochMilli(), item.publishTime)
        assertEquals("https://news.sciencenet.cn/htmlnews/2026/12/1.shtm", item.link)
        val article = articleFromPage(item, """
            <header><img src="/logo.jpg"></header><div id="content1">
            <p>${"正文段落".repeat(80)}</p><img src="//images.example.org/expedition.jpg"></div>
        """.trimIndent())
        assertEquals("https://images.example.org/expedition.jpg", article.imageUrl)
        assertEquals(320, articleParagraphs(article).first().text.length)
    }

    @Test fun scienceNetExternalReportsKeepTheOriginalPublisherAndTime() {
        val science = starterSources.single { it.name == "科学网" }
        val item = FeedParser.parse("""
            <rss><channel><item><title>中国科学院发布</title>
            <link><![CDATA[http://news.sciencenet.cnhttps://www.cas.cn/yw/1.shtml]]></link>
            <pubDate>2026-12-22 16:26</pubDate></item></channel></rss>
        """.trimIndent(), science).single()
        assertEquals("https://www.cas.cn/yw/1.shtml", item.link)
        assertEquals(Instant.parse("2026-12-22T08:26:00Z").toEpochMilli(), item.publishTime)
    }

    @Test fun curatedRelayChecksTheArticleDomainAndOmitsLiveEventsAndEmptyLinks() {
        val relay = starterSources.single { it.name == "澎湃新闻" }
        val content = """
            <rss><channel>
                <item><title>现场采访</title><link>https://m.thepaper.cn/1</link><description>稿件</description></item>
                <item><title>直播</title><link>https://m.thepaper.cn/2</link><category>上直播</category><description>预告</description></item>
                <item><title>跳转</title><link>https://not-thepaper.cn/3</link><description>广告</description></item>
                <item><title>空栏目</title><link>https://m.thepaper.cn/4</link></item>
            </channel></rss>
        """.trimIndent()
        assertEquals("现场采访", FeedParser.parse(content, relay).single().title)
        assertEquals(4, FeedParser.parse(content, source).size)
        assertEquals(featuredSources.size, featuredByUrl.size)
        assertTrue(starterSources.all { it.url.startsWith("https://") })
    }

    @Test fun newsPhotosUseArticleImagesAndKeepThePhotographerCredit() {
        val photo = FeedParser.parse(xml, source).single().copy(imageUrl = null)
        val page = """
            <img src="/logo.png"><div class="left_zw"><div class="adInContent"><img src="/ad.png"></div>
            <div><img src="//i2.chinanews.com.cn/bird.jpg"></div>
            <div class="pictext">越冬候鸟。记者 摄</div><div class="adEditor">编辑信息</div></div>
        """.trimIndent()
        val story = articleFromPage(photo, page)
        assertEquals("https://i2.chinanews.com.cn/bird.jpg", story.imageUrl)
        assertEquals(listOf(Paragraph(image = story.imageUrl), Paragraph("越冬候鸟。记者 摄")), articleParagraphs(story))
    }

    @Test fun dedicatedSectionWinsSimultaneousReprintsAndFrontPageKeepsEveryArticle() {
        val sample = FeedParser.parse(xml, source).single()
        val feature = sample.copy(sourceUrl = "https://www.chinanews.com.cn/rss/dxw.xml")
        val digest = sample.copy(sourceUrl = "https://www.chinanews.com.cn/rss/importnews.xml")
        assertEquals(feature, mergeNews(listOf(listOf(digest, feature))).single())
        val agency = sample.copy(id = "agency", link = sample.link + "1", title = "新华社消息丨" + sample.title)
        assertEquals(listOf(sample), mergeNews(listOf(listOf(sample, agency))))
        val newer = feature.copy(id = "newer", publishTime = feature.publishTime + 300, imageUrl = null)
        val past = sample.copy(id = "old", publishTime = sample.publishTime - 172_800_000)
        val grouped = frontPage(listOf(newer, feature, sample, past))
        assertEquals(listOf(feature, sample, newer, past), grouped)
    }

    @Test fun briefingIncludesLessFrequentSourcesEvenAfterSixtyUpdates() {
        val first = FeedParser.parse(xml, source).single()
        val busy = List(70) { first.copy(id = "breaking$it", publishTime = first.publishTime - it) }
        val feature = first.copy(id = "feature", sourceUrl = "https://features.example.org/", publishTime = first.publishTime - 100)
        assertEquals(listOf(busy.first(), feature, busy[1]), diverseHeadlines(busy + feature, 3))
    }

    @Test fun timelineDropsTrackingDuplicatesAndOrdersByTime() {
        val first = FeedParser.parse(xml, source).single()
        val duplicate = first.copy(id = "same", title = "另一个标题", link = first.link + "&utm_source=rss#p")
        val newest = first.copy(id = "next", link = "https://edition.example/new", title = "快讯", publishTime = first.publishTime + 500)
        val merged = mergeNews(listOf(listOf(first), listOf(duplicate, newest)))
        assertEquals(listOf(newest, first), merged)
    }

    @Test fun editionsUseReaderTimeZoneAcrossNewYearAndOmitMissingDates() {
        val original = FeedParser.parse(xml, source).single()
        val midnight = Instant.parse("2026-12-31T16:00:00Z").toEpochMilli()
        val before = original.copy(id = "before", publishTime = midnight - 1)
        val after = original.copy(id = "after", publishTime = midnight)
        val day = LocalDate.of(2027, 1, 1)
        val articles = listOf(before, after, original.copy(publishTime = 0),
            original.copy(publishTime = midnight + 86_400_000))
        val editions = editionDays(articles, day, ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf(day, day.minusDays(1)), editions.keys.toList())
        assertEquals(listOf(after), editions[day])
        assertEquals(listOf(before), editions[day.minusDays(1)])
        assertEquals(1, editionDays(listOf(before, after), day, ZoneId.of("UTC")).size)
    }

    @Test fun homeSwitchesFromLatestPastDayToTodaysFirstStoryAndKeepsTheArchive() {
        val now = ZonedDateTime.parse("2027-01-01T00:01:00+08:00[Asia/Shanghai]")
        val today = now.toLocalDate()
        val original = FeedParser.parse(xml, source).single()
        val midnight = today.atStartOfDay(now.zone).toInstant().toEpochMilli()
        val yesterday = original.copy(id = "yesterday", publishTime = midnight - 1)
        val first = original.copy(id = "today", publishTime = midnight)
        val unknown = original.copy(id = "undated", publishTime = 0)
        val later = original.copy(id = "later", publishTime = midnight + 120_000)
        val cache = listOf(original, unknown, later, yesterday)
        val fallback = homeEdition(cache, now, null, emptyList())
        assertEquals(today.minusDays(1), fallback.date)
        assertEquals(listOf(yesterday), fallback.items)

        val updated = cache + first
        val live = homeEdition(updated, now, null, emptyList())
        assertEquals(today, live.date)
        assertEquals(listOf(first), live.items)
        assertEquals(listOf(yesterday), live.archive[today.minusDays(1)])
        assertEquals(listOf(original), homeEdition(updated, now, today.minusDays(5), emptyList()).items)
        assertTrue(homeEdition(updated, now, today.minusDays(2), emptyList()).items.isEmpty())
        val utc = now.withZoneSameInstant(ZoneId.of("UTC"))
        assertEquals(listOf(yesterday, first), homeEdition(updated, utc, null, emptyList()).items)
    }

    @Test fun readOrHiddenStoriesDoNotBringBackOlderUnreadHeadlines() {
        val now = ZonedDateTime.parse("2026-12-27T20:00:00+08:00")
        val story = FeedParser.parse(xml, source).single()
        val old = story.copy(id = "old", publishTime = story.publishTime - 86_400_000)
        val feed = listOf(story, old)
        val visible = homeEdition(feed, now, null, emptyList())
        val queue = readingQueue(visible.items, setOf(story.id), setOf(old.id), listOf(story.id),
            showCovers = true, mixSources = true)
        assertTrue(queue.covers.isEmpty() && queue.unread.isEmpty())
        assertEquals(listOf(story), queue.read)

        val hidden = listOf(DismissedNewsEntry(story.id, now.toInstant().toEpochMilli()))
        val filtered = homeEdition(feed, now, null, hidden)
        assertTrue(filtered.allHidden && filtered.items.isEmpty())
        assertEquals(listOf(old), filtered.archive.values.flatten())
        assertEquals(listOf(story), homeEdition(feed, now.plusDays(1), null, hidden).items)
    }

    @Test fun futureStoriesWaitForPublicationAndUndatedStoriesAreALastResort() {
        val original = FeedParser.parse(xml, source).single()
        val before = Instant.ofEpochMilli(original.publishTime - 1).atZone(ZoneId.of("UTC"))
        val undated = original.copy(id = "undated", publishTime = 0)
        val news = listOf(original, undated)
        assertTrue(homeEdition(listOf(original), before, null, emptyList()).items.isEmpty())
        assertEquals(listOf(undated), homeEdition(news, before, null, emptyList()).items)
        assertEquals(listOf(original), homeEdition(news, before.plusSeconds(1), null, emptyList()).items)
    }

    @Test fun archiveKeepsOlderDaysWhenABusyFeedRollsOverAndPrefersUpdates() {
        val original = FeedParser.parse(xml, source).single()
        val date = LocalDate.of(2026, 12, 27)
        val zone = ZoneId.of("Asia/Shanghai")
        fun story(index: Int, age: Long): NewsItem = original.copy(
            id = index.toString(), link = "https://example.org/$index", title = "新闻$index",
            publishTime = date.minusDays(age).atStartOfDay(zone).toInstant().toEpochMilli()
        )
        val previous = (1..350).map { story(it, 0) } + (351..400).map { story(it, 1) } +
            story(401, 29) + story(402, 30)
        val snapshot = archiveSnapshot(previous, zone, date)
        assertEquals(391, snapshot.size)
        assertEquals("401", snapshot.last().id)
        assertEquals(snapshot, archiveSnapshot(snapshot, zone, date))
        val update = story(1, 0).copy(description = "新的摘要")
        val refreshed = mergeNews(listOf(listOf(update), snapshot))
        assertEquals(update, refreshed.first())
        assertEquals(1, refreshed.count { it.id == update.id })
        assertTrue(refreshed.contains(story(401, 29)))
    }

    @Test fun coversUseDistinctPicturesAndPreferPhotosOverEmbeddedCharts() {
        val first = FeedParser.parse(xml, source).single()
        val chart = first.copy(id = "inline", content = "图表说明".repeat(100) + first.content)
        val cover = first.copy(id = "main", imageUrl = "https://example.org/main.jpg")
        val another = first.copy(id = "other", imageUrl = "https://example.org/other.jpg",
            sourceUrl = "https://example.org/second")
        val textOnly = first.copy(id = "text", imageUrl = null)
        val candidates = listOf(chart, cover, textOnly, cover.copy(id = "samePicture"), another, textOnly.copy(id = "last"))
        assertEquals(listOf(cover, another), leadStories(candidates))
        assertTrue(leadStories(listOf(textOnly)).isEmpty())
        assertEquals(listOf(cover), leadStories(listOf(cover)))
    }

    @Test fun opmlPreservesSpecialCharactersAndDeduplicatesNestedSources() {
        val custom = source.copy(url = "https://edition.example/feed?a=1&b=3")
        assertEquals(listOf(custom), parseOpml(exportOpml(listOf(custom, custom))))
        val nested = """<opml><body><outline text="科技"><outline text="日报" xmlUrl="https://news.example/feed"/></outline></body></opml>"""
        assertEquals("科技", parseOpml(nested).single().category)
    }

    @Test fun oneBadFeedDoesNotSuppressValidResults() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path == "/feed") MockResponse().setBody(xml) else MockResponse().setResponseCode(404)
        }
        server.start()
        try {
            val base = "http://127.0.0.1:" + server.port
            val results = RssRepository().refresh(listOf(source.copy(url = base + "/feed"), source.copy(url = base + "/missing"))).toList()
            assertEquals(1, results.count { it.items.isNotEmpty() })
            assertEquals(1, results.count { it.error == "HTTP 404" })
        } finally { server.shutdown() }
    }

    @Test fun modelApiSupportsBasePathsAndLocalServices() {
        assertEquals("https://model.example/v1/models", apiUrl("https://model.example/", "models"))
        assertEquals("https://model.example/api/v1/chat/completions", apiUrl("https://model.example/api/v1/", "chat/completions"))
        assertEquals("http://127.0.0.1:8050/v1/models", apiUrl("http://127.0.0.1:8050/v1/chat/completions", "models"))
        assertFalse("http://model.example".isSecureEndpoint())
    }

    @Test fun sendsOnlySelectedMaterialToConfiguredModel() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"reader"}]}"""))
        repeat(2) {
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"测试返回"}}]}"""))
        }
        server.start()
        try {
            val ai = AiService()
            val config = AiConfig("http://127.0.0.1:" + server.port, "test-key", "reader")
            val item = FeedParser.parse(xml, source).single()
            assertEquals(listOf("reader"), ai.models(config))
            assertEquals("测试返回", ai.summary(config, item))
            assertEquals("测试返回", ai.briefing(config, listOf(item)))
            assertEquals(3, server.requestCount)
            val models = server.takeRequest()
            assertEquals("/v1/models", models.path)
            assertEquals("Bearer test-key", models.getHeader("Authorization"))
            val summary = server.takeRequest()
            assertEquals("/v1/chat/completions", summary.path)
            assertEquals("POST", summary.method)
            val sent = summary.body.readUtf8()
            assertTrue(sent.contains("99.8%"))
            assertFalse(sent.contains("data-ncid"))
            assertTrue(server.takeRequest().body.readUtf8().contains("简介"))
        } finally { server.shutdown() }
    }
}
