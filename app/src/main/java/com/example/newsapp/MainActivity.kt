package com.example.newsapp

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.newsapp.data.diverseHeadlines
import com.example.newsapp.ui.*
import com.example.newsapp.ui.screen.*

class MainActivity : ComponentActivity() {
    private val vm by viewModels<MainViewModel>()
    private var target by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) target = intent.getStringExtra("target_news_id")
        setContent {
            val prefs by vm.prefs.collectAsState()
            val dark = when (prefs.themePreset) {
                "深色" -> true
                "浅色" -> false
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(style, style)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
            }
            ReadingTheme(dark) {
                ReaderApp(vm, target) { target = null }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.updates.check()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        target = intent.getStringExtra("target_news_id")
    }
}

@Composable
private fun ReaderApp(vm: MainViewModel, target: String?, consumed: () -> Unit) {
    var current by rememberSaveable { mutableStateOf<Destination?>(null) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    var briefing by remember { mutableStateOf<Digest?>(null) }
    var summary by remember { mutableStateOf<Digest?>(null) }
    val article by vm.article.collectAsState()
    val library by vm.library.collectAsState()
    val snack = remember { SnackbarHostState() }
    val dismiss = { page = null }
    val home = { current = null }
    val configureModel = {
        summary = null
        briefing = null
        page = Page.Model
    }

    LaunchedEffect(vm) { vm.notices.collect { snack.showSnackbar(it) } }
    LaunchedEffect(target, library.alerts) {
        val item = library.alerts.firstOrNull { it.item.id == target }?.item
        if (item != null) {
            page = null
            summary = null
            briefing = null
            vm.open(item)
            consumed()
        }
    }
    Surface(Modifier.fillMaxSize(), color = paper) {
        // Avoid system buttons. In gesture mode the feed scrolls behind the handle
        // and each list applies its remaining navigation inset to the last item.
        val frame = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
            .union(WindowInsets.displayCutout)
            .union(WindowInsets.tappableElement.only(WindowInsetsSides.Bottom))
        Box(Modifier.fillMaxSize().windowInsetsPadding(frame).imePadding(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 740.dp).fillMaxSize()) {
                HomeScreen(vm, library, navigate = { current = it }, onBrief = { briefing = Digest(diverseHeadlines(it)) })
                current?.let { destination ->
                    Layer {
                        when (destination) {
                            Destination.Search -> SearchScreen(vm, library, home)
                            Destination.Sources -> SubscriptionsScreen(vm, home) { page = Page.AddSource }
                            Destination.Saved -> LibraryScreen(vm, library, home)
                            Destination.Settings -> SettingsScreen(vm, home) { page = it }
                        }
                    }
                }
                // Keep the generated brief and its scroll position while reading a linked story.
                briefing?.let { selected ->
                    Layer {
                        DigestScreen(vm, selected, dismiss = { briefing = null }, configure = configureModel)
                    }
                }
                article?.let { opened ->
                    key(opened.item.id) {
                        Layer {
                            DetailScreen(vm, opened, library, { summary = Digest(emptyList(), it) },
                                reading = { page = Page.Reading }, configure = { page = Page.Model })
                        }
                    }
                }
                summary?.let { selected ->
                    Layer {
                        DigestScreen(vm, selected, dismiss = { summary = null }, configure = configureModel)
                    }
                }
                when (page) {
                    Page.AddSource -> Layer { AddSource(vm, dismiss) }
                    Page.Reading -> Layer { ReadingSettings(vm, dismiss) }
                    Page.Model -> Layer { ModelSettings(vm, dismiss) }
                    Page.Alerts -> Layer { AlertSettings(vm, dismiss) }
                    Page.Sync -> Layer { SyncSettings(vm, dismiss) }
                    null -> Unit
                }
                BackHandler(enabled = current != null || page != null || article != null || briefing != null || summary != null) {
                    when {
                        page != null -> dismiss()
                        summary != null -> summary = null
                        article != null -> vm.close()
                        briefing != null -> briefing = null
                        else -> home()
                    }
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            UpdateDialog(vm.updates)
        }
    }
}

@Composable
internal fun Layer(content: @Composable () -> Unit) {
    val visible = remember { androidx.compose.animation.core.MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(visibleState = visible, enter = slideInHorizontally(tween(210)) { it / 5 } + fadeIn(tween(175))) {
        Surface(Modifier.fillMaxSize(), color = paper) { content() }
    }
}
