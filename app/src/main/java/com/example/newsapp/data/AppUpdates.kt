package com.example.newsapp.data

import android.content.Context
import android.content.pm.PackageManager
import com.example.newsapp.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.Request

private const val REPOSITORY = "DeepSpace98/JianYue"
private const val RELEASES = "https://github.com/$REPOSITORY/releases"
internal const val LATEST_RELEASE = "$RELEASES/latest"
private const val LATEST_API = "https://api.github.com/repos/$REPOSITORY/releases/latest"
private val versionPattern = Regex("""\d{1,8}\.\d{1,8}(?:\.\d{1,8})?""")
private val digestPattern = Regex("sha256:[a-f0-9]{64}")

internal data class AppRelease(val version: String, val notes: String, val size: Long, val sha256: String) {
    val apkUrl get() = "$RELEASES/download/v$version/JianYue-$version.apk"
    fun apk(context: Context) = File(context.cacheDir, "updates/JianYue-$version.apk")
}

private fun versionParts(version: String): List<Int> {
    require(versionPattern.matches(version))
    val parts = version.split('.').map { it.toInt() }
    return if (parts.size == 2) parts + 0 else parts
}

internal fun availableUpdate(json: String, installed: String): AppRelease? {
    val release = Json.parseToJsonElement(json).jsonObject
    if (release.getValue("draft").jsonPrimitive.boolean || release.getValue("prerelease").jsonPrimitive.boolean) return null
    val tag = release.getValue("tag_name").jsonPrimitive.content
    require(tag.startsWith('v'))
    val version = tag.drop(1)
    val newest = versionParts(version)
    val current = versionParts(installed)
    val difference = newest.indices.firstOrNull { newest[it] != current[it] } ?: return null
    if (newest[difference] < current[difference]) return null

    val name = "JianYue-$version.apk"
    val asset = release.getValue("assets").jsonArray.filterIsInstance<JsonObject>().single {
        it["name"]?.jsonPrimitive?.content == name && it["state"]?.jsonPrimitive?.content == "uploaded"
    }
    val size = asset.getValue("size").jsonPrimitive.long
    val digest = asset.getValue("digest").jsonPrimitive.content
    require(size in 1L..200L * 1024 * 1024 && digestPattern.matches(digest))
    val notes = release["body"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(600)
    return AppRelease(version, notes, size, digest.removePrefix("sha256:"))
}

private val updateClient = OkHttpClient.Builder()
    .followSslRedirects(false)
    .connectTimeout(6, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .callTimeout(8, TimeUnit.SECONDS)
    .build()

private fun updateCall(url: String) = updateClient.newCall(
    Request.Builder().url(url).header("User-Agent", "JianYue/${BuildConfig.VERSION_NAME} (Android)")
        .header("Cache-Control", "no-cache").build()
)

internal suspend fun checkLatestRelease(): AppRelease? {
    // The companion asset has the same fields as GitHub's API and works on rate-limited networks.
    val json = try {
        updateCall(LATEST_API).readBody(256_000)
    } catch (_: IOException) {
        currentCoroutineContext().ensureActive()
        val fallback = updateCall("$LATEST_RELEASE/download/update.json")
        fallback.timeout().timeout(18, TimeUnit.SECONDS)
        fallback.readBody(16_384)
    }
    return availableUpdate(json, BuildConfig.VERSION_NAME)
}

internal suspend fun copyVerifiedApk(
    input: InputStream, output: OutputStream, release: AppRelease, progress: suspend (Int) -> Unit
) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    var lastPercent = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val length = input.read(buffer)
        if (length == -1) break
        total += length
        if (total > release.size) throw IOException("安装包过大")
        digest.update(buffer, 0, length)
        output.write(buffer, 0, length)
        val percent = (100 * total / release.size).toInt()
        if (percent != lastPercent) {
            progress(percent)
            lastPercent = percent
        }
    }
    val hash = digest.digest().joinToString("") { "%02x".format(it) }
    if (total != release.size || hash != release.sha256) throw IOException("安装包校验失败")
}

@Suppress("DEPRECATION")
private fun verifyPackage(context: Context, file: File, release: AppRelease) {
    val pm = context.packageManager
    val flags = PackageManager.GET_SIGNING_CERTIFICATES
    val installed = pm.getPackageInfo(context.packageName, flags)
    val candidate = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: throw IOException("安装包无效")
    val signers = installed.signingInfo?.apkContentsSigners?.toSet()
    if (candidate.packageName != installed.packageName || candidate.versionName != release.version ||
        candidate.longVersionCode <= installed.longVersionCode || signers.isNullOrEmpty() ||
        candidate.signingInfo?.apkContentsSigners?.toSet() != signers
    ) throw IOException("安装包版本或签名不匹配")
}

internal fun downloadUpdate(context: Context, release: AppRelease) = flow {
    val apk = release.apk(context)
    val directory = requireNotNull(apk.parentFile)
    directory.mkdirs()
    val temporary = File.createTempFile("update-", ".apk", directory)
    try {
        val call = updateCall(release.apkUrl)
        call.timeout().timeout(10, TimeUnit.MINUTES)
        call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            temporary.outputStream().use { output ->
                copyVerifiedApk(response.body!!.byteStream(), output, release) { emit(it) }
            }
        }
        verifyPackage(context, temporary, release)
        currentCoroutineContext().ensureActive()
        if (!temporary.renameTo(apk)) throw IOException("保存安装包失败")
    } finally {
        temporary.delete()
    }
}.flowOn(Dispatchers.IO)
