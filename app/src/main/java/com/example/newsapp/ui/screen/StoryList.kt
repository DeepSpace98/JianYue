package com.example.newsapp.ui.screen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.compose.AsyncImage
import com.example.newsapp.data.*
import com.example.newsapp.ui.*
import kotlinx.coroutines.launch

@Composable
fun rememberNewsTime(): Long {
    val context = LocalContext.current
    var time by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                time = System.currentTimeMillis()
            }
        }
        val changes = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        time = System.currentTimeMillis()
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    return time
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StoryList(
    vm: MainViewModel, news: List<NewsItem>, library: Library,
    state: LazyListState = rememberLazyListState(), now: Long = rememberNewsTime(),
    covers: List<NewsItem> = emptyList(), previouslyRead: List<NewsItem> = emptyList(),
    header: (@Composable () -> Unit)? = null
) {
    var menu by remember { mutableStateOf<NewsItem?>(null) }
    val prefs by vm.prefs.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(24) }
    val home = header != null
    val visible = if (home) minOf(limit, news.size) else news.size
    val scope = rememberCoroutineScope()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = minOf((maxWidth - gutter * 2) / 3, 160.dp)
        val ratio = maxOf(0.84f, (maxWidth - gutter * 2) / maxOf(220.dp, maxHeight * 0.94f))
        val top = if (header == null) 15.dp else 0.dp
        LazyColumn(Modifier.fillMaxSize(), state = state,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = top, bottom = 18.dp)) {
            if (header != null) stickyHeader("masthead") { header() }
            if (covers.isNotEmpty()) item("headlines") {
                key(covers.first().id) {
                    CoverPager(covers, ratio, now, library, vm::open, more = { menu = it })
                }
                Spacer(Modifier.height(32.dp))
            }
            fun LazyListScope.rows(stories: List<NewsItem>) {
                items(stories, key = { it.id }, contentType = { "story" }) { item ->
                    StoryRow(item, item.id in library.read, item.id in library.favorites, prefs.showThumbnails, side, now,
                        open = { vm.open(item) }, more = { menu = item })
                    Spacer(Modifier.height(if (prefs.showThumbnails) 28.dp else 12.dp))
                }
            }
            rows(news.subList(0, visible))
            if (visible < news.size) {
                item("next") {
                    LaunchedEffect(visible) { limit = visible + 24 }
                    Spacer(Modifier.height(8.dp))
                }
            } else if (home) {
                if (previouslyRead.isNotEmpty()) {
                    item("read") {
                        Rule(false)
                        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 19.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val label = if (news.isEmpty() && covers.isEmpty()) "已全部读完" else "已读"
                            Text("$label · ${previouslyRead.size} 篇", Modifier.weight(1f), color = muted, fontSize = 14.sp)
                            Text(if (expanded) "收起" else "展开", fontSize = 14.sp, color = accent)
                            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                null, Modifier.size(19.dp), accent)
                        }
                    }
                    if (expanded) rows(previouslyRead)
                }
                item("end") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        TextButton(onClick = { scope.launch { state.scrollToItem(0) } }) {
                            Text("回到顶部", color = muted, fontSize = 14.sp)
                        }
                    }
                }
            }
            item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
        }
    }
    StoryActions(vm, menu, library) { menu = null }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StoryActions(vm: MainViewModel, selected: NewsItem?, library: Library, close: () -> Unit) {
    var remove by remember { mutableStateOf<RssSource?>(null) }
    remove?.let { source -> RemoveSourceDialog(vm, source) { remove = null } }
    selected?.let { item ->
        val subscriptions by vm.subscriptions.collectAsState()
        val source = remember(subscriptions, item.sourceUrl) {
            subscriptions?.sources?.firstOrNull { it.url.sourceKey() == item.sourceUrl.sourceKey() }
        }
        val starred = item.id in library.favorites
        val later = item.id in library.later
        val read = item.id in library.read
        ModalBottomSheet(onDismissRequest = close, containerColor = paper, shape = RectangleShape,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(item.title, Modifier.padding(horizontal = gutter, vertical = 8.dp), maxLines = 2,
                    fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 26.sp, overflow = TextOverflow.Ellipsis)
                MenuRow(if (starred) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                    if (starred) "取消收藏" else "收藏") {
                    vm.toggle(item, SaveTo.Favorite)
                    close()
                }
                MenuRow(Icons.Outlined.Schedule, if (later) "移出稍后读" else "稍后读") {
                    vm.toggle(item, SaveTo.Later)
                    close()
                }
                MenuRow(Icons.Rounded.DoneAll, if (read) "标为未读" else "标为已读") {
                    vm.perform { if (read) vm.settings.markUnread(item.id) else vm.settings.markRead(item) }
                    close()
                }
                MenuRow(Icons.Rounded.VisibilityOff, "今天隐藏这篇") {
                    vm.perform("已从首页隐藏，可在设置中恢复") { vm.settings.dismiss(item.id) }
                    close()
                }
                if (source != null) {
                    Rule()
                    MenuRow(Icons.Outlined.DeleteOutline, "删除订阅源", source.name) {
                        remove = source
                        close()
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverPager(
    covers: List<NewsItem>, ratio: Float, now: Long, library: Library,
    open: (NewsItem) -> Unit, more: (NewsItem) -> Unit
) {
    val pager = rememberPagerState { covers.size }
    Box(Modifier.fillMaxWidth().aspectRatio(ratio)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { covers[it].id }) { index ->
            val item = covers[index]
            Box(Modifier.fillMaxSize().combinedClickable(onClick = { open(item) }, onLongClickLabel = "更多操作",
                onLongClick = { more(item) })) {
                EditionJacket(false)
                AsyncImage(item.imageUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(
                    0f to Color.Transparent, 0.4f to Color.Black.copy(alpha = 0.57f),
                    1f to Color.Black.copy(alpha = 0.84f)
                )).padding(start = 18.dp, end = 18.dp, top = 55.dp, bottom = 36.dp)) {
                    Byline(item, now, item.id in library.favorites, onCover = true)
                    Spacer(Modifier.height(9.dp))
                    Text(item.title, fontSize = 19.sp, lineHeight = 27.sp, color = Color.White,
                        style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                        fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (covers.size > 1) {
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(covers.size) { index ->
                    val opacity = if (index == pager.currentPage) 0.94f else 0.35f
                    Spacer(Modifier.weight(1f).height(2.dp).background(Color.White.copy(alpha = opacity)))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StoryRow(
    item: NewsItem, read: Boolean, saved: Boolean, images: Boolean, side: Dp,
    now: Long, open: () -> Unit, more: (() -> Unit)? = null
) {
    var failed by remember(item.imageUrl) { mutableStateOf(false) }
    val hasImage = images && !item.imageUrl.isNullOrBlank() && !failed
    val shade = Color.Black.copy(alpha = 0.16f)
    Row(Modifier.fillMaxWidth().shadow(7.dp, spotColor = shade, ambientColor = shade)
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .combinedClickable(onClick = open, onLongClickLabel = if (more != null) "更多操作" else null, onLongClick = more)) {
        if (hasImage) {
            AsyncImage(item.imageUrl, null, modifier = Modifier.size(side).background(soft),
                contentScale = ContentScale.Crop, onError = { failed = true })
        }
        Column(Modifier.weight(1f).heightIn(min = if (hasImage) side else 92.dp)
            .padding(start = 14.dp, end = 10.dp, top = 13.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            Text(item.title, fontSize = 17.5.sp, lineHeight = 22.5.sp,
                style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                fontWeight = FontWeight.SemiBold, color = if (read) muted else ink,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(9.dp))
            Byline(item, now, saved)
        }
    }
}

@Composable
private fun Byline(item: NewsItem, now: Long, saved: Boolean, onCover: Boolean = false) {
    val time = item.published(now)
    val color = if (onCover) Color.White.copy(alpha = 0.88f) else muted
    val size = if (onCover) 13.sp else 12.sp
    Row(verticalAlignment = Alignment.CenterVertically) {
        SourceMark(item.sourceName, onCover = onCover)
        Spacer(Modifier.width(5.dp))
        Text(item.sourceName, Modifier.weight(1f, fill = false), fontSize = size, color = color,
            lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (time.isNotBlank()) {
            Spacer(Modifier.padding(horizontal = 6.dp).width(0.7.dp).height(12.dp).background(color.copy(alpha = 0.65f)))
            Text(time, fontSize = size, lineHeight = 18.sp, color = color, maxLines = 1)
        }
        if (saved) Icon(Icons.Outlined.Bookmark, "已收藏", Modifier.padding(start = 5.dp).size(15.dp),
            if (onCover) Color.White else accent)
    }
}
