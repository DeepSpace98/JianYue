package com.example.newsapp.data

import android.content.Context
import android.util.AtomicFile
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore by preferencesDataStore(name = "news_app_settings")
private val json = Json { ignoreUnknownKeys = true }
private val sourcesKey = stringPreferencesKey("rss_sources")
private val disabledKey = stringPreferencesKey("disabled_source_urls")
private val readKey = stringPreferencesKey("read_news_ids")
private val favoriteKey = stringPreferencesKey("favorite_news_ids")
private val laterKey = stringPreferencesKey("read_later_ids")
private val historyKey = stringPreferencesKey("history_entries")
private val offlineKey = stringPreferencesKey("offline_articles")
private val historicalKey = stringPreferencesKey("historical_source_urls")
private val aiKey = stringPreferencesKey("ai_config")
private val accountKey = stringPreferencesKey("sync_account")
private val prefsKey = stringPreferencesKey("reading_prefs")
private val alertsKey = stringPreferencesKey("notification_rule")
private val alertHistoryKey = stringPreferencesKey("notification_history")
private val dismissedKey = stringPreferencesKey("dismissed_news_ids")
private val autoUpdatesKey = booleanPreferencesKey("check_app_updates")
private val nextUpdateKey = longPreferencesKey("next_app_update_check")
private const val CHECK_INTERVAL = 12 * 60 * 60 * 1000L
private const val RETRY_INTERVAL = 15 * 60 * 1000L

private inline fun <reified T> String?.decode(fallback: T): T =
    this?.let { runCatching { json.decodeFromString<T>(it) }.getOrNull() } ?: fallback

data class Subscriptions(
    val sources: List<RssSource> = emptyList(),
    val disabled: Set<String> = emptySet()
) {
    val enabled get() = sources.filterNot { it.url in disabled }
}

data class Library(
    val read: Set<String> = emptySet(),
    val favorites: Set<String> = emptySet(),
    val later: Set<String> = emptySet(),
    val history: List<HistoryEntry> = emptyList(),
    val offline: List<OfflineArticle> = emptyList(),
    val alerts: List<NotificationHistoryEntry> = emptyList(),
    val dismissed: List<DismissedNewsEntry> = emptyList()
) {
    fun allArticles(feed: List<NewsItem>): Map<String, NewsItem> {
        val index = mutableMapOf<String, NewsItem>()
        history.filter { it.title.isNotBlank() }.forEach {
            index[it.newsId] = NewsItem(it.newsId, it.title, it.link, it.sourceUrl, it.description, it.description,
                it.publishTime, it.sourceName, it.category)
        }
        alerts.forEach { index[it.item.id] = it.item }
        feed.forEach { index[it.id] = it }
        offline.forEach { index[it.newsId] = it.item }
        return index
    }
}

enum class SaveTo { Favorite, Later, Offline }

class SettingsRepository(private val context: Context) {
    private val store = context.dataStore
    private val secrets = SecretStore()
    private val cache = AtomicFile(File(context.filesDir, "timeline.json"))

    // Check the encoded value before deserializing. Reading an article must not re-open
    // the keystore or decode the entire offline archive.
    private inline fun <reified T> read(key: Preferences.Key<String>, fallback: T): Flow<T> =
        store.data.map { it[key] }.distinctUntilChanged().map { it.decode(fallback) }.flowOn(Dispatchers.IO)

    val subscriptions = store.data.map { it[sourcesKey] to it[disabledKey] }.distinctUntilChanged()
        .map { (sources, disabled) ->
            val list = sources.decode(starterSources).distinctBy { it.url.sourceKey() }
            Subscriptions(list, disabled.orEmpty().split('|').filter(String::isNotBlank).toSet())
        }.flowOn(Dispatchers.IO)

    val aiConfig = read(aiKey, AiConfig()).map { it.copy(apiKey = secrets.open(it.apiKey)) }.flowOn(Dispatchers.IO)
    val syncAccountFlow = read(accountKey, SyncAccountConfig())
        .map { it.copy(password = secrets.open(it.password)) }.flowOn(Dispatchers.IO)
    val readingPrefs = read(prefsKey, ReadingPrefs())
    val autoUpdates = store.data.map { it[autoUpdatesKey] ?: true }.distinctUntilChanged()

    suspend fun setAutoUpdates(enabled: Boolean) {
        store.edit { it[autoUpdatesKey] = enabled }
    }

    suspend fun updateCheckDue(): Boolean {
        val prefs = store.data.first()
        val remaining = (prefs[nextUpdateKey] ?: 0L) - System.currentTimeMillis()
        return prefs[autoUpdatesKey] != false && remaining !in 1L..CHECK_INTERVAL
    }

    suspend fun scheduleUpdateCheck(success: Boolean) {
        val interval = if (success) CHECK_INTERVAL else RETRY_INTERVAL
        store.edit { it[nextUpdateKey] = System.currentTimeMillis() + interval }
    }

    val notificationRule = store.data.map {
        it[alertsKey] to it[stringPreferencesKey("notification_keywords")]
    }.distinctUntilChanged().map { (rule, legacy) ->
        rule.decode(NotificationRule(includeKeywords = legacy.orEmpty().split('|').filter(String::isNotBlank).toSet()))
    }
    val readIds = read(readKey, emptySet<String>())
    val library: Flow<Library> = combine(
        readIds, read(favoriteKey, emptySet<String>()),
        read(laterKey, emptySet<String>()), read(historyKey, emptyList<HistoryEntry>())
    ) { read, favorites, later, history -> Library(read, favorites, later, history) }.let { marks ->
        combine(
            marks, read(offlineKey, emptyList<OfflineArticle>()).map { articles ->
                articles.map { it.copy(item = it.item.recoverVideoEnclosure()) }
            },
            read(alertHistoryKey, emptyList<NotificationHistoryEntry>()).map { alerts ->
                alerts.map { it.copy(item = it.item.recoverVideoEnclosure()) }
            },
            read(dismissedKey, emptyList<DismissedNewsEntry>())
        ) { library, saved, alerts, dismissed -> library.copy(offline = saved, alerts = alerts, dismissed = dismissed) }
    }

    suspend fun catalog(): List<RssSource> = withContext(Dispatchers.IO) {
        val raw = context.assets.open("top_rss_list.json").bufferedReader().use { it.readText() }
        (featuredSources.map { it.feed } + raw.removePrefix("\uFEFF").decode(emptyList<RssSource>()))
            .distinctBy { it.url.sourceKey() }
    }

    suspend fun changeSources(add: List<RssSource> = emptyList(), remove: Set<String> = emptySet()) {
        store.edit { prefs ->
            val sources = prefs[sourcesKey].decode(starterSources).filterNot { it.url in remove }
            prefs[sourcesKey] = json.encodeToString((sources + add).distinctBy { it.url.sourceKey() })
            prefs[disabledKey] = prefs[disabledKey].orEmpty().split('|').filterNot { it in remove }.joinToString("|")
        }
    }

    suspend fun enable(source: RssSource, enabled: Boolean) {
        store.edit { prefs ->
            val disabled = prefs[disabledKey].orEmpty().split('|').filter(String::isNotBlank).toSet()
            prefs[disabledKey] = (if (enabled) disabled - source.url else disabled + source.url).joinToString("|")
        }
    }

    suspend fun markRead(item: NewsItem) {
        store.edit { prefs ->
            val entry = HistoryEntry(item.id, System.currentTimeMillis(), item.title, item.sourceName,
                item.category, item.link, item.description, item.publishTime, item.sourceUrl)
            val list = prefs[historyKey].decode(emptyList<HistoryEntry>()).filterNot { it.newsId == item.id }
            val read = prefs[readKey].decode(emptySet<String>())
            prefs[historyKey] = json.encodeToString(listOf(entry) + list.take(499))
            prefs[readKey] = json.encodeToString((setOf(item.id) + read).take(10_000).toSet())
        }
    }

    suspend fun markUnread(id: String) {
        store.edit { it[readKey] = json.encodeToString(it[readKey].decode(emptySet<String>()) - id) }
    }

    suspend fun dismiss(id: String?) {
        store.edit {
            val previous = it[dismissedKey].decode(emptyList<DismissedNewsEntry>())
            val entries = if (id == null) emptyList() else {
                listOf(DismissedNewsEntry(id, System.currentTimeMillis())) + previous.filterNot { row -> row.newsId == id }.take(499)
            }
            it[dismissedKey] = json.encodeToString(entries)
        }
    }

    suspend fun toggle(item: NewsItem, target: SaveTo) = withContext(Dispatchers.IO) {
        store.edit { prefs ->
            val saved = prefs[offlineKey].decode(emptyList<OfflineArticle>())
            val existing = saved.firstOrNull { it.newsId == item.id }
            val rest = saved.filterNot { it.newsId == item.id }
            if (target != SaveTo.Offline) {
                val key = if (target == SaveTo.Favorite) favoriteKey else laterKey
                val ids = prefs[key].decode(emptySet<String>())
                val next = if (item.id in ids) ids - item.id else setOf(item.id) + ids
                prefs[key] = json.encodeToString(next)
                if (item.id !in next) return@edit
            } else if (existing != null) {
                val pinned = prefs[favoriteKey].decode(emptySet<String>()) + prefs[laterKey].decode(emptySet<String>())
                if (item.id in pinned) throw IOException("请先取消收藏和稍后读")
                prefs[offlineKey] = json.encodeToString(rest)
                return@edit
            }
            val longest = if (existing != null && existing.item.content.length > item.content.length) existing.item else item
            prefs[offlineKey] = json.encodeToString(listOf(OfflineArticle(item.id, longest)) + rest)
        }
        Unit
    }

    suspend fun updateOffline(item: NewsItem) {
        store.edit { prefs ->
            val items = prefs[offlineKey].decode(emptyList<OfflineArticle>())
            if (items.any { it.newsId == item.id && (it.item.content.length < item.content.length ||
                    item.videos.isNotEmpty() && it.item.videos.isEmpty() || item.fromPage && !it.item.fromPage) }) {
                prefs[offlineKey] = json.encodeToString(items.map { if (it.newsId == item.id) it.copy(item = item) else it })
            }
        }
    }

    suspend fun saveNotification(entry: NotificationHistoryEntry) {
        store.edit {
            val previous = it[alertHistoryKey].decode(emptyList<NotificationHistoryEntry>())
            it[alertHistoryKey] = json.encodeToString(listOf(entry) + previous.take(79))
        }
    }

    suspend fun saveRule(rule: NotificationRule) {
        store.edit { it[alertsKey] = json.encodeToString(rule) }
    }

    suspend fun saveReadingPrefs(value: ReadingPrefs) {
        store.edit { it[prefsKey] = json.encodeToString(value) }
    }

    suspend fun saveAiConfig(config: AiConfig) = withContext(Dispatchers.IO) {
        store.edit { it[aiKey] = json.encodeToString(config.copy(apiKey = secrets.seal(config.apiKey))) }
        Unit
    }

    suspend fun saveSyncAccount(config: SyncAccountConfig) = withContext(Dispatchers.IO) {
        store.edit { it[accountKey] = json.encodeToString(config.copy(password = secrets.seal(config.password))) }
        Unit
    }

    suspend fun snapshot(device: String): SyncSnapshot {
        val prefs = store.data.first()
        return SyncSnapshot(
            prefs[sourcesKey].decode(starterSources), prefs[historyKey].decode(emptyList()),
            prefs[readKey].decode(emptySet()), prefs[favoriteKey].decode(emptySet()),
            prefs[laterKey].decode(emptySet()), prefs[historicalKey].decode(emptySet()), deviceName = device
        )
    }

    suspend fun restore(snapshot: SyncSnapshot) {
        store.edit {
            it[sourcesKey] = json.encodeToString(snapshot.rssSources.distinctBy { source -> source.url.sourceKey() })
            it[historyKey] = json.encodeToString(snapshot.historyEntries)
            it[readKey] = json.encodeToString(snapshot.readNewsIds)
            it[favoriteKey] = json.encodeToString(snapshot.favoriteNewsIds)
            it[laterKey] = json.encodeToString(snapshot.readLaterIds)
            it[historicalKey] = json.encodeToString(snapshot.historicalSourceUrls)
        }
    }

    suspend fun loadCache(): List<NewsItem> = withContext(Dispatchers.IO) {
        val raw = runCatching { cache.openRead().bufferedReader().use { it.readText() } }.getOrNull()
            ?: store.data.first()[stringPreferencesKey("cached_news")]
        raw.decode(emptyList<NewsItem>()).map { it.recoverVideoEnclosure() }
    }

    suspend fun saveCache(items: List<NewsItem>) = withContext(Dispatchers.IO) {
        val encoded = json.encodeToString(archiveSnapshot(items)).toByteArray()
        val output = cache.startWrite()
        try {
            output.write(encoded)
            cache.finishWrite(output)
        } catch (e: IOException) {
            cache.failWrite(output)
            throw e
        }
    }
}
