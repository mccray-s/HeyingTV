package com.mccray.heyingtv

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import java.lang.reflect.Proxy
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackDiskCachePolicyTest {
    private val base = "https://private.example/prefix/".toHttpUrl()

    private fun source() = JSONObject("""{
        "Protocol":"File", "IsRemote":false, "Path":"/library/private.mkv",
        "Container":"mkv", "Size":12345678, "RunTimeTicks":600000000,
        "ETag":"file-revision-1", "Type":"Default", "SupportsDirectPlay":true
    }""")

    private fun url(session: String = "session-1") = base.newBuilder()
        .addPathSegment("Videos").addPathSegment("movie").addPathSegment("stream")
        .addQueryParameter("Static", "true").addQueryParameter("MediaSourceId", "version")
        .addQueryParameter("PlaySessionId", session).build()

    private fun key(
        source: JSONObject = source(),
        user: String = "user",
        item: String = "movie",
        version: String = "version",
        origin: HttpUrl = base,
        mediaUrl: HttpUrl = url(),
        method: EmbyMethod = EmbyMethod.DirectPlay,
        hls: Boolean = false,
        itemRevision: String? = null,
    ) = playbackDiskCacheKey(origin, user, item, version, source, method, mediaUrl, hls, itemRevision)

    @Test fun reusesBytesAcrossPlaybackSessionsWithoutPersistingPrivateIdentity() {
        val key = checkNotNull(key())
        assertEquals(key, key(mediaUrl = url("session-2")))
        assertTrue(key.matches(Regex("[0-9a-f]{64}")))
        assertNotEquals(key, key(user = "another-user"))
        assertNotEquals(key, key(origin = "https://another.example/prefix/".toHttpUrl(),
            mediaUrl = url().newBuilder().host("another.example").build()))
    }

    @Test fun replacingFileInvalidatesCacheEvenWhenSourceIdIsUnchanged() {
        assertNotEquals(key(), key(source().put("ETag", "file-revision-2")))
        assertNotEquals(key(), key(source().put("Size", 87654321)))
        assertNull(key(source().apply { remove("ETag") }))
        val dated = source().apply { remove("ETag"); put("DateModified", "2026-12-01T00:00:00Z") }
        assertNotEquals(key(dated), key(JSONObject(dated.toString()).put("DateModified", "2026-12-02T00:00:00Z")))
    }

    @Test fun acceptsFreshItemRevisionWhenMediaSourceOmitsIt() {
        val file = source().apply { remove("ETag") }
        assertNull(key(file))
        assertNotEquals(key(file, itemRevision = "item-v1"), key(file, itemRevision = "item-v2"))
        assertNull(key(file.put("IsRemote", JSONObject.NULL), itemRevision = "item-v2"))
    }

    @Test fun excludesUnverifiedRemoteLiveAndNonProgressiveSources() {
        val changes = listOf(
            "Protocol" to "Http", "IsRemote" to true, "Path" to "/library/movie.strm",
            "Container" to "strm", "Container" to "hls", "Container" to "m3u8",
            "Size" to 0, "RunTimeTicks" to 0, "LiveStreamId" to "live-session",
            "IsInfiniteStream" to true, "RequiresOpening" to true, "RequiresClosing" to true,
            "IsLooping" to true, "Type" to "Placeholder",
        )
        for ((field, value) in changes) assertNull("$field=$value", key(source().put(field, value)))
        assertNull(key(source().apply { remove("IsRemote") }))
        assertNull(key(source().apply { remove("Protocol") }))
        assertNull(key(method = EmbyMethod.DirectStream))
        assertNull(key(method = EmbyMethod.Transcode))
        assertNull(key(hls = true))
    }

    @Test fun excludesSidecarsDifferentVersionsAndCrossOriginUrls() {
        assertNull(key(mediaUrl = url().newBuilder().host("cdn.example").build()))
        assertNull(key(mediaUrl = url().newBuilder().encodedPath("/prefix/Videos/movie/subtitles/0.srt").build()))
        assertNull(key(mediaUrl = url().newBuilder().setQueryParameter("Static", "false").build()))
        assertNull(key(version = "another-version"))
        assertNull(key(item = "another-item"))
    }

    @Test fun lowPhysicalSpaceReclaimsAnIdleEntryEvenWhenUnderQuota() {
        val spans = linkedMapOf("current" to 100L, "next" to 50L, "old" to 80L)
        var free = 10L
        val storage = space(spans)
        assertTrue(reclaimPlaybackCacheSpace(storage, 256, 24, { free }) { key ->
            if (key == "old") free += checkNotNull(spans.remove(key))
        })
        assertEquals(setOf("current", "next"), spans.keys)
        assertEquals(90L, free)
    }

    @Test fun storagePressureWithoutAnIdleEntryDoesNotDisplaceLiveWindows() {
        val spans = linkedMapOf("current" to 100L, "next" to 50L)
        assertFalse(reclaimPlaybackCacheSpace(space(spans), 256, 24, { 10 }) {
            // Both keys are currently held by playback.
        })
        assertEquals(150L, spans.values.sum())
    }

    private fun space(spans: Map<String, Long>): Cache = Proxy.newProxyInstance(
        Cache::class.java.classLoader, arrayOf(Cache::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getCacheSpace" -> spans.values.sum()
            "getKeys" -> spans.keys.toSet()
            else -> error("Unexpected cache operation ${method.name}")
        }
    } as Cache
}
