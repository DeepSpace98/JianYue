package com.example.newsapp.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Duration

class SyncService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(Duration.ofSeconds(8))
        .readTimeout(Duration.ofSeconds(10))
        .callTimeout(Duration.ofSeconds(16))
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun validate(config: SyncAccountConfig): SyncValidationResult = withContext(Dispatchers.IO) {
        if (config.endpointUrl.isBlank()) {
            return@withContext SyncValidationResult(false, "请先填写同步地址。")
        }
        if (config.username.isBlank()) {
            return@withContext SyncValidationResult(false, "请先填写同步账号。")
        }
        if (config.password.isBlank()) {
            return@withContext SyncValidationResult(false, "请先填写同步密码。")
        }

        runCatching {
            val request = Request.Builder()
                .url(config.endpointUrl.trim())
                .addHeader("Authorization", credentials(config))
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                when {
                    response.isSuccessful -> SyncValidationResult(true, "同步中心连接成功。")
                    response.code == 404 -> SyncValidationResult(true, "连接成功，远端还没有同步文件，首次上传后即可使用。")
                    response.code == 401 || response.code == 403 -> SyncValidationResult(false, "同步账号或密码无效（HTTP ${response.code}）。")
                    else -> SyncValidationResult(false, "同步地址响应异常（HTTP ${response.code}）。")
                }
            }
        }.getOrElse { error ->
            SyncValidationResult(false, normalizeError(error))
        }
    }

    suspend fun push(config: SyncAccountConfig, snapshot: SyncSnapshot) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(config.endpointUrl.trim())
            .addHeader("Authorization", credentials(config))
            .addHeader("Content-Type", "application/json")
            .put(json.encodeToString(snapshot).toRequestBody("application/json".toMediaType()))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("同步上传失败（HTTP ${response.code}）")
            }
        }
    }

    suspend fun pull(config: SyncAccountConfig): SyncSnapshot = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(config.endpointUrl.trim())
            .addHeader("Authorization", credentials(config))
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> {
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) SyncSnapshot() else json.decodeFromString<SyncSnapshot>(body)
                }
                response.code == 404 -> SyncSnapshot()
                response.code == 401 || response.code == 403 -> throw IOException("同步拉取失败：账号或密码无效（HTTP ${response.code}）")
                else -> throw IOException("同步拉取失败（HTTP ${response.code}）")
            }
        }
    }

    private fun credentials(config: SyncAccountConfig): String {
        return Credentials.basic(config.username.trim(), config.password)
    }

    private fun normalizeError(error: Throwable): String {
        val message = error.message.orEmpty().lowercase()
        return when {
            error is IOException || "timeout" in message || "connect" in message || "network" in message || "host" in message ->
                "同步连接失败，请检查地址、网络或远端服务。"
            else -> error.message ?: "同步连接失败。"
        }
    }
}

data class SyncValidationResult(
    val success: Boolean,
    val message: String
)
