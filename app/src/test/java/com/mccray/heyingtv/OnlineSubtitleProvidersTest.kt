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
            assertEquals(listOf("zh-Hans", "en"), results.candidates.map { it.language })
            assertEquals(setOf("assrt:123456", "os:42"), results.candidates.map { it.id }.toSet())
            assertFalse(results.incomplete)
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
            assertEquals("os:42:1:2", result.candidates.single().id)
            assertFalse(result.incomplete)
            assertEquals("/api/v1/subtitles?imdb_id=12345&languages=en%2Cze%2Czh-ca%2Czh-cn%2Czh-tw", server.takeRequest().path)
        }
    }

    @Test fun titleEpisodeQueryUsesBothCoordinatesAndDiscardsWrongOrAmbiguousEpisode() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            server.enqueue(assrtSearch("A.Show.S01E03.srt"))
            osServer.enqueue(osSearch("A.Show.S01E02", feature = "\"season_number\":1,\"episode_number\":3"))
            assertTrue(providers(server, osServer = osServer).search(episode).candidates.isEmpty())
            assertEquals("A Show S01E02", server.takeRequest().requestUrl!!.queryParameter("q"))
            val request = osServer.takeRequest()
            assertEquals(listOf("episode_number", "languages", "query", "season_number"),
                (0 until request.requestUrl!!.querySize).map { request.requestUrl!!.queryParameterName(it) })
            server.enqueue(assrtSearch("A.Show.S01E02E03.srt"))
            assertTrue(providers(server, os = "").search(episode).candidates.isEmpty())
        } }
    }

    @Test fun noCredentialsDoesNotIssueAnyRequests() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val providers = providers(server, assrt = " ", os = "")
            assertFalse(providers.configured)
            val result = providers.search(movie)
            assertTrue(result.candidates.isEmpty())
            assertFalse(result.incomplete)
            assertNull(server.takeRequest(50, TimeUnit.MILLISECONDS))
        }
    }

    @Test fun connectionTestsUseDraftCredentialsAndNeverDownload() = runBlocking<Unit> {
        MockWebServer().use { assrt -> MockWebServer().use { os ->
            val providers = providers(assrt, osServer = os)
            assrt.enqueue(json("""{"status":0,"user":{"quota":0}}"""))
            os.enqueue(json("""{"data":[]}"""))
            providers.testConnection(OnlineSubtitleProvider.Assrt, "  draft-assrt-secret  ")
            providers.testConnection(OnlineSubtitleProvider.OpenSubtitles, "draft-os-secret")
            val assrtRequest = assrt.takeRequest()
            assertEquals("/v1/user/quota", assrtRequest.path)
            assertEquals("Bearer draft-assrt-secret", assrtRequest.getHeader("Authorization"))
            val osRequest = os.takeRequest()
            assertEquals("/api/v1/subtitles?query=matrix", osRequest.path)
            assertEquals("draft-os-secret", osRequest.getHeader("Api-Key"))
            assertNull(osRequest.getHeader("Authorization"))
            assertEquals(1, assrt.requestCount)
            assertEquals(1, os.requestCount)
            assrt.enqueue(assrtEmpty())
            providers.search(movie, sources = OnlineSubtitleSources())
            assertEquals("Bearer assrt-secret", assrt.takeRequest().getHeader("Authorization"))
        } }
    }

    @Test fun reportsRejectedLimitedAndUnavailableConnectionsWithoutEchoingTheKey() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val providers = providers(server)
            val draft = "draft-secret"
            val cases = listOf(
                Triple(OnlineSubtitleProvider.Assrt, json("""{"status":20001,"message":"draft-secret"}""").setResponseCode(400),
                    OnlineSubtitleFailure.CredentialsRejected),
                Triple(OnlineSubtitleProvider.Assrt, json("""{"status":30900}""").setResponseCode(503), OnlineSubtitleFailure.Limited),
                Triple(OnlineSubtitleProvider.OpenSubtitles, MockResponse().setResponseCode(403), OnlineSubtitleFailure.CredentialsRejected),
                Triple(OnlineSubtitleProvider.OpenSubtitles, MockResponse().setResponseCode(429), OnlineSubtitleFailure.Limited),
                Triple(OnlineSubtitleProvider.OpenSubtitles, MockResponse().setBody("<html>not JSON</html>"), OnlineSubtitleFailure.Service),
            )
            for ((source, response, expected) in cases) {
                server.enqueue(response)
                val error = failure { providers.testConnection(source, draft) }
                assertSafe(error)
                assertEquals(expected, (error as OnlineSubtitleServiceException).failure)
            }
        }
    }

    @Test fun reportsAConnectionFailureAsNetworkInsteadOfNoMatches() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START))
            val error = failure { providers(server).testConnection(OnlineSubtitleProvider.OpenSubtitles, "draft-secret") }
            assertSafe(error)
            assertEquals(OnlineSubtitleFailure.Network, (error as OnlineSubtitleServiceException).failure)
        }
    }

    @Test fun searchAndDownloadRetainActionableProviderErrors() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val providers = providers(server, assrt = "")
            server.enqueue(MockResponse().setResponseCode(403))
            assertEquals(OnlineSubtitleFailure.CredentialsRejected,
                (failure { providers.search(movie) } as OnlineSubtitleServiceException).failure)
            server.enqueue(osSearch("Movie"))
            val candidate = providers.search(movie).candidates.single()
            server.enqueue(MockResponse().setResponseCode(429))
            assertEquals(OnlineSubtitleFailure.Limited,
                (failure { providers.download(candidate) } as OnlineSubtitleServiceException).failure)
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun disabledProviderReceivesNoRequestsEvenWithCredentials() = runBlocking<Unit> {
        MockWebServer().use { assrt -> MockWebServer().use { os ->
            val providers = providers(assrt, osServer = os)
            assrt.enqueue(assrtSearch("Movie.srt"))
            os.enqueue(osSearch("Movie"))
            val onlyAssrt = providers.search(movie, sources = OnlineSubtitleSources())
            assertEquals("assrt:123456", onlyAssrt.candidates.single().id)
            assertNull(os.takeRequest(50, TimeUnit.MILLISECONDS))
            val onlyOs = providers.search(movie, sources = OnlineSubtitleSources(assrt = false, openSubtitles = true))
            assertEquals("os:42", onlyOs.candidates.single().id)
            assertEquals(1, assrt.requestCount)
            val noSources = providers.search(movie, sources = OnlineSubtitleSources(assrt = false))
            assertTrue(noSources.candidates.isEmpty())
            assertEquals(1, assrt.requestCount)
            assertEquals(1, os.requestCount)
        } }
    }

    @Test fun oneServiceFailureDoesNotSuppressOtherResults() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            val providers = providers(server, osServer = osServer)
            server.enqueue(MockResponse().setResponseCode(503))
            osServer.enqueue(osSearch("Movie"))
            val osResult = providers.search(movie)
            assertEquals("os:42", osResult.candidates.single().id)
            assertTrue(osResult.incomplete)
            server.enqueue(assrtSearch("Movie.srt"))
            osServer.enqueue(MockResponse().setResponseCode(429))
            val assrtResult = providers.search(movie)
            assertEquals("assrt:123456", assrtResult.candidates.single().id)
            assertTrue(assrtResult.incomplete)
        } }
    }

    @Test fun emptyPlusFailedIsIncompleteAllFailedThrowsAndBothEmptyAreComplete() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            val providers = providers(server, osServer = osServer)
            server.enqueue(assrtEmpty())
            osServer.enqueue(MockResponse().setResponseCode(500))
            val partial = providers.search(movie)
            assertTrue(partial.candidates.isEmpty())
            assertTrue(partial.incomplete)
            server.enqueue(MockResponse().setResponseCode(503))
            osServer.enqueue(json("{\"data\":[]}"))
            val otherPartial = providers.search(movie)
            assertTrue(otherPartial.candidates.isEmpty())
            assertTrue(otherPartial.incomplete)
            server.enqueue(MockResponse().setResponseCode(403))
            osServer.enqueue(MockResponse().setResponseCode(500))
            failure { providers.search(movie) }
            server.enqueue(assrtEmpty())
            osServer.enqueue(json("{\"data\":[]}"))
            val empty = providers.search(movie)
            assertTrue(empty.candidates.isEmpty())
            assertFalse(empty.incomplete)
        } }
    }

    @Test fun assrtEmptyObjectIsAValidSearchWithNoMatches() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.enqueue(json("""{"status":0,"sub":{"action":"search","result":"succeed","subs":{}}}"""))
            val result = providers(server, os = "").search(movie)
            assertTrue(result.candidates.isEmpty())
            assertFalse(result.incomplete)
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
            val file = providers.download(providers.search(movie).candidates.single())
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
            api.enqueue(assrtSearch("A.Show.Season.1", members =
                """{"f":"A.Show.S01E01.srt"},{"f":"A.Show.S01E02.chs.srt"}"""))
            api.enqueue(assrtDetail("season.rar", download.url("/archive").toString(),
                """{"f":"A.Show.S01E01.srt","url":"${download.url("/wrong")}"},{"f":"A.Show.S01E02.chs.srt","url":"${download.url("/correct")}"}"""))
            download.enqueue(MockResponse().setBody(srt))
            val file = providers.download(providers.search(episode).candidates.single())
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
                assertEquals(srt, String(providers.download(providers.search(movie).candidates.single()).bytes, Charsets.UTF_8))
            }
        } }
    }

    @Test fun assrtUsesTheFileScriptBeforePackageMetadataForAmbiguousLegacyEncoding() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            val original = srt.replace("你好", "中文")
            for ((filename, label, charset) in listOf(
                Triple("Movie.srt", "繁體中文", charset("Big5")),
                Triple("Movie.cht.srt", "简体中文", charset("Big5")),
                Triple("Movie.chs.srt", "繁體中文", charset("GB18030")),
            )) {
                api.enqueue(assrtSearch(filename, language = label))
                api.enqueue(assrtDetail(filename, download.url("/subtitle").toString()))
                download.enqueue(MockResponse().setBody(Buffer().write(original.toByteArray(charset))))
                assertEquals(original, String(providers.download(providers.search(movie).candidates.single()).bytes, Charsets.UTF_8))
            }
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
                val file = providers.download(providers.search(movie).candidates.single())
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
            failure { providers.download(providers.search(episode).candidates.single()) }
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
                val members = """{"f":"folder/Show.S01E02.srt"}"""
                api.enqueue(assrtSearch("A.Show.Season.1", members = members))
                api.enqueue(assrtDetail("season.zip", download.url("/pack").toString(), members))
                download.enqueue(MockResponse().setBody(Buffer().write(zip(entries))))
                val candidate = providers.search(episode).candidates.single()
                if (succeeds) assertTrue(String(providers.download(candidate).bytes, Charsets.UTF_8).contains("本集"))
                else failure { providers.download(candidate) }
            }
        } }
    }

    @Test fun undecodableZipMemberNameIsReportedAsDownloadFailure() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            api.enqueue(assrtSearch("Movie"))
            api.enqueue(assrtDetail("Movie.zip", download.url("/pack").toString()))
            val archive = zip(listOf("字幕/Movie.srt" to srt), charset("GB18030"))
            download.enqueue(MockResponse().setBody(Buffer().write(archive)))
            assertSafe(failure { providers.download(providers.search(movie).candidates.single()) })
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
                val candidate = providers.search(movie).candidates.single()
                assertSafe(failure { providers.download(candidate) })
            }
        } }
    }

    @Test fun labelsAndDetailsRemoveProviderUrlsAndConfiguredCredentials() = runBlocking<Unit> {
        MockWebServer().use { server -> MockWebServer().use { osServer ->
            server.enqueue(assrtSearch("Movie assrt opensubtitles.com assrt-secret https://private.test/signed?key=secret", language = "中 os-secret"))
            osServer.enqueue(json("{\"data\":[]}"))
            val candidate = providers(server, osServer = osServer).search(movie).candidates.single()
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
            failure { providers.download(providers.search(movie).candidates.single()) }
        } }
    }

    @Test fun assrtFiveSeasonCollectionListsAndDownloadsOnlyBoundEpisodeMember() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            val query = OnlineSubtitleQuery("怪奇物语", season = 1, episode = 1)
            val collection = "《怪奇物语》1-5全五季简英双语特效字幕合集.Stranger.Things.S01-S05.BlackTV"
            val filename = "Stranger.Things.S01E01.BlackTV.简英.ass"
            val path = "Season 1/$filename"
            val ass = "[Script Info]\nTitle: Stranger Things\n[Events]\nFormat: Layer, Start, End, Style, Text\nDialogue: 0,0:00:01.00,0:00:02.00,Default,第一集\n"
            api.enqueue(assrtSearch(collection, members = """
                {"f":"Stranger.Things.S05E01.ass"},
                {"f":"Stranger.Things.S01E02.ass"},
                {"f":"Stranger.Things.S01E01-E05.ass"},
                {"f":"$path"}
            """.trimIndent()))
            api.enqueue(assrtDetail("$collection.rar", download.url("/archive").toString(), """
                {"f":"Stranger.Things.S01E01.OtherRelease.ass","url":"${download.url("/other-release")}"},
                {"f":"Stranger.Things.S05E01.ass","url":"${download.url("/wrong-season")}"},
                {"f":"$path","url":"${download.url("/bound-member")}"}
            """.trimIndent()))
            download.enqueue(MockResponse().setBody(ass))
            val result = providers.search(query)
            assertFalse(result.incomplete)
            val candidate = result.candidates.single()
            assertTrue(candidate.label.contains(filename))
            assertFalse(candidate.label.contains(collection))
            assertEquals(path, candidate.reference.memberName)
            val file = providers.download(candidate)
            assertEquals("ass", file.extension)
            assertEquals(ass, String(file.bytes, Charsets.UTF_8))
            assertEquals("/bound-member", download.takeRequest(1, TimeUnit.SECONDS)!!.path)
            assertNull(download.takeRequest(50, TimeUnit.MILLISECONDS))
            assertEquals("/v1/sub/search", api.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
            assertEquals("/v1/sub/detail?id=123456", api.takeRequest(1, TimeUnit.SECONDS)!!.path)
            assertNull(api.takeRequest(50, TimeUnit.MILLISECONDS))
        } }
    }

    @Test fun assrtMissingBoundMemberCannotBeReplacedByAnotherReleaseOfSameEpisode() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, os = "")
            val query = OnlineSubtitleQuery("Stranger Things", season = 1, episode = 1)
            api.enqueue(assrtSearch("Stranger.Things.S01-S05", members =
                """{"f":"Stranger.Things.S01E01.BlackTV.ass"}"""))
            api.enqueue(assrtDetail("Stranger.Things.S01-S05.rar", download.url("/archive").toString(),
                """{"f":"Stranger.Things.S01E01.OtherRelease.ass","url":"${download.url("/other")}"}"""))
            download.enqueue(MockResponse().setBody(
                "[Script Info]\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,另一版本\n"))
            val candidate = providers.search(query).candidates.single()
            failure { providers.download(candidate) }
            assertNull(download.takeRequest(50, TimeUnit.MILLISECONDS))
        } }
    }

    @Test fun assrtCollectionWithoutFilelistIsNotAnEpisodeCandidate() = runBlocking<Unit> {
        MockWebServer().use { api ->
            val providers = providers(api, os = "")
            for (name in listOf("Stranger.Things.S01-S05.BlackTV", "A.Show.Season.1")) {
                api.enqueue(assrtSearch(name))
                val result = providers.search(episode)
                assertTrue(result.candidates.isEmpty())
                assertFalse(result.incomplete)
            }
        }
    }

    @Test fun openSubtitlesStructuredEpisodeDoesNotOverrideCollectionOrWrongFilename() = runBlocking<Unit> {
        MockWebServer().use { api ->
            val providers = providers(api, assrt = "")
            val query = OnlineSubtitleQuery("Stranger Things", season = 1, episode = 1)
            for (filename in listOf("Stranger.Things.S01-S05.srt", "Stranger.Things.S05E01.srt",
                "Stranger.Things.S01E02.srt", "Stranger.Things.1x01-02.srt",
                "Stranger.Things.S01E01E02.srt", "Stranger.Things.S01E01-E05.srt")) {
                api.enqueue(osSearch("Stranger.Things.S01E01",
                    feature = "\"season_number\":1,\"episode_number\":1", filename = filename))
                val result = providers.search(query)
                assertTrue(filename, result.candidates.isEmpty())
                assertFalse(result.incomplete)
            }
        }
    }

    @Test fun openSubtitlesCollectionReleaseKeepsAndDisplaysExplicitSingleEpisodeFilename() = runBlocking<Unit> {
        MockWebServer().use { api ->
            val filename = "Stranger.Things.S01E01-2160p.srt"
            val providers = providers(api, assrt = "")
            api.enqueue(osSearch("Stranger.Things.S01-S05",
                feature = "\"season_number\":1,\"episode_number\":1", filename = filename))
            val result = providers.search(OnlineSubtitleQuery("Stranger Things", season = 1, episode = 1))
            assertFalse(result.incomplete)
            val candidate = result.candidates.single()
            assertTrue(candidate.label.contains(filename))
            assertFalse(candidate.label.contains("S01-S05"))
        }
    }

    @Test fun openSubtitlesWrongStructuredCoordinatesRejectMatchingEpisodeFilename() = runBlocking<Unit> {
        MockWebServer().use { api ->
            val providers = providers(api, assrt = "")
            val query = OnlineSubtitleQuery("Stranger Things", season = 1, episode = 1)
            for (feature in listOf("\"season_number\":5,\"episode_number\":1",
                "\"season_number\":1,\"episode_number\":2")) {
                api.enqueue(osSearch("Stranger.Things.S01E01", feature = feature,
                    filename = "Stranger.Things.S01E01-2160p.srt"))
                val result = providers.search(query)
                assertTrue(result.candidates.isEmpty())
                assertFalse(result.incomplete)
            }
        }
    }

    @Test fun openSubtitlesCollectionDownloadFilenameIsRejectedBeforeFetchingLink() = runBlocking<Unit> {
        MockWebServer().use { api -> MockWebServer().use { download ->
            val providers = providers(api, assrt = "")
            val query = OnlineSubtitleQuery("Stranger Things", season = 1, episode = 1)
            api.enqueue(osSearch("Stranger.Things.S01E01",
                feature = "\"season_number\":1,\"episode_number\":1"))
            api.enqueue(json("""{"file_name":"Stranger.Things.S01-S05.srt","link":"${download.url("/collection")}"}"""))
            download.enqueue(MockResponse().setBody(srt))
            failure { providers.download(providers.search(query).candidates.single()) }
            assertNull(download.takeRequest(50, TimeUnit.MILLISECONDS))
            assertEquals("/api/v1/subtitles", api.takeRequest(1, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
            val request = api.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("/api/v1/download", request.path)
            assertEquals("POST", request.method)
            assertNull(api.takeRequest(50, TimeUnit.MILLISECONDS))
        } }
    }

    private fun providers(server: MockWebServer, assrt: String = "assrt-secret", os: String = "os-secret",
        client: OkHttpClient = OkHttpClient(), osServer: MockWebServer = server) =
        OnlineSubtitleProviders(assrt, os, client, server.url("/v1/"), osServer.url("/api/v1/"))
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun assrtEmpty() = json("""{"status":0,"sub":{"subs":[]}}""")
    private fun assrtSearch(name: String, language: String = "简体中文", members: String? = null) = json(
        """{"status":0,"sub":{"subs":[{"id":123456,"videoname":"$name","subtype":"srt","lang":{"desc":"$language"}${members?.let { ""","filelist":[$it]""" }.orEmpty()}}]}}""")
    private fun assrtDetail(name: String, url: String, members: String = "") = json(
        """{"status":0,"sub":{"subs":[{"id":123456,"filename":"$name","url":"$url","filelist":[$members]}]}}""")
    private fun osSearch(name: String, language: String = "en", feature: String = "\"title\":\"Movie\"",
        filename: String = "$name.srt") = json(
        """{"data":[{"id":"1","attributes":{"release":"$name","language":"$language","feature_details":{$feature},"files":[{"file_id":42,"file_name":"$filename"}]}}]}""")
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
    private fun zip(entries: List<Pair<String, String>>, names: java.nio.charset.Charset = Charsets.UTF_8): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output, names).use { zip ->
            for ((name, text) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
