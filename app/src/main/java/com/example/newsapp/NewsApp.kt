package com.example.newsapp

import android.app.Application
import com.example.newsapp.data.CrashReporter
import com.example.newsapp.data.SettingsRepository
import com.example.newsapp.data.SyncScheduler
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class NewsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        CoroutineScope(Dispatchers.IO).launch {
            File(cacheDir, "updates/JianYue-${BuildConfig.VERSION_NAME}.apk").delete()
            val repo = SettingsRepository(this@NewsApp)
            val config = repo.syncAccountFlow.first()
            SyncScheduler.schedule(this@NewsApp, config.autoSync)
            if (config.autoSync) {
                SyncScheduler.syncNow(this@NewsApp)
            }
        }
    }
}
