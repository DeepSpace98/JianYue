package com.example.newsapp.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.newsapp.data.*
import com.example.newsapp.ui.*
import kotlinx.coroutines.*

data class Digest(val news: List<NewsItem>, val article: NewsItem? = null)

@Composable
fun DigestScreen(vm: MainViewModel, digest: Digest, dismiss: () -> Unit, configure: () -> Unit) {
    val config by vm.model.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val library by vm.library.collectAsState()
    val now = rememberNewsTime()
    val context = LocalContext.current
    val story = digest.article
    val sources = digest.news
    var answer by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf<NewsItem?>(null) }
    val short = story != null && story.content.length < 120
    val empty = sources.isEmpty() && story == null
    LaunchedEffect(digest, config, attempt) {
        loading = true
        error = ""
        answer = ""
        try {
            if (!empty) {
                answer = when {
                    !config.ready && story != null -> withContext(Dispatchers.Default) {
                        localHighlights(story).joinToString("\n\n")
                    }
                    !config.ready -> ""
                    story != null -> vm.ai.summary(config, story)
                    else -> vm.ai.briefing(config, sources)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorMessage(e)
        } finally {
            loading = false
        }
    }
    val title = when {
        story == null -> if (config.ready) "AI 简报" else "要闻速览"
        config.ready -> "AI 摘要"
        else -> "原文要点"
    }
    val status = when {
        empty -> "当前列表暂无文章"
        config.ready && story == null -> "${sources.size} 篇报道 · ${config.modelName}"
        config.ready && short -> "基于原文片段 · " + config.modelName
        config.ready -> "由 " + config.modelName + " 生成"
        story == null -> "本机整理 · ${sources.size} 篇报道"
        else -> "本机提取 · " + story.sourceName
    }
    Column(Modifier.fillMaxSize()) {
        TopLine(title, dismiss) {
            if (answer.isNotBlank()) Action(Icons.Rounded.Share, "分享摘要", {
                shareText(context, answer + (story?.let { "\n" + it.link } ?: ""))
            })
            if (config.ready && !empty && !loading) Action(Icons.Rounded.Refresh, "重新生成", { attempt++ })
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = gutter)) {
            val side = minOf(maxWidth / 3, 160.dp)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 20.dp)) {
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 46.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(status, Modifier.weight(1f), color = muted, fontSize = 13.sp)
                        if (!config.ready || error.isNotEmpty()) {
                            Row(Modifier.clickable(onClick = configure).padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(if (config.ready) "检查模型" else "连接 AI 模型", color = accent, fontSize = 14.sp)
                                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(17.dp), accent)
                            }
                        }
                    }
                    Rule(false)
                    Spacer(Modifier.height(21.dp))
                    if (story != null) {
                        Text(story.title, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 31.sp)
                        Spacer(Modifier.height(15.dp))
                    }
                }
                if (loading) item {
                    Row(Modifier.padding(gutter), horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("正在整理要点…", color = muted)
                    }
                }
                if (error.isNotEmpty()) item {
                    Text(error, Modifier.padding(vertical = gutter), color = MaterialTheme.colorScheme.error)
                }
                if (answer.isNotBlank()) item {
                    SelectionContainer {
                        Text(answer, fontSize = prefs.fontSizePx.sp, lineHeight = (prefs.fontSizePx * prefs.lineHeight).sp)
                    }
                }
                if (sources.isNotEmpty() && config.ready) item {
                    Text("相关报道", Modifier.padding(top = 28.dp, bottom = 16.dp), fontWeight = FontWeight.Bold)
                }
                items(sources, key = { it.id }) { news ->
                    StoryRow(news, news.id in library.read, news.id in library.favorites,
                        prefs.showThumbnails, side, now, open = { vm.open(news) }, more = { menu = news })
                    Spacer(Modifier.height(25.dp))
                }
                item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
            }
        }
    }
    StoryActions(vm, menu, library) { menu = null }
}

@Composable
fun EntryField(
    label: String, value: String, change: (String) -> Unit,
    hint: String = "", secret: Boolean = false, modifier: Modifier = Modifier
) {
    var visible by remember { mutableStateOf(false) }
    TextField(value, change, modifier.fillMaxWidth().padding(vertical = 6.dp), label = { Text(label) },
        shape = RectangleShape, colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            unfocusedIndicatorColor = MaterialTheme.colorScheme.outlineVariant,
            focusedIndicatorColor = gold, focusedLabelColor = accent),
        placeholder = { Text(hint, color = muted) }, singleLine = true,
        visualTransformation = if (secret && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (secret) { { TextButton(onClick = { visible = !visible }) { Text(if (visible) "隐藏" else "显示") } } } else null)
}

@Composable
fun ModelSettings(vm: MainViewModel, back: () -> Unit) {
    val config by vm.model.collectAsState()
    var url by rememberSaveable(config.baseUrl) { mutableStateOf(config.baseUrl) }
    var token by remember(config.apiKey) { mutableStateOf(config.apiKey) }
    var model by rememberSaveable(config.modelName) { mutableStateOf(config.modelName) }
    var models by remember(url, token) { mutableStateOf(emptyList<String>()) }
    var menu by remember { mutableStateOf(false) }
    var message by remember(url, token, model) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val edit = config.copy(baseUrl = url.trim(), apiKey = token.trim(), modelName = model.trim())
    fun execute(task: suspend () -> Unit) {
        scope.launch {
            busy = true
            message = ""
            try {
                task()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = errorMessage(e)
            } finally { busy = false }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopLine("AI 模型", back)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = gutter, vertical = 10.dp)) {
            Text("支持 OpenAI 兼容接口。AI 简报、摘要和 AI 翻译会将所选新闻发送给指定模型。密钥加密保存在本机。",
                fontSize = 14.sp, color = muted, lineHeight = 23.sp)
            Spacer(Modifier.height(8.dp))
            Text("正文底部的「翻译」默认使用免费离线英译中。点正文右上角「更多操作」可选 AI 翻译，调用时会请求关闭思考模式。",
                fontSize = 14.sp, color = muted, lineHeight = 23.sp)
            Spacer(Modifier.height(12.dp))
            EntryField("接口地址", url, { url = it }, "https://服务地址/v1")
            EntryField("API Key", token, { token = it }, secret = true)
            EntryField("模型名称", model, { model = it }, "填写或从列表选择")
            val valid = url.isSecureEndpoint() && token.isNotBlank()
            val clear = url.isBlank() && token.isBlank() && model.isBlank()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    TextButton(enabled = valid && !busy, onClick = {
                        execute {
                            models = vm.ai.models(edit)
                            if (models.isEmpty()) message = "未找到模型，可手动填写" else menu = true
                        }
                    }) { Text("获取模型") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.heightIn(max = 280.dp)) {
                        models.forEach { name ->
                            DropdownMenuItem(text = { Text(name) }, onClick = { model = name; menu = false })
                        }
                    }
                }
                TextButton(enabled = edit.ready && valid && !busy, onClick = {
                    execute { vm.ai.test(edit); message = "连接成功" }
                }) { Text("测试连接") }
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            if (url.isNotBlank() && !url.isSecureEndpoint()) Text("请输入有效的 HTTPS 地址", color = accent)
            if (message.isNotBlank()) Text(message, color = muted, fontSize = 14.sp)
            Spacer(Modifier.height(15.dp))
            SaveButton("保存配置", enabled = !busy && (clear || (valid && edit.ready))) {
                execute {
                    vm.settings.saveAiConfig(edit)
                    vm.notify(if (clear) "已切换到本机提取" else "模型配置已保存")
                    back()
                }
            }
            if (config.ready) TextButton(onClick = { url = ""; token = ""; model = "" }) { Text("清空配置") }
        }
    }
}
