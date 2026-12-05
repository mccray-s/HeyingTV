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
    @Test fun selectingAnotherEpisodeUpdatesThePlayTargetWithoutBorrowingItsPredecessorsVersion() {
        val series = EmbyItem("series", "剧集", 0, EmbyKind.SERIES)
        val first = EmbyItem("first", "第一集", 27_000, EmbyKind.EPISODE, durationMs = 60_000)
        val second = EmbyItem("second", "第二集", 0, EmbyKind.EPISODE, durationMs = 60_000)
        val missing = second.copy(id = "missing", playable = false)
        val versions = VideoVersions(first.id, listOf(VideoVersion("cut-b", "另一版", emptyList())), "cut-b")
        val original = DetailPage(series, episodes = listOf(first, second, missing), videoVersions = versions)
        assertEquals(first, original.playItem)
        val selected = original.withEpisodeSelected(second.id)
        assertEquals(second, selected.playItem)
        assertNull(selected.videoVersions)
        assertEquals(27_000L, selected.episodes.first().positionMs)
        assertEquals(second, selected.copy(episodes = selected.episodes + first.copy(id = "later")).playItem)
        assertEquals(second, selected.withEpisodeSelected(missing.id).playItem)
        val marked = selected.withPlayedState(second.id, EmbyPlayedState(true, 0))
        assertEquals(second.id, marked.playItem?.id)
        assertTrue(checkNotNull(marked.playItem).played)
        assertEquals(first, marked.episodes.first())
        assertEquals(series, marked.item)
    }

    @Test fun jumpingToLastEpisodeRangeDoesNotChangeTheSelectedPlayTarget() {
        val series = EmbyItem("series", "剧集", 0, EmbyKind.SERIES)
        val first = EmbyItem("first", "第一集", 2_000, EmbyKind.EPISODE)
        val last = EmbyItem("last", "第一百八十一集", 0, EmbyKind.EPISODE)
        val version = VideoVersions(first.id, listOf(VideoVersion("cut-b", "另一版", emptyList())), "cut-b")
        val page = DetailPage(series, episodes = listOf(first), selectedEpisode = first,
            episodeTotalCount = 200, videoVersions = version)
        assertEquals(7, page.episodeRangeCount)
        assertTrue(page.canSelectEpisodeRange(180))
        assertFalse(page.canSelectEpisodeRange(181))
        assertFalse(page.canSelectEpisodeRange(210))
        assertFalse(page.copy(episodeTotalCount = 30).canSelectEpisodeRange(0))
        val lastRange = page.copy(episodeRangeStart = 180, episodes = listOf(last))
        assertEquals(first, lastRange.playItem)
        assertEquals(version, lastRange.videoVersions)
        val selected = lastRange.withEpisodeSelected(last.id)
        assertEquals(last, selected.playItem)
        assertNull(selected.videoVersions)
    }

    @Test fun detailsOnlyOfferResumeWhenThereIsAUsableSavedPosition() {
        val episode = EmbyItem("episode", "一集", 12_000, EmbyKind.EPISODE, durationMs = 60_000)
        assertEquals(12_000L, episode.resumePositionMs)
        assertEquals(12_000L, episode.copy(durationMs = 0).resumePositionMs)
        assertNull(episode.copy(positionMs = 0).resumePositionMs)
        assertNull(episode.copy(positionMs = 60_000).resumePositionMs)
        assertNull(episode.copy(played = true).resumePositionMs)
    }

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

    @Test fun libraryQueriesApplyWholeLibrarySortAndFiltersOnEveryPage() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            val start = checkNotNull(requestUrl).queryParameter("StartIndex")!!.toInt()
            json("""{"Items":[{"Id":"film-$start","Name":"影片 $start","Type":"Movie",
                "UserData":{"Played":false,"IsFavorite":true},"ProductionYear":2024}],
                "TotalRecordCount":100}""")
        }) { client ->
            val query = LibraryQuery(view = LibraryView.Favorites, sort = LibrarySort.Rating, descending = true,
                filters = LibraryFilters(WatchFilter.Unplayed, "科幻 & 奇幻", 2024), collectionType = "movies")
            for (start in listOf(0, 36, 72)) {
                val page = client.browse(start, 36, parentId = "films", libraryQuery = query)
                assertEquals("film-$start", page.items.single().id)
                assertEquals(2024, page.items.single().year)
                assertTrue(page.items.single().favorite)
                assertFalse(page.items.single().played)
                assertTrue(page.hasMore)
                assertEquals(100, page.totalCount)
            }
            assertEquals(listOf("0", "36", "72"), requests.map { it.requestUrl!!.queryParameter("StartIndex") })
            requests.forEach { request ->
                val url = checkNotNull(request.requestUrl)
                assertEquals("/prefix/Items", url.encodedPath)
                assertEquals("user", url.queryParameter("UserId"))
                assertEquals("films", url.queryParameter("ParentId"))
                assertEquals("36", url.queryParameter("Limit"))
                assertEquals("true", url.queryParameter("Recursive"))
                assertEquals("false", url.queryParameter("GroupItemsIntoCollections"))
                assertEquals("Movie,Video", url.queryParameter("IncludeItemTypes"))
                assertEquals("CommunityRating,SortName", url.queryParameter("SortBy"))
                assertEquals("Descending,Ascending", url.queryParameter("SortOrder"))
                assertEquals("true", url.queryParameter("IsFavorite"))
                assertEquals("IsUnplayed", url.queryParameter("Filters"))
                assertEquals("科幻 & 奇幻", url.queryParameter("Genres"))
                assertEquals("2024", url.queryParameter("Years"))
            }
        }
    }

    @Test fun libraryMediaTypesAndSortsUseServerFieldsAndKeepSeriesAsSeries() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            json("""{"Items":[{"Id":"show","Name":"剧集","Type":"Series","IsFolder":true}],
                "TotalRecordCount":1}""")
        }) { client ->
            val fields = listOf(
                LibrarySort.Name to "SortName",
                LibrarySort.Added to "DateCreated,SortName",
                LibrarySort.Released to "PremiereDate,SortName",
                LibrarySort.Rating to "CommunityRating,SortName",
            )
            for ((sort, field) in fields) {
                val page = client.browse(36, 18, parentId = "shows", libraryQuery = LibraryQuery(
                    sort = sort, collectionType = "tvshows", filters = LibraryFilters(watch = WatchFilter.Played)))
                assertEquals(EmbyKind.SERIES, page.items.single().kind)
                val url = checkNotNull(requests.last().requestUrl)
                assertEquals("Series", url.queryParameter("IncludeItemTypes"))
                assertEquals(field, url.queryParameter("SortBy"))
                assertEquals(if (sort == LibrarySort.Name) "Ascending" else "Ascending,Ascending",
                    url.queryParameter("SortOrder"))
                assertEquals("IsPlayed", url.queryParameter("Filters"))
            }
            client.browse(0, 18, parentId = "mixed", libraryQuery = LibraryQuery())
            val mixed = checkNotNull(requests.last().requestUrl)
            assertEquals("Movie,Series,Video", mixed.queryParameter("IncludeItemTypes"))
            assertNull(mixed.queryParameter("Filters"))
            assertNull(mixed.queryParameter("IsFavorite"))
        }
    }

    @Test fun collectionsRemainNavigableAndFoldersKeepLooseFilesWithoutMediaFilters() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            if (requestUrl!!.queryParameter("IncludeItemTypes") == "BoxSet")
                json("""{"Items":[{"Id":"set","Name":"合集","Type":"BoxSet","IsFolder":true,
                    "ImageTags":{"Primary":"set-cover"}}],"TotalRecordCount":1}""")
            else json("""{"Items":[{"Id":"folder","Name":"目录","Type":"Folder"},
                {"Id":"loose","Name":"散装视频","Type":"Video"}],"TotalRecordCount":2}""")
        }) { client ->
            for (view in listOf(LibraryView.Collections, LibraryView.Folders)) {
                val page = client.browse(0, 18, parentId = "films", libraryQuery = LibraryQuery(
                    view = view, sort = LibrarySort.Added, descending = true,
                    filters = LibraryFilters(WatchFilter.Played, "剧情", 2020), collectionType = "movies"))
                assertEquals(EmbyKind.LIBRARY, page.items.first().kind)
                val url = checkNotNull(requests.last().requestUrl)
                assertEquals("films", url.queryParameter("ParentId"))
                assertNull(url.queryParameter("Filters"))
                assertNull(url.queryParameter("Genres"))
                assertNull(url.queryParameter("Years"))
                assertNull(url.queryParameter("IsFavorite"))
                assertEquals("DateCreated,SortName", url.queryParameter("SortBy"))
                if (view == LibraryView.Collections) {
                    assertEquals("true", url.queryParameter("Recursive"))
                    assertEquals(EmbyArtworkRef("set", "Primary", "set-cover"), page.items.single().poster)
                } else {
                    assertEquals("false", url.queryParameter("Recursive"))
                    assertEquals("Movie,Series,Video,Episode,Folder,BoxSet", url.queryParameter("IncludeItemTypes"))
                    assertNull(url.queryParameter("GroupItemsIntoCollections"))
                    assertEquals(EmbyKind.VIDEO, page.items.last().kind)
                }
            }
            assertEquals(2, requests.size)
        }
    }

    @Test fun tabPresenceUsesOneScopedItemWithoutArtworkOrFullItemDecoding() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            if (requestUrl!!.queryParameter("ParentId") == "empty") json("""{"Items":[]}""")
            else json("""{"Items":[{"Id":"present"}]}""")
        }) { client ->
            assertTrue(client.libraryHasItems("films",
                LibraryQuery(view = LibraryView.Collections, collectionType = "movies")))
            assertTrue(client.libraryHasItems("shows",
                LibraryQuery(view = LibraryView.Favorites, collectionType = "tvshows")))
            assertFalse(client.libraryHasItems("empty", LibraryQuery(view = LibraryView.Favorites)))
            assertEquals(3, requests.size)
            requests.forEach { request ->
                val url = checkNotNull(request.requestUrl)
                assertEquals("/prefix/Items", url.encodedPath)
                assertEquals("user", url.queryParameter("UserId"))
                assertEquals("1", url.queryParameter("Limit"))
                assertEquals("false", url.queryParameter("EnableImages"))
                assertEquals("false", url.queryParameter("EnableUserData"))
                assertEquals("false", url.queryParameter("EnableTotalRecordCount"))
                assertNull(url.queryParameter("Fields"))
            }
            assertEquals("BoxSet", requests.first().requestUrl!!.queryParameter("IncludeItemTypes"))
            assertEquals("Series", requests.elementAt(1).requestUrl!!.queryParameter("IncludeItemTypes"))
            assertEquals("true", requests.elementAt(1).requestUrl!!.queryParameter("IsFavorite"))
        }
    }

    @Test fun libraryFacetsReadNewGenrePairsAndTheScopedYearInventory() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            when (requestUrl?.encodedPath) {
                "/prefix/Items/Filters2" -> json("""{"Genres":[{"Name":"科幻","Id":17},{"Name":"剧情","Id":18}]}""")
                "/prefix/Years" -> json("""{"Items":[{"Name":"1999"},{"ProductionYear":2024},{"Name":"2024"}]}""")
                else -> json("{}", 404)
            }
        }) { client ->
            assertEquals(LibraryFacets(listOf("剧情", "科幻"), listOf(2024, 1999)),
                client.libraryFacets("films", "movies"))
            assertEquals(listOf("/prefix/Items/Filters2", "/prefix/Years"), requests.map { it.requestUrl!!.encodedPath })
            assertTrue(requests.all { request ->
                val url = checkNotNull(request.requestUrl)
                url.queryParameter("UserId") == "user" && url.queryParameter("ParentId") == "films" &&
                    url.queryParameter("IncludeItemTypes") == "Movie,Video" && request.getHeader("Accept") == "application/json"
            })
            assertEquals("true", requests.last().requestUrl!!.queryParameter("Recursive"))
        }
    }

    @Test fun libraryFacetsFallBackToLegacyAggregateOnOlderServers() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Items/Filters2" -> json("{}", 404)
            "/prefix/Items/Filters" -> if (requestUrl!!.queryParameter("IncludeItemTypes") == "Series")
                json("""{"Genres":["喜剧","喜剧"],"Years":[2023]}""") else json("{}", 400)
            else -> json("{}", 404)
        }
    }) { client ->
        assertEquals(LibraryFacets(listOf("喜剧"), listOf(2023)), client.libraryFacets("shows", "tvshows"))
    }

    @Test fun libraryFacetsFallBackToBothInventoriesWhenAggregatesAreNotUsable() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Items/Filters2" -> json("<html>not an API</html>").setHeader("Content-Type", "text/html")
            "/prefix/Items/Filters" -> json("""{"Tags":[]}""")
            "/prefix/Genres" -> json("""{"Items":[{"Id":"genre","Name":"动作"}]}""")
            "/prefix/Years" -> json("""{"Items":[{"Name":"2018"}]}""")
            else -> json("{}", 404)
        }
    }) { client ->
        assertEquals(LibraryFacets(listOf("动作"), listOf(2018)), client.libraryFacets("films", "movies"))
    }

    @Test fun libraryFacetsCanUseLegacyYearsWhenTheYearRouteIsUnavailable() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Items/Filters2" -> json("""{"Genres":[{"Name":"动作","Id":2}]}""")
            "/prefix/Years" -> json("{}", 405)
            "/prefix/Items/Filters" -> json("""{"Years":[2001]}""")
            else -> json("{}", 404)
        }
    }) { client ->
        assertEquals(LibraryFacets(listOf("动作"), listOf(2001)), client.libraryFacets("films", "movies"))
    }

    @Test fun libraryFacetAuthenticationAndServerFailuresKeepTheRealStatus() {
        for (status in listOf(401, 403, 503)) {
            val paths = ConcurrentLinkedQueue<String>()
            withEmby({
                paths.add(checkNotNull(requestUrl).encodedPath)
                json("{}", status)
            }) { client ->
                val failure = runCatching { client.libraryFacets("films", "movies") }.exceptionOrNull()
                assertEquals(status, (failure as? EmbyException)?.status)
                assertEquals(listOf("/prefix/Items/Filters2"), paths.toList())
            }
        }
    }

    @Test fun libraryQueriesDoNotChangeSearchRecentResumeOrUnscopedBrowsing() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            json("""{"Items":[{"Id":"film","Name":"影片","Type":"Movie"}],"TotalRecordCount":1}""")
        }) { client ->
            val query = LibraryQuery(view = LibraryView.Favorites, sort = LibrarySort.Rating,
                filters = LibraryFilters(WatchFilter.Played, "剧情", 2020), collectionType = "tvshows")
            client.browse(36, 18, term = "search", parentId = "films", libraryQuery = query)
            client.browse(0, 18, parentId = "films", recent = true, libraryQuery = query)
            client.browse(0, 18, resumable = true, libraryQuery = query)
            client.browse(0, 18, libraryQuery = query)
            assertEquals("search", requests.first().requestUrl!!.queryParameter("SearchTerm"))
            assertEquals("Movie,Series,Episode,Video", requests.first().requestUrl!!.queryParameter("IncludeItemTypes"))
            assertEquals("DateCreated", requests.elementAt(1).requestUrl!!.queryParameter("SortBy"))
            assertEquals("DatePlayed", requests.elementAt(2).requestUrl!!.queryParameter("SortBy"))
            assertEquals("IsResumable", requests.elementAt(2).requestUrl!!.queryParameter("Filters"))
            assertEquals("SortName", requests.last().requestUrl!!.queryParameter("SortBy"))
            requests.forEach {
                assertNull(it.requestUrl!!.queryParameter("IsFavorite"))
                assertNull(it.requestUrl!!.queryParameter("Genres"))
                assertNull(it.requestUrl!!.queryParameter("Years"))
            }
        }
    }

    @Test fun libraryBrowseKeysAreOpaqueStableAndScopedToServerAccountAndLibrary() = withEmby({
        json("{}", 400)
    }) { client ->
        val session = client.session()
        val key = client.libraryBrowseKey("films")
        assertTrue(key.matches(Regex("[0-9a-f]{64}")))
        assertEquals(key, client.libraryBrowseKey("films"))
        assertEquals(key, EmbyClient.restore(EmbySession(session.base, session.userId, "rotated-token"),
            "another-device", "Pad").libraryBrowseKey("films"))
        assertFalse(key == client.libraryBrowseKey("shows"))
        assertFalse(key == EmbyClient.restore(EmbySession(session.base, "other-user", session.token),
            "test", "TV").libraryBrowseKey("films"))
        assertFalse(key == EmbyClient.restore(EmbySession(session.base.newBuilder().addPathSegment("other").build(),
            session.userId, session.token), "test", "TV").libraryBrowseKey("films"))
        assertFalse(key == client.danmakuNamespace)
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

    @Test fun playedRequestsUseTheSelectedEpisodeAndPreserveConfirmedServerProgress() {
        val requests = ConcurrentLinkedQueue<String>()
        withEmby({
            requests.add("$method ${requestUrl?.encodedPath}")
            when (requestUrl?.encodedPath) {
                "/prefix/Users/user/PlayedItems/episode" -> when (method) {
                    "POST" -> json("""{"Played":true,"PlaybackPositionTicks":230000000}""")
                    "DELETE" -> json("""{"Played":false,"PlaybackPositionTicks":120000000}""")
                    else -> json("{}", 405)
                }
                else -> json("{}", 404)
            }
        }) { client ->
            val series = EmbyItem("series", "动画", 0, EmbyKind.SERIES, favorite = true)
            val episode = EmbyItem("episode", "第一集", 5_000, EmbyKind.EPISODE, durationMs = 60_000)
            val next = episode.copy(id = "next", positionMs = 0)
            val original = DetailPage(series, episodes = listOf(episode, next))
            val marked = original.withPlayedState(episode.id, client.setPlayed(checkNotNull(original.playItem).id, true))
            assertEquals(series, marked.item)
            assertEquals(episode.id, marked.playItem?.id)
            assertTrue(checkNotNull(marked.playItem).played)
            assertEquals(23_000L, marked.playItem?.positionMs)
            assertEquals(next, marked.episodes.last())
            val unmarked = marked.withPlayedState(episode.id, client.setPlayed(checkNotNull(marked.playItem).id, false))
            assertFalse(checkNotNull(unmarked.playItem).played)
            assertEquals(12_000L, unmarked.playItem?.resumePositionMs)
            assertEquals(listOf("POST /prefix/Users/user/PlayedItems/episode",
                "DELETE /prefix/Users/user/PlayedItems/episode"), requests.toList())
        }
    }

    @Test fun playedStateUsesServerValuesEvenWhenTheyOpposeTheRequestOrResetProgress() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Users/user/PlayedItems/movie" -> json(
                """{"Played":${method != "POST"},"PlaybackPositionTicks":0}""")
            "/prefix/Users/user/PlayedItems/video" -> json("""{"Played":true,"PlaybackPositionTicks":0}""")
            else -> json("{}", 404)
        }
    }) { client ->
        val movie = EmbyItem("movie", "电影", 19_000, EmbyKind.MOVIE)
        val refused = DetailPage(movie).withPlayedState(movie.id, client.setPlayed(movie.id, true))
        assertFalse(refused.item.played)
        assertEquals(0L, refused.item.positionMs)
        val stillPlayed = client.setPlayed(movie.id, false)
        assertTrue(stillPlayed.played)
        assertEquals(0L, stillPlayed.positionMs)
        val video = EmbyItem("video", "独立视频", 6_000, EmbyKind.VIDEO)
        val marked = DetailPage(video).withPlayedState(video.id, client.setPlayed(video.id, true))
        assertTrue(marked.item.played)
        assertEquals(video.id, marked.playItem?.id)
        assertNull(marked.playItem?.resumePositionMs)
    }

    @Test fun incompletePlayedResponsesAndNoContentRefetchCanonicalUserData() {
        val requests = ConcurrentLinkedQueue<String>()
        withEmby({
            requests.add("$method ${requestUrl?.encodedPath}")
            when (requestUrl?.encodedPath) {
                "/prefix/Users/user/PlayedItems/no-content" -> MockResponse().setResponseCode(204)
                "/prefix/Users/user/PlayedItems/no-position" -> json("""{"Played":true}""")
                "/prefix/Users/user/PlayedItems/no-played" -> json("""{"PlaybackPositionTicks":0}""")
                "/prefix/Users/user/Items/no-content",
                "/prefix/Users/user/Items/no-position",
                "/prefix/Users/user/Items/no-played" -> json(
                    """{"Id":"${requestUrl?.pathSegments?.last()}","Type":"Movie",
                        "UserData":{"Played":false,"PlaybackPositionTicks":170000000}}""")
                else -> json("{}", 404)
            }
        }) { client ->
            for (id in listOf("no-content", "no-position", "no-played")) {
                assertEquals(EmbyPlayedState(false, 17_000), client.setPlayed(id, id != "no-content"))
            }
            assertEquals(listOf(
                "DELETE /prefix/Users/user/PlayedItems/no-content", "GET /prefix/Users/user/Items/no-content",
                "POST /prefix/Users/user/PlayedItems/no-position", "GET /prefix/Users/user/Items/no-position",
                "POST /prefix/Users/user/PlayedItems/no-played", "GET /prefix/Users/user/Items/no-played"),
                requests.toList())
        }
    }

    @Test fun missingAuthoritativePlayedFieldsAreNotSynthesizedAndAuthenticationErrorsPropagate() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Users/user/PlayedItems/missing" -> json("{}")
            "/prefix/Users/user/Items/missing" -> json("""{"Id":"missing","Type":"Movie","UserData":{"Played":true}}""")
            "/prefix/Users/user/PlayedItems/expired" -> json("{}", 401)
            else -> json("{}", 404)
        }
    }) { client ->
        assertThrows(EmbyException::class.java) { runBlocking { client.setPlayed("missing", true) } }
        val expired = assertThrows(EmbyException::class.java) { runBlocking { client.setPlayed("expired", false) } }
        assertEquals(401, expired.status)
    }

    @Test fun confirmedPlayedStateOnlyRemovesInvalidResumeCardsAndKeepsSectionPagination() {
        val episode = EmbyItem("episode", "第一集", 12_000, EmbyKind.EPISODE, durationMs = 60_000)
        val other = episode.copy(id = "other")
        val section = EmbyHomeSection("resume", "继续观看", EmbySectionKind.CONTINUE,
            items = listOf(episode, other), hasMore = true, loaded = true, totalCount = 40)
        val resumed = section.withPlayedState(episode.id, EmbyPlayedState(false, 8_000))
        assertEquals(8_000L, resumed.items.first().resumePositionMs)
        for (state in listOf(EmbyPlayedState(true, 12_000), EmbyPlayedState(false, 0),
            EmbyPlayedState(false, 60_000))) {
            assertEquals(section.copy(items = listOf(other)), section.withPlayedState(episode.id, state))
        }
        val posters = section.copy(kind = EmbySectionKind.POSTERS)
        val marked = posters.withPlayedState(episode.id, EmbyPlayedState(true, 0))
        assertEquals(listOf(episode.id, other.id), marked.items.map { it.id })
        assertTrue(marked.items.first().played)
        assertEquals(other, marked.items.last())
    }

    @Test fun videoVersionDiscoveryIgnoresDuplicatesAndUnavailableSources() = withEmby({
        if (method != "GET") json("{}", 405)
        else when (requestUrl?.encodedPath) {
            "/prefix/Items/single/PlaybackInfo" -> json("""{"MediaSources":[{"Id":"a"},{"Id":"a"},{"Id":"b","Type":"Placeholder"},
                {"Id":"disabled","Type":"Grouping","SupportsDirectPlay":false,"SupportsDirectStream":false,"SupportsTranscoding":false}]}""")
            "/prefix/Items/multi/PlaybackInfo" -> json("""{"MediaSources":[{"Id":"a"},
                {"Id":"b","Type":"Grouping","Name":"/private/media.mkv","SupportsDirectPlay":true,"MediaStreams":[{"Type":"Video","Width":3840,"Height":2160,"Codec":"hevc"}]},
                {"Id":"c","RequiresOpening":true}]}""")
            else -> json("""{"MediaSources":[]}""")
        }
    }) { client ->
        assertTrue(client.videoVersions("empty").isEmpty())
        assertEquals(listOf("a"), client.videoVersions("single").map { it.id })
        val versions = client.videoVersions("multi")
        assertEquals(listOf("a", "b"), versions.map { it.id })
        assertTrue(versions.last().label.contains("3840×2160"))
    }

    @Test fun groupedAlternateAppearsInDetailsAndCanBeSelectedForDirectPlay() {
        val requestedSources = ConcurrentLinkedQueue<String>()
        val sources = """[
            {"Id":"original","Type":"Default","Name":"4K DV P7 - 50 Mbps","Container":"mkv",
             "SupportsDirectPlay":true,"MediaStreams":[{"Type":"Audio","Index":1,"Codec":"aac"}]},
            {"Id":"alternate","ItemId":"alternate-item","Type":"Grouping","Name":"4K DV P8 - 25 Mbps","Container":"mkv",
             "SupportsDirectPlay":true,"MediaStreams":[{"Type":"Audio","Index":2,"Codec":"aac"}]}]"""
        withEmby({
            when (requestUrl?.encodedPath) {
                "/prefix/Users/user/Items/item" ->
                    json("""{"Id":"item","Name":"多版本影片","Type":"Movie","MediaSources":$sources}""")
                "/prefix/Items/item/PlaybackInfo" -> {
                    val payload = JSONObject(body.readUtf8())
                    requestedSources.add(payload.optString("MediaSourceId", "automatic"))
                    val offered = if (payload.has("MediaSourceId"))
                        org.json.JSONArray(sources).getJSONObject(1).let { "[$it]" } else sources
                    json("""{"PlaySessionId":"session","MediaSources":$offered}""")
                }
                else -> json("{}", 404)
            }
        }) { client ->
            val detail = client.detailPage("item")
            assertEquals(listOf("4K DV P7 - 50 Mbps", "4K DV P8 - 25 Mbps"),
                detail.videoVersions?.options?.map { it.label })
            assertEquals("alternate-item", detail.videoVersions?.options?.last()?.sourceItemId)
            val profile = JSONObject()
            assertEquals(listOf("original", "alternate"), client.offers(detail.item, profile).map { it.sourceId })
            val choice = EmbyTrackChoice(audioIndex = 2)
            val alternate = checkNotNull(client.offers(detail.item, profile, "alternate", choice = choice).single().stream)
            assertEquals(listOf("automatic", "alternate"), requestedSources.toList())
            assertEquals(EmbyMethod.DirectPlay, alternate.method)
            assertEquals("true", alternate.url.queryParameter("Static"))
            assertEquals("alternate", alternate.url.queryParameter("MediaSourceId"))
            assertEquals(choice, alternate.choice)
        }
    }

    @Test fun detailAndDiscoveredVersionTracksStayScopedToTheirOwnMediaSource() = withEmby({
        if (method != "GET") return@withEmby json("{}", 405)
        val itemId = when (requestUrl?.encodedPath) {
            "/prefix/Users/user/Items/detail-item" -> "detail-item"
            "/prefix/Items/discovered-item/PlaybackInfo" -> "discovered-item"
            else -> return@withEmby json("{}", 404)
        }
        json("""{"Id":"$itemId","Name":"影片","Type":"Movie",
            "MediaStreams":[
                {"Type":"Audio","Index":33,"Codec":"aac","Language":"fra","DisplayTitle":"不属于任何版本"},
                {"Type":"Subtitle","Index":34,"Codec":"srt","IsExternal":true}],
            "MediaSources":[
                {"Id":"complete-source","MediaStreams":[
                    {"Type":"Video","Index":0,"Width":3840,"Height":2160,"Codec":"hevc","VideoRangeType":"HDR10"},
                    {"Type":"Audio","Index":5,"Codec":"aac","Language":"eng","Channels":2,"Title":"原声","DisplayTitle":"英语原声"},
                    {"Type":"Subtitle","Index":9,"Codec":"srt","Language":"zho","Title":"简体中文","IsExternal":true},
                    {"Type":"Audio","Codec":"aac","DisplayTitle":"缺少索引"}]},
                {"Id":"sparse-source"}]}""")
    }) { client ->
        val details = checkNotNull(client.detailPage("detail-item").videoVersions)
        assertEquals("detail-item", details.itemId)
        val discovered = client.videoVersions("discovered-item")
        for ((itemId, versions) in listOf("detail-item" to details.options, "discovered-item" to discovered)) {
            assertEquals(listOf("complete-source", "sparse-source"), versions.map { it.id })
            val complete = versions.first()
            assertEquals(listOf("4K", "HDR10"), complete.sourceBadges)
            assertEquals(listOf(5, 9), complete.tracks.map { it.index })
            val audio = complete.tracks.first()
            assertFalse(audio.subtitle)
            assertEquals("英语原声", audio.label)
            assertEquals("aac", audio.codec)
            assertEquals("eng", audio.language)
            assertEquals(2, audio.channels)
            assertEquals("原声", audio.title)
            assertEquals("audio/mp4a-latm", audio.mime)
            assertFalse(audio.external)
            assertNull(audio.sidecar)
            val subtitle = complete.tracks.last()
            assertTrue(subtitle.subtitle)
            assertEquals("简体中文 · SRT", subtitle.label)
            assertEquals("zho", subtitle.language)
            assertEquals("application/x-subrip", subtitle.mime)
            assertTrue(subtitle.external)
            assertEquals("/prefix/Videos/$itemId/complete-source/Subtitles/9/Stream.srt", subtitle.sidecar?.encodedPath)
            assertTrue(versions.last().tracks.isEmpty())
            assertTrue(versions.last().sourceBadges.isEmpty())
        }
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
                        {"Id":"same","Type":"Default"},{"Id":"unused","Type":"Placeholder"}]}""")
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

    @Test fun ordinaryOffersProbeOnlyTheRankedPreferredOrPinnedStrmAndRetainAlternates() {
        for ((pinned, preferred, expected) in listOf(
            Triple(null, null, "default"),
            Triple(null, "preferred", "preferred"),
            Triple(null, "missing", "default"),
            Triple("preferred", "default", "preferred"),
        )) {
            val probes = ConcurrentLinkedQueue<String>()
            withEmby({
                val url = checkNotNull(requestUrl)
                when (url.encodedPath) {
                    "/prefix/Items/item/PlaybackInfo" -> {
                        val payload = JSONObject(body.readUtf8())
                        assertEquals(pinned, payload.optString("MediaSourceId").takeIf { it.isNotEmpty() })
                        json("""{"PlaySessionId":"session","MediaSources":[
                            {"Id":"remux","Container":"mkv","SupportsTranscoding":true,
                             "TranscodingUrl":"Videos/item/master.m3u8?VideoCodec=h264",
                             "MediaStreams":[{"Type":"Video","Codec":"h264"}]},
                            {"Id":"default","Protocol":"Http","Container":"strm","SupportsDirectPlay":true},
                            {"Id":"preferred","Protocol":"Http","Container":"strm","SupportsDirectPlay":true},
                            {"Id":"slow","Protocol":"Http","Container":"strm","SupportsDirectPlay":true}
                        ]}""")
                    }
                    else -> {
                        assertEquals("HEAD", method)
                        assertEquals("/prefix/Videos/item/stream", url.encodedPath)
                        assertEquals("true", url.queryParameter("Static"))
                        assertNull(url.queryParameter("VideoCodec"))
                        val id = checkNotNull(url.queryParameter("MediaSourceId"))
                        probes.add(id)
                        MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").apply {
                            if (id == "slow") setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS)
                        }
                    }
                }
            }) { client ->
                val offers = client.offers(EmbyItem("item", "影片", 0),
                    JSONObject("""{"DirectPlayProfiles":[{"VideoCodec":"h264"}]}"""),
                    sourceId = pinned, preferredSourceId = preferred)
                val expectedOrder = if (pinned != null) listOf(pinned) else if (preferred == "preferred")
                    listOf("preferred", "default", "slow", "remux") else listOf("default", "preferred", "slow", "remux")
                assertEquals(expectedOrder, offers.map { it.sourceId })
                val selected = checkNotNull(offers.single { it.sourceId == expected }.stream)
                assertTrue(selected.hls)
                assertEquals(EmbyMethod.DirectPlay, selected.method)
                assertEquals(listOf(expected), probes.toList())
                if (pinned == null) {
                    assertTrue(offers.all { it.stream != null })
                    assertEquals("copy", checkNotNull(offers.last().stream).url.queryParameter("VideoCodec"))
                }
            }
        }
    }

    @Test fun ordinaryKnownDefaultDoesNotProbeAnUnselectedAmbiguousStrm() {
        val mediaRequests = ConcurrentLinkedQueue<String>()
        withEmby({
            when (requestUrl?.encodedPath) {
                "/prefix/Items/item/PlaybackInfo" -> json("""{"PlaySessionId":"session","MediaSources":[
                    {"Id":"default","Container":"mp4","SupportsDirectPlay":true},
                    {"Id":"slow","Protocol":"Http","Container":"strm","SupportsDirectPlay":true}
                ]}""")
                else -> {
                    mediaRequests.add(method.orEmpty())
                    MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl")
                        .setHeadersDelay(2, java.util.concurrent.TimeUnit.SECONDS)
                }
            }
        }) { client ->
            val offers = client.offers(EmbyItem("item", "影片", 0), JSONObject())
            assertEquals(listOf("default", "slow"), offers.map { it.sourceId })
            assertFalse(checkNotNull(offers.first().stream).hls)
            assertTrue(mediaRequests.isEmpty())
        }
    }

    @Test fun unknownDefaultStrmDoesNotSilentlyChooseAWarmableAlternateVersion() {
        val probes = ConcurrentLinkedQueue<String>()
        withEmby({
            when (requestUrl?.encodedPath) {
                "/prefix/Items/next/PlaybackInfo" -> json("""{"PlaySessionId":"next-session","MediaSources":[
                    {"Id":"default","Protocol":"Http","Container":"strm","IsRemote":true,"SupportsDirectPlay":true},
                    {"Id":"opaque-alternate","Protocol":"Http","IsRemote":true,"SupportsDirectPlay":true},
                    {"Id":"alternate","Protocol":"File","Container":"mp4","SupportsDirectPlay":true}
                ]}""")
                else -> {
                    assertEquals("HEAD", method)
                    probes.add(checkNotNull(requestUrl?.queryParameter("MediaSourceId")))
                    MockResponse().setHeader("Content-Type", "application/octet-stream")
                }
            }
        }) { client ->
            val offers = client.offers(EmbyItem("next", "下一集", 0), JSONObject(), forPreload = true)
            assertEquals("default", offers.first().sourceId)
            assertNull(offers.first().stream)
            assertNull(offers.single { it.sourceId == "opaque-alternate" }.stream)
            assertTrue(checkNotNull(offers.last().stream).preloadEligible)
            assertEquals(listOf("default"), probes.toList())
        }
    }

    @Test fun extensionlessOpaqueDirectStreamsCanWarmAfterConfirmedResponseMime() {
        for ((mime, hls) in listOf("application/vnd.apple.mpegurl" to true, "video/mp4" to false)) {
            val probes = ConcurrentLinkedQueue<String>()
            withEmby({
                when (requestUrl?.encodedPath) {
                    "/prefix/Items/next/PlaybackInfo" -> json("""{"PlaySessionId":"next-session","MediaSources":[
                        {"Id":"default","Protocol":"Http","Container":"strm","IsRemote":true,"SupportsDirectStream":true},
                        {"Id":"unselected","Protocol":"Http","IsRemote":true,"SupportsDirectPlay":true}
                    ]}""")
                    else -> {
                        assertEquals("HEAD", method)
                        assertEquals("/prefix/Videos/next/stream", requestUrl?.encodedPath)
                        assertEquals("true", requestUrl?.queryParameter("Static"))
                        probes.add(checkNotNull(requestUrl?.queryParameter("MediaSourceId")))
                        MockResponse().setHeader("Content-Type", mime)
                    }
                }
            }) { client ->
                val offers = client.offers(EmbyItem("next", "下一集", 0), JSONObject(), forPreload = true)
                val stream = checkNotNull(offers.first().stream)
                assertEquals(EmbyMethod.DirectPlay, stream.method)
                assertEquals(hls, stream.hls)
                assertTrue(stream.preloadEligible)
                assertNull(offers.last().stream)
                assertEquals(listOf("default"), probes.toList())
            }
        }
    }

    @Test fun unconfirmedColdRemoteRetainsRollingDiskEligibilityForExtractorValidation() = withEmby({
        when (requestUrl?.encodedPath) {
            "/prefix/Items/next/PlaybackInfo" -> json("""{"PlaySessionId":"next-session","MediaSources":[
                {"Id":"default","Protocol":"Http","Container":"strm","IsRemote":true,"SupportsDirectPlay":true}
            ]}""")
            else -> MockResponse().setHeader("Content-Type", "application/octet-stream")
        }
    }) { client ->
        val stream = checkNotNull(client.offers(EmbyItem("next", "下一集", 0), JSONObject()).single().stream)
        assertFalse(stream.hls)
        assertTrue(stream.preloadEligible)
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
            {"Id":"strm","Protocol":"File","Container":"strm","Path":"/shows/next.strm","SupportsDirectPlay":true},
            {"Id":"remote-mp4","Protocol":"Http","Container":"mp4","IsRemote":true,"SupportsDirectPlay":true},
            {"Id":"remote-hls","Protocol":"Http","MimeType":"application/vnd.apple.mpegurl","IsRemote":true,"SupportsDirectPlay":true},
            {"Id":"unknown-mime","Protocol":"Http","MimeType":"video/unknown","IsRemote":true,"SupportsDirectPlay":true},
            {"Id":"local-mime","Protocol":"File","MimeType":"video/mp4; codecs=avc1","SupportsDirectPlay":true},
            {"Id":"hls","Protocol":"File","Container":"hls","SupportsDirectPlay":true},
            {"Id":"remux","Protocol":"File","Container":"mp4","SupportsTranscoding":true,
                "TranscodingUrl":"Videos/next/master.m3u8?VideoCodec=copy"}
        ]}""")
    }) { client ->
        val offers = client.offers(EmbyItem("next", "下一集", 4_200, EmbyKind.EPISODE).forQueuePlayback(),
            JSONObject(), forPreload = true)
        assertEquals(listOf("local", "remote-mp4", "remote-hls", "local-mime", "hls"),
            offers.filter { it.stream?.preloadEligible == true }.map { it.sourceId })
        assertNull(offers.single { it.sourceId == "remote" }.stream)
        assertNull(offers.single { it.sourceId == "strm" }.stream)
        assertFalse(checkNotNull(offers.single { it.sourceId == "remote-mp4" }.stream).hls)
        assertTrue(checkNotNull(offers.single { it.sourceId == "remote-hls" }.stream).hls)
        assertNull(offers.single { it.sourceId == "unknown-mime" }.stream)
        assertFalse(checkNotNull(offers.single { it.sourceId == "local-mime" }.stream).hls)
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

    @Test fun indexBifUsesTheSelectedVersionsItemIdAndScopedEmbyCredentials() {
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        withEmby({
            requests.add(this)
            when (requestUrl?.encodedPath) {
                "/prefix/Items/movie/PlaybackInfo" -> json("""{"PlaySessionId":"session","MediaSources":[
                    {"Id":"movie","Container":"mkv","SupportsDirectPlay":true},
                    {"Id":"opaque","ItemId":"alternate","Container":"mkv","SupportsDirectPlay":true},
                    {"Id":"unidentified","Container":"mkv","SupportsDirectPlay":true}
                ]}""")
                "/prefix/Videos/alternate/index.bif" -> MockResponse().setBody(okio.Buffer().write(testSeekBif()))
                "/prefix/Videos/invalid/index.bif" -> json("<html>Not an archive</html>")
                else -> json("{}", 404)
            }
        }) { client ->
            val offers = client.offers(EmbyItem("movie", "影片", 0), JSONObject())
            val selected = checkNotNull(offers.single { it.sourceId == "opaque" }.stream)
            val unknown = checkNotNull(offers.single { it.sourceId == "unidentified" }.stream)
            val original = checkNotNull(offers.single { it.sourceId == "movie" }.stream)
            assertEquals("movie", PlaybackRun(1, original, offers).seekThumbnailItemId)
            assertNull(PlaybackRun(2, unknown, offers).seekThumbnailItemId)
            val previewId = checkNotNull(PlaybackRun(3, selected, offers).seekThumbnailItemId)
            assertEquals("alternate", previewId)
            val deferred = EmbyOffer("deferred", "其他版本", null, null, sourceItemId = "other-item")
            assertEquals("alternate", PlaybackRun(4, selected, offers + deferred).seekThumbnailItemId)
            assertNull(PlaybackRun(5, selected, offers + deferred.copy(sourceItemId = "alternate")).seekThumbnailItemId)
            assertNull(PlaybackRun(6, selected, offers + deferred.copy(sourceItemId = null)).seekThumbnailItemId)
            val file = kotlin.io.path.createTempFile().toFile()
            try {
                assertTrue(client.downloadSeekThumbnailArchive(previewId, file))
                assertEquals(1, checkNotNull(SeekThumbnailIndex.read(file)).frameAt(10_000))
                assertFalse(client.downloadSeekThumbnailArchive("missing", file))
                assertFalse(client.downloadSeekThumbnailArchive("invalid", file))
                val request = requests.single { it.requestUrl?.encodedPath == "/prefix/Videos/alternate/index.bif" }
                assertEquals("320", request.requestUrl?.queryParameter("Width"))
                assertEquals("test-session", request.getHeader("X-Emby-Token"))
                assertEquals(setOf("Width"), request.requestUrl?.queryParameterNames)
            } finally {
                file.delete()
            }
        }
    }

    @Test fun playbackSkipsTheExtraRevisionRequestForRollingAndUncacheableSources() {
        val requests = ConcurrentLinkedQueue<String>()
        withEmby({
            val path = checkNotNull(requestUrl).encodedPath
            requests.add(path)
            when (path) {
                "/prefix/Items/item/PlaybackInfo" -> json("""{"PlaySessionId":"session","MediaSources":[
                    {"Id":"direct","Container":"mp4","Protocol":"File","Path":"movie.mp4","IsRemote":false,
                     "Size":2048,"RunTimeTicks":600000000,"SupportsDirectPlay":true},
                    {"Id":"unrecognized","Container":"custom","Protocol":"File","Path":"movie.custom","IsRemote":false,
                     "Size":2048,"RunTimeTicks":600000000,"SupportsDirectPlay":true}
                ]}""")
                "/prefix/Users/user/Items/item" -> json("{}", 401)
                else -> json("{}", 404)
            }
        }) { client ->
            val item = EmbyItem("item", "影片", 0)
            val offers = client.offers(item, JSONObject(), diskCacheEnabled = true)
            val stream = checkNotNull(offers.first().stream)
            assertEquals("direct", stream.sourceId)
            assertTrue(stream.preloadEligible)
            val alternate = checkNotNull(offers[1].stream)
            assertEquals("unrecognized", alternate.sourceId)
            assertFalse(alternate.preloadEligible)
            assertNull(alternate.diskCacheKey)
            assertNull(stream.diskCacheKey)
            assertEquals(listOf("/prefix/Items/item/PlaybackInfo"), requests.toList())
        }
    }

    @Test fun libraryBadgeUsesTheMediaTabTotalInsteadOfTheRootFolderCount() {
        val probes = ConcurrentLinkedQueue<okhttp3.HttpUrl>()
        withEmby({
            val url = checkNotNull(requestUrl)
            when (url.encodedPath) {
                "/prefix/Users/user/Views" -> json("""{"Items":[
                    {"Id":"films","Name":"动画电影","Type":"CollectionFolder","CollectionType":"movies","ChildCount":1},
                    {"Id":"shows","Name":"电视剧","Type":"CollectionFolder","CollectionType":"tvshows","ChildCount":1},
                    {"Id":"unknown","Name":"暂无总数","Type":"UserView","ChildCount":1}
                ]}""")
                "/prefix/Items" -> {
                    probes.add(url)
                    when (url.queryParameter("ParentId")) {
                        "films" -> json("""{"Items":[{"Id":"film","Type":"Movie"}],"TotalRecordCount":106}""")
                        "shows" -> json("""{"Items":[{"Id":"series","Type":"Series"}],"TotalRecordCount":57}""")
                        "unknown" -> json("""{"Items":[{"Id":"video","Type":"Movie"}]}""")
                        else -> json("""{"Items":[],"TotalRecordCount":0}""")
                    }
                }
                else -> json("{}", 404)
            }
        }) { client ->
            val (films, shows, unknown) = client.libraries()
            assertEquals(listOf(1, 1, 1), listOf(films.childCount, shows.childCount, unknown.childCount))
            repeat(2) {
                assertEquals(106, client.libraryMediaCount(films.id, films.collectionType))
                assertEquals(57, client.libraryMediaCount(shows.id, shows.collectionType))
                assertNull(client.libraryMediaCount(unknown.id, unknown.collectionType))
                assertEquals(0, client.libraryMediaCount("empty", "movies"))
            }
            assertEquals(listOf("Movie,Video", "Series", "Movie,Series,Video", "Movie,Video"),
                probes.map { it.queryParameter("IncludeItemTypes") })
            assertTrue(probes.all {
                it.queryParameter("Limit") == "1" && it.queryParameter("Recursive") == "true" &&
                    it.queryParameter("EnableImages") == "false" && it.queryParameter("EnableTotalRecordCount") == "true"
            })
        }
    }

    @Test fun rememberedTracksResolveFreshIndexesWithoutRepeatingDirectPlaybackInfo() {
        var requests = 0
        val store = PlaybackTrackPreferences(memoryPreferences())
        withEmby({
            requests++
            assertEquals("/prefix/Items/item/PlaybackInfo", requestUrl?.encodedPath)
            val payload = JSONObject(body.readUtf8())
            assertFalse(payload.has("AudioStreamIndex"))
            json("""{"PlaySessionId":"session","MediaSources":[
                {"Id":"default","Container":"mp4","SupportsDirectPlay":true},
                {"Id":"cut","Container":"mp4","SupportsDirectPlay":true,"MediaStreams":[
                    {"Type":"Audio","Index":12,"Codec":"aac","Language":"eng","Channels":2},
                    {"Type":"Subtitle","Index":18,"Codec":"srt","Language":"zho","IsExternal":true}]}]}""")
        }) { client ->
            val namespace = client.danmakuNamespace
            store.rememberSource(namespace, "item", "cut")
            val old = EmbyTrack(2, false, "old", "aac", "eng", 2, null, "audio/mp4a-latm", false, null)
            store.remember(namespace, "item", "cut", PlaybackOptionGroup.AUDIO, 2, listOf(old))
            store.remember(namespace, "item", "cut", PlaybackOptionGroup.SUBTITLE, SubtitleOff, emptyList())
            val offers = client.offers(EmbyItem("item", "影片", 0), JSONObject(),
                preferredSourceId = store.source(namespace, "item"),
                rememberedTracks = { source, tracks -> store.resolve(namespace, "item", source, tracks) })
            val stream = checkNotNull(offers.first().stream)
            assertEquals("cut", stream.sourceId)
            assertEquals(EmbyTrackChoice(12, SubtitleOff), stream.choice)
            assertEquals(EmbyMethod.DirectPlay, stream.method)
            assertEquals(1, requests)
        }
    }

    @Test fun memoryDoesNotMakeUnsupportedRemuxSubtitlesOrSparsePreloadsFail() = withEmby({
        json("""{"PlaySessionId":"session","MediaSources":[
            {"Id":"cut","Container":"mkv","SupportsTranscoding":true,
             "TranscodingUrl":"Videos/item/master.m3u8?VideoCodec=h264&AudioStreamIndex=1","MediaStreams":[
                {"Type":"Video","Codec":"h264"},
                {"Type":"Audio","Index":12,"Codec":"aac","Language":"eng","Channels":2},
                {"Type":"Subtitle","Index":18,"Codec":"pgs","Language":"zho"}]},
            {"Id":"sparse","Container":"mp4","SupportsDirectPlay":true}]}""")
    }) { client ->
        val item = EmbyItem("item", "影片", 0)
        val profile = JSONObject("""{"DirectPlayProfiles":[{"VideoCodec":"h264"}]}""")
        val offers = client.offers(item, profile, preferredSourceId = "cut",
            rememberedTracks = { source, _ -> if (source == "cut") EmbyTrackChoice(12, 18) else EmbyTrackChoice(subtitleIndex = SubtitleOff) })
        val stream = checkNotNull(offers.first().stream)
        assertEquals(EmbyMethod.DirectStream, stream.method)
        assertEquals(EmbyTrackChoice(audioIndex = 12), stream.choice)
        assertEquals("12", stream.url.queryParameter("AudioStreamIndex"))
        assertEquals("copy", stream.url.queryParameter("VideoCodec"))
        val preload = client.offers(item, profile, forPreload = true, preferredSourceId = "sparse",
            rememberedTracks = { _, _ -> EmbyTrackChoice(subtitleIndex = SubtitleOff) })
        assertEquals(SubtitleOff, checkNotNull(preload.first().stream).choice.subtitleIndex)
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
