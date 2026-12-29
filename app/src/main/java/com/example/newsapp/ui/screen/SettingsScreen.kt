package com.example.newsapp.ui.screen

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.newsapp.BuildConfig
import com.example.newsapp.data.*
import com.example.newsapp.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class Page { Model, Reading, Alerts, Sync, AddSource }

@Composable
fun SettingsScreen(vm: MainViewModel, back: () -> Unit, open: (Page) -> Unit) {
    val config by vm.model.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val library by vm.library.collectAsState()
    Column(Modifier.fillMaxSize()) {
        TopLine("设置", back)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Section("阅读")
            MenuRow(Icons.Outlined.TextFields, "阅读与外观", prefs.themePreset) { open(Page.Reading) }
            Rule()
            MenuRow(Icons.Rounded.AutoAwesome, "AI 模型", if (config.ready) config.modelName.take(16) else "本机提取") { open(Page.Model) }
            Rule()
            MenuRow(Icons.Outlined.Notifications, "关键词提醒") { open(Page.Alerts) }
            Section("数据")
            MenuRow(Icons.Outlined.CloudSync, "多端同步", "WebDAV") { open(Page.Sync) }
            if (library.dismissed.any { today(it.dismissedAt) }) {
                Rule()
                MenuRow(Icons.Outlined.Restore, "恢复今天隐藏的新闻") {
                    vm.perform("已恢复显示") { vm.settings.dismiss(null) }
                }
            }
            Section("简阅 ${BuildConfig.VERSION_NAME}")
            if (vm.updates.supported) {
                val automatic by vm.settings.autoUpdates.collectAsState(initial = true)
                MenuRow(Icons.Outlined.SystemUpdate, "检查更新", if (vm.updates.checking) "检查中…" else null) {
                    vm.updates.check(userRequested = true)
                }
                Rule()
                ToggleRow("自动检查更新", automatic) { enabled ->
                    vm.perform { vm.settings.setAutoUpdates(enabled) }
                }
                Rule()
            }
            val context = LocalContext.current
            MenuRow(Icons.AutoMirrored.Outlined.OpenInNew, "GitHub 发布页") {
                if (!openReleasePage(context)) vm.notify("请先安装浏览器")
            }
            Text("文章和图片归原作者所有。阅读记录保存在本机，可通过 WebDAV 同步。",
                Modifier.padding(horizontal = gutter, vertical = 6.dp), fontSize = 14.sp, lineHeight = 23.sp, color = muted)
        }
    }
}

@Composable
fun ReadingSettings(vm: MainViewModel, back: () -> Unit) {
    val prefs by vm.prefs.collectAsState()
    val timeline by vm.timeline.collectAsState()
    val sample = timeline.items.firstOrNull { it.description.length >= 55 }
    Column {
        TopLine("阅读与外观", back)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Tabs(listOf("跟随系统", "浅色", "深色"), if (prefs.themePreset == "默认") "跟随系统" else prefs.themePreset) {
                vm.savePrefs(prefs.copy(themePreset = it))
            }
            Spacer(Modifier.height(8.dp))
            ToggleRow("新闻封面与缩略图", prefs.showThumbnails) { vm.savePrefs(prefs.copy(showThumbnails = it)) }
            ToggleRow("正文图片", prefs.highQualityImages) { vm.savePrefs(prefs.copy(highQualityImages = it)) }
            Section("正文排版")
            Column(Modifier.padding(horizontal = gutter)) {
                Control("字号", prefs.fontSizePx.toFloat(), 14f..26f, 11) {
                    vm.savePrefs(prefs.copy(fontSizePx = it.toInt()))
                }
                Control("行距", prefs.lineHeight.toFloat(), 1.4f..2.2f, 7) {
                    vm.savePrefs(prefs.copy(lineHeight = it.toDouble()))
                }
                Control("段间距", prefs.paragraphSpacingPx.toFloat(), 8f..28f, 9) {
                    vm.savePrefs(prefs.copy(paragraphSpacingPx = it.toInt()))
                }
                if (sample != null) {
                    Spacer(Modifier.height(14.dp))
                    Rule(false)
                    Text(sample.title, Modifier.padding(top = 22.dp, bottom = prefs.paragraphSpacingPx.dp),
                        fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(sample.description, Modifier.padding(bottom = 24.dp), maxLines = 5,
                        overflow = TextOverflow.Ellipsis, fontSize = prefs.fontSizePx.sp,
                        lineHeight = (prefs.fontSizePx * prefs.lineHeight).sp)
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { change(!value) }.padding(horizontal = gutter, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        ReaderSwitch(label, value, change)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Control(name: String, original: Float, range: ClosedFloatingPointRange<Float>, steps: Int, save: (Float) -> Unit) {
    var value by remember(original) { mutableFloatStateOf(original.coerceIn(range)) }
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(62.dp))
        Slider(value, { value = it }, Modifier.weight(1f), valueRange = range, steps = steps,
            onValueChangeFinished = { save(value) },
            thumb = { Box(Modifier.size(15.dp).background(ink, CircleShape)) },
            track = {
                val progress = (value - range.start) / (range.endInclusive - range.start)
                Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
                    Spacer(Modifier.fillMaxWidth(progress).fillMaxHeight().background(gold))
                }
            })
        Text(if (range.endInclusive < 3) "%.1f".format(value) else value.toInt().toString(),
            Modifier.padding(start = 12.dp).widthIn(min = 28.dp), color = muted, fontSize = 14.sp)
    }
}

@Composable
fun AlertSettings(vm: MainViewModel, back: () -> Unit) {
    val rule by vm.settings.notificationRule.collectAsState(null)
    val initial = rule ?: return
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (!it) vm.notify("系统通知未开启，可在书架查看提醒")
    }
    var include by remember { mutableStateOf(initial.includeKeywords.joinToString("，")) }
    var exclude by remember { mutableStateOf(initial.excludeKeywords.joinToString("，")) }
    var source by remember { mutableStateOf(initial.sourceKeywords.joinToString("，")) }
    var quiet by remember { mutableStateOf(initial.quietStartHour != initial.quietEndHour) }
    fun split(text: String) = text.split(',', '，', '、').map { it.trim() }.filter { it.isNotBlank() }.toSet()
    Column {
        TopLine("关键词提醒", back)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Column(Modifier.padding(gutter)) {
                Text("刷新时匹配新文章的标题和摘要。多个词用逗号分隔，清空关键词即可关闭。", color = muted, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                EntryField("关键词", include, { include = it }, "例如 人工智能，航天")
                EntryField("排除词", exclude, { exclude = it }, "可选")
                EntryField("限定来源", source, { source = it }, "可选")
            }
            ToggleRow("夜间免打扰  23:00 – 08:00", quiet) { quiet = it }
            Box(Modifier.padding(gutter)) {
                SaveButton("保存") {
                    val updated = NotificationRule(split(include), split(exclude), split(source), if (quiet) 23 else 8, 8)
                    vm.perform("提醒设置已保存") { vm.settings.saveRule(updated) }
                    if (updated.includeKeywords.isNotEmpty() && Build.VERSION.SDK_INT >= 33) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else back()
                }
            }
        }
    }
}

@Composable
fun SyncSettings(vm: MainViewModel, back: () -> Unit) {
    val initial by vm.settings.syncAccountFlow.collectAsState(null)
    val stored = initial ?: return
    var url by remember { mutableStateOf(stored.endpointUrl) }
    var user by remember { mutableStateOf(stored.username) }
    var password by remember { mutableStateOf(stored.password) }
    var auto by remember { mutableStateOf(stored.autoSync) }
    var download by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val valid = url.isSecureEndpoint() && user.isNotBlank() && password.isNotBlank()
    val config = stored.copy(endpointUrl = url.trim(), username = user.trim(), password = password, autoSync = auto)
    Column {
        TopLine("多端同步", back)
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Column(Modifier.padding(horizontal = gutter, vertical = 10.dp)) {
                Text("通过支持读写的 WebDAV 文件同步订阅、已读、收藏、稍后读和历史。自动同步会在启动时和每隔约 6 小时执行。", color = muted, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                EntryField("远端 JSON 文件", url, { url = it }, "https://…/news.json")
                EntryField("用户名", user, { user = it })
                EntryField("密码", password, { password = it }, secret = true)
            }
            ToggleRow("自动同步", auto) { auto = it }
            Column(Modifier.padding(gutter)) {
                SaveButton("保存", enabled = !busy && (valid || !auto)) { vm.saveSync(config); back() }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton({ download = false }, enabled = valid && !busy) { Text("上传") }
                    TextButton({ download = true }, enabled = valid && !busy) { Text("下载") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Text(message, color = muted)
            }
        }
    }
    download?.let { pull ->
        AlertDialog(onDismissRequest = { download = null },
            title = { Text(if (pull) "用远端数据替换本机记录？" else "用本机数据替换远端记录？") },
            confirmButton = { TextButton(onClick = {
                download = null
                scope.launch {
                    busy = true
                    message = try {
                        vm.sync(config, pull)
                        "同步完成"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) { errorMessage(e) }
                    finally { busy = false }
                }
            }) { Text("确认") } },
            dismissButton = { TextButton(onClick = { download = null }) { Text("取消") } })
    }
}
