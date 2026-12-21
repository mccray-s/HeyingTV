package com.mccray.heyingtv

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

private const val Repository = "mccray-s/HeyingTV"
private const val MetadataLimit = 1024L * 1024
private const val ApkLimit = 200L * 1024 * 1024
internal const val ReleasesPage = "https://github.com/$Repository/releases/latest"

internal data class ReleaseApk(val version: String, val url: String, val size: Long, val sha256: String)

internal data class ReleaseCheck(val release: ReleaseApk?, val checkedAt: Long)

internal fun isFreshCheck(checkedAt: Long, now: Long) = now - checkedAt in 0 until 24 * 60 * 60 * 1000L

internal suspend fun checkRelease(
    cache: File,
    installed: String,
    abis: List<String>,
    automatic: Boolean,
    now: Long,
    fetch: suspend () -> String,
): ReleaseCheck {
    // 命中缓存不延后下一次联网检查，手动检查始终请求最新发布。
    if (automatic && cache.isFile) {
        val timestamp = cache.lastModified()
        if (isFreshCheck(timestamp, now)) {
            runCatching { parseUpdate(cache.readText(), installed, abis) }
                .onSuccess { return ReleaseCheck(it, timestamp) }
        }
    }
    val json = fetch()
    val result = parseUpdate(json, installed, abis)
    runCatching { cache.writeText(json) }
    return ReleaseCheck(result, now)
}

internal fun parseUpdate(json: String, installed: String, abis: List<String>): ReleaseApk? {
    val release = JSONObject(json)
    require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
    val tag = release.getString("tag_name")
    val version = tag.removePrefix("v")
    fun components(value: String): List<Int> {
        require(Regex("""[0-9]+\.[0-9]+\.[0-9]+""").matches(value))
        return value.split('.').map(String::toInt)
    }
    val remote = components(version)
    val local = components(installed)
    val difference = remote.indices.firstOrNull { remote[it] != local[it] } ?: return null
    if (remote[difference] < local[difference]) return null

    val array = release.getJSONArray("assets")
    val assets = List(array.length()) { array.getJSONObject(it) }
    for (abi in abis) {
        val name = "HeyingTV-$version-$abi.apk"
        val asset = assets.singleOrNull { it.optString("name") == name && it.optString("state") == "uploaded" } ?: continue
        val url = "https://github.com/$Repository/releases/download/$tag/$name"
        require(asset.getString("browser_download_url") == url)
        val size = asset.getLong("size")
        require(size in 1..ApkLimit)
        val digest = asset.getString("digest")
        require(Regex("sha256:[0-9a-f]{64}").matches(digest))
        return ReleaseApk(version, url, size, digest.substringAfter(':'))
    }
    throw IllegalArgumentException("No compatible APK")
}

internal fun allowedReleaseUrl(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.host in setOf(
        "api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com",
    )

internal class GitHubReleases {
    // 独立客户端，不带媒体服务器的请求头。跳转前先检查目标主机。
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private suspend fun <T> get(url: String, timeoutSeconds: Long, read: suspend (Response) -> T): T = coroutineScope {
        var target = url.toHttpUrl()
        repeat(4) {
            require(allowedReleaseUrl(target))
            val request = Request.Builder().url(target).header("User-Agent", "HeyingTV").build()
            val call = client.newCall(request)
            call.timeout().timeout(timeoutSeconds, TimeUnit.SECONDS)
            // 在阻塞读取期间也能响应取消，不能等下一块数据到达。
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { response ->
                    if (response.code == 200) return@coroutineScope read(response)
                    if (!response.isRedirect) throw IOException()
                    target = response.header("Location")?.let(target::resolve) ?: throw IOException()
                }
            } finally {
                watcher.cancel()
            }
        }
        throw IOException()
    }

    suspend fun latest(): String =
        get("https://api.github.com/repos/$Repository/releases/latest", 15) { response ->
            val source = response.body!!.source()
            require(!source.request(MetadataLimit + 1))
            source.readUtf8()
        }

    suspend fun download(apk: ReleaseApk, file: File, progress: suspend (Int) -> Unit) {
        get(apk.url, 300) { response ->
            val body = response.body!!
            require(body.contentLength() == -1L || body.contentLength() == apk.size)
            apk.writeVerified(body.byteStream(), file, progress)
        }
    }
}

internal suspend fun ReleaseApk.writeVerified(input: InputStream, file: File, progress: suspend (Int) -> Unit) {
    file.outputStream().buffered().use { verify(input, it, progress) }
}

// 从系统授权页面返回时进程可能已重建。只复用内容和签名都重新核验过的安装包。
internal suspend fun ReleaseApk.canReuse(file: File, accepts: (File, String) -> Boolean): Boolean {
    if (!file.isFile || file.length() != size) return false
    return try {
        file.inputStream().use { verify(it, null) {} }
        accepts(file, version)
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }
}

private suspend fun ReleaseApk.verify(input: InputStream, output: OutputStream?, progress: suspend (Int) -> Unit) {
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    var percent = 0
    val buffer = ByteArray(64 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= size)
        digest.update(buffer, 0, count)
        output?.write(buffer, 0, count)
        val next = (100 * total / size).toInt()
        if (next != percent) {
            percent = next
            progress(percent)
        }
    }
    require(total == size && digest.digest().toHexString() == sha256)
}
