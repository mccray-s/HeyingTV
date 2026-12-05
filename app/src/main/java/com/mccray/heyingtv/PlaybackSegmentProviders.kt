package com.mccray.heyingtv

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

internal data class PlaybackSegmentIds(val tvdb: Long? = null, val tmdb: Long? = null, val imdb: String? = null)
internal data class PlaybackSegmentEpisode(
    val season: Int,
    val episode: Int,
    val tvdbEpisodeId: Long? = null,
    val mapping: String? = null,
    val imdbOrder: Boolean = true,
)
internal data class PlaybackSegmentLookup(
    val ids: PlaybackSegmentIds,
    val durationMs: Long,
    val episode: PlaybackSegmentEpisode? = null,
)

/** Public metadata reads only; this transport must never inherit an authenticated media client. */
internal class PlaybackSegmentProviders(
    client: OkHttpClient = OkHttpClient(),
    private val theIntroDbBase: HttpUrl = "https://api.theintrodb.org/v4/".toHttpUrl(),
    private val introDbBase: HttpUrl = "https://api.introdb.app/".toHttpUrl(),
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val http = client.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
    }.eventListener(EventListener.NONE).cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE).proxyAuthenticator(Authenticator.NONE).cache(null)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS).build()
    private val cooldowns = mutableMapOf<PlaybackSegmentSource, Long>()

    init {
        listOf(theIntroDbBase, introDbBase).forEach {
            require(it.isHttps || it.host in setOf("localhost", "127.0.0.1", "::1"))
            require(it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        }
    }

    suspend fun lookup(source: PlaybackSegmentSource, media: PlaybackSegmentLookup): PlaybackSegmentData {
        val url = when (source) {
            PlaybackSegmentSource.TheIntroDb -> theIntroUrl(media)
            PlaybackSegmentSource.IntroDb -> introUrl(media)
            else -> return PlaybackSegmentData()
        } ?: return PlaybackSegmentData(status = PlaybackSegmentStatus.MissingIdentity)
        if (media.durationMs <= 0) return PlaybackSegmentData(status = PlaybackSegmentStatus.Unverified)
        if (synchronized(cooldowns) { (cooldowns[source] ?: Long.MIN_VALUE) > monotonicMs() }) {
            return PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable)
        }
        return try {
            val json = fetch(source, url) ?: return PlaybackSegmentData()
            if (source == PlaybackSegmentSource.TheIntroDb) parseTheIntro(json, media) else parseIntro(json, media)
        } catch (_: IOException) {
            PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable)
        } catch (_: JSONException) {
            PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable)
        }
    }

    private fun theIntroUrl(media: PlaybackSegmentLookup): HttpUrl? {
        val ids = media.ids
        val identity = when {
            ids.tvdb != null && ids.tvdb in 1..100_000_000L -> "tvdb_id" to ids.tvdb.toString()
            ids.tmdb != null && ids.tmdb in 1..10_000_000L -> "tmdb_id" to ids.tmdb.toString()
            validImdb(ids.imdb) -> "imdb_id" to ids.imdb!!
            else -> return null
        }
        return theIntroDbBase.newBuilder().addPathSegment("media").apply {
            addQueryParameter(identity.first, identity.second)
            media.episode?.let {
                if (it.season !in 0..9999 || it.episode !in 0..10000) return null
                if (identity.first != "tvdb_id" && (!it.imdbOrder || it.mapping != null)) return null
                addQueryParameter("season", it.season.toString())
                addQueryParameter("episode", it.episode.toString())
                if (identity.first == "tvdb_id") {
                    it.mapping?.let { mapping -> addQueryParameter("mapping", mapping) }
                    it.tvdbEpisodeId?.takeIf { id -> id > 0 }?.let { id -> addQueryParameter("tvdb_episode_id", id.toString()) }
                }
            }
            if (media.durationMs > 0) addQueryParameter("duration_ms", media.durationMs.toString())
            addQueryParameter("details", "true")
            addQueryParameter("merge_unknown", "false")
        }.build()
    }

    private fun introUrl(media: PlaybackSegmentLookup): HttpUrl? {
        if (!validImdb(media.ids.imdb)) return null
        return introDbBase.newBuilder().addPathSegment("segments").apply {
            addQueryParameter("imdb_id", media.ids.imdb)
            val episode = media.episode
            if (episode == null) addQueryParameter("is_movie", "true") else {
                if (!episode.imdbOrder || episode.season < 1 || episode.episode < 1) return null
                addQueryParameter("season", episode.season.toString())
                addQueryParameter("episode", episode.episode.toString())
            }
        }.build()
    }

    private suspend fun fetch(source: PlaybackSegmentSource, url: HttpUrl): JSONObject? = suspendCancellableCoroutine { continuation ->
        val call = http.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val json = response.use {
                        if (it.code == 429) {
                            val seconds = listOf("Retry-After", "X-RateLimit-Reset", "X-UsageLimit-Reset")
                                .mapNotNull { header -> it.header(header)?.toLongOrNull() }.maxOrNull()
                                ?.coerceIn(1, 86_400) ?: 60L
                            synchronized(cooldowns) { cooldowns[source] = monotonicMs() + seconds * 1000 }
                        }
                        if (it.code == 404) return@use null
                        if (!it.isSuccessful) throw IOException("Segment provider unavailable")
                        val body = it.body ?: throw IOException("Empty segment response")
                        // Also bounds decompressed/chunked responses, not just Content-Length.
                        val input = body.source()
                        if (input.request(262_145)) throw IOException("Segment response too large")
                        JSONObject(input.readUtf8())
                    }
                    continuation.resume(json)
                } catch (e: IOException) {
                    continuation.resumeWithException(e)
                } catch (e: JSONException) {
                    continuation.resumeWithException(e)
                }
            }
        })
    }

    private fun parseTheIntro(json: JSONObject, media: PlaybackSegmentLookup): PlaybackSegmentData {
        val tvdb = json.long("tvdb_id")
        if (tvdb == null || tvdb <= 0 || (media.ids.tvdb != null && tvdb != media.ids.tvdb) || !coordinates(json, media)) {
            return PlaybackSegmentData(status = PlaybackSegmentStatus.Unverified)
        }
        val duration = json.long("group_duration_ms")
        // The API can return the popular cut even with duration_ms. A 200 is not a version match.
        // Alternative IDs are server-resolved; without echoed IDs we cannot corroborate identity.
        val matched = media.ids.tvdb == tvdb && duration != null && duration > 0 &&
            abs(duration - media.durationMs) <= minOf(15_000L, media.durationMs / 100)
        val intro = theIntroCandidate(json.optJSONArray("intro"), false, media.durationMs, matched, media.episode != null)
        val credits = theIntroCandidate(json.optJSONArray("credits"), true, media.durationMs, matched, media.episode != null)
        return result(intro, credits)
    }

    private fun coordinates(json: JSONObject, media: PlaybackSegmentLookup, typeKey: String = "type"): Boolean {
        val episode = media.episode
        return if (episode == null) json.optString(typeKey) == "movie" &&
            json.long("season") == null && json.long("episode") == null
        else json.optString(typeKey) == "tv" && json.long("season") == episode.season.toLong() &&
            json.long("episode") == episode.episode.toLong()
    }

    private fun theIntroCandidate(array: JSONArray?, credits: Boolean, runtime: Long, matched: Boolean,
        isEpisode: Boolean,
    ): PlaybackSegmentCandidate? {
        if (array == null || array.length() == 0) return null
        val ranges = ArrayList<PlaybackSegment>(array.length())
        var noSegment = false
        var trusted = matched
        for (index in 0 until array.length()) {
            val value = array.optJSONObject(index) ?: return null
            if (!value.has("start_ms") || !value.has("end_ms")) return null
            val confidence = value.opt("confidence") as? Number ?: return null
            val count = value.long("submission_count") ?: return null
            if (!confidence.toDouble().isFinite() || confidence.toDouble() !in 0.5..1.0 || count < 1) return null
            trusted = trusted && confidence.toDouble() >= 0.9 && count >= 3
            val start = value.long("start_ms") ?: if (!credits && value.isNull("start_ms")) 0L else return null
            val end = value.long("end_ms")
            if (end == 0L && start == 0L) {
                noSegment = true
                continue
            }
            if (end == null && (!credits || !value.isNull("end_ms"))) return null
            if (!validRange(start, end ?: runtime, runtime)) return null
            val terminal = credits && isEpisode && trusted && index == array.length() - 1 &&
                (end == null || end == runtime) && ranges.all { (it.endMs ?: runtime) <= start }
            // A missing intermediate endpoint cannot establish where programme content resumes.
            // Movies require an explicit bounded interval, even for a verified runtime.
            if (end == null && !terminal) trusted = false
            ranges.add(PlaybackSegment(start, end.takeUnless { terminal }, toEnd = terminal))
        }
        if (noSegment && ranges.isNotEmpty()) return null
        val ordered = ordered(ranges)
        return PlaybackSegmentCandidate(ordered, allowsAutoSkip = trusted, noSegment = noSegment,
            allowsPrompt = trusted)
    }

    private fun parseIntro(json: JSONObject, media: PlaybackSegmentLookup): PlaybackSegmentData {
        val movie = media.episode == null
        // Movie responses document zero coordinates rather than null coordinates.
        val coordinatesMatch = if (movie) json.optString("media_type") == "movie" else coordinates(json, media, "media_type")
        if (json.optString("imdb_id") != media.ids.imdb || json.opt("is_movie") != movie || !coordinatesMatch) {
            return PlaybackSegmentData(status = PlaybackSegmentStatus.Unverified)
        }
        val intro = introCandidate(json, "intro", "no_intro", media.durationMs)
        var credits = introCandidate(json, "outro", "no_outro", media.durationMs)
        // A truncated response cannot establish the absence of a post-credit scene.
        if (!json.has("post_credits")) credits = null
        if (credits != null && !json.isNull("post_credits")) {
            val scene = introRange(json.optJSONObject("post_credits"), media.durationMs)
            credits = if (scene == null) null else credits.copy(segments = credits.segments.flatMap { subtract(it, scene, media.durationMs) })
        }
        return result(intro, credits)
    }

    private fun introCandidate(json: JSONObject, key: String, absentKey: String, runtime: Long): PlaybackSegmentCandidate? {
        val value = json.optJSONObject(key)
        val absent = json.opt(absentKey) == true
        if (absent) return if (json.has(key) && json.isNull(key))
            PlaybackSegmentCandidate(noSegment = true, allowsPrompt = false) else null
        val range = introRange(value, runtime) ?: return null
        return PlaybackSegmentCandidate(segments = listOf(range), allowsPrompt = false)
    }

    private fun introRange(value: JSONObject?, runtime: Long): PlaybackSegment? {
        if (value == null) return null
        val start = value.long("start_ms") ?: return null
        val end = value.long("end_ms") ?: return null
        val confidence = (value.opt("confidence") as? Number)?.toDouble() ?: return null
        if (!confidence.isFinite() || confidence !in 0.5..1.0 || (value.long("submission_count") ?: 0) < 1) return null
        return if (validRange(start, end, runtime)) PlaybackSegment(start, end) else null
    }

    private fun subtract(range: PlaybackSegment, scene: PlaybackSegment, runtime: Long): List<PlaybackSegment> {
        val end = range.endMs ?: runtime
        val sceneEnd = scene.endMs ?: runtime
        if (scene.startMs >= end || sceneEnd <= range.startMs) return listOf(range)
        return buildList {
            if (scene.startMs > range.startMs) add(PlaybackSegment(range.startMs, scene.startMs))
            if (sceneEnd < end) add(PlaybackSegment(sceneEnd, range.endMs))
        }
    }

    private fun result(intro: PlaybackSegmentCandidate?, credits: PlaybackSegmentCandidate?): PlaybackSegmentData =
        PlaybackSegmentData(intro, credits, when {
            intro == null && credits == null -> PlaybackSegmentStatus.NoData
            intro?.allowsAutoSkip == false || credits?.allowsAutoSkip == false -> PlaybackSegmentStatus.Unverified
            else -> PlaybackSegmentStatus.NoData
        })

    private fun ordered(ranges: List<PlaybackSegment>): List<PlaybackSegment> {
        // Never union separated ranges: the gaps may contain actual programme content.
        return ranges.sortedBy { it.startMs }
    }

    private fun validRange(start: Long, end: Long, runtime: Long) = start >= 0 && end > start && end <= runtime
    private fun validImdb(value: String?) = value != null && IMDB.matches(value)
    private fun JSONObject.long(key: String): Long? {
        val number = opt(key) as? Number ?: return null
        val double = number.toDouble()
        return if (double.isFinite() && double == number.toLong().toDouble()) number.toLong() else null
    }

    private companion object {
        val IMDB = Regex("tt[0-9]{7,8}")
    }
}
