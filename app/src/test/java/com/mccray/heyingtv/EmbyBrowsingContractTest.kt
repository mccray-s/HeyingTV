package com.mccray.heyingtv

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue

class EmbyBrowsingContractTest {
    @Test fun configuredHomeKeepsOrderAndSpotlightAndPagesPastOtherMedia() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/System/Info/Public" -> json("""{"Version":"4.10.2.0"}""")
            "/prefix/Users/user/HomeSections" -> json("""[
                {"Id":"resume","Name":"正在看","SectionType":"resume"},
                {"Id":"spotlight","CustomName":"周末电影","ViewType":"Spotlight"},
                {"Id":"audio","SectionType":"resumeaudio"},
                {"Id":"library","Name":"我的媒体","SectionType":"userviews","ScrollDirection":"Vertical"}
            ]""")
            "/prefix/Users/user/Sections/resume/Items" -> if (requestUrl?.queryParameter("StartIndex") == "0") {
                json("""{"TotalRecordCount":2,"Items":[{"Id":"audio","Name":"播客","Type":"Audio"}]}""")
            } else json("""{"TotalRecordCount":2,"Items":[{"Id":"movie","Name":"影片","Type":"Movie","CommunityRating":8.4}]}""")
            "/prefix/Users/user/Sections/library/Items" -> json("""{"TotalRecordCount":2,"Items":[
                {"Id":"films","Name":"电影","Type":"CollectionFolder","CollectionType":"movies","ChildCount":106},
                {"Id":"music","Name":"音乐","Type":"CollectionFolder","CollectionType":"music"}
            ]}""")
            else -> json("{}", 404)
        }
    }) { client ->
        val sections = client.homeSections().sections
        assertEquals(listOf("resume", "spotlight", "library"), sections.map { it.id })
        assertEquals(EmbySectionKind.SPOTLIGHT, sections[1].kind)
        assertEquals("周末电影", sections[1].title)
        assertTrue(sections[2].vertical)
        val libraries = client.sectionItems(sections[2], 0, 2).items
        assertEquals(listOf("films"), libraries.map { it.id })
        assertEquals(EmbyKind.LIBRARY, libraries.single().kind)
        assertEquals(106, libraries.single().childCount)
        val first = client.sectionItems(sections.first(), 0, 1)
        assertTrue(first.items.isEmpty())
        assertTrue(first.hasMore)
        val last = client.sectionItems(sections.first(), first.consumed, 1)
        assertEquals(8.4f, last.items.single().rating)
        assertFalse(last.hasMore)
    }

    @Test fun cardBadgesKeepLibraryCountsSeparateFromUnwatchedEpisodes() = withEmby({
        when (val path = requestUrl?.encodedPath) {
            "/prefix/Users/user/Views" -> json("""{"Items":[
                {"Id":"library","Name":"动画","Type":"UserView","ChildCount":12,"UserData":{"UnplayedItemCount":86}},
                {"Id":"empty","Name":"空片库","Type":"UserView","ChildCount":0}
            ]}""")
            "/prefix/Items" -> {
                val fields = requestUrl?.queryParameter("Fields").orEmpty().split(",")
                if (!fields.containsAll(listOf("Status", "EndDate")) || requestUrl?.queryParameter("EnableUserData") != "true") {
                    json("{}", 400)
                } else json("""{"Items":[
                    {"Id":"series","Name":"连载","Type":"Series","ProductionYear":2018,"Status":"Continuing",
                        "ChildCount":2,"UserData":{"UnplayedItemCount":153}},
                    {"Id":"finished","Name":"完结","Type":"Series","ProductionYear":2021,"EndDate":"2024-04-06T00:00:00Z",
                        "Status":"Ended","ChildCount":3,"UserData":{"UnplayedItemCount":0}},
                    {"Id":"movie","Name":"电影","Type":"Movie","CommunityRating":8.8,"ChildCount":2,"UserData":{"UnplayedItemCount":1}},
                    {"Id":"missing","Name":"暂无进度","Type":"Series","ChildCount":2}
                ]}""")
            }
            "/prefix/Shows/series/Seasons" -> json("""{"Items":[
                {"Id":"season","Name":"第一季","Type":"Season","ChildCount":24,"UserData":{"UnplayedItemCount":7}}
            ]}""")
            else -> error("Unexpected route: $path")
        }
    }) { client ->
        val (library, empty) = client.libraries()
        assertEquals(12, library.childCount)
        assertNull(library.unplayedEpisodeCount)
        assertNull(empty.childCount)
        val (series, finished, movie, missing) = client.browse(0, 18).items
        assertEquals(153, series.unplayedEpisodeCount)
        assertNull(series.childCount)
        assertTrue(series.seriesContinuing)
        assertEquals(2024, finished.seriesEndYear)
        assertFalse(finished.seriesContinuing)
        assertNull(finished.unplayedEpisodeCount)
        assertEquals(8.8f, movie.rating)
        assertNull(movie.childCount)
        assertNull(movie.unplayedEpisodeCount)
        assertNull(missing.unplayedEpisodeCount)
        assertEquals(7, client.seasons(series.id).single().unplayedEpisodeCount)
    }

    @Test fun legacySettingsPreserveHiddenSectionsAndOrdering() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/DisplayPreferences/usersettings" -> json("""{"CustomPrefs":{"homesection0":"resume","homesection1":"none","homesection3":"mymedia"}}""")
            else -> json("{}", 404)
        }
    }) { client ->
        assertEquals(listOf(EmbySectionKind.CONTINUE, EmbySectionKind.LIBRARIES), client.homeSections().sections.map { it.kind })
    }

    @Test fun emby49UsesLegacyPreferencesWithoutCallingTheUnsupportedHomepageApi() {
        val routes = ConcurrentLinkedQueue<String>()
        withEmby({
            val path = checkNotNull(requestUrl).encodedPath
            routes.add(path)
            when (path) {
                "/prefix/System/Info/Public" -> json("""{"Version":"4.9.5.0"}""")
                "/prefix/DisplayPreferences/usersettings" -> json("""{"CustomPrefs":{}}""")
                "/prefix/Users/user/HomeSections" -> json("{}", 500)
                else -> json("{}", 404)
            }
        }) { client ->
            repeat(2) {
                val result = client.homeSections()
                assertTrue(result.defaultLayout)
                assertNull(result.warning)
            }
            assertEquals(listOf("/prefix/System/Info/Public", "/prefix/DisplayPreferences/usersettings",
                "/prefix/DisplayPreferences/usersettings"), routes.toList())
        }
    }

    @Test fun homeWarningStillMeansAFailureInAnAvailableConfigurationApi() {
        for (modern in listOf(false, true)) {
            withEmby({
                when (requestUrl?.encodedPath) {
                    "/prefix/System/Info/Public" -> json("""{"Version":"${if (modern) "4.10.0.1" else "4.9.5.0"}"}""")
                    "/prefix/Users/user/HomeSections" -> json("{}", 500)
                    "/prefix/DisplayPreferences/usersettings" -> if (modern) json("""{"CustomPrefs":{}}""") else json("{}", 500)
                    else -> json("{}", 404)
                }
            }) { client ->
                val result = client.homeSections()
                assertTrue(result.defaultLayout)
                assertTrue(result.warning?.contains("默认栏目") == true)
            }
        }
    }

    @Test fun unavailableHomeConfigurationShowsThirtyRecentItemsPerLibraryWithRealCount() = withEmby({
        val url = checkNotNull(requestUrl)
        when (url.encodedPath) {
            "/prefix/Users/user/HomeSections" -> json("{}", 500)
            "/prefix/Users/user/Views" -> json("""{"Items":[{"Id":"films","Name":"电影"},{"Id":"shows","Name":"电视剧"}]}""")
            "/prefix/Items" -> {
                if (url.queryParameter("ParentId") != "films" || url.queryParameter("SortBy") != "DateCreated" ||
                    url.queryParameter("SortOrder") != "Descending" || url.queryParameter("Recursive") != "true") {
                    json("{}", 400)
                } else {
                    val start = checkNotNull(url.queryParameter("StartIndex")).toInt()
                    val limit = checkNotNull(url.queryParameter("Limit")).toInt()
                    val entries = (start until minOf(start + limit, 84)).joinToString(",") {
                        """{"Id":"film-$it","Name":"影片 $it","Type":"Movie"}"""
                    }
                    json("""{"Items":[$entries],"TotalRecordCount":84}""")
                }
            }
            else -> json("{}", 404)
        }
    }) { client ->
        val result = client.homeSections()
        assertTrue(result.warning?.contains("默认栏目") == true)
        assertTrue(result.sections.any { it.kind == EmbySectionKind.LIBRARIES })
        assertTrue(result.sections.any { it.kind == EmbySectionKind.SPOTLIGHT })
        val libraries = result.sections.single { it.kind == EmbySectionKind.LIBRARIES }
        val loaded = client.sectionItems(libraries, 0, 18)
        val sections = applyHomeSection(Dashboard(result.sections, defaultLayout = result.defaultLayout),
            libraries.copy(items = loaded.items, loaded = true, totalCount = loaded.totalCount))
        val previews = sections.filter { it.latestLibrary != null }
        assertEquals(listOf("films", "shows"), previews.map { it.latestLibrary?.id })
        assertEquals(listOf("电影", "电视剧"), previews.map { it.title })
        assertTrue(previews.none { it.vertical })
        val preview = client.sectionItems(previews.first(), 0, 18)
        assertEquals(30, preview.items.size)
        assertEquals(84, preview.totalCount)
        assertFalse(preview.hasMore)
        val full = listOf(0, 36, 72).map { client.browse(it, 36, parentId = "films", recent = true) }
        assertEquals(listOf(36, 36, 12), full.map { it.consumed })
        assertEquals(listOf(true, true, false), full.map { it.hasMore })
        assertTrue(full.all { it.totalCount == 84 })
        assertEquals((0 until 84).map { "film-$it" }, full.flatMap { page -> page.items.map { it.id } })
    }

    @Test fun libraryMediaViewFlattensFilmsWithoutChangingFolderNavigation() = withEmby({
        val url = checkNotNull(requestUrl)
        when {
            url.encodedPath != "/prefix/Items" || url.queryParameter("ParentId") != "library" -> json("{}", 404)
            url.queryParameter("Recursive") == "false" &&
                url.queryParameter("IncludeItemTypes").orEmpty().split(',').contains("Folder") ->
                json("""{"Items":[{"Id":"folder","Name":"影片目录","Type":"Folder","ChildCount":1}],"TotalRecordCount":1}""")
            url.queryParameter("Recursive") == "true" && url.queryParameter("GroupItemsIntoCollections") == "false" &&
                url.queryParameter("IncludeItemTypes") == "Movie,Series,Video" ->
                json("""{"Items":[{"Id":"film","Name":"影片","Type":"Movie","ImageTags":{"Primary":"cover"}}],"TotalRecordCount":1}""")
            else -> json("{}", 400)
        }
    }) { client ->
        val folder = client.browse(0, 18, parentId = "library", folderView = true).items.single()
        assertEquals(EmbyKind.LIBRARY, folder.kind)
        assertNull(folder.poster)
        val media = client.browse(0, 18, parentId = "library", folderView = false).items.single()
        assertEquals(EmbyKind.MOVIE, media.kind)
        assertEquals(EmbyArtworkRef("film", "Primary", "cover"), media.poster)
    }

    @Test fun folderCoverUsesAnAdvertisedChildImageAndReusesLookups() {
        val lookups = ConcurrentLinkedQueue<String>()
        withEmby({
            val url = checkNotNull(requestUrl)
            val parent = url.queryParameter("ParentId").orEmpty()
            lookups.add(parent)
            if (url.encodedPath != "/prefix/Items" || url.queryParameter("Recursive") != "true" ||
                url.queryParameter("Limit") != "4" || url.queryParameter("EnableImageTypes") != "Primary,Thumb,Backdrop") {
                json("{}", 400)
            } else if (parent == "empty") json("""{"Items":[]}""")
            else json("""{"Items":[{"Id":"no-cover","Type":"Movie"},
                {"Id":"child","Type":"Movie","ImageTags":{"Primary":"child-tag"}}]}""")
        }) { client ->
            repeat(2) {
                assertEquals(EmbyArtworkRef("child", "Primary", "child-tag"), client.folderArtwork("folder"))
                assertNull(client.folderArtwork("empty"))
            }
            assertEquals(listOf("folder", "empty"), lookups.toList())
        }
    }

    @Test fun legacyLatestUsesViewsOrderAndLibraryExclusionsAtConfiguredSlot() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/DisplayPreferences/usersettings" -> json("""{"CustomPrefs":{"homesection0":"mymedia","homesection1":"resume","homesection3":"latestmedia"}}""")
            "/prefix/Users/user" -> json("""{"Configuration":{"LatestItemsExcludes":["hidden"]}}""")
            "/prefix/Users/user/Views" -> json("""{"Items":[{"Id":"b","Name":"B"},{"Id":"hidden","Name":"Hidden"},{"Id":"a","Name":"A"}]}""")
            else -> json("{}", 404)
        }
    }) { client ->
        val configuration = client.homeSections()
        val placeholder = configuration.sections.last()
        val loaded = client.sectionItems(placeholder, 0, 18)
        val resolved = applyHomeSection(Dashboard(configuration.sections), placeholder.copy(items = loaded.items, loaded = true))
        assertEquals(listOf("legacy:libraries", "legacy:resume", "legacy:library:b", "legacy:library:a"), resolved.map { it.id })
        assertFalse(configuration.defaultLayout)
    }

    @Test fun unavailableViewsDoesNotPreventIndependentDefaultSections() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Users/user/HomeSections" -> json("{}", 500)
            "/prefix/Users/user/Views" -> json("{}", 500)
            "/prefix/Items" -> json("""{"Items":[{"Id":"movie","Name":"影片","Type":"Movie"}]}""")
            else -> json("{}", 404)
        }
    }) { client ->
        val result = client.homeSections()
        assertTrue(result.defaultLayout)
        val (spotlight, libraries, resume) = result.sections
        assertEquals(500, (runCatching { client.sectionItems(libraries, 0, 18) }.exceptionOrNull() as EmbyException).status)
        assertEquals("movie", client.sectionItems(spotlight, 0, 8).items.single().id)
        assertEquals("movie", client.sectionItems(resume, 0, 18).items.single().id)
        assertNull(client.sectionItems(EmbyHomeSection("preview", "", EmbySectionKind.POSTERS,
            latestLibrary = EmbyItem("films", "films", 0)), 0, 18).totalCount)
    }

    @Test fun homeAuthenticationFailureIsNotReplacedByDefaults() = withEmby({
        if (requestUrl?.encodedPath == "/prefix/Users/user/HomeSections") json("{}", 401)
        else json("""{"CustomPrefs":{"homesection0":"mymedia"}}""")
    }) { client ->
        assertEquals(401, (runCatching { client.homeSections() }.exceptionOrNull() as EmbyException).status)
    }

    @Test fun searchesAndSeasonsSendScopedQueriesFromFirstPage() = withEmby({
        val url = checkNotNull(requestUrl)
        val term = when (url.encodedPath) {
            "/prefix/Items" -> url.queryParameter("SearchTerm")
            "/prefix/Shows/show/Episodes" -> url.queryParameter("SeasonId")
            else -> null
        } ?: return@withEmby json("{}", 400)
        val start = url.queryParameter("StartIndex")
        json("""{"Items":[{"Id":"$term-$start","Name":"媒体","Type":"Episode"}]}""")
    }) { client ->
        assertEquals("alpha-36", client.browse(36, 36, term = "alpha").items.single().id)
        assertEquals("second-0", client.browse(0, 36, term = "second").items.single().id)
        assertEquals("one-36", client.episodes("show", "one", 36, 36).items.single().id)
        assertEquals("two-0", client.episodes("show", "two", 0, 36).items.single().id)
    }

    @Test fun detailsReadCastAndServerFavoriteStateWithoutInventingRating() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Users/user/Items/item" -> json("""{"Id":"item","Name":"实际影片","Type":"Movie","CommunityRating":0,"Overview":"内容介绍",
                "UserData":{"IsFavorite":true},"People":[{"Id":"person","Name":"演员甲","Role":"角色甲","Type":"Actor","PrimaryImageTag":"thumb"},
                {"Id":"director","Name":"导演乙","Type":"Director"}],"OfficialRating":"TV-MA","MediaSources":[
                {"Id":"a","MediaStreams":[{"Type":"Video","Width":3840,"VideoRangeType":"HDR10"},{"Type":"Audio","Codec":"eac3"}]},
                {"Id":"b","MediaStreams":[{"Type":"Video","Width":1920,"VideoRangeType":"DOVI"},{"Type":"Audio","ExtendedCodec":"eac3_atmos"}]},
                {"Id":"c","Type":"Placeholder"}]}""")
            "/prefix/Users/user/FavoriteItems/item" -> json("""{"IsFavorite":${method == "POST"}}""")
            "/prefix/Items/item/Similar" -> json("""{"Items":[{"Id":"related","Name":"另一部影片","Type":"Movie"}],"TotalRecordCount":1}""")
            else -> json("{}", 404)
        }
    }) { client ->
        val detail = client.detailPage("item")
        assertEquals("内容介绍", detail.item.overview)
        assertTrue(detail.item.favorite)
        assertNull(detail.item.rating)
        assertEquals("TV-MA", detail.officialRating)
        assertEquals(mapOf("a" to listOf("4K", "HDR10"), "b" to listOf("Dolby Vision", "Dolby Atmos")),
            detail.videoVersions?.options?.associate { it.id to it.sourceBadges })
        assertEquals(EmbyPerson("person", "演员甲", "角色甲", EmbyArtworkRef("person", "Primary", "thumb")), detail.cast.single())
        assertTrue(client.setFavorite("item", true))
        assertFalse(client.setFavorite("item", false))
        assertEquals("related", client.similar("item").single().id)
    }

    @Test fun videoVersionDiscoveryIgnoresDuplicatesAndUnavailableSources() = withEmby({
        if (method != "GET") json("{}", 405)
        else when (requestUrl?.encodedPath) {
            "/prefix/Items/single/PlaybackInfo" -> json("""{"MediaSources":[{"Id":"a"},{"Id":"a"},{"Id":"b","Type":"Placeholder"}]}""")
            "/prefix/Items/multi/PlaybackInfo" -> json("""{"MediaSources":[{"Id":"a"},{"Id":"b","MediaStreams":[{"Type":"Video","Width":3840,"Height":2160,"Codec":"hevc"}]},{"Id":"c","RequiresOpening":true}]}""")
            else -> json("""{"MediaSources":[]}""")
        }
    }) { client ->
        assertTrue(client.videoVersions("empty").isEmpty())
        assertEquals(listOf("a"), client.videoVersions("single").map { it.id })
        val versions = client.videoVersions("multi")
        assertEquals(listOf("a", "b"), versions.map { it.id })
        assertTrue(versions.last().label.contains("3840×2160"))
    }

    @Test fun aSourceOnlyRequestsVideoEncodingAfterExplicitConsent() {
        val codecs = ConcurrentLinkedQueue<String>()
        val requestedTicks = ConcurrentLinkedQueue<Long>()
        withEmby({
            val url = checkNotNull(requestUrl)
            when (url.encodedPath) {
                "/prefix/Items/item/PlaybackInfo" -> {
                    val payload = JSONObject(body.readUtf8())
                    requestedTicks.add(payload.getLong("StartTimeTicks"))
                    val direct = payload.optBoolean("EnableDirectPlay")
                    json("""{"PlaySessionId":"session","MediaSources":[
                        {"Id":"same","Container":"mp4","SupportsDirectPlay":$direct,"SupportsTranscoding":true,
                         "TranscodingUrl":"Videos/item/master.m3u8?VideoCodec=h264",
                         "MediaStreams":[{"Type":"Video","Codec":"h264"}]},
                        {"Id":"same","Type":"Default"},{"Id":"unused","Type":"Grouping"}]}""")
                }
                "/prefix/Videos/item/stream" -> {
                    codecs.add(if (url.queryParameter("Static") == "true") "static" else "unexpected")
                    json("{}")
                }
                "/prefix/Videos/item/master.m3u8" -> {
                    val codec = url.queryParameter("VideoCodec").orEmpty()
                    codecs.add(codec)
                    if (codec == "copy") MockResponse().setResponseCode(302).setHeader("Location", "child.m3u8?VideoCodec=h264")
                    else json("{}")
                }
                "/prefix/Videos/item/child.m3u8" -> {
                    codecs.add("child-encoding")
                    json("{}")
                }
                else -> json("{}", 404)
            }
        }) { client ->
            val item = EmbyItem("item", "测试影片", 42_000)
            val profile = JSONObject("""{"DirectPlayProfiles":[{"VideoCodec":"h264"}]}""")
            val direct = checkNotNull(client.offers(item, profile).single().stream)
            fun request(stream: EmbyStream) = client.mediaClientFor(stream)
                .newCall(Request.Builder().url(stream.url).build()).execute().use { it.code }
            assertEquals(EmbyMethod.DirectPlay, direct.method)
            assertEquals(200, request(direct))
            val copy = checkNotNull(client.offers(item, profile, "same", EmbyMethod.DirectStream).single().stream)
            assertEquals("copy", copy.url.queryParameter("VideoCodec"))
            assertThrows(EmbyException::class.java) { request(copy) }
            assertEquals(listOf("static", "copy"), codecs.toList())
            val transcode = checkNotNull(client.offers(item, profile, "same", EmbyMethod.Transcode).single().stream)
            assertEquals(200, request(transcode))
            assertEquals(listOf("static", "copy", "h264"), codecs.toList())
            assertEquals(listOf(420_000_000L, 420_000_000L, 420_000_000L), requestedTicks.toList())
            assertEquals(42_000L, transcode.startPositionMs)
        }
    }

    @Test fun changingVersionOrAudioNeverEnablesVideoEncodingWithoutConsent() = withEmby({
        val payload = JSONObject(body.readUtf8())
        val source = payload.optString("MediaSourceId", "second")
        val direct = source == "first"
        val audio = payload.optInt("AudioStreamIndex", 1)
        json("""{"PlaySessionId":"session","MediaSources":[{"Id":"$source","Container":"mp4","SupportsDirectPlay":$direct,
            "SupportsTranscoding":true,"TranscodingUrl":"Videos/item/master.m3u8?VideoCodec=h264&AudioStreamIndex=$audio",
            "MediaStreams":[{"Type":"Video","Codec":"h264"},{"Type":"Audio","Index":1,"Codec":"aac","Language":"eng"},
            {"Type":"Audio","Index":2,"Codec":"aac","Language":"fra"},{"Type":"Subtitle","Index":3,"Codec":"srt","IsExternal":true}]}]}""")
    }) { client ->
        val item = EmbyItem("item", "影片", 42_000)
        val profile = JSONObject("""{"DirectPlayProfiles":[{"VideoCodec":"h264"}]}""")
        val first = checkNotNull(client.offers(item, profile, "first", choice = EmbyTrackChoice(2, 3)).single().stream)
        assertEquals(EmbyMethod.DirectPlay, first.method)
        assertEquals("true", first.url.queryParameter("Static"))
        assertEquals("/prefix/Videos/item/first/Subtitles/3/Stream.srt", first.tracks.last().sidecar?.encodedPath)
        val second = checkNotNull(client.offers(item, profile, "second", choice = EmbyTrackChoice(2, SubtitleOff)).single().stream)
        assertEquals(EmbyMethod.DirectStream, second.method)
        assertEquals("copy", second.url.queryParameter("VideoCodec"))
        assertEquals("2", second.url.queryParameter("AudioStreamIndex"))
        assertEquals(42_000L, second.startPositionMs)
    }

    @Test fun nextEpisodeNegotiationDoesNotEnableRemuxingOrTranscoding() = withEmby({
        assertEquals("/prefix/Items/next/PlaybackInfo", requestUrl?.encodedPath)
        val payload = JSONObject(body.readUtf8())
        assertTrue(payload.getBoolean("EnableDirectPlay"))
        assertFalse(payload.getBoolean("EnableDirectStream"))
        assertFalse(payload.getBoolean("EnableTranscoding"))
        assertFalse(payload.getBoolean("AutoOpenLiveStream"))
        assertEquals(0L, payload.getLong("StartTimeTicks"))
        json("""{"PlaySessionId":"next-session","MediaSources":[
            {"Id":"local","Protocol":"File","Container":"mkv","Path":"/shows/next.mkv","SupportsDirectPlay":true},
            {"Id":"remote","Protocol":"Http","IsRemote":true,"SupportsDirectPlay":true},
            {"Id":"hls","Protocol":"File","Container":"hls","SupportsDirectPlay":true},
            {"Id":"remux","Protocol":"File","Container":"mp4","SupportsTranscoding":true,
                "TranscodingUrl":"Videos/next/master.m3u8?VideoCodec=copy"}
        ]}""")
    }) { client ->
        val offers = client.offers(EmbyItem("next", "下一集", 4_200, EmbyKind.EPISODE).forQueuePlayback(),
            JSONObject(), forPreload = true)
        assertEquals(listOf("local"), offers.filter { it.stream?.preloadEligible == true }.map { it.sourceId })
        val direct = checkNotNull(offers.first().stream)
        assertEquals("true", direct.url.queryParameter("Static"))
        assertEquals("next-session", direct.playSessionId)
        assertNull(offers.single { it.sourceId == "remux" }.stream)
    }

    @Test fun playbackInfoKeepsSelectedSourceMetadataSeparateFromDeliveryAndPrivatePaths() = withEmby({
        json("""{"PlaySessionId":"session","MediaSources":[
            {"Id":"other","Container":"mkv","SupportsDirectPlay":true,
             "MediaStreams":[{"Type":"Video","Width":1280,"Height":720,"Codec":"h264"}]},
            {"Id":"selected","Container":"mkv","SupportsTranscoding":true,
             "TranscodingUrl":"Videos/item/master.m3u8?VideoCodec=h264",
             "MediaStreams":[{"Type":"Video","Codec":"hevc","Width":3840,"Height":2160,"RealFrameRate":0,
                 "AverageFrameRate":23.976024,"VideoRange":"HDR","VideoRangeType":"HDR10","BitDepth":10,
                 "ColorTransfer":"smpte2084","ColorPrimaries":"/private/source.mkv"}]}
        ]}""")
    }) { client ->
        val source = checkNotNull(client.offers(EmbyItem("item", "影片", 0), JSONObject(),
            "selected", EmbyMethod.Transcode).single().stream?.sourceVideo)
        assertEquals(EmbySourceVideo("hevc", 3840, 2160, 23.976024, "HDR · HDR10", "smpte2084", 10), source)
    }

    @Test fun cacheRevisionAuthorizationFailureIsNotTreatedAsAnUncachedSuccess() {
        for (status in listOf(401, 500)) {
            withEmby({
                when (requestUrl?.encodedPath) {
                    "/prefix/Users/user/Items/item" -> json("{}", status)
                    "/prefix/Items/item/PlaybackInfo" -> json("""{"PlaySessionId":"session","MediaSources":[
                        {"Id":"direct","Container":"mp4","SupportsDirectPlay":true}
                    ]}""")
                    else -> json("{}", 404)
                }
            }) { client ->
                val result = runCatching {
                    client.offers(EmbyItem("item", "影片", 0), JSONObject(), diskCacheEnabled = true)
                }
                if (status == 401) assertEquals(401, (result.exceptionOrNull() as? EmbyException)?.status)
                else {
                    val stream = checkNotNull(result.getOrThrow().single().stream)
                    assertEquals(EmbyMethod.DirectPlay, stream.method)
                    assertNull(stream.diskCacheKey)
                }
            }
        }
    }

    private fun withEmby(handle: RecordedRequest.() -> MockResponse, check: suspend (EmbyClient) -> Unit) {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.getHeader("X-Emby-Token") == "test-session") request.handle()
                    else json("{}", 401)
            }
            server.start()
            val client = EmbyClient.restore(EmbySession(server.url("/prefix/"), "user", "test-session"), "test", "Test TV")
            runBlocking { check(client) }
        }
    }

    private fun json(body: String, status: Int = 200): MockResponse =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)
}
