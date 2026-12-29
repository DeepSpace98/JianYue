package com.example.newsapp.data

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranslationTest {
    @get:Rule val files = TemporaryFolder()
    private val ai = AiService()
    private fun onlineService() = TranslationService(ai, files.root) { _, _ -> error("Unexpected offline request") }
    private fun MockWebServer.config(model: String) = AiConfig(url("/v1").toString(), "test-key", model)

    private fun MockWebServer.answer(content: String) {
        enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":${Json.encodeToString(content)}}}]}"""))
    }

    @Test fun selectsTheProviderSwitchBeforeTheModelSwitch() {
        fun switches(domain: String, model: String) = buildJsonObject {
            disableTranslationThinking(AiConfig("https://$domain/v1", "test-key", model))
        }
        val off = Json.parseToJsonElement("""{"enable_thinking":false}""")
        val disabled = Json.parseToJsonElement("""{"thinking":{"type":"disabled"}}""")
        val none = Json.parseToJsonElement("""{"reasoning_effort":"none"}""")
        assertEquals(disabled, switches("api.deepseek.com", "deepseek-v4-pro"))
        assertEquals(disabled, switches("open.bigmodel.cn", "glm-4.7"))
        assertEquals(disabled, switches("api.moonshot.cn", "kimi-k2.5"))
        assertEquals(off, switches("dashscope.aliyuncs.com", "deepseek-v4-pro"))
        assertEquals(off, switches("api.siliconflow.cn", "Pro/deepseek-ai/DeepSeek-V4-Flash"))
        assertEquals(off, switches("example.org", "Qwen/Qwen3-32B"))
        assertEquals(none, switches("api.openai.com", "gpt-5.1"))
        assertEquals(none, switches("ollama.com", "qwen3:8b"))
        assertEquals(off, switches("example.org", "qwen3-non-thinking"))
        assertEquals(Json.parseToJsonElement("""{"chat_template_kwargs":{"enable_thinking":false}}"""),
            switches("localhost", "Qwen3-8B"))
        assertEquals(JsonObject(emptyMap()), switches("api.openai.com", "gpt-4.1-mini"))
        assertEquals(Json.parseToJsonElement("""{"reasoning":{"enabled":false}}"""),
            switches("openrouter.ai", "deepseek/deepseek-v4-pro"))
    }

    @Test fun onlyTranslationRequestsDisableThinkingAndPreserveTheInput() = runBlocking {
        MockWebServer().use { server ->
            val config = server.config("deepseek-v4-flash")
            server.answer("```json\n[\"上海\",\"你好\"]\n```")
            val source = listOf("Shanghai", "Hello")
            assertEquals(listOf("上海", "你好"), ai.translate(config, source))
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.path)
            val data = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("disabled", data.getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
            val input = data.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content
            assertEquals(source, Json.decodeFromString<List<String>>(input))
            server.answer("简报")
            assertEquals("简报", ai.briefing(config, emptyList()))
            val brief = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals(setOf("model", "messages"), brief.keys)
        }
    }

    @Test fun rejectsForcedReasoningWithoutSendingAnArticle() = runBlocking {
        MockWebServer().use { server ->
            for (model in listOf("o3", "deepseek-reasoner", "deepseek-ai/DeepSeek-R1",
                    "glm-5.4", "gpt-5-mini", "gpt-5.4-pro", "Qwen3-32B-Thinking-2507", "qwen3:4b-thinking-2507")) {
                val error = runCatching { ai.translate(server.config(model), listOf("News")) }.exceptionOrNull()
                assertTrue(model, error is IOException && error.message.orEmpty().contains("思考"))
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun stopsWhenTheProviderIgnoresOrRejectsTheSwitch() = runBlocking {
        MockWebServer().use { server ->
            val config = server.config("example-model")
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"reasoning_content":"x","content":"[]"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"usage":{"completion_tokens_details":{"reasoning_tokens":5}},
                "choices":[{"message":{"content":"[]"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"reasoning_details":[{"type":"reasoning.text"}],"content":"[]"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"reasoning":{"text":"x"},"content":"[]"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"<think>answer</think>[]"}}]}"""))
            server.enqueue(MockResponse().setResponseCode(400))
            server.enqueue(MockResponse().setResponseCode(422))
            repeat(7) {
                val error = runCatching { ai.translate(config, listOf("Hello")) }.exceptionOrNull()
                assertTrue(error is IOException && error.message.orEmpty().contains("思考"))
            }
            assertEquals(7, server.requestCount)
        }
    }

    @Test fun validatesCompletenessAndAvoidsCachingFailures() = runBlocking {
        MockWebServer().use { server ->
            val service = onlineService()
            val config = server.config("test")
            for (text in listOf("invalid", "[]", "[\"\" ]", "[\"第一句\",\"第二句\"]")) {
                server.answer(text)
                val result = runCatching { service.translate("News", emptyList(), config) {} }
                assertTrue(result.exceptionOrNull() is IOException)
            }
            server.answer("[\"新闻\"]")
            assertEquals("新闻", service.translate("News", emptyList(), config) {}.title)
            assertEquals(5, server.requestCount)
        }
    }

    @Test fun keepsRichTextTablesCodeAndMediaAndCachesEachModelSeparately() = runBlocking {
        MockWebServer().use { server ->
            val config = server.config("test")
            val service = onlineService()
            val bold = RunStyle(boldness = 700, link = "https://example.com")
            val paragraphs = listOf(
                Paragraph("Hello foo", runs = listOf(TextRun("Hello ", bold), TextRun("foo", RunStyle(code = true)))),
                Paragraph("Hello", heading = true), tableParagraph(listOf(listOf("City", "123"))),
                Paragraph("print(x)", format = BlockFormat(BlockKind.Code)),
                Paragraph(video = ArticleVideo("https://example.com/movie.mp4")),
                Paragraph(image = "https://example.com/photo.jpg")
            )
            server.answer("[\"新闻\",\"你好\",\"城市\"]")
            val result = service.translate("News", paragraphs, config) {}
            assertEquals("新闻", result.title)
            assertEquals("你好 foo", result.paragraphs.first().text)
            assertEquals(bold, result.paragraphs.first().runs.first().style)
            assertEquals(Paragraph("你好", heading = true), result.paragraphs[1])
            assertEquals(listOf("城市", "123"), result.paragraphs[2].table.first())
            assertEquals(paragraphs.drop(3), result.paragraphs.drop(3))
            assertEquals(result, onlineService().translate("News", paragraphs, config) {})
            assertEquals(1, server.requestCount)
            server.answer("[\"报道\",\"你好\",\"城市\"]")
            assertEquals("报道", service.translate("News", paragraphs, config.copy(modelName = "other")) {}.title)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun onlyTranslatesEnglishInMixedArticlesAndProtectsAddresses() = runBlocking {
        val service = TranslationService(ai, files.root) { texts, _ ->
            assertEquals(listOf("New rail link", "The train is here.", "Details at", "Contact"), texts)
            listOf("新铁路", "列车来了, 1,234人到场,增长3.2%。时间: 12:30", "详情见", "联系")
        }
        val chinese = Paragraph("古老的山谷里安装了 AI 摄像头，GDP 增长了 3.2%。")
        val letters = Paragraph("本次使用 AI 模型", runs = listOf(TextRun("本次使用 "),
            TextRun("AI", RunStyle(boldness = 700)), TextRun(" 模型")))
        val mixed = Paragraph("原文：The train is here. 现场报道。")
        val url = "https://example.org/2024?q=12:30&ref=foo"
        val result = service.translate("New rail link", listOf(chinese, letters, mixed,
            Paragraph("Details at $url"), Paragraph("Contact news@example.org")), null) {}
        assertEquals(chinese, result.paragraphs[0])
        assertEquals(letters, result.paragraphs[1])
        assertEquals("原文：列车来了，1,234人到场，增长3.2%。时间：12:30 现场报道。", result.paragraphs[2].text)
        assertEquals("详情见 $url", result.paragraphs[3].text)
        assertEquals("联系 news@example.org", result.paragraphs[4].text)
    }

    @Test fun keepsSentenceContextWithoutGuessingWhichOccurrenceIsALink() = runBlocking {
        val link = RunStyle(link = "https://example.org/station", boldness = 700)
        val article = Paragraph("The station opens.", runs = listOf(TextRun("The "),
            TextRun("station", link), TextRun(" opens.")))
        val service = TranslationService(ai, files.root) { inputs, _ ->
            inputs.map { source ->
                when (source) {
                    "The station opens." -> "车站正式开放。"
                    "The" -> "这座"
                    "station" -> "车站"
                    "opens." -> "开放。"
                    "The station opens again." -> "车站开放，车站再次开放。"
                    "opens again." -> "再次开放。"
                    else -> error("Unexpected input $source")
                }
            }
        }
        val repeated = article.copy(text = "The station opens again.",
            runs = article.runs.dropLast(1) + TextRun(" opens again."))
        val result = service.translate("新闻", listOf(article, repeated), null) {}
        assertEquals("车站正式开放。", result.paragraphs[0].text)
        assertEquals(TextRun("车站", link), result.paragraphs[0].runs.first())
        assertEquals("这座 车站 再次开放。", result.paragraphs[1].text)
        assertEquals(TextRun("车站", link), result.paragraphs[1].runs[1])
    }

    @Test fun anEmptyArticleBeforeALinkDoesNotInvalidateTheWholeStory() = runBlocking {
        val link = RunStyle(link = "https://example.org/map")
        val article = Paragraph("The map is here.", runs = listOf(TextRun("The "),
            TextRun("map", link), TextRun(" is here.")))
        val service = TranslationService(ai, files.root) { texts, _ ->
            val pairs = mapOf("The" to "", "map" to "地图", "is here." to "在这里。",
                "The map is here." to "地图就在这里。")
            texts.map { pairs.getValue(it) }
        }
        val result = service.translate("新闻", listOf(article), null) {}
        assertEquals("地图就在这里。", result.paragraphs.single().text)
        assertEquals(link, result.paragraphs.single().runs.first().style)
        assertEquals(result, onlineService().translate("新闻", listOf(article), null) {})
    }

    @Test fun doesNotSendSubsequentBatchesWhenReasoningWasDetected() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"usage":{"reasoning_tokens":67},
                "choices":[{"message":{"content":"[]"}}]}"""))
            val story = List(52) { Paragraph("Paragraph $it") }
            val result = runCatching {
                onlineService().translate("Headline", story, server.config("deepseek-v4-pro")) {}
            }
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("思考模式"))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun offlineCancellationAllowsRetryAndCachesAreIsolated() = runBlocking {
        MockWebServer().use { server ->
            var attempts = 0
            val service = TranslationService(ai, files.root) { inputs, _ ->
                attempts++
                if (attempts == 1) throw CancellationException()
                inputs.map { "本机译文" }
            }
            val first = async { service.translate("News", emptyList(), null) {} }
            first.join()
            assertTrue(first.isCancelled)
            val local = service.translate("News", emptyList(), null) {}
            assertTrue(local.local)
            assertEquals("本机译文", local.title)
            server.answer("[\"在线译文\"]")
            val online = service.translate("News", emptyList(), server.config("deepseek-v4-flash")) {}
            assertFalse(online.local)
            assertEquals("在线译文", online.title)
            assertEquals(local, service.translate("News", emptyList(), null) {})
            assertEquals(2, attempts)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun splitsLongTextWithoutDamageAndLimitsEveryBatch() {
        val original = "a".repeat(999) + "🌿" + "This is a test. ".repeat(600) + "Last word."
        val parts = translationPieces(original)
        assertEquals(original, parts.joinToString(""))
        assertTrue(parts.all { it.length <= 1000 && !it.last().isHighSurrogate() })
        val input = parts + List(70) { "word $it" }
        val batches = translationBatches(input)
        assertEquals(input, batches.flatten())
        assertTrue(batches.all { it.size in 1..24 && it.sumOf(String::length) <= 3200 })
    }

    @Test fun cancellationStopsTheCallAndSkipsAdditionalBatches() = runBlocking {
        MockWebServer().use { server ->
            val service = onlineService()
            val config = server.config("test")
            server.answer("[\"译文\"]")
            val job = async {
                service.translate("News", List(50) { Paragraph("English $it") }, config) {
                    throw CancellationException()
                }
            }
            withTimeout(3000L) { job.join() }
            assertTrue(job.isCancelled)
            assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS))
        }
    }
}
