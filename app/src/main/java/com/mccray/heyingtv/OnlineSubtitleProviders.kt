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
internal data class OnlineSubtitleSearchResult(
    val candidates: List<OnlineSubtitleCandidate>,
    val incomplete: Boolean = false,
)

internal data class OnlineSubtitleSources(val assrt: Boolean = true, val openSubtitles: Boolean = false) {
    val any: Boolean get() = assrt || openSubtitles

    fun enabled(provider: OnlineSubtitleProvider): Boolean = when (provider) {
        OnlineSubtitleProvider.Assrt -> assrt
        OnlineSubtitleProvider.OpenSubtitles -> openSubtitles
    }

    fun withEnabled(provider: OnlineSubtitleProvider, enabled: Boolean): OnlineSubtitleSources = when (provider) {
        OnlineSubtitleProvider.Assrt -> copy(assrt = enabled)
        OnlineSubtitleProvider.OpenSubtitles -> copy(openSubtitles = enabled)
    }

    companion object { val All = OnlineSubtitleSources(openSubtitles = true) }
}

internal enum class OnlineSubtitleProvider { Assrt, OpenSubtitles }

internal enum class OnlineSubtitleFailure { CredentialsRejected, Limited, Network, Service }
internal class OnlineSubtitleServiceException(val failure: OnlineSubtitleFailure) : IOException(failure.name)

internal fun normalizeSubtitleCredential(raw: String): String =
    raw.trim().takeIf { value -> value.all { it in '!'..'~' } }.orEmpty()

internal data class OnlineSubtitleReference(
    val provider: OnlineSubtitleProvider,
    val remoteId: Long,
    val query: OnlineSubtitleQuery,
    val exact: Boolean,
    val memberName: String? = null,
)

/** Credentials belong exclusively to fixed API requests, never to subtitle file requests. */
internal class OnlineSubtitleProviders(
    assrtToken: String,
    openSubtitlesKey: String,
    client: OkHttpClient = OkHttpClient(),
    private val assrtBase: HttpUrl = "https://api.assrt.net/v1/".toHttpUrl(),
    private val openSubtitlesBase: HttpUrl = "https://api.opensubtitles.com/api/v1/".toHttpUrl(),
) {
    private val assrtToken = normalizeSubtitleCredential(assrtToken)
    private val openSubtitlesKey = normalizeSubtitleCredential(openSubtitlesKey)
    private val allowLoopbackHttp = !assrtBase.isHttps || !openSubtitlesBase.isHttps
    val configured: Boolean get() = configured(OnlineSubtitleSources.All)

    fun configured(sources: OnlineSubtitleSources): Boolean =
        sources.assrt && assrtToken.isNotEmpty() || sources.openSubtitles && openSubtitlesKey.isNotEmpty()

    fun credentialFor(provider: OnlineSubtitleProvider): String = when (provider) {
        OnlineSubtitleProvider.Assrt -> assrtToken
        OnlineSubtitleProvider.OpenSubtitles -> openSubtitlesKey
    }

    suspend fun testConnection(provider: OnlineSubtitleProvider, raw: String): Unit = withContext(Dispatchers.IO) {
        val credential = normalizeSubtitleCredential(raw)
        if (credential.isEmpty()) throw OnlineSubtitleServiceException(OnlineSubtitleFailure.CredentialsRejected)
        when (provider) {
            OnlineSubtitleProvider.Assrt -> {
                val url = assrtBase.newBuilder().addPathSegments("user/quota").build()
                if (assrtJson(url, credential).optJSONObject("user")?.optInt("quota", -1)?.let { it >= 0 } != true) invalid()
            }
            OnlineSubtitleProvider.OpenSubtitles -> {
                val url = openSubtitlesBase.newBuilder().addPathSegment("subtitles").addQueryParameter("query", "matrix").build()
                if (osJson(Request.Builder().url(url), credential).optJSONArray("data") == null) invalid()
            }
        }
    }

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

    suspend fun search(
        query: OnlineSubtitleQuery, provider: OnlineSubtitleProvider? = null,
        sources: OnlineSubtitleSources = OnlineSubtitleSources.All,
    ): OnlineSubtitleSearchResult = withContext(Dispatchers.IO) {
        if (!configured(sources)) return@withContext OnlineSubtitleSearchResult(emptyList())
        if (query.title.isBlank() || (query.season == null) != (query.episode == null) ||
            (query.season != null && query.season < 0) || (query.episode != null && query.episode < 1)) {
            throw IOException("字幕搜索信息不完整")
        }
        val assrtEnabled = sources.assrt && assrtToken.isNotEmpty() && (provider == null || provider == OnlineSubtitleProvider.Assrt)
        val openSubtitlesEnabled = sources.openSubtitles && openSubtitlesKey.isNotEmpty() &&
            (provider == null || provider == OnlineSubtitleProvider.OpenSubtitles)
        val assrt = if (assrtEnabled) async { searchResult { searchAssrt(query) } } else null
        val openSubtitles = if (openSubtitlesEnabled) async { searchResult { searchOpenSubtitles(query) } } else null
        val a = assrt?.await()
        val b = openSubtitles?.await()
        val incomplete = a?.isFailure == true || b?.isFailure == true
        if (incomplete && a?.isSuccess != true && b?.isSuccess != true) {
            val first = a?.exceptionOrNull() ?: b?.exceptionOrNull()
            val second = if (a == null) null else b?.exceptionOrNull()
            if (first is OnlineSubtitleServiceException &&
                (second == null || (second as? OnlineSubtitleServiceException)?.failure == first.failure)) throw first
            throw OnlineSubtitleServiceException(OnlineSubtitleFailure.Service)
        }
        val results = (a?.getOrNull().orEmpty() + b?.getOrNull().orEmpty()).distinctBy { it.id }
            .sortedBy { if (it.language?.startsWith("zh") == true) 0 else 1 }
        OnlineSubtitleSearchResult(results, incomplete)
    }

    private suspend fun searchResult(search: suspend () -> List<OnlineSubtitleCandidate>) =
        try { Result.success(search()) } catch (error: IOException) { Result.failure(error) }

    suspend fun download(candidate: OnlineSubtitleCandidate): OnlineSubtitleFile = withContext(Dispatchers.IO) {
        val ref = candidate.reference
        try {
            when (ref.provider) {
                OnlineSubtitleProvider.Assrt -> downloadAssrt(ref, candidate.language)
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
        return objects(data).flatMap { item ->
            val id = item.optLong("id", 0).takeIf { it > 0 } ?: return@flatMap emptyList()
            val name = item.optString("videoname").ifBlank { item.optString("native_name") }
            val fileNames = if (query.episode == null) emptyList() else
                item.optJSONArray("filelist")?.let(::objects).orEmpty()
                    .mapNotNull { subtitleMemberName(it.optString("f")).takeIf(String::isNotBlank) }
            val matchingFiles = fileNames.filter { extension(it) in formats && episodeMatch(it.substringAfterLast('/'), query) == true }
            if (query.episode != null && matchingFiles.isEmpty() &&
                (fileNames.isNotEmpty() || episodeMatch(name, query) != true)) return@flatMap emptyList()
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
            if (matchingFiles.isEmpty()) listOf(
                candidate(OnlineSubtitleProvider.Assrt, id, query, query.episode != null, name,
                    listOf(desc, item.optString("subtype")).filter { it.isNotBlank() }.joinToString(" · "), language),
            ) else matchingFiles.distinct().map { member ->
                candidate(OnlineSubtitleProvider.Assrt, id, query, true, member.substringAfterLast('/'),
                    listOf(desc, extension(member)).filter { it.isNotBlank() }.joinToString(" · "), language, member)
            }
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
            val releaseMatch = episodeMatch(name, query)
            val collection = releaseMatch == false && isSubtitleCollectionLabel(name)
            if (releaseMatch == false && !collection) return@flatMap emptyList()
            val explicitCoordinates = query.episode != null && feature?.has("season_number") == true && feature.has("episode_number")
            if (explicitCoordinates &&
                (feature!!.optInt("season_number", -1) != query.season || feature.optInt("episode_number", -1) != query.episode)) {
                return@flatMap emptyList()
            }
            val exactRelease = explicitCoordinates || releaseMatch == true || (imdb != null && feature?.optLong("imdb_id") == imdb)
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
                if (query.episode != null &&
                    (match == false || match != true && (members.size > 1 || collection || !exactRelease))) return@mapNotNull null
                val label = if (match == true && releaseMatch != true) filename else name.ifBlank { filename }
                candidate(OnlineSubtitleProvider.OpenSubtitles, fileId, query, true, label,
                    listOf(languageLabel(language), filename).filter { it.isNotBlank() }.joinToString(" · "), language)
            }
        }
    }

    private fun candidate(provider: OnlineSubtitleProvider, remoteId: Long, query: OnlineSubtitleQuery, exact: Boolean,
        name: String, detail: String, language: String?, memberName: String? = null): OnlineSubtitleCandidate {
        val prefix = if (provider == OnlineSubtitleProvider.Assrt) "assrt" else "os"
        val id = buildString {
            append("$prefix:$remoteId")
            if (query.episode != null) append(":${query.season}:${query.episode}")
            if (memberName != null) append(":${danmakuBindingKey(memberName)}")
        }
        return OnlineSubtitleCandidate(id, clean(name).ifBlank { "字幕文件" }, clean(detail).ifBlank { null },
            language, OnlineSubtitleReference(provider, remoteId, query, exact, memberName))
    }

    private suspend fun downloadAssrt(ref: OnlineSubtitleReference, language: String?): OnlineSubtitleFile {
        val url = assrtBase.newBuilder().addPathSegments("sub/detail").addQueryParameter("id", ref.remoteId.toString()).build()
        val item = objects(assrtJson(url).optJSONObject("sub")?.optJSONArray("subs") ?: invalid())
            .firstOrNull { it.optLong("id") == ref.remoteId } ?: invalid()
        val members = objects(item.optJSONArray("filelist") ?: JSONArray()).map {
            Member(subtitleMemberName(it.optString("f")), it.optString("url")) }
            .filter { extension(it.name) in formats && it.url.isNotBlank() }
        val chosen = choose(members, ref)
        if (chosen != null) return normalizeAssrt(fetchFile(chosen.url), chosen.name, language)
        val name = subtitleMemberName(item.optString("filename"))
        val ext = extension(name)
        if (ext in formats && acceptsMember(name, ref)) {
            return normalizeAssrt(fetchFile(item.optString("url")), name, language)
        }
        if (ext == "zip") {
            val bytes = fetchFile(item.optString("url"))
            return unzip(bytes, ref, language)
        }
        throw IOException("未找到匹配本集的可用文本字幕")
    }

    private suspend fun downloadOpenSubtitles(ref: OnlineSubtitleReference): OnlineSubtitleFile {
        val body = JSONObject().put("file_id", ref.remoteId).put("sub_format", "srt")
        val json = osJson(Request.Builder().url(openSubtitlesBase.newBuilder().addPathSegment("download").build())
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())))
        if (episodeMatch(json.optString("file_name"), ref.query) == false) throw IOException("字幕不匹配当前集")
        return normalize(fetchFile(json.optString("link")), "srt")
    }

    private suspend fun assrtJson(url: HttpUrl, token: String = assrtToken): JSONObject =
        json(Request.Builder().url(url).header("Authorization", "Bearer $token"), assrt = true)

    private suspend fun osJson(builder: Request.Builder, key: String = openSubtitlesKey): JSONObject =
        json(builder.header("Api-Key", key), assrt = false)

    private suspend fun json(builder: Request.Builder, assrt: Boolean): JSONObject {
        val request = builder.header("Accept", "application/json").header("User-Agent", userAgent).build()
        val response = fetchResponse(http, request, 1024 * 1024,
            target = if (assrt) RequestTarget.AssrtApi else RequestTarget.OpenSubtitlesApi)
        val data = try { JSONObject(response.bytes.toString(Charsets.UTF_8)) } catch (_: JSONException) { null }
        val status = if (assrt) data?.optInt("status", -1) else 0
        val failure = when {
            status == 30900 || response.code == 429 -> OnlineSubtitleFailure.Limited
            status == 20001 || response.code == 401 || response.code == 403 -> OnlineSubtitleFailure.CredentialsRejected
            response.code !in 200..299 || status != 0 || data == null -> OnlineSubtitleFailure.Service
            else -> null
        }
        if (failure != null) throw OnlineSubtitleServiceException(failure)
        return checkNotNull(data)
    }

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

    private enum class RequestTarget { File, AssrtApi, OpenSubtitlesApi }
    private data class Payload(val bytes: ByteArray, val code: Int, val redirect: String? = null)

    private suspend fun fetchResponse(
        client: OkHttpClient, request: Request, limit: Int, target: RequestTarget = RequestTarget.File,
    ): Payload =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(OnlineSubtitleServiceException(OnlineSubtitleFailure.Network))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val payload = response.use {
                            if (target == RequestTarget.File && it.code in redirectCodes) {
                                return@use Payload(ByteArray(0), it.code, it.header("Location") ?: invalid())
                            }
                            if (target == RequestTarget.File && !it.isSuccessful) {
                                throw OnlineSubtitleServiceException(
                                    if (it.code == 429) OnlineSubtitleFailure.Limited else OnlineSubtitleFailure.Service,
                                )
                            }
                            if (target == RequestTarget.OpenSubtitlesApi && !it.isSuccessful) {
                                return@use Payload(ByteArray(0), it.code)
                            }
                            val body = it.body ?: invalid()
                            if (body.contentLength() > limit) throw IOException("字幕文件过大")
                            val input = body.source()
                            if (input.request(limit.toLong() + 1)) throw IOException("字幕文件过大")
                            Payload(input.readByteArray(), it.code)
                        }
                        continuation.resume(payload)
                    } catch (error: OnlineSubtitleServiceException) {
                        continuation.resumeWithException(error)
                    } catch (_: IOException) {
                        // Network exceptions may contain signed URLs or keys.
                        continuation.resumeWithException(IOException("字幕响应无效或文件过大"))
                    }
                }
            })
        }

    private fun choose(members: List<Member>, ref: OnlineSubtitleReference): Member? {
        if (ref.memberName != null) return members.singleOrNull { acceptsMember(it.name, ref) }
        return members.asSequence().filter { acceptsMember(it.name, ref) }
            .minByOrNull { if (preferredSubtitleLanguage.containsMatchIn(it.name)) 0 else 1 }
    }

    private fun acceptsMember(name: String, ref: OnlineSubtitleReference): Boolean =
        (ref.memberName == null || name == ref.memberName) &&
            (ref.query.episode == null || episodeMatch(name.substringAfterLast('/'), ref.query) == true)

    private fun unzip(bytes: ByteArray, ref: OnlineSubtitleReference, language: String?): OnlineSubtitleFile {
        try {
            val entries = mutableListOf<Pair<Member, ByteArray>>()
            var total = 0
            var count = 0
            val buffer = ByteArray(8192)
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = try {
                        zip.nextEntry
                    } catch (_: IllegalArgumentException) {
                        // A malformed ZIP entry name can fail before any member bytes are read.
                        throw IOException("字幕压缩包文件名编码无效")
                    } ?: break
                    if (++count > 128) throw IOException("字幕压缩包文件过多")
                    val name = subtitleMemberName(entry.name)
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
            return normalizeAssrt(entries.first { it.first == member }.second, member.name, language)
        } catch (_: IOException) { throw IOException("字幕压缩包无效或没有匹配本集的字幕") }
    }

    private fun normalizeAssrt(bytes: ByteArray, name: String, language: String?): OnlineSubtitleFile {
        val filename = name.substringAfterLast('/')
        // A package can contain files in both scripts. The actual member's label takes priority.
        val preferBig5 = when {
            traditionalFileName.containsMatchIn(filename) -> true
            simplifiedFileName.containsMatchIn(filename) -> false
            else -> language == "zh-Hant"
        }
        return normalize(bytes, extension(filename), preferBig5)
    }

    private fun normalize(bytes: ByteArray, ext: String, preferBig5: Boolean = false): OnlineSubtitleFile {
        if (bytes.isEmpty() || bytes.size > maxText || ext !in formats) throw IOException("不支持的字幕文件")
        val charsetNames = when {
            bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte() -> listOf("UTF-16")
            bytes.size >= 2 && bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte() -> listOf("UTF-16")
            // Both legacy encodings accept some of the same byte sequences.
            preferBig5 -> listOf("UTF-8", "Big5", "GB18030")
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


    private fun clean(value: String): String = value.replace(Regex("(?i)(?:https?://|www\\.)\\S+"), "")
        .let { text -> listOf(assrtToken, openSubtitlesKey).filter { it.isNotEmpty() }.fold(text) { s, secret -> s.replace(secret, "") } }
        .replace(Regex("(?i)\\b(?:assrt|opensubtitles)(?:\\.com|\\.net)?\\b"), "")
        .replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").trim()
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
    private fun safeUrl(url: HttpUrl) = url.isHttps || allowLoopbackHttp && url.host in loopbackHosts

    private companion object {
        const val userAgent = "HeyingTV v1.0 (Android TV; online subtitles)"
        const val maxText = 2 * 1024 * 1024
        const val maxDownload = 8 * 1024 * 1024
        val formats = setOf("srt", "ass", "ssa", "vtt")
        val redirectCodes = setOf(301, 302, 303, 307, 308)
        val loopbackHosts = setOf("localhost", "127.0.0.1", "::1")
        val preferredSubtitleLanguage = Regex("(?i)(chs|zh|简|中)")
        val traditionalFileName = Regex("""(?i)(?<![a-z])(?:cht|zht|zh[._-]?(?:tw|hant))(?![a-z])|繁[体體]""")
        val simplifiedFileName = Regex("""(?i)(?<![a-z])(?:chs|zhs|zh[._-]?(?:cn|hans))(?![a-z])|[简簡][体體]""")
    }
}

private val subtitleSeasonPack = Regex(
    """(?i)(?<![a-z\d])s(?:eason[ ._-]*)?\d{1,3}[ ._]*[-~–—至到][ ._]*(?:s(?:eason[ ._-]*)?)?\d{1,3}(?![\p{L}\d])|(?:第\s*)?\d{1,3}\s*[-~–—至到]\s*(?:第\s*)?\d{1,3}\s*季|全[一二三四五六七八九十百\d]+季|全集|整季|合集|\b(?:complete|full)[ ._-]*season\b|\bseason[ ._-]*\d{1,3}[ ._-]*(?:pack|complete)\b""",
)
private val subtitleReleaseSeparator = Regex("[\\s._-]+")
private val subtitleEpisodeRangeTail = Regex("""(?i)^[ ._]*(?:e\d|[-~–—至到][ ._]*e?\d{1,4}(?![\p{L}\d]))""")

private fun subtitleMemberName(name: String): String = name.replace('\\', '/').removePrefix("./")

private fun additionalEpisodes(name: String, first: MatchResult): Boolean {
    val end = first.range.last + 1
    return subtitleEpisodeCoordinates.find(name, end) != null || subtitleEpisodeRangeTail.containsMatchIn(name.substring(end))
}

internal fun isSubtitleCollectionLabel(name: String): Boolean =
    subtitleSeasonPack.containsMatchIn(name) || subtitleEpisodeCoordinates.find(name)?.let { additionalEpisodes(name, it) } == true

/** Null is unknown, false is an explicit mismatch or a multi-episode title. */
private fun episodeMatch(name: String, query: OnlineSubtitleQuery): Boolean? {
    if (query.episode == null) return null
    if (subtitleSeasonPack.containsMatchIn(name)) return false
    val first = subtitleEpisodeCoordinates.find(name) ?: return null
    if (additionalEpisodes(name, first)) return false
    val (season, episode) = first.groupValues.drop(1).filter(String::isNotEmpty)
    return season.toIntOrNull() == query.season && episode.toIntOrNull() == query.episode
}

/** The provider, language and release name must survive changing just the episode coordinates. */
internal fun OnlineSubtitleCandidate.seriesReleaseKey(): String? {
    val query = reference.query
    if (!reference.exact || episodeMatch(label, query) != true) return null
    val extension = label.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val name = if (subtitleMime(extension) != null) label.substringBeforeLast('.') else label
    val coordinate = subtitleEpisodeCoordinates.find(name) ?: return null
    fun normalize(value: String) = value.lowercase(Locale.ROOT).replace(subtitleReleaseSeparator, " ").trim()
    val release = normalize(name.removeRange(coordinate.range))
    if (release.none(Char::isLetterOrDigit) || release == normalize(query.title)) return null
    val provider = reference.provider.name
    return "$provider:${danmakuBindingKey(release, language.orEmpty())}"
}

internal suspend fun OnlineSubtitleProviders.findSeriesRelease(
    query: OnlineSubtitleQuery, releaseKey: String,
    sources: OnlineSubtitleSources = OnlineSubtitleSources.All,
): OnlineSubtitleCandidate? {
    val provider = OnlineSubtitleProvider.entries.firstOrNull { releaseKey.startsWith("${it.name}:") } ?: return null
    if (query.season == null || query.episode == null) return null
    return search(query, provider, sources).candidates.singleOrNull { it.seriesReleaseKey() == releaseKey }
}
