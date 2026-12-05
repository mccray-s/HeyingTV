package com.mccray.heyingtv

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class OnlineSubtitleProvidersTest {
    private val movie = OnlineSubtitleQuery("The Matrix", year = 1999)
    private val episode = OnlineSubtitleQuery("A Show", season = 1, episode = 2)
    private val srt = "1\n00:00:01,000 --> 00:00:02,000\n你好\n"

    @Test fun searchesBothServicesWithCanonicalQueryAndKeepsChineseFirst() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            server.enqueue(assrtSearch("Movie.English.srt", language = "英"))
            osServer.enqueue(osSearch("Movie.Chinese", "zh-cn"))
            val results = providers(server, osServer = osServer).search(movie)
            assertEquals(listOf("zh-Hans", "en"), results.map { it.language })
            assertEquals(setOf("assrt:123456", "os:42"), results.map { it.id }.toSet())
            val assrt = server.takeRequest()
            assertEquals("/v1/sub/search", assrt.requestUrl!!.encodedPath)
            assertEquals("The Matrix 1999", assrt.requestUrl!!.queryParameter("q"))
            assertEquals("1", assrt.requestUrl!!.queryParameter("filelist"))
            assertEquals("Bearer assrt-secret", assrt.getHeader("Authorization"))
            assertNull(assrt.getHeader("Api-Key"))
            val os = osServer.takeRequest()
            assertEquals("/api/v1/subtitles?languages=en%2Cze%2Czh-ca%2Czh-cn%2Czh-tw&query=the+matrix&year=1999", os.path)
            assertEquals("os-secret", os.getHeader("Api-Key"))
            assertTrue(os.getHeader("User-Agent")!!.contains("HeyingTV"))
            assertNull(os.getHeader("Authorization"))
        } }
    }

    @Test fun exactEpisodeImdbAvoidsConflictingSeriesNumberFilters() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(osSearch("A.Show.S01E02", feature = "\"imdb_id\":12345"))
            val result = providers(server, assrt = "").search(episode.copy(imdbId = "tt0012345"))
            assertEquals("os:42:1:2", result.single().id)
            assertEquals("/api/v1/subtitles?imdb_id=12345&languages=en%2Cze%2Czh-ca%2Czh-cn%2Czh-tw", server.takeRequest().path)
        }
    }

    @Test fun titleEpisodeQueryUsesBothCoordinatesAndDiscardsWrongOrAmbiguousEpisode() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            server.enqueue(assrtSearch("A.Show.S01E03.srt"))
            osServer.enqueue(osSearch("A.Show.S01E02", feature = "\"season_number\":1,\"episode_number\":3"))
            assertTrue(providers(server, osServer = osServer).search(episode).isEmpty())
            assertEquals("A Show S01E02", server.takeRequest().requestUrl!!.queryParameter("q"))
            val request = osServer.takeRequest()
            assertEquals(listOf("episode_number", "languages", "query", "season_number"),
                (0 until request.requestUrl!!.querySize).map { request.requestUrl!!.queryParameterName(it) })
            server.enqueue(assrtSearch("A.Show.S01E02E03.srt"))
            assertTrue(providers(server, os = "").search(episode).isEmpty())
        } }
    }

    @Test fun noCredentialsDoesNotIssueAnyRequests() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val providers = providers(server, assrt = " ", os = "")
            assertFalse(providers.configured)
            assertTrue(providers.search(movie).isEmpty())
            assertNull(server.takeRequest(50, TimeUnit.MILLISECONDS))
        }
    }

    @Test fun oneServiceFailureDoesNotSuppressOtherResults() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            val providers = providers(server, osServer = osServer)
            server.enqueue(MockResponse().setResponseCode(503))
            osServer.enqueue(osSearch("Movie"))
            assertEquals("os:42", providers.search(movie).single().id)
            server.enqueue(assrtSearch("Movie.srt"))
            osServer.enqueue(MockResponse().setResponseCode(429))
            assertEquals("assrt:123456", providers.search(movie).single().id)
        } }
    }

    @Test fun emptyPlusFailedAndAllFailedAreErrorsButBothEmptyAreNot() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            val providers = providers(server, osServer = osServer)
            server.enqueue(assrtEmpty())
            osServer.enqueue(MockResponse().setResponseCode(500))
            failure { providers.search(movie) }
            server.enqueue(MockResponse().setResponseCode(403))
            osServer.enqueue(MockResponse().setResponseCode(500))
            failure { providers.search(movie) }
            server.enqueue(assrtEmpty())
            osServer.enqueue(json("{\"data\":[]}"))
            assertTrue(providers.search(movie).isEmpty())
        } }
    }

    @Test fun assrtEmptyObjectIsAValidSearchWithNoMatches() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(json("""{"status":0,"sub":{"action":"search","result":"succeed","subs":{}}}"""))
            assertTrue(providers(server, os = "").search(movie).isEmpty())
        }
    }

    @Test fun invalidServiceEnvelopesAreNotReportedAsEmpty() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val providers = providers(server, os = "")
            server.enqueue(json("{\"status\":1,\"errmsg\":\"assrt-secret https://private.test/token\"}"))
            assertSafe(failure { providers.search(movie) })
            server.enqueue(json("{\"status\":0,\"sub\":{}}"))
            failure { providers.search(movie) }
            server.enqueue(MockResponse().setBody("<html>not json</html>"))
            failure { providers.search(movie) }
        }
    }

    @Test fun openSubtitlesDownloadUsesPostThenUnauthenticatedRedirectChain() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download -> MockWebServer().use { final ->
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Authorization", "Bearer inherited")
                    .header("Api-Key", "inherited").header("Cookie", "private=yes").build())
            }.authenticator(Authenticator { _, response -> response.request.newBuilder().header("Authorization", "inherited").build() })
                .cookieJar(object : CookieJar {
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
                    override fun loadForRequest(url: HttpUrl) = listOf(Cookie.Builder().domain(url.host).name("secret").value("cookie").build())
                }).build()
            val providers = providers(api, assrt = "", client = client)
            api.enqueue(osSearch("Movie"))
            api.enqueue(json("{\"link\":\"${download.url("/temporary?private=signed")}\"}"))
            download.enqueue(MockResponse().setResponseCode(302).setHeader("Location", final.url("/subtitle")))
            final.enqueue(MockResponse().setBody(srt))
            val file = providers.download(providers.search(movie).single())
            assertEquals(srt, String(file.bytes, Charsets.UTF_8))
            assertEquals("srt", file.extension)
            api.takeRequest()
            val post = api.takeRequest()
            assertEquals("POST", post.method)
            assertEquals("/api/v1/download", post.path)
            val body = JSONObject(post.body.readUtf8())
            assertEquals(42, body.getInt("file_id"))
            assertEquals("srt", body.getString("sub_format"))
            assertEquals("os-secret", post.getHeader("Api-Key"))
            assertNull(post.getHeader("Authorization"))
            for (request in listOf(download.takeRequest(), final.takeRequest())) {
                assertNull(request.getHeader("Api-Key"))
                assertNull(request.getHeader("Authorization"))
                assertNull(request.getHeader("Cookie"))
            }
        } } }
    }

    @Test fun apiRedirectNeverForwardsCredentialOrGetsFollowed() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { sink ->
            api.enqueue(MockResponse().setResponseCode(302).setHeader("Location", sink.url("/steal")))
            assertSafe(failure { providers(api, os = "").search(movie) })
            assertNull(sink.takeRequest(50, TimeUnit.MILLISECONDS))
        } }
    }

    @Test fun assrtRarUsesExactEpisodeDirectMemberNotFirstInPack() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            api.enqueue(assrtSearch("A.Show.Season.1"))
            api.enqueue(assrtDetail("season.rar", download.url("/archive").toString(),
                """{"f":"A.Show.S01E01.srt","url":"${download.url("/wrong")}"},{"f":"A.Show.S01E02.chs.srt","url":"${download.url("/correct")}"}"""))
            download.enqueue(MockResponse().setBody(srt))
            val file = providers.download(providers.search(episode).single())
            assertEquals(srt, String(file.bytes, Charsets.UTF_8))
            assertEquals("/correct", download.takeRequest().path)
            api.takeRequest()
            val detail = api.takeRequest()
            assertEquals("/v1/sub/detail?id=123456", detail.path)
            assertEquals("Bearer assrt-secret", detail.getHeader("Authorization"))
        } }
    }

    @Test fun assrtTopLevelTextSupportsUtf16AndGbkWithoutLeakingLink() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            for (charset in listOf(Charsets.UTF_16, charset("GB18030"))) {
                api.enqueue(assrtSearch("Movie.srt"))
                api.enqueue(assrtDetail("Movie.srt", download.url("/file?token=private").toString()))
                download.enqueue(MockResponse().setBody(Buffer().write(srt.replace("\n", "\r\n").toByteArray(charset))))
                assertEquals(srt, String(providers.download(providers.search(movie).single()).bytes, Charsets.UTF_8))
            }
        } }
    }

    @Test fun assrtTraditionalChineseUsesBig5ForOverlappingLegacyBytes() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            val original = srt.replace("你好", "中文")
            api.enqueue(assrtSearch("Movie.srt", language = "繁體中文"))
            api.enqueue(assrtDetail("Movie.srt", download.url("/subtitle").toString()))
            download.enqueue(MockResponse().setBody(Buffer().write(original.toByteArray(charset("Big5")))))
            assertEquals(original, providers.download(providers.search(movie).single()).bytes.toString(Charsets.UTF_8))
        } }
    }

    @Test fun acceptsOnlyValidatedSupportedTextFormats() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            val ass = "[Script Info]\nTitle: Example\n[Events]\nFormat: Layer, Start, End, Style, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,你好\n"
            val vtt = "WEBVTT\n\n00:01.000 --> 00:02.000\n你好\n"
            for ((extension, text) in listOf("ass" to ass, "ssa" to ass, "vtt" to vtt)) {
                api.enqueue(assrtSearch("Movie.$extension"))
                api.enqueue(assrtDetail("Movie.$extension", download.url("/$extension").toString()))
                download.enqueue(MockResponse().setBody(text))
                val file = providers.download(providers.search(movie).single())
                assertEquals(extension, file.extension)
                assertEquals(text, String(file.bytes, Charsets.UTF_8))
            }
        } }
    }

    @Test fun exactSearchResultNeverOverridesWrongEpisodeAtDownload() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            api.enqueue(assrtSearch("A.Show.S01E02.srt"))
            api.enqueue(assrtDetail("A.Show.S01E03.srt", download.url("/wrong").toString()))
            failure { providers.download(providers.search(episode).single()) }
            assertNull(download.takeRequest(50, TimeUnit.MILLISECONDS))
        } }
    }

    @Test fun zipPackSelectsExactEpisodeAndRejectsWrongOrUnsafeMembers() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            for ((entries, succeeds) in listOf(
                listOf("Show.S01E01.srt" to srt, "folder/Show.S01E02.srt" to srt.replace("你好", "本集")) to true,
                listOf("Show.S01E03.srt" to srt) to false,
                listOf("../Show.S01E02.srt" to srt) to false,
                listOf("unknown.srt" to srt, "unknown2.srt" to srt) to false,
            )) {
                api.enqueue(assrtSearch("A.Show.Season.1"))
                api.enqueue(assrtDetail("season.zip", download.url("/pack").toString()))
                download.enqueue(MockResponse().setBody(Buffer().write(zip(entries))))
                val candidate = providers.search(episode).single()
                if (succeeds) assertTrue(String(providers.download(candidate).bytes, Charsets.UTF_8).contains("本集"))
                else failure { providers.download(candidate) }
            }
        } }
    }

    @Test fun refusesHtmlBinaryOversizeAndZipBombPayloads() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            val payloads = listOf(
                "srt" to "<html>login first</html>".toByteArray(),
                "srt" to (srt + "\u0000").toByteArray(),
                "srt" to (srt + "x".repeat(2 * 1024 * 1024)).toByteArray(),
                "zip" to zip(listOf("Movie.srt" to (srt + "x".repeat(2 * 1024 * 1024)))),
            )
            for ((extension, bytes) in payloads) {
                api.enqueue(assrtSearch("Movie.$extension"))
                api.enqueue(assrtDetail("Movie.$extension", download.url("/payload?secret=hidden").toString()))
                download.enqueue(MockResponse().setBody(Buffer().write(bytes)))
                val candidate = providers.search(movie).single()
                assertSafe(failure { providers.download(candidate) })
            }
        } }
    }

    @Test fun labelsAndDetailsRemoveProviderUrlsAndConfiguredCredentials() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            server.enqueue(assrtSearch("Movie assrt opensubtitles.com assrt-secret https://private.test/signed?key=secret", language = "中 os-secret"))
            osServer.enqueue(json("{\"data\":[]}"))
            val candidate = providers(server, osServer = osServer).search(movie).single()
            assertFalse(candidate.label.contains("assrt"))
            assertFalse(candidate.label.contains("opensubtitles", true))
            assertFalse(candidate.label.contains("http"))
            assertFalse(candidate.detail.orEmpty().contains("os-secret"))
        } }
    }

    @Test fun normalizedUtf8CannotExceedCacheLimit() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            api.enqueue(assrtSearch("Movie.srt"))
            api.enqueue(assrtDetail("Movie.srt", download.url("/gbk").toString()))
            // GB18030 fits the input limit, but UTF-8 expansion exceeds the cache limit.
            download.enqueue(MockResponse().setBody(Buffer().write((srt + "中".repeat(750_000)).toByteArray(charset("GB18030")))))
            failure { providers.download(providers.search(movie).single()) }
        } }
    }

    private fun providers(server: MockWebServer, assrt: String = "assrt-secret", os: String = "os-secret",
        client: OkHttpClient = OkHttpClient(), osServer: MockWebServer = server) =
        OnlineSubtitleProviders(assrt, os, client, server.url("/v1/"), osServer.url("/api/v1/"))
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun assrtEmpty() = json("""{"status":0,"sub":{"subs":[]}}""")
    private fun assrtSearch(name: String, language: String = "简体中文") = json(
        """{"status":0,"sub":{"subs":[{"id":123456,"videoname":"$name","subtype":"srt","lang":{"desc":"$language"}}]}}""")
    private fun assrtDetail(name: String, url: String, members: String = "") = json(
        """{"status":0,"sub":{"subs":[{"id":123456,"filename":"$name","url":"$url","filelist":[$members]}]}}""")
    private fun osSearch(name: String, language: String = "en", feature: String = "\"title\":\"Movie\"") = json(
        """{"data":[{"id":"1","attributes":{"release":"$name","language":"$language","feature_details":{$feature},"files":[{"file_id":42,"file_name":"$name.srt"}]}}]}""")
    private suspend fun failure(block: suspend () -> Any?): IOException {
        try { block() } catch (error: IOException) { return error }
        throw AssertionError("Expected IOException")
    }
    private fun assertSafe(error: IOException) {
        for (cause in generateSequence(error as Throwable?) { it.cause }) {
            assertFalse(cause.toString().contains("secret"))
            assertFalse(cause.toString().contains("http"))
        }
    }
    private fun zip(entries: List<Pair<String, String>>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
