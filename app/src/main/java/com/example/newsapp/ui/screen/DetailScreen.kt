package com.example.newsapp.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.newsapp.data.*
import com.example.newsapp.ui.*
import java.util.Locale

fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "分享"))
}

@Composable
fun DetailScreen(
    vm: MainViewModel, article: Article, library: Library,
    summarize: (NewsItem) -> Unit, reading: () -> Unit, configure: () -> Unit
) {
    val context = LocalContext.current
    val width = LocalConfiguration.current.screenWidthDp
    val scale = LocalDensity.current.fontScale
    val compact = width < 360 || scale > 1.3f
    val largeText = width / scale < 222
    val focus = LocalFocusManager.current
    LaunchedEffect(article.item.id) { focus.clearFocus() }
    val prefs by vm.prefs.collectAsState()
    val config by vm.model.collectAsState()
    val item = article.item
    val translation = article.translation?.takeIf { article.showChinese }
    val title = translation?.title ?: item.title
    val paragraphs = translation?.paragraphs ?: article.paragraphs
    val favorite = item.id in library.favorites
    val later = item.id in library.later
    val saved = library.offline.any { it.newsId == item.id }
    var more by remember { mutableStateOf(false) }
    var enlarged by rememberSaveable { mutableStateOf<String?>(null) }
    var playing by rememberSaveable { mutableStateOf<String?>(null) }
    var speech by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) { onDispose { speech?.shutdown() } }
    fun openLink(address: String) {
        val url = address.webUrl() ?: return vm.notify("链接无效")
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { vm.notify("没有可用的浏览器") }
    }
    fun original() = openLink(item.link)
    fun share() = shareText(context, item.title + "\n" + item.link)
    fun translate(local: Boolean? = null) {
        if (local == false && !config.ready) return configure()
        speech?.shutdown()
        speech = null
        vm.translate(local)
    }
    fun readOut() {
        if (speech != null) {
            speech?.shutdown()
            speech = null
            return
        }
        speech = TextToSpeech(context) { status ->
            val tts = speech ?: return@TextToSpeech
            val english = translation == null && title.count { it in 'A'..'Z' || it in 'a'..'z' } > title.length / 2
            val language = if (english) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE
            if (status != TextToSpeech.SUCCESS || tts.setLanguage(language) < 0) {
                vm.notify(if (english) "请先安装英文语音包" else "请先安装中文语音包")
                tts.shutdown()
                speech = null
            } else {
                val parts = listOf(title) + paragraphs.map { it.text }.filter { it.isNotBlank() }
                parts.flatMap { it.chunked(3000) }.forEachIndexed { i, text ->
                    tts.speak(text, TextToSpeech.QUEUE_ADD, null, i.toString())
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(paper)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 12.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!compact) {
                SourceMark(item.sourceName)
                Spacer(Modifier.width(8.dp))
            }
            Text(item.sourceName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Action(if (favorite) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                if (favorite) "取消收藏" else "收藏", { vm.toggle(item, SaveTo.Favorite) }, if (favorite) accent else ink)
            if (!compact) Action(Icons.Outlined.Share, "分享新闻", ::share)
            Box {
                Action(Icons.Rounded.MoreHoriz, "更多操作", { more = true })
                DropdownMenu(more, { more = false }) {
                    if (compact) DropdownMenuItem(text = { Text("分享新闻") }, onClick = { more = false; share() })
                    DropdownMenuItem(text = { Text(if (later) "移出稍后读" else "稍后读") },
                        onClick = { vm.toggle(item, SaveTo.Later); more = false })
                    DropdownMenuItem(text = { Text(if (saved) "移除离线正文" else "保存离线正文") },
                        onClick = { vm.toggle(item, SaveTo.Offline); more = false })
                    DropdownMenuItem(text = { Text(if (speech == null) "朗读" else "停止朗读") },
                        onClick = { readOut(); more = false })
                    val useOffline = article.translation?.local == false
                    DropdownMenuItem(
                        text = { Text(if (useOffline) "本机英译中" else "AI 翻译") },
                        enabled = !article.loading && article.translationProgress == null,
                        onClick = { more = false; translate(local = useOffline) }
                    )
                    DropdownMenuItem(text = { Text("阅读设置") }, onClick = { more = false; reading() })
                }
            }
            Spacer(Modifier.width(7.dp))
            CloseButton("关闭正文", vm::close)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = gutter,
            end = gutter, top = 12.dp, bottom = 32.dp)) {
            item {
                SelectionContainer {
                    Text(title, fontSize = 26.sp, lineHeight = 37.sp, fontWeight = FontWeight.Bold,
                        style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading))
                }
                val published = item.published(System.currentTimeMillis(), true)
                val label = translation?.let { if (it.local) "本机译文" else "AI 译文" }
                val metadata = Modifier.fillMaxWidth().padding(vertical = 14.dp)
                if (largeText) {
                    Column(metadata) {
                        if (published.isNotBlank()) Text(published, fontSize = 13.sp, color = muted)
                        if (label != null) Text(label, fontSize = 13.sp, color = accent)
                    }
                } else {
                    Row(metadata, verticalAlignment = Alignment.CenterVertically) {
                        Text(published, Modifier.weight(1f), fontSize = 13.sp, color = muted)
                        if (label != null) Text(label, fontSize = 13.sp, color = accent)
                    }
                }
                Rule(false)
                Spacer(Modifier.height(20.dp))
            }
            val cover = item.imageUrl
            // Publishers often resize and re-upload the first inline photo as the RSS cover.
            if (cover != null && prefs.highQualityImages && !article.loading &&
                paragraphs.none { it.image != null || it.video != null }) {
                item { ArticleImage(cover) { enlarged = cover } }
            }
            items(paragraphs) { block ->
                when {
                    block.video != null -> {
                        val video = block.video
                        val poster = (video.poster ?: cover).takeIf { prefs.highQualityImages }
                        VideoCover(video, poster) {
                            speech?.shutdown()
                            speech = null
                            if (video.embedded) openLink(video.url) else playing = video.url
                        }
                    }
                    block.image != null -> if (prefs.highQualityImages) ArticleImage(block.image) { enlarged = block.image }
                    else -> ArticleText(block, prefs, ::openLink)
                }
            }
            if (article.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (paragraphs.isEmpty()) item {
                Text("订阅源未提供正文，请打开原文网页阅读。", color = muted, fontSize = 14.sp)
            }
        }
        article.translationError?.let { error ->
            Row(Modifier.fillMaxWidth().padding(start = gutter, end = 4.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(error.message, Modifier.weight(1f), fontSize = 13.sp, color = muted, lineHeight = 19.sp)
                TextButton(onClick = { translate(local = !error.local) }) {
                    Text(if (!error.local) "本机翻译" else if (config.ready) "AI 翻译" else "设置模型")
                }
                Action(Icons.Rounded.Close, "关闭提示", vm::cancelTranslation, muted)
            }
        }
        article.translationProgress?.let { status ->
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status, Modifier.padding(horizontal = gutter, vertical = 7.dp), fontSize = 13.sp, color = muted)
        }
        Rule(false)
        BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding()) {
            val icons = maxWidth >= 360.dp && scale <= 1.15f
            val padding = PaddingValues(horizontal = if (icons) 10.dp else 3.dp, vertical = 8.dp)
            Row(Modifier.fillMaxWidth().padding(horizontal = if (icons) gutter else 6.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = ::original, contentPadding = padding) {
                    if (icons) Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp), ink)
                    if (icons) Spacer(Modifier.width(6.dp))
                    Text(if (largeText) "网页" else "原文网页", fontSize = 15.sp, color = ink)
                }
                val busy = article.translationProgress != null
                val label = when {
                    busy -> if (largeText) "取消" else "取消翻译"
                    translation != null -> "看原文"
                    article.translation != null -> "看译文"
                    article.translationError != null -> if (largeText) "重试" else "重试翻译"
                    else -> "翻译"
                }
                TextButton(enabled = !article.loading, contentPadding = padding, onClick = {
                    if (busy) vm.cancelTranslation()
                    else if (article.translation == null) translate(article.translationError?.local)
                    else translate()
                }) {
                    if (icons) Icon(Icons.Outlined.Translate, null, Modifier.size(19.dp))
                    if (icons) Spacer(Modifier.width(6.dp))
                    Text(label, fontSize = 15.sp)
                }
                TextButton(onClick = { summarize(item) }, contentPadding = padding) {
                    if (icons) Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
                    if (icons) Spacer(Modifier.width(6.dp))
                    Text("AI 摘要", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                }
            }
        }
    }
    playing?.let { url ->
        paragraphs.firstNotNullOfOrNull { it.video?.takeIf { video -> video.url == url } }?.let { video ->
            VideoPlayer(video, close = { playing = null }, original = ::original)
        }
    }
    enlarged?.let { url ->
        MediaDialog(close = { enlarged = null }) {
            var zoom by remember { mutableFloatStateOf(1f) }
            var position by remember { mutableStateOf(Offset.Zero) }
            Box(Modifier.fillMaxSize().clickable { enlarged = null }) {
                AsyncImage(url, "放大图片", Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTransformGestures { _, pan, scale, _ ->
                        zoom = (zoom * scale).coerceIn(1f, 4f)
                        position = if (zoom == 1f) Offset.Zero else position + pan
                    }
                }.graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = position.x, translationY = position.y),
                    contentScale = ContentScale.Fit)
                CloseButton("关闭图片", { enlarged = null }, Modifier.align(Alignment.TopEnd)
                    .safeDrawingPadding().padding(top = 15.dp, end = gutter))
            }
        }
    }
}

@Composable
private fun ArticleImage(url: String, open: () -> Unit) {
    var failed by remember(url) { mutableStateOf(false) }
    if (!failed) AsyncImage(url, "查看大图",
        Modifier.fillMaxWidth().padding(bottom = 17.dp).heightIn(min = 56.dp, max = 580.dp)
            .background(soft).clickable(onClick = open),
        contentScale = ContentScale.FillWidth, onError = { failed = true })
}
