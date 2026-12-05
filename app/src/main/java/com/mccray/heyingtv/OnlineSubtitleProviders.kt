package com.mccray.heyingtv

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class OnlineSubtitleQuery(
    val title: String,
    val year: Int? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val imdbId: String? = null,
)

internal data class OnlineSubtitleCandidate(
    val id: String,
    val label: String,
    val detail: String? = null,
    val language: String? = null,
    val reference: OnlineSubtitleReference,
)

internal data class OnlineSubtitleFile(val bytes: ByteArray, val extension: String)

internal enum class OnlineSubtitleProvider { Assrt, OpenSubtitles }
internal data class OnlineSubtitleReference(
    val provider: OnlineSubtitleProvider,
    val remoteId: Long,
    val query: OnlineSubtitleQuery,
    val exact: Boolean,
)

/** Credentials belong exclusively to fixed API requests, never to subtitle file requests. */
internal class OnlineSubtitleProviders(
    assrtToken: String,
    openSubtitlesKey: String,
    client: OkHttpClient = OkHttpClient(),
    private val assrtBase: HttpUrl = "https://api.assrt.net/v1/".toHttpUrl(),
    private val openSubtitlesBase: HttpUrl = "https://api.opensubtitles.com/api/v1/".toHttpUrl(),
) {
    private val assrtToken = credential(assrtToken)
    private val openSubtitlesKey = credential(openSubtitlesKey)
    private val allowLoopbackHttp = !assrtBase.isHttps || !openSubtitlesBase.isHttps
    val configured: Boolean get() = assrtToken.isNotEmpty() || openSubtitlesKey.isNotEmpty()
    private val http = client.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
    }.eventListener(EventListener.NONE).cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE).cache(null)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
    // A separate client makes it impossible for API authentication to follow a temporary link.
    private val files = http.newBuilder().build()
    private data class Member(val name: String, val url: String)

    init {
        listOf(assrtBase, openSubtitlesBase).forEach {
            require(safeUrl(it) && it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        }
    }

    suspend fun search(query: OnlineSubtitleQuery): List<OnlineSubtitleCandidate> = withContext(Dispatchers.IO) {
        if (!configured) return@withContext emptyList()
        if (query.title.isBlank() || (query.season == null) != (query.episode == null) ||
            (query.season != null && query.season < 0) || (query.episode != null && query.episode < 1)) {
            throw IOException("字幕搜索信息不完整")
        }
        val assrt = if (assrtToken.isBlank()) null else async { searchOrNull { searchAssrt(query) } }
        val openSubtitles = if (openSubtitlesKey.isBlank()) null else async { searchOrNull { searchOpenSubtitles(query) } }
        val a = assrt?.await()
        val b = openSubtitles?.await()
        val results = a.orEmpty() + b.orEmpty()
        if (results.isEmpty() && (assrt != null && a == null || openSubtitles != null && b == null)) {
            throw IOException("在线字幕搜索暂时不可用，请稍后重试")
        }
        results.distinctBy { it.id }.sortedBy { if (it.language?.startsWith("zh") == true) 0 else 1 }
    }

    private suspend fun searchOrNull(search: suspend () -> List<OnlineSubtitleCandidate>) =
        try { search() } catch (_: IOException) { null }

    suspend fun download(candidate: OnlineSubtitleCandidate): OnlineSubtitleFile = withContext(Dispatchers.IO) {
        val ref = candidate.reference
        try {
            when (ref.provider) {
                OnlineSubtitleProvider.Assrt -> downloadAssrt(ref, candidate.language == "zh-Hant")
                OnlineSubtitleProvider.OpenSubtitles -> downloadOpenSubtitles(ref)
            }
        } catch (_: JSONException) {
            throw IOException("字幕下载响应无效")
        }
    }

    private suspend fun searchAssrt(query: OnlineSubtitleQuery): List<OnlineSubtitleCandidate> {
        val term = buildString {
            append(query.title.trim())
            if (query.episode != null) append(" S%02dE%02d".format(Locale.ROOT, query.season, query.episode))
            else query.year?.let { append(" $it") }
        }
        val url = assrtBase.newBuilder().addPathSegments("sub/search")
            .addQueryParameter("q", term).addQueryParameter("filelist", "1").build()
        val sub = assrtJson(url).optJSONObject("sub") ?: invalid()
        val data = when (val results = sub.opt("subs")) {
            is JSONArray -> results
            // Assrt sends a successful empty PHP object when it finds no matches.
            is JSONObject -> if (results.length() == 0) return emptyList() else invalid()
            else -> invalid()
        }
        return objects(data).mapNotNull { item ->
            val id = item.optLong("id", 0).takeIf { it > 0 } ?: return@mapNotNull null
            val name = item.optString("videoname").ifBlank { item.optString("native_name") }
            val episodeMatch = episodeMatch(name, query)
            if (episodeMatch == false) return@mapNotNull null
            val languageInfo = item.optJSONObject("lang")
            val languages = languageInfo?.optJSONObject("langlist")
            val desc = languageInfo?.optString("desc").orEmpty()
            val language = when {
                languages?.optBoolean("langcht") == true || desc.contains("繁") -> "zh-Hant"
                languages?.optBoolean("langchs") == true || desc.contains("简") -> "zh-Hans"
                languages?.optBoolean("langdou") == true || desc.contains("中") || desc.contains("双语") -> "zh"
                languages?.optBoolean("langeng") == true || desc.contains("英") -> "en"
                else -> null
            }
            candidate(OnlineSubtitleProvider.Assrt, id, query, episodeMatch == true, name,
                listOf(desc, item.optString("subtype")).filter { it.isNotBlank() }.joinToString(" · "), language)
        }
    }

    private suspend fun searchOpenSubtitles(query: OnlineSubtitleQuery): List<OnlineSubtitleCandidate> {
        val params = sortedMapOf("languages" to "en,ze,zh-ca,zh-cn,zh-tw")
        val imdb = query.imdbId?.removePrefix("tt")?.toLongOrNull()?.takeIf { it > 0 }
        if (imdb != null) params["imdb_id"] = imdb.toString() else {
            params["query"] = query.title.trim().lowercase(Locale.ROOT)
            query.year?.let { params["year"] = it.toString() }
        }
        if (imdb == null) {
            query.season?.let { params["season_number"] = it.toString() }
            query.episode?.let { params["episode_number"] = it.toString() }
        }
        val encoded = params.entries.joinToString("&") { (key, value) ->
            "$key=${URLEncoder.encode(value.lowercase(Locale.ROOT), "UTF-8")}" }
        val url = openSubtitlesBase.newBuilder().addPathSegment("subtitles").encodedQuery(encoded).build()
        val data = osJson(Request.Builder().url(url)).optJSONArray("data") ?: invalid()
        return objects(data).flatMap { item ->
            val attrs = item.optJSONObject("attributes") ?: return@flatMap emptyList()
            val feature = attrs.optJSONObject("feature_details")
            val name = attrs.optString("release").ifBlank { feature?.optString("title").orEmpty() }
            val explicitCoordinates = feature != null && feature.has("season_number") && feature.has("episode_number")
            val exact = query.episode == null || if (explicitCoordinates) {
                feature!!.optInt("season_number", -1) == query.season && feature.optInt("episode_number", -1) == query.episode
            } else episodeMatch(name, query) == true || (imdb != null && feature?.optLong("imdb_id") == imdb)
            if (!exact || episodeMatch(name, query) == false) return@flatMap emptyList()
            val language = when (attrs.optString("language")) {
                "zh-cn" -> "zh-Hans"
                "zh-tw" -> "zh-Hant"
                "ze" -> "zh"
                "zh-ca" -> "zh-HK"
                "en" -> "en"
                else -> return@flatMap emptyList()
            }
            val members = objects(attrs.optJSONArray("files") ?: JSONArray())
            members.mapNotNull { file ->
                val fileId = file.optLong("file_id", 0).takeIf { it > 0 } ?: return@mapNotNull null
                val filename = file.optString("file_name")
                val match = episodeMatch(filename, query)
                if (match == false || (query.episode != null && members.size > 1 && match != true)) return@mapNotNull null
                candidate(OnlineSubtitleProvider.OpenSubtitles, fileId, query, true, name.ifBlank { filename },
                    listOf(languageLabel(language), filename).filter { it.isNotBlank() }.joinToString(" · "), language)
            }
        }
    }

    private fun candidate(provider: OnlineSubtitleProvider, remoteId: Long, query: OnlineSubtitleQuery, exact: Boolean,
        name: String, detail: String, language: String?): OnlineSubtitleCandidate {
        val prefix = if (provider == OnlineSubtitleProvider.Assrt) "assrt" else "os"
        val id = "$prefix:$remoteId" + if (query.episode != null) ":${query.season}:${query.episode}" else ""
        return OnlineSubtitleCandidate(id, clean(name).ifBlank { "字幕文件" }, clean(detail).ifBlank { null },
            language, OnlineSubtitleReference(provider, remoteId, query, exact))
    }

    private suspend fun downloadAssrt(ref: OnlineSubtitleReference, traditional: Boolean): OnlineSubtitleFile {
        val url = assrtBase.newBuilder().addPathSegments("sub/detail").addQueryParameter("id", ref.remoteId.toString()).build()
        val item = objects(assrtJson(url).optJSONObject("sub")?.optJSONArray("subs") ?: invalid())
            .firstOrNull { it.optLong("id") == ref.remoteId } ?: invalid()
        val members = objects(item.optJSONArray("filelist") ?: JSONArray()).map {
            Member(it.optString("f"), it.optString("url")) }
            .filter { extension(it.name) in formats && it.url.isNotBlank() }
        val chosen = choose(members, ref)
        if (chosen != null) return normalize(fetchFile(chosen.url), extension(chosen.name), traditional)
        val name = item.optString("filename")
        val ext = extension(name)
        val match = episodeMatch(name, ref.query)
        if (ext in formats && (ref.query.episode == null || match == true || (ref.exact && match != false))) {
            return normalize(fetchFile(item.optString("url")), ext, traditional)
        }
        if (ext == "zip") {
            val bytes = fetchFile(item.optString("url"))
            return unzip(bytes, ref, traditional)
        }
        throw IOException("未找到匹配本集的可用文本字幕")
    }

    private suspend fun downloadOpenSubtitles(ref: OnlineSubtitleReference): OnlineSubtitleFile {
        val body = JSONObject().put("file_id", ref.remoteId).put("sub_format", "srt")
        val json = osJson(Request.Builder().url(openSubtitlesBase.newBuilder().addPathSegment("download").build())
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())))
        return normalize(fetchFile(json.optString("link")), "srt")
    }

    private suspend fun assrtJson(url: HttpUrl): JSONObject {
        val json = json(Request.Builder().url(url).header("Authorization", "Bearer $assrtToken"))
        if (json.optInt("status", -1) != 0) throw IOException("在线字幕服务暂时不可用")
        return json
    }

    private suspend fun osJson(builder: Request.Builder): JSONObject = json(builder.header("Api-Key", openSubtitlesKey))

    private suspend fun json(builder: Request.Builder): JSONObject = try {
        JSONObject(String(fetch(http, builder.header("Accept", "application/json").header("User-Agent", userAgent).build(), 1024 * 1024), Charsets.UTF_8))
    } catch (_: JSONException) { invalid() }

    private suspend fun fetchFile(raw: String): ByteArray {
        var url = fileUrl(raw)
            ?: throw IOException("字幕下载地址无效")
        // Explicit unauthenticated redirects enforce HTTPS on every hop, not only the initial URL.
        repeat(5) {
            val result = fetchResponse(files, Request.Builder().url(url).header("User-Agent", userAgent).build(), maxDownload)
            if (result.redirect == null) return result.bytes
            url = url.resolve(result.redirect)?.let { fileUrl(it.toString()) }
                ?: throw IOException("字幕下载地址无效")
        }
        throw IOException("字幕下载重定向过多")
    }

    private fun fileUrl(raw: String): HttpUrl? {
        var url = raw.toHttpUrlOrNull() ?: return null
        // Older Assrt responses advertise HTTP links; use the file service over HTTPS only.
        if (!url.isHttps && url.host.endsWith(".assrt.net")) {
            url = ("https://" + raw.substringAfter("://")).toHttpUrlOrNull() ?: return null
        }
        return url.takeIf { safeUrl(it) && it.username.isEmpty() && it.password.isEmpty() }
    }

    private data class Payload(val bytes: ByteArray, val redirect: String? = null)
    private suspend fun fetch(client: OkHttpClient, request: Request, limit: Int): ByteArray =
        fetchResponse(client, request, limit, false).bytes

    private suspend fun fetchResponse(client: OkHttpClient, request: Request, limit: Int, redirects: Boolean = true): Payload =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(IOException("在线字幕网络请求失败"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val payload = response.use {
                            if (redirects && it.code in redirectCodes) {
                                return@use Payload(ByteArray(0), it.header("Location") ?: throw IOException("字幕下载响应无效"))
                            }
                            if (!it.isSuccessful) throw IOException(if (it.code == 429) "字幕服务请求过于频繁，请稍后重试" else "在线字幕请求失败（${it.code}）")
                            val body = it.body ?: throw IOException("字幕响应为空")
                            if (body.contentLength() > limit) throw IOException("字幕文件过大")
                            val input = body.source()
                            if (input.request(limit.toLong() + 1)) throw IOException("字幕文件过大")
                            Payload(input.readByteArray())
                        }
                        continuation.resume(payload)
                    } catch (_: Exception) {
                        // Never retain network/JSON exception causes: they may contain signed URLs or keys.
                        continuation.resumeWithException(IOException("字幕响应无效或文件过大"))
                    }
                }
            })
        }

    private fun choose(members: List<Member>, ref: OnlineSubtitleReference): Member? {
        val matching = if (ref.query.episode == null) members else members.filter { episodeMatch(it.name, ref.query) == true }
        if (matching.isNotEmpty()) return matching.sortedBy { if (Regex("(?i)(chs|zh|简|中)").containsMatchIn(it.name)) 0 else 1 }.first()
        return members.singleOrNull()?.takeIf { ref.exact && episodeMatch(it.name, ref.query) != false }
    }

    private fun unzip(bytes: ByteArray, ref: OnlineSubtitleReference, traditional: Boolean): OnlineSubtitleFile {
        try {
            val entries = mutableListOf<Pair<Member, ByteArray>>()
            var total = 0
            var count = 0
            val buffer = ByteArray(8192)
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++count > 128) throw IOException("字幕压缩包文件过多")
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith('/') || name.split('/').any { it == ".." } || Regex("^[A-Za-z]:").containsMatchIn(name)) throw IOException("字幕压缩包无效")
                    val output = ByteArrayOutputStream()
                    var length = 0
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        length += n
                        total += n
                        if (length > maxText || total > 16 * 1024 * 1024) throw IOException("字幕压缩包过大")
                        if (!entry.isDirectory && extension(name) in formats) output.write(buffer, 0, n)
                    }
                    if (!entry.isDirectory && extension(name) in formats) entries += Member(name, "") to output.toByteArray()
                    zip.closeEntry()
                }
            }
            val member = choose(entries.map { it.first }, ref) ?: throw IOException("未找到匹配本集的字幕")
            return normalize(entries.first { it.first == member }.second, extension(member.name), traditional)
        } catch (_: IOException) { throw IOException("字幕压缩包无效或没有匹配本集的字幕") }
    }

    private fun normalize(bytes: ByteArray, ext: String, traditional: Boolean = false): OnlineSubtitleFile {
        if (bytes.isEmpty() || bytes.size > maxText || ext !in formats) throw IOException("不支持的字幕文件")
        val charsetNames = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> listOf("UTF-16")
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> listOf("UTF-16")
            // Big5 and GB18030 overlap; prefer Big5 for a result explicitly marked Traditional Chinese.
            traditional -> listOf("UTF-8", "Big5", "GB18030")
            else -> listOf("UTF-8", "GB18030", "Big5")
        }
        val text = charsetNames.firstNotNullOfOrNull { name ->
            try {
                Charset.forName(name).newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) { null }
        }?.removePrefix("\uFEFF")?.replace("\r\n", "\n")?.replace('\r', '\n') ?: throw IOException("字幕编码无法识别")
        if (text.any { it < ' ' && it != '\n' && it != '\t' } || text.contains('\uFFFD')) throw IOException("字幕文件不是文本")
        val valid = when (ext) {
            "srt" -> Regex("(?m)^\\s*\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}\\s*-->\\s*\\d{1,2}:\\d{2}:\\d{2}[,.]\\d{3}").containsMatchIn(text)
            "vtt" -> text.startsWith("WEBVTT") && text.contains("-->")
            else -> text.contains("[Script Info]", true) && text.contains("[Events]", true) && Regex("(?im)^Dialogue:").containsMatchIn(text)
        }
        if (!valid) throw IOException("字幕内容无效")
        val normalized = text.toByteArray(Charsets.UTF_8)
        if (normalized.size > maxText) throw IOException("字幕文件过大")
        return OnlineSubtitleFile(normalized, ext)
    }

    /** Null is unknown, false is an explicit mismatch or multi-episode file. */
    private fun episodeMatch(name: String, query: OnlineSubtitleQuery): Boolean? {
        if (query.episode == null) return null
        val matches = episodeCoordinates.findAll(name).toList()
        if (matches.isEmpty()) return null
        if (matches.size != 1 || multiEpisode.containsMatchIn(name)) return false
        val groups = matches.single().groupValues.drop(1).filter { it.isNotEmpty() }
        return groups[0].toIntOrNull() == query.season && groups[1].toIntOrNull() == query.episode
    }

    private fun clean(value: String): String = value.replace(Regex("(?i)(?:https?://|www\\.)\\S+"), "")
        .let { text -> listOf(assrtToken, openSubtitlesKey).filter { it.isNotEmpty() }.fold(text) { s, secret -> s.replace(secret, "") } }
        .replace(Regex("(?i)\\b(?:assrt|opensubtitles)(?:\\.com|\\.net)?\\b"), "")
        .replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").trim().take(220)
    private fun languageLabel(language: String) = when (language) {
        "zh-Hans" -> "简体中文"
        "zh-Hant" -> "繁体中文"
        "zh-HK" -> "粤语"
        "zh" -> "中文双语"
        else -> "英语"
    }
    private fun extension(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    private fun objects(array: JSONArray): List<JSONObject> = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    private fun invalid(): Nothing = throw IOException("在线字幕响应无效")
    private fun credential(raw: String) = raw.trim().takeIf { value -> value.all { it in '!'..'~' } }.orEmpty()
    private fun safeUrl(url: HttpUrl) = url.isHttps || allowLoopbackHttp && url.host in loopbackHosts

    private companion object {
        const val userAgent = "HeyingTV v1.0 (Android TV; online subtitles)"
        const val maxText = 2 * 1024 * 1024
        const val maxDownload = 8 * 1024 * 1024
        val formats = setOf("srt", "ass", "ssa", "vtt")
        val redirectCodes = setOf(301, 302, 303, 307, 308)
        val loopbackHosts = setOf("localhost", "127.0.0.1", "::1")
        val episodeCoordinates = Regex("(?i)s(\\d{1,3})[ ._-]*e(\\d{1,4})(?!\\d)|(?<!\\d)(\\d{1,3})x(\\d{1,4})(?!\\d)|第(\\d{1,3})季[ ._-]*第?(\\d{1,4})[集话]")
        val multiEpisode = Regex("(?i)e\\d+[ ._-]*(?:e\\d|[-~]\\d)")
    }
}
