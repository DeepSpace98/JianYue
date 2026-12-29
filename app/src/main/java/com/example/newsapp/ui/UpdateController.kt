package com.example.newsapp.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.newsapp.BuildConfig
import com.example.newsapp.data.AppRelease
import com.example.newsapp.data.SettingsRepository
import com.example.newsapp.data.checkLatestRelease
import com.example.newsapp.data.downloadUpdate
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal class UpdateController(
    private val app: Application,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit
) {
    val supported = BuildConfig.APPLICATION_ID == "com.example.newsapp.v2"
    var checking by mutableStateOf(false)
        private set
    var release by mutableStateOf<AppRelease?>(null)
        private set
    var progress by mutableStateOf<Int?>(null)
        private set
    var ready by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    private var manual = false
    private var downloadJob: Job? = null

    fun check(userRequested: Boolean = false) {
        if (!supported || release != null) return
        // A tap during an automatic check should get the result of the same request.
        if (userRequested) manual = true
        if (checking) return
        checking = true
        scope.launch {
            try {
                if (!settings.updateCheckDue() && !manual) return@launch
                val latest = checkLatestRelease()
                settings.scheduleUpdateCheck(success = true)
                if (manual || settings.autoUpdates.first()) release = latest
                if (manual && latest == null) notify("已是最新版本")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                try {
                    settings.scheduleUpdateCheck(success = false)
                } catch (_: IOException) {
                    // A storage failure must not keep the check in progress.
                }
                if (manual) notify("检查更新失败，请重试或打开 GitHub 发布页")
            } finally {
                manual = false
                checking = false
            }
        }
    }

    fun download() {
        val update = release ?: return
        if (progress != null || ready) return
        failure = null
        progress = 0
        downloadJob = scope.launch {
            try {
                downloadUpdate(app, update).collect { progress = it }
                ready = true
                progress = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                progress = null
                failure = when (e.message) {
                    "安装包校验失败", "安装包版本或签名不匹配", "安装包无效" -> e.message
                    else -> "下载失败，请重试或从 GitHub 下载。"
                }
            }
        }
    }

    fun dismiss() {
        downloadJob?.cancel()
        downloadJob = null
        progress = null
        ready = false
        failure = null
        release = null
    }
}
