package com.example.newsapp.ui.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.newsapp.data.LATEST_RELEASE
import com.example.newsapp.ui.UpdateController
import com.example.newsapp.ui.muted

internal fun openReleasePage(context: Context): Boolean = runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(LATEST_RELEASE)))
}.isSuccess

@Composable
internal fun UpdateDialog(updates: UpdateController) {
    val release = updates.release ?: return
    val context = LocalContext.current
    val percent = updates.progress
    var installError by remember(release) { mutableStateOf<String?>(null) }

    fun install() {
        val file = release.apk(context)
        if (!file.isFile) {
            installError = "安装包已被清理，请重新检查更新。"
            return
        }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
        } catch (_: Exception) {
            installError = "无法打开系统安装器，可从 GitHub 下载安装。"
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
        else installError = "请允许简阅安装应用，再点安装更新。"
    }

    fun requestInstall() {
        installError = null
        if (context.packageManager.canRequestPackageInstalls()) {
            install()
        } else {
            try {
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            } catch (_: Exception) {
                installError = "请在系统设置中允许简阅安装应用。"
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (percent == null) updates.dismiss() },
        title = { Text("发现新版本 ${release.version}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (release.notes.isNotBlank()) {
                    Text(release.notes, fontSize = 15.sp, lineHeight = 23.sp)
                    Spacer(Modifier.height(16.dp))
                }
                when {
                    percent != null -> {
                        Text(if (percent == 100) "正在校验安装包…" else "正在下载 $percent%", color = muted)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
                    }
                    updates.ready -> Text("安装包和签名已验证，请在系统中确认安装。", color = muted)
                    else -> Text("GitHub Releases · %.1f MB".format(release.size / 1_000_000.0), color = muted)
                }
                (updates.failure ?: installError)?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        if (!openReleasePage(context)) installError = "请先安装浏览器"
                    }) { Text("打开 GitHub 发布页") }
                }
            }
        },
        confirmButton = {
            if (percent == null) {
                if (updates.ready) TextButton(onClick = ::requestInstall) { Text("安装更新") }
                else TextButton(onClick = updates::download) { Text(if (updates.failure == null) "下载更新" else "重新下载") }
            }
        },
        dismissButton = {
            TextButton(onClick = updates::dismiss) { Text(if (percent == null) "稍后" else "取消下载") }
        }
    )
}
