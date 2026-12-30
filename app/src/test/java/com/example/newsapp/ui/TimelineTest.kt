package com.example.newsapp.ui

import com.example.newsapp.data.FeedResult
import com.example.newsapp.data.NewsItem
import com.example.newsapp.data.RssSource
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class TimelineTest {
    private val fast = RssSource("快讯", "https://example.org/fast", "要闻")
    private val slow = RssSource("月刊", "https://example.org/slow", "文化")
    private val cached = NewsItem("old", "昨日", "https://example.org/old", fast.url, "", "", 1, fast.name, fast.category)
    private val fresh = cached.copy(id = "new", title = "今日", link = "https://example.org/new", publishTime = 2)
    private val initial = Timeline(items = listOf(cached))

    private suspend fun TimelineRefresher.finished() = withTimeout(3_000) {
        timeline.first { it.refresh == RefreshMode.Idle }
    }

    @Test fun newDayTriggersOneBackgroundRefreshAndRespectsAManualPull() = runBlocking {
        var requests = 0
        val loader = TimelineRefresher(this, fetch = { _, _ ->
            requests++
            flowOf(FeedResult(fast, listOf(fresh)))
        }, onSuccess = { _, _ -> })
        val tomorrow = LocalDate.now().plusDays(1)
        loader.setSources(listOf(fast), initial)
        loader.finished()
        loader.checkDay(tomorrow, setOf(fresh.id))
        assertEquals(RefreshMode.Automatic, loader.timeline.value.refresh)
        assertEquals(setOf(fresh.id), loader.finished().readAtRefresh)
        loader.checkDay(tomorrow, emptySet())
        assertEquals(RefreshMode.Idle, loader.timeline.value.refresh)
        loader.refresh(emptySet())
        loader.checkDay(tomorrow.plusDays(1), emptySet())
        assertEquals(RefreshMode.Manual, loader.timeline.value.refresh)
        loader.finished()
        assertEquals(3, requests)
    }

    @Test fun pullReplacesStartupWithoutWaitingForOldWorkOrQueuingDuplicateRequests() = runBlocking {
        val releaseOld = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val saved = mutableListOf<Timeline>()
        var calls = 0
        val loader = TimelineRefresher(this, fetch = { _, _ ->
            calls++
            if (calls == 1) flow {
                try {
                    emit(FeedResult(fast, listOf(fresh)))
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                    withContext(NonCancellable) { releaseOld.await() }
                }
            } else flowOf(FeedResult(fast, listOf(fresh)), FeedResult(slow, emptyList(), "HTTP 503"))
        }, onSuccess = { _, result -> saved.add(result) })
        try {
            loader.setSources(listOf(fast, slow), initial)
            assertEquals(RefreshMode.Automatic, loader.timeline.value.refresh)
            assertEquals(initial.items, loader.timeline.value.items)
            val partial = withTimeout(3_000) { loader.timeline.first { fresh in it.items } }
            assertEquals(listOf(fresh, cached), partial.items)
            assertEquals(setOf(fresh.id), partial.arrivals)
            assertEquals(RefreshMode.Automatic, partial.refresh)
            loader.refresh(setOf(cached.id))
            loader.refresh(emptySet())
            assertEquals(RefreshMode.Manual, loader.timeline.value.refresh)
            val done = loader.finished()
            withTimeout(3_000) { cancelled.await() }
            assertEquals(2, calls)
            assertEquals(setOf(cached.id), done.readAtRefresh)
            assertEquals(mapOf(slow.url to "HTTP 503"), done.errors)
            assertEquals(listOf(done), saved)
        } finally {
            releaseOld.complete(Unit)
        }
    }

    @Test fun timeoutKeepsSuccessfulFeedsAndCountsAThumbnailUpdateOnlyOnce() = runBlocking {
        val illustrated = fresh.copy(imageUrl = "https://example.org/cover.jpg")
        var saved: Timeline? = null
        val loader = TimelineRefresher(this, fetch = { _, _ ->
            flow {
                emit(FeedResult(fast, listOf(fresh)))
                emit(FeedResult(fast, listOf(illustrated)))
                awaitCancellation()
            }
        }, onSuccess = { _, result -> saved = result }, timeoutMillis = 700)
        loader.setSources(listOf(fast, slow), initial)
        val done = loader.finished()
        assertFalse(done.refreshFailed)
        assertEquals(mapOf(slow.url to "请求超时"), done.errors)
        assertEquals(setOf(fast.url), done.completedSources)
        assertEquals(listOf(illustrated, cached), done.items)
        assertEquals(done, saved)
    }

    @Test fun timeoutAndFailurePreserveCacheAndReadingOrderUntilSuccessfulRetry() = runBlocking {
        val previous = initial.copy(arrivals = setOf(cached.id), readAtRefresh = setOf("older"))
        var attempts = 0
        val saved = mutableListOf<Timeline>()
        val loader = TimelineRefresher(this, fetch = { _, _ ->
            when (++attempts) {
                1 -> flow { awaitCancellation() }
                2 -> flowOf(FeedResult(fast, emptyList(), "HTTP 503"))
                else -> flowOf(FeedResult(fast, listOf(fresh)))
            }
        }, onSuccess = { _, result -> saved.add(result) }, timeoutMillis = 500)
        loader.setSources(listOf(fast), previous)
        assertEquals("请求超时", loader.finished().errors[fast.url])
        loader.refresh(setOf(cached.id))
        val failed = loader.finished()
        assertTrue(failed.refreshFailed)
        assertEquals(previous.items, failed.items)
        assertEquals(previous.arrivals, failed.arrivals)
        assertEquals(previous.readAtRefresh, failed.readAtRefresh)
        assertTrue(saved.isEmpty())
        loader.refresh(setOf(cached.id))
        val done = loader.finished()
        assertFalse(done.refreshFailed)
        assertTrue(done.errors.isEmpty())
        assertEquals(setOf(cached.id), done.readAtRefresh)
        assertEquals(setOf(fresh.id), done.arrivals)
        assertEquals(listOf(done), saved)
    }

    @Test fun unexpectedStreamFailureDoesNotDisableTheNextPull() = runBlocking {
        supervisorScope {
            var attempts = 0
            val loader = TimelineRefresher(this, fetch = { _, _ ->
                if (attempts++ == 0) flow { throw IOException("broken stream") }
                else flowOf(FeedResult(fast, listOf(fresh)))
            }, onSuccess = { _, _ -> })
            loader.setSources(listOf(fast))
            assertTrue(loader.finished().refreshFailed)
            loader.refresh(emptySet())
            assertEquals(listOf(fresh), loader.finished().items)
        }
    }

    @Test fun disablingAllSubscriptionsCancelsLoadingAndRemovesStaleRows() = runBlocking {
        val cancelled = CompletableDeferred<Unit>()
        val loader = TimelineRefresher(this, fetch = { _, _ ->
            flow {
                try {
                    emit(FeedResult(fast, listOf(fresh)))
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        }, onSuccess = { _, _ -> fail("Cancelled refresh saved stale data") })
        loader.setSources(listOf(fast), initial)
        withTimeout(3_000) { loader.timeline.first { fresh in it.items } }
        loader.setSources(emptyList())
        withTimeout(3_000) { cancelled.await() }
        loader.refresh(emptySet())
        assertEquals(Timeline(refresh = RefreshMode.Idle), loader.timeline.value)
    }
}
