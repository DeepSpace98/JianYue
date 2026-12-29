package com.example.newsapp.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first

class NewsSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val repository = SettingsRepository(applicationContext)
        val syncService = SyncService()
        val config = repository.syncAccountFlow.first()
        if (!config.autoSync || config.endpointUrl.isBlank() || config.username.isBlank() || config.password.isBlank()) {
            return Result.success()
        }

        return runCatching {
            val remote = syncService.pull(config)
            if (remote.syncedAt > config.lastSyncAt && remote.rssSources.isNotEmpty()) {
                repository.restore(remote)
            } else {
                syncService.push(config, repository.snapshot(config.deviceName.ifBlank { android.os.Build.MODEL ?: "Android" }))
            }

            repository.saveSyncAccount(config.copy(lastSyncAt = System.currentTimeMillis()))
        }.fold(
            onSuccess = { Result.success() },
            onFailure = { Result.retry() }
        )
    }

    companion object {
        fun oneTimeRequest() = OneTimeWorkRequestBuilder<NewsSyncWorker>().build()
    }
}
