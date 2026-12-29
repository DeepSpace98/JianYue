package com.example.newsapp.ui.screen

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.newsapp.data.ArticleVideo
import com.example.newsapp.ui.CloseButton
import com.example.newsapp.ui.gold

@Composable
internal fun VideoCover(video: ArticleVideo, poster: String?, play: () -> Unit) {
    val label = if (video.embedded) "在来源网站播放" else "播放视频"
    Box(Modifier.fillMaxWidth().padding(bottom = 17.dp).aspectRatio(16f / 9)
        .background(Color(0xFF202023)).clickable(role = Role.Button, onClickLabel = label, onClick = play)) {
        if (poster != null) {
            AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.22f)))
        }
        Icon(Icons.Rounded.PlayArrow, label, Modifier.align(Alignment.Center).size(55.dp)
            .background(Color.Black.copy(alpha = 0.64f), CircleShape).padding(10.dp), Color.White)
        if (video.embedded) {
            Text(label, Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = 0.65f))
                .padding(horizontal = 12.dp, vertical = 6.dp), color = Color.White, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun MediaDialog(close: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        val view = LocalView.current
        val window = (view.parent as DialogWindowProvider).window
        LaunchedEffect(window) {
            // Some floating windows are measured at display height but laid out between system bars.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.attributes = window.attributes.apply { setFitInsetsTypes(0) }
            }
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) { content() }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoPlayer(video: ArticleVideo, close: () -> Unit, original: () -> Unit) {
    MediaDialog(close) {
        val context = LocalContext.current
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        var failed by remember { mutableStateOf(false) }
        var position by rememberSaveable(video.url) { mutableLongStateOf(0) }
        val player = remember(video) {
            val item = MediaItem.Builder().setUri(video.url)
            if (video.mimeType?.contains("mpegurl", true) == true) item.setMimeType(MimeTypes.APPLICATION_M3U8)
            ExoPlayer.Builder(context).build().apply {
                setAudioAttributes(AudioAttributes.DEFAULT, true)
                setHandleAudioBecomingNoisy(true)
                setMediaItem(item.build(), position)
            }
        }
        DisposableEffect(player, lifecycle) {
            val listener = object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { failed = true }
            }
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) {
                    player.pause()
                    position = player.currentPosition
                }
            }
            lifecycle.addObserver(observer)
            player.addListener(listener)
            player.prepare()
            player.play()
            onDispose {
                lifecycle.removeObserver(observer)
                player.removeListener(listener)
                player.release()
            }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (failed) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("视频暂时无法播放", color = Color.White)
                    Row {
                        TextButton(onClick = { failed = false; player.prepare(); player.play() }) {
                            Text("重试", color = gold)
                        }
                        TextButton(onClick = { close(); original() }) { Text("查看原文", color = gold) }
                    }
                }
            } else {
                AndroidView(
                    factory = { viewContext ->
                        PlayerView(viewContext).apply {
                            this.player = player
                            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                            setShowNextButton(false)
                            setShowPreviousButton(false)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.player = null }
                )
            }
            CloseButton("关闭视频", close, Modifier.align(Alignment.TopEnd).padding(16.dp))
        }
    }
}
