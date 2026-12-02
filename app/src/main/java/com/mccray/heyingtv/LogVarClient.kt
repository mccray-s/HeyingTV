package com.mccray.heyingtv

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.util.concurrent.TimeUnit
import javax.xml.parsers.SAXParserFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToLong

internal data class DanmakuApi(val id: String, val name: String, val url: String) {
    // The URL can contain a deployment token, including in its encoded path.
    override fun toString(): String = "DanmakuApi(id=$id, url=<redacted>)"
}
internal data class DanmakuMatch(val episodeId: String, val animeTitle: String, val episodeTitle: String)
internal data class DanmakuAnime(val id: String, val title: String, val source: String, val type: String, val episodeCount: Int)
internal data class DanmakuEpisode(val id: String, val title: String)
internal enum class DanmakuMode { Scroll, Top, Bottom }
internal data class DanmakuComment(val timeMs: Long, val mode: DanmakuMode, val rgb: Int, val text: String)
internal class DanmakuException(message: String) : IOException(message)

internal fun normalizeDanmakuUrl(raw: String): String? {
    val input = raw.trim()
    if (input.isEmpty() || input.length > 4096 || input.any { it.isISOControl() } || '\\' in input) return null
    val url = input.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    // Do not silently change a token or reverse-proxy prefix by resolving dot segments.
    val path = input.substringAfter("://", "").substringAfter('/', "")
    if (path.split('/').any { it.replace("%2e", ".", ignoreCase = true) in setOf(".", "..") }) return null
    return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build().toString()
}

internal class LogVarClient(client: OkHttpClient = OkHttpClient.Builder().build()) {
    // Never inherit an Emby client. Disable redirects even when a test client enables them.
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS).build()

    suspend fun probe(api: DanmakuApi) {
        // LogVar returns a successful empty animes array before contacting sources for an empty keyword.
        metadata(request(api, "search", "anime").url { addQueryParameter("keyword", "") }).array("animes")
    }

    suspend fun match(api: DanmakuApi, fileName: String): List<DanmakuMatch> {
        requireText(fileName)
        val body = JSONObject().put("fileName", fileName).put("matchMode", "fileNameOnly")
        val result = metadata(request(api, "match").post(body.toString().toRequestBody(jsonType)))
        val matches = result.array("matches")
        if (result.opt("isMatched") !is Boolean) invalidResponse()
        if (!result.getBoolean("isMatched")) return emptyList()
        // Never pick a first candidate or infer confirmation from a nonempty list.
        return matches.objects().map { DanmakuMatch(it.identifier("episodeId"), it.text("animeTitle"), it.text("episodeTitle")) }
    }

    suspend fun search(api: DanmakuApi, keyword: String): List<DanmakuAnime> {
        requireText(keyword)
        return metadata(request(api, "search", "anime").url { addQueryParameter("keyword", keyword) })
            .array("animes").objects().map {
                DanmakuAnime(it.identifier("animeId"), it.text("animeTitle"), it.text("source"),
                    it.text("type"), it.optInt("episodeCount", 0).coerceAtLeast(0))
            }
    }

    suspend fun episodes(api: DanmakuApi, animeId: String): List<DanmakuEpisode> {
        requireText(animeId)
        val bangumi = metadata(request(api, "bangumi", animeId)).optJSONObject("bangumi") ?: invalidResponse()
        return bangumi.array("episodes").objects().map { DanmakuEpisode(it.identifier("episodeId"), it.text("episodeTitle")) }
    }

    suspend fun comments(api: DanmakuApi, episodeId: String): List<DanmakuComment> {
        requireText(episodeId)
        val text = execute(request(api, "comment", episodeId).url { addQueryParameter("format", "json") }.build())
        return withContext(Dispatchers.Default) { parseDanmakuComments(text) }
    }

    suspend fun importComments(context: Context, uri: Uri): List<DanmakuComment> = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") throw DanmakuException("请选择本地弹幕文件")
        val text = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readBounded(stream) { coroutineContext.ensureActive() }
            } ?: throw DanmakuException("无法读取弹幕文件")
        } catch (error: DanmakuException) {
            throw error
        } catch (_: IOException) {
            throw DanmakuException("无法读取弹幕文件")
        } catch (_: SecurityException) {
            throw DanmakuException("没有读取弹幕文件的权限")
        }
        parseDanmakuComments(text)
    }

    private fun request(api: DanmakuApi, vararg segments: String): Request.Builder {
        val base = normalizeDanmakuUrl(api.url)?.toHttpUrlOrNull() ?: throw DanmakuException("弹幕 API 地址无效")
        val builder = base.newBuilder()
        if (!base.encodedPath.trimEnd('/').endsWith("/api/v2")) builder.addPathSegment("api").addPathSegment("v2")
        segments.forEach(builder::addPathSegment)
        return Request.Builder().url(builder.build()).header("Accept", "application/json")
    }

    private suspend fun metadata(builder: Request.Builder): JSONObject {
        val text = execute(builder.build())
        return withContext(Dispatchers.Default) { parseObject(text).also(::checkStatus) }
    }

    private suspend fun execute(request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(DanmakuException("弹幕 API 连接失败，请检查地址或网络"))
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val text = response.use {
                        if (!it.isSuccessful) throw statusError(it.code)
                        val body = it.body ?: invalidResponse()
                        if (body.contentLength() > maxInputBytes) throw DanmakuException("弹幕文件过大（最多 10 MB）")
                        readBounded(body.byteStream()) { if (call.isCanceled()) throw IOException() }
                    }
                    if (continuation.isActive) continuation.resume(text)
                } catch (error: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(
                        if (error is DanmakuException) error else DanmakuException("弹幕 API 读取失败，请稍后重试"))
                }
            }
        })
    }
}

private val jsonType = "application/json; charset=utf-8".toMediaType()
private const val maxInputBytes = 10 * 1024 * 1024
private const val maxComments = 100_000
private fun requireText(value: String) {
    if (value.isBlank() || value.length > 1024 || value.any { it.isISOControl() }) throw DanmakuException("弹幕查询内容无效或过长")
}
private fun invalidResponse(): Nothing = throw DanmakuException("弹幕数据格式无效")
private fun statusError(code: Int) = DanmakuException(when (code) {
    401, 403 -> "弹幕 API 认证失败，请检查地址中的令牌"
    404 -> "弹幕 API 接口或资源不存在"
    429 -> "弹幕 API 请求过于频繁，请稍后重试"
    in 300..399 -> "弹幕 API 返回重定向，请填写最终 API 地址"
    else -> "弹幕 API 请求失败（HTTP $code）"
})
private fun checkStatus(value: JSONObject) {
    val code = value.opt("errorCode")
    if (code != null && code != JSONObject.NULL && (code !is Number || code.toDouble() != 0.0)) {
        if (code is Number) throw statusError(code.toInt()) else invalidResponse()
    }
    if (value.opt("success") != true) throw DanmakuException("弹幕 API 未返回成功结果")
}
private fun parseObject(text: String): JSONObject = try { JSONObject(text) } catch (_: JSONException) { invalidResponse() }
private fun JSONObject.array(key: String): JSONArray = optJSONArray(key) ?: invalidResponse()
private fun JSONObject.text(key: String): String = (opt(key) as? String)?.takeIf { it.length <= 4096 } ?: invalidResponse()
private fun JSONObject.identifier(key: String): String {
    val value = opt(key)
    return when (value) {
        is String -> value.takeIf { it.isNotBlank() && it.length <= 1024 } ?: invalidResponse()
        is Number -> value.toString().takeIf { value.toDouble().isFinite() } ?: invalidResponse()
        else -> invalidResponse()
    }
}
private fun JSONArray.objects(): List<JSONObject> {
    if (length() > maxComments) throw DanmakuException("弹幕数据条目过多")
    return List(length()) { optJSONObject(it) ?: invalidResponse() }
}
private inline fun Request.Builder.url(change: HttpUrl.Builder.() -> Unit): Request.Builder =
    url(build().url.newBuilder().apply(change).build())
private fun readBounded(stream: InputStream, checkCancelled: () -> Unit): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        checkCancelled()
        val count = stream.read(buffer)
        if (count < 0) break
        if (output.size() + count > maxInputBytes) throw DanmakuException("弹幕文件过大（最多 10 MB）")
        output.write(buffer, 0, count)
    }
    return output.toString("UTF-8")
}

/** LogVar JSON p is time,mode,color,source; Bilibili XML p is time,mode,fontSize,color,... . */
internal fun parseDanmakuComments(raw: String): List<DanmakuComment> {
    if (raw.length > maxInputBytes) throw DanmakuException("弹幕文件过大（最多 10 MB）")
    val text = raw.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
    val comments = if (text.startsWith('<')) parseXmlComments(text) else {
        val array = if (text.startsWith('[')) {
            try { JSONArray(text) } catch (_: JSONException) { invalidResponse() }
        } else {
            val root = parseObject(text)
            if (root.has("success") || root.has("errorCode")) {
                if (root.has("success")) checkStatus(root)
                else if (root.optInt("errorCode", -1) != 0) throw DanmakuException("弹幕 API 未返回成功结果")
            }
            root.array("comments")
        }
        if (array.length() > maxComments) throw DanmakuException("弹幕条数过多（最多 10 万条）")
        buildList {
            for (index in 0 until array.length()) {
                val entry = array.optJSONObject(index) ?: continue
                val p = entry.opt("p") as? String ?: continue
                val message = entry.opt("m") as? String ?: continue
                comment(p, message, xml = false)?.let(::add)
            }
        }
    }
    return comments.sortedBy { it.timeMs }
}

private fun comment(p: String, message: String, xml: Boolean): DanmakuComment? {
    if (p.length > 2048 || message.isBlank() || message.length > 1000) return null
    val fields = p.split(',', limit = 9)
    val seconds = fields.getOrNull(0)?.toDoubleOrNull() ?: return null
    if (!seconds.isFinite() || seconds < 0 || seconds > 7 * 24 * 3600) return null
    val mode = when (fields.getOrNull(1)?.toIntOrNull()) {
        1, 2, 3 -> DanmakuMode.Scroll
        4 -> DanmakuMode.Bottom
        5 -> DanmakuMode.Top
        else -> return null // Do not render scripts, positioned comments, or reverse-motion comments as ordinary text.
    }
    val rgb = fields.getOrNull(if (xml) 3 else 2)?.toIntOrNull()?.takeIf { it in 0..0xFFFFFF } ?: return null
    return DanmakuComment((seconds * 1000).roundToLong(), mode, rgb, message)
}

private fun parseXmlComments(text: String): List<DanmakuComment> {
    if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) invalidResponse()
    val result = ArrayList<DanmakuComment>()
    try {
        val factory = SAXParserFactory.newInstance()
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        factory.newSAXParser().parse(InputSource(StringReader(text)), object : DefaultHandler() {
            var rootSeen = false
            var attributes: String? = null
            var content: StringBuilder? = null
            var count = 0
            override fun startElement(uri: String?, localName: String?, qName: String, attrs: Attributes) {
                if (!rootSeen) {
                    if (qName != "i") invalidResponse()
                    rootSeen = true
                }
                if (qName == "d") {
                    if (++count > maxComments) throw DanmakuException("弹幕条数过多（最多 10 万条）")
                    attributes = attrs.getValue("p")
                    content = StringBuilder()
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                content?.let { if (it.length <= 1000) it.append(ch, start, length) }
            }
            override fun endElement(uri: String?, localName: String?, qName: String) {
                if (qName == "d") {
                    attributes?.let { p -> comment(p, content.toString(), xml = true)?.let(result::add) }
                    content = null
                    attributes = null
                }
            }
        })
    } catch (error: DanmakuException) {
        throw error
    } catch (_: Exception) {
        invalidResponse()
    }
    return result
}
