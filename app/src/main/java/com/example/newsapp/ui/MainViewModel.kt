package com.example.newsapp.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.newsapp.data.*
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TranslationError(val message: String, val local: Boolean)

data class Article(
    val item: NewsItem,
    val paragraphs: List<Paragraph> = emptyList(),
    val loading: Boolean = true,
    val translation: ChineseArticle? = null,
    val showChinese: Boolean = false,
    val translationProgress: String? = null,
    val translationError: TranslationError? = null
)

fun today(timestamp: Long): Boolean =
    Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()

fun errorMessage(error: Throwable): String = when (error.message) {
    "HTTP 401", "HTTP 403" -> "认证失败，请检查密钥或账号权限"
    "HTTP 404" -> "地址或模型不存在，请检查配置"
    "HTTP 429" -> "请求太频繁或额度不足，请稍后再试"
    else -> when (error) {
        is java.io.InterruptedIOException -> "请求超时，请重试"
        is java.net.UnknownHostException, is java.net.ConnectException -> "连接失败，请检查网络或服务地址"
        is IOException -> error.message?.takeIf { it.length < 60 } ?: "读取失败，请检查连接后重试"
        else -> "读取失败，请检查内容或配置"
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val settings = SettingsRepository(app)
    private val rss = RssRepository()
    val ai = AiService()
    private val translator = TranslationService(ai, app.cacheDir, OfflineTranslator(app)::translate)
    private val sync = SyncService()
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()
    internal val updates = UpdateController(app, settings, viewModelScope, ::notify)
    val subscriptions = settings.subscriptions.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val prefs = settings.readingPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, ReadingPrefs())
    val library = settings.library.stateIn(viewModelScope, SharingStarted.Eagerly, Library())
    val model = settings.aiConfig.stateIn(viewModelScope, SharingStarted.Eagerly, AiConfig())
    val article = MutableStateFlow<Article?>(null)
    private val cacheWrite = Mutex()
    private val refresher = TimelineRefresher(
        scope = viewModelScope,
        fetch = { sources, previous -> rss.refresh(sources, previous, prefs.value.showThumbnails) },
        onSuccess = ::saveRefresh
    )
    val timeline = refresher.timeline
    private var articleJob: Job? = null
    private var translationJob: Job? = null

    init {
        viewModelScope.launch {
            val cached = settings.loadCache()
            val read = settings.readIds.first()
            val sources = subscriptions.filterNotNull().map { it.enabled }.distinctUntilChanged()
            val initial = sources.first()
            refresher.setSources(initial, Timeline(cached, readAtRefresh = read))
            sources.dropWhile { it == initial }.collect { refresher.setSources(it) }
        }
    }

    fun notify(message: String) { messages.trySend(message) }

    fun perform(message: String? = null, task: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                task()
                message?.let(::notify)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify(errorMessage(e))
            }
        }
    }

    fun refresh() = refresher.refresh(library.value.read)

    fun checkDay(today: LocalDate) = refresher.checkDay(today, library.value.read)

    private fun saveRefresh(previous: List<NewsItem>, updated: Timeline) = perform {
        try {
            cacheWrite.withLock { settings.saveCache(updated.items) }
        } catch (_: IOException) {
            notify("本次未能保存离线新闻")
        }
        if (updated.arrivals.isNotEmpty()) {
            val rule = settings.notificationRule.first()
            val previousSources = previous.mapTo(mutableSetOf()) { it.sourceUrl }
            val fresh = updated.items.filter { it.id in updated.arrivals && it.sourceUrl in previousSources }
            showNewsAlert(getApplication(), settings, rule, fresh)
        }
    }

    fun open(item: NewsItem) {
        articleJob?.cancel()
        translationJob?.cancel()
        article.value = Article(item)
        perform { settings.markRead(item) }
        articleJob = viewModelScope.launch {
            val saved = library.value.offline.find { it.newsId == item.id }?.item
            val cached = if (saved != null && saved.videos.isEmpty() && item.videos.isNotEmpty()) {
                saved.copy(videos = item.videos)
            } else saved ?: item
            val initial = withContext(Dispatchers.Default) { articleParagraphs(cached) }
            val fetch = !cached.fromPage && cached.link.webUrl() != null &&
                (initial.sumOf { it.text.length } < 380 || (saved == null && initial.none { it.video != null }))
            article.value = Article(cached, initial, fetch)
            if (fetch) {
                val full = rss.fullArticle(cached)
                val paragraphs = if (full == cached) initial else withContext(Dispatchers.Default) { articleParagraphs(full) }
                ensureActive()
                article.value = Article(full, paragraphs, false)
                if (full != cached) perform { settings.updateOffline(full) }
            }
        }
    }

    fun close() {
        articleJob?.cancel()
        translationJob?.cancel()
        article.value = null
    }

    fun translate(local: Boolean? = null) {
        val opened = article.value ?: return
        if (opened.loading || opened.translationProgress != null) return
        if (local == null && opened.translation != null) {
            article.value = opened.copy(showChinese = !opened.showChinese, translationError = null)
            return
        }
        val config = model.value.takeIf { local == false }
        if (config != null && !config.ready) return notify("请先完成 AI 模型设置")
        translationJob = viewModelScope.launch {
            val job = coroutineContext.job
            val initial = opened.copy(translationProgress = "正在准备翻译…", translationError = null)
            article.value = initial
            try {
                val result = translator.translate(opened.item.title, opened.paragraphs, config) { progress ->
                    article.update { current ->
                        if (job.isActive && current?.item?.id == opened.item.id) initial.copy(translationProgress = progress)
                        else current
                    }
                }
                ensureActive()
                article.value = opened.copy(translation = result, showChinese = true, translationError = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                article.value = opened.copy(translationError = TranslationError(errorMessage(e), config == null))
            }
        }
    }

    fun cancelTranslation() {
        translationJob?.cancel()
        article.update { it?.copy(translationProgress = null, translationError = null) }
    }

    fun toggle(item: NewsItem, target: SaveTo) = perform { settings.toggle(item, target) }

    fun add(sources: List<RssSource>) {
        val keys = subscriptions.value?.sources.orEmpty().mapTo(mutableSetOf()) { it.url.sourceKey() }
        val added = sources.filter { keys.add(it.url.sourceKey()) }
        if (added.isEmpty()) return notify("订阅源已存在")
        perform("已添加 " + added.size + " 个订阅源") { settings.changeSources(add = added) }
    }

    fun savePrefs(value: ReadingPrefs) = perform { settings.saveReadingPrefs(value) }

    fun exportSources(uri: Uri) = perform("订阅已导出") {
        withContext(Dispatchers.IO) {
            val xml = exportOpml(settings.subscriptions.first().sources)
            val output = getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
            output.bufferedWriter().use { it.write(xml) }
        }
    }

    fun importSources(uri: Uri) = perform {
        val parsed = withContext(Dispatchers.IO) {
            val input = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IOException()
            input.bufferedReader().use { parseOpml(it.readText()) }
        }
        if (parsed.isEmpty()) notify("文件中没有可用的订阅源") else add(parsed)
    }

    fun saveSync(config: SyncAccountConfig) = perform("同步设置已保存") {
        settings.saveSyncAccount(config)
        SyncScheduler.schedule(getApplication(), config.autoSync)
    }

    suspend fun sync(config: SyncAccountConfig, download: Boolean) {
        if (download) {
            val remote = sync.pull(config)
            if (remote.rssSources.isEmpty()) throw IOException("远端暂无订阅数据")
            settings.restore(remote)
        } else sync.push(config, settings.snapshot(config.deviceName.ifBlank { android.os.Build.MODEL }))
        settings.saveSyncAccount(config.copy(lastSyncAt = System.currentTimeMillis()))
        SyncScheduler.schedule(getApplication(), config.autoSync)
    }
}
