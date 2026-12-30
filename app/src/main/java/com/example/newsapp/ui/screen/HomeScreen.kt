package com.example.newsapp.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.EventNote
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.newsapp.Layer
import com.example.newsapp.R
import com.example.newsapp.data.*
import com.example.newsapp.ui.*
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.launch

enum class Destination { Search, Sources, Saved, Settings }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: MainViewModel, library: Library, navigate: (Destination) -> Unit, onBrief: (List<NewsItem>) -> Unit
) {
    val timeline by vm.timeline.collectAsState()
    val subscriptions by vm.subscriptions.collectAsState()
    val prefs by vm.prefs.collectAsState()
    var category by rememberSaveable { mutableStateOf("全部") }
    var day by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var archive by rememberSaveable { mutableStateOf(false) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val clock = rememberNewsTime()
    // A feed can arrive between clock ticks, including just after midnight.
    val now = remember(clock, timeline.items) { ZonedDateTime.now() }
    val today = now.toLocalDate()
    LaunchedEffect(today) { vm.checkDay(today) }
    val categories = remember(subscriptions) {
        val names = subscriptions?.enabled.orEmpty().map { it.category }.filter { it.isNotBlank() }
        (listOf("全部") + names).distinct()
    }
    val active = category.takeIf { it in categories } ?: "全部"
    val edition = remember(timeline.items, library.dismissed, active, day, now) {
        val feed = if (active == "全部") timeline.items else timeline.items.filter { it.category == active }
        homeEdition(feed, now, day, library.dismissed)
    }
    val selected = edition.items
    val displayDate = edition.date ?: today
    var offered by rememberSaveable(day, active, displayDate) { mutableStateOf(listOf<String>()) }
    var pending by rememberSaveable(day, active) { mutableStateOf<List<String>?>(null) }
    val refreshing = timeline.refresh == RefreshMode.Manual
    val idle = timeline.refresh == RefreshMode.Idle
    val rotation = if (day == null && idle && !timeline.refreshFailed) {
        pending?.let { rotateOffers(offered, it) } ?: offered
    } else offered
    val queue = remember(selected, active, day, timeline.readAtRefresh, timeline.arrivals, rotation, prefs.showThumbnails) {
        // Manual archive browsing includes stories already read.
        readingQueue(selected, if (day == null) timeline.readAtRefresh else emptySet(),
            if (day == null) timeline.arrivals else emptySet(), rotation, prefs.showThumbnails, mixSources = active == "全部")
    }
    val state = rememberSaveable(day, active, displayDate, saver = LazyListState.Saver) { LazyListState() }
    var hideBar by rememberSaveable(day, active, displayDate) { mutableStateOf(false) }
    val scroll = remember(state) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    hideBar = available.y < 0f && state.canScrollForward
                }
                return Offset.Zero
            }
        }
    }
    val backToTop = {
        hideBar = false
        scope.launch { state.scrollToItem(0) }
        Unit
    }
    val pull = {
        if (!refreshing && !subscriptions?.enabled.isNullOrEmpty()) {
            pending = queue.offeredIds()
            vm.refresh()
        }
    }
    LaunchedEffect(pending, timeline.refresh) {
        val lastBatch = pending ?: return@LaunchedEffect
        if (timeline.refresh == RefreshMode.Automatic) pending = null
        if (idle) {
            offered = rotation
            pending = null
            val count = selected.count { it.id in timeline.arrivals && it.id !in timeline.readAtRefresh }
            val message = when {
                timeline.refreshFailed && timeline.items.isEmpty() -> "刷新失败，请检查网络或订阅源"
                timeline.refreshFailed -> "刷新失败，正在显示缓存内容"
                count > 0 -> "新增 $count 篇新闻"
                queue.unread.isEmpty() && queue.covers.isEmpty() -> "已是最新，暂无未读新闻"
                day == null && queue.offeredIds() != lastBatch -> "暂无更新，已换一批未读新闻"
                else -> "已是最新"
            }
            val failed = if (!timeline.refreshFailed && timeline.errors.isNotEmpty()) " · ${timeline.errors.size} 个源未更新" else ""
            vm.notify(message + failed)
        }
    }
    val reset = {
        day = null
        category = "全部"
    }
    fun closeMenu() {
        scope.launch { drawer.close() }
    }

    BackHandler(drawer.isOpen || archive || day != null || active != "全部") {
        when {
            drawer.isOpen -> closeMenu()
            archive -> archive = false
            day != null -> day = null
            else -> reset()
        }
    }

    ModalNavigationDrawer(
        modifier = Modifier.clipToBounds(),
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ReaderMenu(categories, active, close = ::closeMenu, select = {
                category = it
                day = null
                closeMenu()
            }, navigate = {
                closeMenu()
                navigate(it)
            }, brief = {
                closeMenu()
                onBrief(queue.covers + queue.unread + queue.read)
            })
        }
    ) {
        val header: @Composable () -> Unit = {
            val hidden by animateFloatAsState(if (hideBar && state.canScrollBackward) 1f else 0f,
                animationSpec = tween(155), label = "顶部栏")
            Column(Modifier.fillMaxWidth().graphicsLayer {
                val distance = if (state.firstVisibleItemIndex == 0) state.firstVisibleItemScrollOffset.toFloat() else size.height
                translationY = -minOf(distance, size.height * hidden)
            }.background(paper)) {
                val notice = when {
                    day != null || selected.isEmpty() -> null
                    edition.date == null -> "来源未标注日期"
                    displayDate != today -> "今日暂无新闻"
                    else -> null
                }
                Masthead(displayDate, active, day != null, notice, reset, backToTop,
                    menu = { scope.launch { drawer.open() } }, calendar = { archive = true })
                if (refreshing && pending != null) {
                    val total = subscriptions?.enabled.orEmpty().size.coerceAtLeast(1)
                    LinearProgressIndicator(
                        progress = { timeline.completedSources.size.toFloat() / total },
                        modifier = Modifier.fillMaxWidth().height(2.dp), color = accent, trackColor = soft)
                }
                if (timeline.refreshFailed && selected.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().clickable(onClick = pull).padding(bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("更新失败，正在显示缓存", Modifier.weight(1f), fontSize = 13.sp, color = muted)
                        Text("重新加载", color = accent, fontSize = 13.sp)
                    }
                }
            }
        }
        PullToRefreshBox(isRefreshing = refreshing && pending != null,
            onRefresh = pull, modifier = Modifier.fillMaxSize().nestedScroll(scroll)) {
            if (selected.isNotEmpty()) {
                key(day, active, displayDate) {
                    StoryList(vm, queue.unread, library, state, clock, queue.covers, queue.read, header)
                }
            } else {
                // Forward pull gestures even before a scrollable list exists.
                Column(Modifier.fillMaxSize().scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
                    .padding(horizontal = gutter)) {
                    header()
                    when {
                        !idle -> LoadingNews()
                        subscriptions?.enabled.isNullOrEmpty() -> Empty(Icons.Rounded.RssFeed, "选择你想读的来源",
                            "订阅后，最新文章会出现在这里", "去订阅", { navigate(Destination.Sources) })
                        edition.allHidden -> Empty(Icons.Rounded.DoneAll, "这里的新闻都已隐藏",
                            "明天会自动恢复", "恢复显示", { vm.perform { vm.settings.dismiss(null) } })
                        day != null || active != "全部" -> Empty(Icons.AutoMirrored.Rounded.EventNote, "这里暂无新闻",
                            "试试其他日期或分类", "回到最新", reset)
                        timeline.items.isEmpty() -> Empty(Icons.Rounded.CloudOff, "暂时无法加载新闻",
                            "请检查网络或订阅源后重试", "重新加载", pull)
                        else -> Empty(Icons.AutoMirrored.Rounded.EventNote, "今天暂无新闻",
                            "稍后再试试", "重新加载", pull)
                    }
                }
            }
        }
        if (archive) {
            Layer {
                ArchiveScreen(edition.archive, displayDate, today, prefs.showThumbnails,
                    choose = { day = it; archive = false }, close = { archive = false })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Masthead(
    date: LocalDate, category: String, filtered: Boolean, notice: String?, reset: () -> Unit,
    backToTop: () -> Unit, menu: () -> Unit, calendar: () -> Unit
) {
    val returnToTop by rememberUpdatedState(backToTop)
    Row(Modifier.fillMaxWidth().pointerInput(Unit) {
        detectTapGestures(onDoubleTap = { returnToTop() })
    }.padding(top = 19.dp, bottom = 15.dp), verticalAlignment = Alignment.Top) {
        Image(painterResource(R.drawable.reader_portrait), "打开菜单", Modifier.size(43.dp).clip(CircleShape)
            .combinedClickable(role = Role.Button, onClick = menu, onDoubleClick = backToTop))
        Box(Modifier.weight(1f)) {
            if (filtered || category != "全部") {
                Row(Modifier.combinedClickable(role = Role.Button, onClick = reset, onDoubleClick = backToTop)
                    .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (filtered) "回到最新" else category, Modifier.weight(1f, fill = false),
                        fontSize = 14.sp, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Rounded.Close, "清除筛选", Modifier.padding(start = 4.dp).size(15.dp), accent)
                }
            }
        }
        if (notice != null) {
            Text(notice, Modifier.padding(top = 12.dp), fontSize = 13.sp, color = muted)
        }
        Box(Modifier.combinedClickable(role = Role.Button, onClickLabel = "浏览往期",
            onClick = calendar, onDoubleClick = backToTop)
            .padding(start = 10.dp, top = 2.dp)) {
            DateStamp(date, ink, expandable = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderMenu(
    categories: List<String>, active: String, close: () -> Unit, select: (String) -> Unit,
    navigate: (Destination) -> Unit, brief: () -> Unit
) {
    ModalDrawerSheet(drawerContainerColor = paper, drawerShape = RectangleShape,
        windowInsets = WindowInsets(0), modifier = Modifier.widthIn(max = 306.dp)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 32.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = 19.dp, bottom = 22.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.reader_portrait), null, Modifier.size(43.dp).clip(CircleShape))
                Text("简阅", Modifier.weight(1f).padding(start = 13.dp), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                CloseButton("关闭菜单", close)
            }
            Rule()
            MenuRow(Icons.Outlined.Search, "搜索") { navigate(Destination.Search) }
            MenuRow(Icons.Outlined.AutoAwesome, "AI 简报", click = brief)
            MenuRow(Icons.Outlined.RssFeed, "订阅") { navigate(Destination.Sources) }
            MenuRow(Icons.Outlined.Bookmarks, "书架") { navigate(Destination.Saved) }
            MenuRow(Icons.Outlined.Settings, "设置") { navigate(Destination.Settings) }
            if (categories.size > 1) {
                Rule()
                Section("新闻分类")
                FlowRow(Modifier.padding(horizontal = 5.dp)) {
                    categories.forEach { name ->
                        ChoiceLabel(name, name == active) { select(name) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingNews() {
    Box(Modifier.fillMaxWidth().aspectRatio(0.84f).background(soft))
    repeat(2) {
        Row(Modifier.fillMaxWidth().padding(top = 30.dp)) {
            Box(Modifier.fillMaxWidth(1f / 3f).aspectRatio(1f).background(soft))
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().height(16.dp).background(soft))
                Box(Modifier.fillMaxWidth(0.68f).height(16.dp).background(soft))
            }
        }
    }
}

@Composable
fun SearchScreen(vm: MainViewModel, library: Library, back: () -> Unit) {
    val timeline by vm.timeline.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    val results = remember(text, library, timeline.items) {
        val query = text.trim()
        val index = library.allArticles(timeline.items)
        if (query.isEmpty()) library.history.take(5).mapNotNull { index[it.newsId] }
        else index.values
            .filter { it.title.contains(query, true) || it.sourceName.contains(query, true) || it.description.contains(query, true) }
            .sortedByDescending { it.publishTime }
    }
    val state = rememberLazyListState()
    LaunchedEffect(text) { state.scrollToItem(0) }
    Column {
        TopLine("搜索", back)
        Box(Modifier.padding(horizontal = gutter, vertical = 8.dp)) {
            SearchBox(text, { text = it }, "搜索标题、来源和摘要", true)
        }
        when {
            text.isBlank() && results.isNotEmpty() -> {
                Section("最近阅读")
                StoryList(vm, results, library, state)
            }
            text.isBlank() -> Unit
            results.isEmpty() -> Empty(Icons.Rounded.SearchOff, "没有匹配的文章", "换个关键词试试")
            else -> StoryList(vm, results, library, state)
        }
    }
}

@Composable
fun LibraryScreen(vm: MainViewModel, library: Library, back: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf("收藏") }
    val timeline by vm.timeline.collectAsState()
    val items = remember(tab, library, timeline.items) {
        val index = library.allArticles(timeline.items)
        when (tab) {
            "收藏" -> library.favorites.mapNotNull(index::get)
            "稍后读" -> library.later.mapNotNull(index::get)
            "历史" -> library.history.mapNotNull { index[it.newsId] }
            "提醒" -> library.alerts.map { it.item }
            else -> library.offline.map { it.item }
        }.distinctBy { it.id }
    }
    Column {
        TopLine("书架", back)
        Tabs(listOf("收藏", "稍后读", "历史", "离线", "提醒"), tab) { tab = it }
        if (items.isEmpty()) {
            val tip = when (tab) {
                "收藏" -> "长按新闻或点击文章中的书签即可收藏"
                "稍后读" -> "长按新闻，把想慢慢读的文章放到这里"
                "历史" -> "读过的文章会显示在这里"
                "提醒" -> "在设置中添加感兴趣的关键词"
                else -> "收藏和稍后读会自动保存可用正文"
            }
            Empty(Icons.AutoMirrored.Rounded.MenuBook, "暂无$tab", tip)
        } else key(tab) { StoryList(vm, items, library) }
    }
}
