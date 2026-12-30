package com.example.newsapp.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private fun NewsItem.dateIn(zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(publishTime).atZone(zone).toLocalDate()

fun editionDays(news: List<NewsItem>, today: LocalDate, zone: ZoneId): Map<LocalDate, List<NewsItem>> =
    news.filter { it.publishTime > 0 }
        .groupBy { it.dateIn(zone) }
        .filterKeys { !it.isAfter(today) }
        .toSortedMap(reverseOrder())

internal data class HomeEdition(
    val date: LocalDate?,
    val items: List<NewsItem>,
    val archive: Map<LocalDate, List<NewsItem>>,
    val allHidden: Boolean
)

/** Pick the newest published day before applying hidden and read marks. */
internal fun homeEdition(
    news: List<NewsItem>, now: ZonedDateTime, requested: LocalDate?, dismissed: List<DismissedNewsEntry>
): HomeEdition {
    val today = now.toLocalDate()
    val cutoff = now.toInstant().toEpochMilli()
    val published = news.filter { it.publishTime <= cutoff }
    val days = editionDays(published, today, now.zone)
    val date = requested ?: days.keys.firstOrNull()
    val hidden = dismissed.filter {
        Instant.ofEpochMilli(it.dismissedAt).atZone(now.zone).toLocalDate() == today
    }.mapTo(mutableSetOf()) { it.newsId }
    val archive = if (hidden.isEmpty()) days else days
        .mapValues { (_, stories) -> stories.filterNot { it.id in hidden } }
        .filterValues { it.isNotEmpty() }

    // When every source omits dates, keep those stories accessible outside the calendar.
    val items = if (date == null) published.filterNot { it.id in hidden } else archive[date].orEmpty()
    val hadStories = if (date == null) published.isNotEmpty() else date in days
    return HomeEdition(date, items, archive, allHidden = hadStories && items.isEmpty())
}

/** Budget extra space per day so busy sources don't evict entire days. */
fun archiveSnapshot(
    news: List<NewsItem>,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone)
): List<NewsItem> {
    fun NewsItem.truncate(limit: Int) = if (content.length <= limit) this
        else copy(content = content.take(limit), fromPage = false)
    val recent = news.take(350).map { it.truncate(16_000) }
    val oldest = today.minusDays(29)
    val past = editionDays(news.drop(350), today, zone)
        .filterKeys { !it.isBefore(oldest) }
        .flatMap { (_, items) -> items.take(40).map { it.truncate(2_000) } }
    return recent + past
}

/** Surface recent reporting from slower feeds as well as breaking news. */
fun frontPage(news: List<NewsItem>): List<NewsItem> {
    val latest = news.firstOrNull()?.publishTime ?: return news
    val recent = news.takeWhile { it.publishTime > 0 && latest - it.publishTime < 48 * 3_600_000L }
    val highlights = recent.groupBy { it.sourceUrl }.values.take(10).map { stories ->
        stories.take(4).firstOrNull { it.imageUrl != null && !promotionalOrSeries.containsMatchIn(it.title) }
            ?: stories.first()
    }
    val ids = highlights.mapTo(mutableSetOf()) { it.id }
    return highlights.sortedByDescending { it.imageUrl != null } + news.filterNot { it.id in ids }
}

private val promotionalOrSeries = Regex("预售|开售|播客|直播丨|【子午播报】|【世界进行时】|…$|vol[.]|^ep[0-9]", RegexOption.IGNORE_CASE)

fun leadStories(news: List<NewsItem>): List<NewsItem> {
    val illustrated = news.asSequence().filter { !it.imageUrl.isNullOrBlank() }
        .distinctBy { it.imageUrl }.take(36).toList()
    // Prefer dedicated covers or leading photos. Images deep in an article are
    // often charts, and banners for numbered episodes crop poorly in portrait.
    val (preferred, other) = illustrated.partition { story ->
        // The RSS body can use a relative path even after we resolve the image URL.
        val filename = story.imageUrl.orEmpty().substringBefore('?').substringAfterLast('/')
        story.title.length <= 28 && !promotionalOrSeries.containsMatchIn(story.title) &&
            story.content.indexOf(filename) < 320
    }
    // Broadcast stills and announcement graphics are commonly distributed as PNGs.
    val distinctSources = preferred.sortedBy { it.imageUrl.orEmpty().substringBefore('?').endsWith(".png", true) }
        .distinctBy { it.sourceUrl }
    val count = minOf(3, (news.size / 3).coerceAtLeast(1))
    return (distinctSources + preferred + other).distinctBy { it.id }.take(count)
}

data class ReadingQueue(
    val covers: List<NewsItem>,
    val unread: List<NewsItem>,
    val read: List<NewsItem>
) {
    fun offeredIds(): List<String> {
        // Keep at least one alternative at the front of a short feed.
        val batch = ((covers.size + unread.size) / 2).coerceAtLeast(1)
        return (covers + unread.take(6)).take(batch).map { it.id }
    }
}

internal fun rotateOffers(previous: List<String>, current: List<String>): List<String> =
    (previous.filterNot { it in current } + current).takeLast(72)

/** Rotate recent stories only. Keep the rest in publication order for continuous scrolling. */
fun readingQueue(
    news: List<NewsItem>, readIds: Set<String>, arrivals: Set<String>, offered: List<String>,
    showCovers: Boolean, mixSources: Boolean
): ReadingQueue {
    val (read, unread) = news.partition { it.id in readIds }
    val (fresh, other) = unread.partition { it.id in arrivals && it.id !in offered }
    val newest = other.firstOrNull()?.publishTime ?: 0L
    val window = other.take(72).takeWhile { newest - it.publishTime < 72 * 3_600_000L }
    val rank = offered.withIndex().associate { it.value to it.index }
    val (seen, unseen) = window.partition { it.id in rank }
    val rotated = (if (mixSources) frontPage(unseen) else unseen) + seen.sortedBy { rank[it.id] }
    val ordered = fresh + rotated + other.drop(window.size)
    val candidates = when {
        fresh.isNotEmpty() -> fresh
        offered.isEmpty() -> ordered
        else -> rotated.take(unseen.size).ifEmpty { rotated.take(6) }
    }
    val covers = if (showCovers) leadStories(candidates) else emptyList()
    val coverIds = covers.mapTo(mutableSetOf()) { it.id }
    return ReadingQueue(covers, ordered.filterNot { it.id in coverIds }, read)
}
