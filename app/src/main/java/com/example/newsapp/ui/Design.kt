package com.example.newsapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.newsapp.data.NewsItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val day = lightColorScheme(
    primary = Color(0xFF85652C), onPrimary = Color.White,
    secondary = Color(0xFF716044), secondaryContainer = Color(0xFFF1EBDE), onSecondaryContainer = Color(0xFF473819),
    primaryContainer = Color(0xFFF5F0E5), onPrimaryContainer = Color(0xFF745521),
    background = Color.White, surface = Color.White, onSurface = Color(0xFF191919),
    onBackground = Color(0xFF191919), onSurfaceVariant = Color(0xFF767676),
    surfaceVariant = Color(0xFFF5F5F5), surfaceContainer = Color(0xFFF5F5F5),
    outline = Color(0xFFB9BBBD), outlineVariant = Color(0xFFE8E8E8),
    surfaceContainerLow = Color.White, surfaceContainerHigh = Color.White
)

private val night = darkColorScheme(
    primary = Color(0xFFDBC18C), onPrimary = Color(0xFF2F2617),
    secondary = Color(0xFFCEB98D), secondaryContainer = Color(0xFF4D4028), onSecondaryContainer = Color(0xFFF9E7BF),
    primaryContainer = Color(0xFF3E3526), onPrimaryContainer = Color(0xFFE5CE9C),
    background = Color(0xFF141416), surface = Color(0xFF141416), onSurface = Color(0xFFF0F0F1),
    onBackground = Color(0xFFF0F0F1), onSurfaceVariant = Color(0xFFA3A5AB),
    surfaceVariant = Color(0xFF242426), surfaceContainer = Color(0xFF222224),
    outline = Color(0xFF78797F), outlineVariant = Color(0xFF303033),
    surfaceContainerLow = Color(0xFF1C1C1E), surfaceContainerHigh = Color(0xFF29292C)
)

val ink @Composable get() = MaterialTheme.colorScheme.onSurface
val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val accent @Composable get() = MaterialTheme.colorScheme.primary
val gold = Color(0xFFBDA569)
val paper @Composable get() = MaterialTheme.colorScheme.surface
val soft @Composable get() = MaterialTheme.colorScheme.surfaceVariant
val gutter = 18.dp
private val square = CutCornerShape(0.dp)
private val readerShapes = Shapes(extraSmall = square, small = square, medium = square,
    large = square, extraLarge = square)

@Composable
fun ReadingTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) night else day, shapes = readerShapes) {
        ProvideTextStyle(TextStyle(fontSize = 16.sp, lineHeight = 23.sp,
            platformStyle = PlatformTextStyle(includeFontPadding = false)), content)
    }
}

@Composable
fun TopLine(title: String, back: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 13.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 25.sp,
            lineHeight = 34.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
        Spacer(Modifier.width(7.dp))
        CloseButton("关闭$title", back)
    }
}

@Composable
fun CloseButton(label: String, close: () -> Unit, modifier: Modifier = Modifier) {
    Surface(onClick = close, modifier = modifier.size(41.dp), shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 5.dp) {
        Box(contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Close, label, modifier = Modifier.size(23.dp), tint = ink)
        }
    }
}

@Composable
fun Action(icon: ImageVector, label: String, click: () -> Unit, tint: Color = ink) {
    IconButton(onClick = click) { Icon(icon, label, Modifier.size(24.dp), tint) }
}

@Composable
fun Rule(inset: Boolean = true) {
    HorizontalDivider(Modifier.padding(horizontal = if (inset) gutter else 0.dp), thickness = 0.6.dp)
}

@Composable
fun Section(text: String) {
    Row(Modifier.padding(start = gutter, top = 23.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(2.dp).height(13.dp).background(gold))
        Text(text, Modifier.padding(start = 8.dp), color = muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun MenuRow(icon: ImageVector, label: String, hint: String? = null, click: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = click)
        .heightIn(min = 62.dp).padding(horizontal = gutter, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), ink)
        Spacer(Modifier.width(15.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (hint != null) {
                Text(hint, Modifier.weight(1f).padding(start = 8.dp), textAlign = TextAlign.End,
                    color = muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(21.dp), muted)
    }
}

@Composable
fun Tabs(names: List<String>, selected: String, select: (String) -> Unit) {
    val state = rememberScrollState()
    LaunchedEffect(names) { state.scrollTo(0) }
    Row(Modifier.fillMaxWidth().horizontalScroll(state).padding(horizontal = 5.dp)) {
        names.forEach { name ->
            ChoiceLabel(name, selected == name) { select(name) }
        }
    }
    Rule()
}

@Composable
fun ChoiceLabel(name: String, selected: Boolean, modifier: Modifier = Modifier, select: () -> Unit) {
    Box(modifier.selectable(selected, role = Role.Tab, onClick = select)
        .heightIn(min = 48.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
        Text(name, Modifier.padding(bottom = 5.dp), fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) ink else muted)
        if (selected) Spacer(Modifier.align(Alignment.BottomCenter).width(23.dp).height(2.dp).background(gold))
    }
}

@Composable
fun SearchBox(text: String, change: (String) -> Unit, hint: String, focus: Boolean = false) {
    val requester = remember { FocusRequester() }
    var active by remember { mutableStateOf(false) }
    Column {
        BasicTextField(text, change, Modifier.fillMaxWidth().focusRequester(requester)
            .onFocusChanged { active = it.isFocused }, singleLine = true,
            textStyle = LocalTextStyle.current.copy(color = ink, fontSize = 16.sp),
            cursorBrush = SolidColor(accent),
            decorationBox = { field ->
                Row(Modifier.heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(21.dp), muted)
                    Box(Modifier.weight(1f).padding(start = 12.dp)) {
                        if (text.isEmpty()) Text(hint, color = muted, fontSize = 15.sp)
                        field()
                    }
                    if (text.isNotEmpty()) Action(Icons.Rounded.Close, "清空", { change("") })
                }
            })
        HorizontalDivider(thickness = 0.8.dp, color = if (active) gold else MaterialTheme.colorScheme.outlineVariant)
    }
    if (focus) LaunchedEffect(Unit) { requester.requestFocus() }
}

@Composable
fun ReaderSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Box(Modifier.size(48.dp).toggleable(checked, role = Role.Switch, onValueChange = change)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp, 21.dp).background(if (checked) ink else muted.copy(alpha = 0.32f), CircleShape)
            .padding(2.5.dp), contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
            Spacer(Modifier.size(16.dp).background(if (checked) paper else Color.White, CircleShape))
        }
    }
}

@Composable
fun SaveButton(label: String, enabled: Boolean = true, save: () -> Unit) {
    Button(save, enabled = enabled, shape = RectangleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 49.dp),
        colors = ButtonDefaults.buttonColors(containerColor = ink, contentColor = paper)) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Empty(icon: ImageVector, title: String, detail: String, action: String? = null, click: () -> Unit = {}) {
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(34.dp), muted)
        Spacer(Modifier.height(15.dp))
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(detail, fontSize = 14.sp, color = muted, textAlign = TextAlign.Center)
        if (action != null) TextButton(onClick = click) { Text(action) }
    }
}

@Composable
fun SourceMark(name: String, large: Boolean = false, onCover: Boolean = false) {
    val short = when (name) {
        "IT之家" -> "IT"
        "少数派" -> "π"
        "爱范儿" -> "i"
        "机核" -> "G"
        "联合国新闻" -> "UN"
        "中新社·东西问" -> "问"
        "中新财经" -> "财"
        "香港政府新闻网" -> "港"
        "中新网图片" -> "图"
        else -> name.take(1).uppercase()
    }
    val background = if (onCover) Color.White else ink.copy(alpha = if (large) 0.93f else 0.78f)
    val edge = with(LocalDensity.current) {
        if (large) maxOf(42.dp, 26.sp.toDp()) else maxOf(18.dp, 14.sp.toDp())
    }
    Box(Modifier.size(edge).background(background), contentAlignment = Alignment.Center) {
        Text(short, color = if (onCover) Color(0xFF353535) else paper, fontFamily = FontFamily.Serif,
            fontSize = if (large) 21.sp else 10.sp, lineHeight = if (large) 24.sp else 12.sp,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

fun NewsItem.published(now: Long, full: Boolean = false): String {
    if (publishTime <= 0) return ""
    val minutes = (now - publishTime) / 60_000
    val time = Instant.ofEpochMilli(publishTime).atZone(ZoneId.systemDefault())
    if (full) return time.format(DateTimeFormatter.ofPattern("yyyy年M月d日  HH:mm"))
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> minutes.toString() + "分钟前"
        minutes < 1440 -> (minutes / 60).toString() + "小时前"
        time.year == LocalDate.now().year -> time.format(DateTimeFormatter.ofPattern("M月d日"))
        else -> time.format(DateTimeFormatter.ofPattern("yyyy/M/d"))
    }
}
