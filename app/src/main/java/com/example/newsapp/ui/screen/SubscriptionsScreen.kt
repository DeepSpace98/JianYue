package com.example.newsapp.ui.screen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.newsapp.data.*
import com.example.newsapp.ui.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SubscriptionsScreen(vm: MainViewModel, back: () -> Unit, addSource: () -> Unit) {
    val subscriptions by vm.subscriptions.collectAsState()
    val sources = subscriptions?.sources.orEmpty()
    val disabled = subscriptions?.disabled.orEmpty()
    val timeline by vm.timeline.collectAsState()
    val catalog by produceState(emptyList<RssSource>()) { value = vm.settings.catalog() }
    val existing = remember(sources) { subscriptionKeys(sources) }
    var tab by rememberSaveable { mutableStateOf("已订阅") }
    val discover = tab != "已订阅"
    val featured = tab == "精选"
    var search by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    fun openEditor() {
        focusManager.clearFocus()
        search = ""
        tab = "已订阅"
        addSource()
    }
    var menu by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<RssSource?>(null) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importSources) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/xml")) { it?.let(vm::exportSources) }
    val visible = remember(tab, search, catalog, sources) {
        val list = when (tab) {
            "已订阅" -> sources
            "精选" -> featuredSources.map { it.feed }
            else -> catalog
        }
        list.filter {
            val focus = featuredByUrl[it.url.sourceKey()]?.focus.orEmpty()
            (it.name + " " + it.category + " " + it.url + " " + focus).contains(search.trim(), ignoreCase = true)
        }
    }
    val missing = remember(existing) { starterSources.filterNot { it.url.sourceKey() in existing } }

    Column {
        TopLine("订阅", back) {
            Action(Icons.Rounded.Add, "添加 RSS 地址", ::openEditor)
            Box {
                Action(Icons.Rounded.MoreHoriz, "管理订阅", { menu = true })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("导入 OPML") }, onClick = {
                        menu = false
                        import.launch(arrayOf("*/*"))
                    })
                    DropdownMenuItem(text = { Text("导出 OPML") }, onClick = {
                        menu = false
                        export.launch("简阅.opml")
                    })
                    DropdownMenuItem(text = { Text("刷新订阅") }, enabled = timeline.refresh != RefreshMode.Manual &&
                        !subscriptions?.enabled.isNullOrEmpty(), onClick = {
                        menu = false
                        vm.refresh()
                    })
                }
            }
        }
        Tabs(listOf("已订阅", "精选", "全部来源"), tab) { tab = it; search = "" }
        if (timeline.refresh == RefreshMode.Manual) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = accent, trackColor = soft)
        }
        Box(Modifier.padding(horizontal = gutter, vertical = 7.dp)) {
            SearchBox(search, { search = it }, "搜索媒体、领域或地址")
        }
        if (visible.isEmpty()) {
            if (sources.isEmpty() && !discover) Empty(Icons.Rounded.RssFeed, "开始订阅", "选择你关心的媒体和作者",
                "浏览精选", { tab = "精选" })
            else Empty(Icons.Rounded.SearchOff, "未找到来源", "可以直接输入 RSS 或 Atom 链接", "手动添加", ::openEditor)
        }
        key(tab, search) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (featured && search.isBlank() && missing.isNotEmpty()) {
                    item {
                        TextButton(onClick = { vm.add(missing) }, modifier = Modifier.padding(start = 7.dp)) {
                            Text("一键补齐默认订阅（${missing.size} 个）", fontSize = 15.sp)
                        }
                    }
                }
                items(visible, key = { it.url }) { source ->
                    val error = timeline.errors[source.url]
                    val choice = featuredByUrl[source.url.sourceKey()]
                    val relay = choice?.publisherHost != null
                    if (featured && search.isBlank() && source == featuredSources.first { !it.includedByDefault }.feed) {
                        Section("更多精选")
                    }
                    Row(Modifier.fillMaxWidth().padding(start = gutter, end = 8.dp).heightIn(min = 76.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        SourceMark(source.name, true)
                        Column(Modifier.weight(1f).padding(start = 14.dp, end = 5.dp, top = 15.dp, bottom = 15.dp)) {
                            Text(source.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val host = source.url.toHttpUrlOrNull()?.host.orEmpty().removePrefix("www.")
                            val subtitle = when {
                                featured && choice != null -> choice.focus + if (relay) " · 第三方 RSS" else ""
                                discover -> host
                                source.url in disabled -> "已暂停"
                                error != null -> error
                                else -> listOf(source.category, if (relay) "第三方 RSS · AnyFeeder" else host)
                                    .distinct().joinToString(" · ")
                            }
                            Text(subtitle, Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 19.sp,
                                color = if (!discover && error != null) accent else muted,
                                maxLines = if (featured) 2 else 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (discover) {
                            val saved = secureFeedUrl(source.url).sourceKey() in existing
                            if (saved) {
                                Text(if (source.url in disabled) "已暂停" else "已订阅",
                                    Modifier.padding(horizontal = 11.dp), fontSize = 13.sp, color = muted)
                            } else {
                                TextButton(onClick = { vm.add(listOf(source.copy(url = secureFeedUrl(source.url)))) },
                                    enabled = secureFeedUrl(source.url).isNotBlank()) { Text("订阅") }
                            }
                        } else {
                            ReaderSwitch(source.name, source.url !in disabled) {
                                vm.perform { vm.settings.enable(source, it) }
                            }
                            Action(Icons.Outlined.DeleteOutline, "取消订阅" + source.name, { remove = source }, muted)
                        }
                    }
                    Rule()
                }
                item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
            }
        }
    }
    remove?.let { source ->
        RemoveSourceDialog(vm, source) { remove = null }
    }
}

@Composable
internal fun RemoveSourceDialog(vm: MainViewModel, source: RssSource, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, containerColor = paper,
        title = { Text("删除订阅源？") },
        text = {
            Text("「${source.name}」的全部新闻将从首页和往期移除。已保存的文章仍可在书架中阅读。",
                Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = {
            TextButton(onClick = {
                close()
                vm.perform("已取消订阅「${source.name}」") { vm.settings.changeSources(remove = setOf(source.url)) }
            }) { Text("删除订阅源", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

private fun subscriptionKeys(sources: List<RssSource>) =
    sources.mapTo(mutableSetOf()) { secureFeedUrl(it.url).sourceKey() }

private fun secureFeedUrl(url: String): String {
    val link = url.webUrl() ?: return ""
    return if (link.isSecureEndpoint()) link else link.replaceFirst("http://", "https://")
}

@Composable
fun AddSource(vm: MainViewModel, back: () -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    val parsed = url.trim().takeIf { it.isSecureEndpoint() }?.toHttpUrlOrNull()
    val subscriptions by vm.subscriptions.collectAsState()
    val existingKeys = remember(subscriptions) { subscriptionKeys(subscriptions?.sources.orEmpty()) }
    val existing = parsed != null && parsed.toString().sourceKey() in existingKeys
    Column(Modifier.fillMaxSize()) {
        TopLine("添加订阅源", back)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(horizontal = gutter, vertical = 10.dp)) {
            EntryField("RSS / Atom 地址", url, { url = it }, "https://")
            when {
                existing -> Text("订阅源已存在", color = accent, fontSize = 13.sp)
                url.isNotBlank() && parsed == null -> Text("请填写 HTTPS 订阅地址", color = accent, fontSize = 13.sp)
            }
            EntryField("来源名称", name, { name = it }, parsed?.host ?: "可选")
            EntryField("分类", category, { category = it }, "其他")
            Spacer(Modifier.height(20.dp))
            SaveButton("添加订阅", enabled = parsed != null && !existing) {
                if (parsed != null) {
                    vm.add(listOf(RssSource(name.trim().ifBlank { parsed.host }, parsed.toString(),
                        category.trim().ifBlank { "其他" })))
                    back()
                }
            }
        }
    }
}
