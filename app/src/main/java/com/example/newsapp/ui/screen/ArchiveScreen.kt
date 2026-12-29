package com.example.newsapp.ui.screen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.newsapp.data.NewsItem
import com.example.newsapp.data.leadStories
import com.example.newsapp.ui.*
import java.time.LocalDate
import java.time.YearMonth

private val months = listOf("一月", "二月", "三月", "四月", "五月", "六月",
    "七月", "八月", "九月", "十月", "十一月", "十二月")

@Composable
fun DateStamp(date: LocalDate, color: Color, expandable: Boolean = false) {
    val week = "一二三四五六日"[date.dayOfWeek.value - 1]
    Column(horizontalAlignment = Alignment.End) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.End) {
                Text(date.dayOfMonth.toString().padStart(2, '0'), color = color,
                    fontSize = 23.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                Text(months[date.monthValue - 1], fontSize = 12.5.sp, lineHeight = 17.sp, color = color,
                    fontWeight = FontWeight.Bold)
            }
            VerticalDivider(Modifier.padding(horizontal = 5.dp, vertical = 2.dp), thickness = 0.7.dp, color = color)
            Text("星\n期\n$week", color = color, fontSize = 11.sp, lineHeight = 13.sp,
                fontWeight = FontWeight.Bold)
        }
        if (expandable) {
            Canvas(Modifier.padding(top = 3.dp).size(11.dp, 6.dp)) {
                drawPath(Path().apply {
                    lineTo(size.width, 0f)
                    lineTo(size.width / 2f, size.height)
                    close()
                }, gold)
            }
        }
    }
}

@Composable
fun ArchiveScreen(
    editions: Map<LocalDate, List<NewsItem>>, current: LocalDate,
    today: LocalDate, images: Boolean, choose: (LocalDate) -> Unit, close: () -> Unit
) {
    Box(Modifier.fillMaxSize().background(paper)) {
        if (editions.isEmpty()) {
            Empty(Icons.Rounded.CalendarMonth, "暂无往期", "有发布日期的新闻会按天收录到这里")
        } else {
            val calendar = remember(editions) { editions.keys.groupBy { YearMonth.from(it) } }
            val years = remember(calendar) { calendar.keys.groupBy { it.year } }
            var selected by rememberSaveable { mutableStateOf(YearMonth.from(current)) }
            val month = selected.takeIf { calendar.containsKey(it) } ?: calendar.keys.first()
            Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.widthIn(min = 50.dp).fillMaxWidth(0.14f)) {
                    years.forEach { (year, available) ->
                        item(year) {
                            CalendarIndex(year.toString(), month.year == year) { selected = available.first() }
                        }
                        if (month.year == year) {
                            available.forEach { value ->
                                item(value.toString()) {
                                    CalendarIndex(months[value.monthValue - 1], month == value) { selected = value }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
                }
                key(month) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2), modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(start = 7.dp, end = 7.dp, top = 9.dp, bottom = 72.dp),
                        horizontalArrangement = Arrangement.spacedBy(13.dp),
                        verticalArrangement = Arrangement.spacedBy(13.dp)
                    ) {
                        items(calendar.getValue(month), key = { it.toEpochDay() }) { day ->
                            val stories = editions.getValue(day)
                            Box(Modifier.fillMaxWidth().aspectRatio(0.8f)
                                .clickable(role = Role.Button, onClickLabel = "查看当天新闻") { choose(day) }
                                .semantics { contentDescription = "${day.year}年${day.monthValue}月${day.dayOfMonth}日，${stories.size}篇" }) {
                                if (day == today) {
                                    EditionJacket(true)
                                } else {
                                    ArchivePhoto(stories, images)
                                }
                                Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 10.dp)) {
                                    DateStamp(day, Color.White.copy(alpha = 0.95f))
                                }
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                        }
                    }
                }
            }
        }
        CloseButton("关闭往期", close, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
            .padding(bottom = 18.dp).size(48.dp))
    }
}

@Composable
private fun CalendarIndex(label: String, selected: Boolean, select: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Tab, onClick = select),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) ink else muted.copy(alpha = 0.69f),
            fontWeight = FontWeight.Bold, fontFamily = if (label.endsWith("月")) FontFamily.Default else FontFamily.Serif,
            fontSize = 14.sp)
        HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 0.8.dp)
    }
}

@Composable
private fun ArchivePhoto(stories: List<NewsItem>, images: Boolean) {
    val urls = remember(stories, images) {
        if (images) leadStories(stories).mapNotNull { it.imageUrl } else emptyList()
    }
    var attempt by remember(urls) { mutableIntStateOf(0) }
    val url = urls.getOrNull(attempt)
    EditionJacket(false)
    if (url != null) {
        AsyncImage(url, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            onError = { attempt++ })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.48f), 0.56f to Color.Transparent)))
    }
}

@Composable
fun EditionJacket(today: Boolean) {
    val gold = Color(0xFFD0B386)
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF20202D), Color(0xFF352B30))))) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            val w = size.width
            val h = size.height
            // Nested open pages, with the spine aligned to the centre of the cover.
            repeat(12) { i ->
                val x = (i - 1) * w * 0.043f
                val y = i * h * 0.04f
                val path = Path().apply {
                    moveTo(x, h * 0.87f)
                    lineTo(x, y + h * 0.2f)
                    cubicTo(x, y, w * 0.32f, y, w * 0.5f, y + h * 0.085f)
                    cubicTo(w * 0.68f, y, w - x, y, w - x, y + h * 0.2f)
                    lineTo(w - x, h * 0.87f)
                }
                drawPath(path, gold.copy(alpha = 0.13f), style = Stroke(0.65.dp.toPx()))
            }
        }
        if (today) {
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.21f)
                .background(Color(0xFF36323C)), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text("今日可期", fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold,
                    color = gold, letterSpacing = 1.sp, fontFamily = FontFamily.Serif)
                Text("TODAY", fontSize = 7.sp, lineHeight = 11.sp, fontFamily = FontFamily.Serif,
                    color = gold, fontWeight = FontWeight.Bold)
            }
        }
    }
}
