package com.example.newsapp.ui

import com.example.newsapp.data.FeedResult
import com.example.newsapp.data.NewsItem
import com.example.newsapp.data.RssSource
import com.example.newsapp.data.archiveSnapshot
import com.example.newsapp.data.mergeNews
import com.example.newsapp.data.newStoryIds
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class RefreshMode { Automatic, Manual, Idle }

data class Timeline(
    val items: List<NewsItem> = emptyList(),
    val refresh: RefreshMode = RefreshMode.Automatic,
    val errors: Map<String, String> = emptyMap(),
    val refreshFailed: Boolean = false,
    val readAtRefresh: Set<String> = emptySet(),
    val arrivals: Set<String> = emptySet(),
    val completedSources: Set<String> = emptySet()
)

/** Requests and state changes run on the UI scope. Only the current request can publish. */
internal class TimelineRefresher(
    private val scope: CoroutineScope,
    private val fetch: (List<RssSource>, List<NewsItem>) -> Flow<FeedResult>,
    private val onSuccess: (List<NewsItem>, Timeline) -> Unit,
    private val timeoutMillis: Long = 8_000L
) {
    private val current = MutableStateFlow(Timeline())
    val timeline = current.asStateFlow()
    private var active = emptyList<RssSource>()
    private var request: Job? = null
    private var currentDay = LocalDate.now()

    fun setSources(sources: List<RssSource>, before: Timeline = current.value) {
        active = sources
        val urls = sources.mapTo(mutableSetOf()) { it.url }
        val visible = before.items.filter { it.sourceUrl in urls }
        start(before.copy(items = visible), RefreshMode.Automatic, before.readAtRefresh)
    }

    fun refresh(read: Set<String>) {
        if (active.isEmpty() || current.value.refresh == RefreshMode.Manual) return
        start(current.value, RefreshMode.Manual, read)
    }

    fun checkDay(today: LocalDate, read: Set<String>) {
        if (today == currentDay) return
        currentDay = today
        if (active.isNotEmpty() && current.value.refresh == RefreshMode.Idle) {
            start(current.value, RefreshMode.Automatic, read)
        }
    }

    private fun start(before: Timeline, mode: RefreshMode, read: Set<String>) {
        request?.cancel()
        val sources = active
        if (sources.isEmpty()) {
            current.value = Timeline(refresh = RefreshMode.Idle, readAtRefresh = read)
            return
        }
        val loading = before.copy(refresh = mode, errors = emptyMap(), refreshFailed = false, completedSources = emptySet())
        current.value = loading
        request = scope.launch {
            // consumeEach cancels the producer on timeout or replacement. The UI never has to
            // join a slow parser, DNS lookup or preview request before it can accept a retry.
            val timedOut = try {
                withTimeoutOrNull(timeoutMillis) {
                    updates(sources, loading, read).produceIn(scope).consumeEach { snapshot ->
                        ensureActive()
                        current.value = snapshot
                    }
                } == null
            } catch (_: Exception) {
                false
            }
            // Cancellation by a newer request must never finish that request's state.
            ensureActive()
            val latest = current.value
            val errors = latest.errors.toMutableMap()
            for (source in sources) {
                if (source.url !in latest.completedSources) errors[source.url] = if (timedOut) "请求超时" else "更新失败"
            }
            val finished = latest.copy(
                refresh = RefreshMode.Idle, errors = errors, refreshFailed = errors.size == sources.size
            )
            current.value = finished
            if (!finished.refreshFailed) onSuccess(before.items, finished)
        }
    }

    private fun updates(sources: List<RssSource>, loading: Timeline, read: Set<String>): Flow<Timeline> {
        val previous by lazy { archiveSnapshot(loading.items) }
        // Coalesce bursts before sorting. A later photo update replaces the same feed's first result.
        return fetch(sources, loading.items)
            .runningFold(emptyMap<String, FeedResult>()) { feeds, result -> feeds + (result.source.url to result) }
            .drop(1)
            .conflate()
            .map { feeds ->
                val errors = feeds.values.mapNotNull { feed -> feed.error?.let { feed.source.url to it } }.toMap()
                val progress = loading.copy(errors = errors, completedSources = feeds.keys.toSet())
                if (feeds.size == errors.size) return@map progress
                val merged = mergeNews(feeds.values.map { it.items } + listOf(previous))
                val arrivals = if (previous.isEmpty()) emptySet() else newStoryIds(merged, previous)
                progress.copy(items = merged, readAtRefresh = read, arrivals = arrivals)
            }
            .flowOn(Dispatchers.Default)
    }
}
