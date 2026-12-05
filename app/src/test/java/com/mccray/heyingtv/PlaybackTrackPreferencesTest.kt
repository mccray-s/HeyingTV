package com.mccray.heyingtv

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class PlaybackTrackPreferencesTest {
    @Test fun selectionsSurviveRecreationButNeverCrossAccountItemOrVersion() {
        val prefs = memoryPreferences()
        val store = PlaybackTrackPreferences(prefs)
        val tracks = listOf(audio(2))
        store.rememberSource("server/account", "movie", "cut")
        store.remember("server/account", "movie", "cut", PlaybackOptionGroup.AUDIO, 2, tracks)
        val restored = PlaybackTrackPreferences(prefs)
        assertEquals("cut", restored.source("server/account", "movie"))
        assertEquals(12, restored.resolve("server/account", "movie", "cut", listOf(audio(12))).audioIndex)
        for ((namespace, item, source) in listOf(Triple("server/other", "movie", "cut"),
            Triple("other-server/account", "movie", "cut"), Triple("server/account", "other", "cut"),
            Triple("server/account", "movie", "other-cut"))) {
            assertEquals(EmbyTrackChoice(), restored.resolve(namespace, item, source, tracks))
        }
        assertNull(restored.source("server/other", "movie"))
        store.rememberSource("server/account", "movie", null)
        assertNull(restored.source("server/account", "movie"))
        assertEquals(2, restored.resolve("server/account", "movie", "cut", tracks).audioIndex)
    }

    @Test fun missingAmbiguousAndUnmappableSelectionsNeverBorrowAnIndex() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        fun remember(index: Int?, tracks: List<EmbyTrack>) = store.remember("n", "i", "s", PlaybackOptionGroup.AUDIO, index, tracks)
        fun resolve(tracks: List<EmbyTrack>) = store.resolve("n", "i", "s", tracks).audioIndex
        remember(2, listOf(audio(2)))
        assertNull(resolve(listOf(audio(2, language = "fra"))))
        assertNull(resolve(listOf(audio(4), audio(5))))
        assertEquals(4, resolve(listOf(audio(4))))
        remember(4, listOf(audio(4), audio(5)))
        assertEquals(4, resolve(listOf(audio(4))))
        remember(2, listOf(audio(2)))
        remember(null, listOf(audio(2)))
        assertNull(resolve(listOf(audio(2))))
        remember(2, listOf(audio(2, language = null)))
        assertNull(resolve(listOf(audio(2, language = null))))
    }

    @Test fun subtitleOffSurvivesSparseMetadataAndResetsAreIndependent() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        val tracks = listOf(audio(2), subtitle(3))
        store.remember("n", "i", "s", PlaybackOptionGroup.AUDIO, 2, tracks)
        store.remember("n", "i", "s", PlaybackOptionGroup.SUBTITLE, SubtitleOff, emptyList())
        assertEquals(SubtitleOff, store.resolve("n", "i", "s", emptyList()).subtitleIndex)
        store.remember("n", "i", "s", PlaybackOptionGroup.AUDIO, null, tracks)
        assertEquals(EmbyTrackChoice(subtitleIndex = SubtitleOff), store.resolve("n", "i", "s", tracks))
        store.remember("n", "i", "s", PlaybackOptionGroup.SUBTITLE, 3, tracks)
        assertEquals(9, store.resolve("n", "i", "s", listOf(subtitle(9))).subtitleIndex)
        store.remember("n", "i", "s", PlaybackOptionGroup.SUBTITLE, null, tracks)
        assertEquals(EmbyTrackChoice(), store.resolve("n", "i", "s", tracks))
    }

    @Test fun fingerprintsNeverContainOrDependOnDeliveryUrlsOrGeneratedLabels() {
        val old = subtitle(3)
        val new = subtitle(8)
        assertEquals(trackFingerprint(old), trackFingerprint(new))
        assertFalse(checkNotNull(trackFingerprint(old)).contains("secret"))
    }

    @Test fun sparseVersionStillOffersResetWhenSubtitlesWereExplicitlyDisabled() {
        val versions = VideoVersions("i", listOf(VideoVersion("s", "版本", emptyList())),
            trackChoice = EmbyTrackChoice(subtitleIndex = SubtitleOff))
        val options = versions.detailTrackOptions().subtitles
        assertEquals(listOf("default", SubtitleOff.toString()), options.map { it.id })
        assertTrue(options.single { it.id == SubtitleOff.toString() }.selected)
        assertEquals(SubtitleOff, versions.validTrackChoice().subtitleIndex)
    }

    @Test fun returningToDetailsUsesThePlaybackSelectionInsteadOfReplayingAStaleExplicitChoice() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        val first = VideoVersion("first", "第一版", emptyList(), listOf(audio(2)))
        val second = VideoVersion("second", "第二版", emptyList(), listOf(audio(7, "jpn")))
        val stale = VideoVersions("movie", listOf(first, second), "first", EmbyTrackChoice(2), EmbyTrackChoice(2))
        store.rememberSource("server", "movie", "second")
        store.remember("server", "movie", "second", PlaybackOptionGroup.AUDIO, 7, second.tracks)
        store.remember("server", "movie", "second", PlaybackOptionGroup.SUBTITLE, SubtitleOff, second.tracks)

        val reentered = store.restoreVersions("server", stale)
        assertEquals("second", reentered.selectedId)
        assertEquals(EmbyTrackChoice(7, SubtitleOff), reentered.trackChoice)
        assertEquals(EmbyTrackChoice(), reentered.explicitTrackChoice)

        val missing = store.restoreVersions("server", stale.copy(options = listOf(first)))
        assertNull(missing.selectedId)
        assertEquals(EmbyTrackChoice(), missing.trackChoice)
        assertEquals(EmbyTrackChoice(), missing.explicitTrackChoice)
    }

    @Test fun absentPreferencesNeverSelectSparseTracksByNullFingerprint() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        assertEquals(EmbyTrackChoice(), store.resolve("n", "ep", "cut",
            listOf(audio(2, null), subtitle(3, language = null, title = null)), "series"))
    }

    @Test fun seriesSubtitleUsesFreshUniqueMetadataAndNeverCopiesAudioOrVersion() {
        val prefs = memoryPreferences()
        val store = PlaybackTrackPreferences(prefs)
        store.remember("account", "ep1", "cut1", PlaybackOptionGroup.SUBTITLE, 3, listOf(subtitle(3)), "series")
        store.remember("account", "ep1", "cut1", PlaybackOptionGroup.AUDIO, 2, listOf(audio(2)), "series")
        store.rememberSource("account", "ep1", "cut1")
        val restored = PlaybackTrackPreferences(prefs)
        assertEquals(EmbyTrackChoice(subtitleIndex = 19), restored.resolve("account", "ep2", "cut2",
            listOf(subtitle(19, language = "zh")), "series"))
        assertNull(restored.source("account", "ep2"))
        assertNull(restored.resolve("other", "ep2", "cut2", listOf(subtitle(19)), "series").subtitleIndex)
        assertNull(restored.resolve("account", "ep2", "cut2", listOf(subtitle(19)), "other-series").subtitleIndex)
        assertNull(restored.resolve("account", "movie", "cut2", listOf(subtitle(19))).subtitleIndex)
    }

    @Test fun unavailableOrAmbiguousSeriesChoiceFallsBackToExactOldItemChoice() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        val fallback = subtitle(7, title = "繁体")
        store.remember("n", "ep2", "s", PlaybackOptionGroup.SUBTITLE, 7, listOf(fallback))
        store.remember("n", "ep1", "s", PlaybackOptionGroup.SUBTITLE, 3, listOf(subtitle(3)), "series")
        assertEquals(7, store.resolve("n", "ep2", "s", listOf(fallback), "series").subtitleIndex)
        assertEquals(7, store.resolve("n", "ep2", "s", listOf(fallback, subtitle(8), subtitle(9)), "series").subtitleIndex)
        assertEquals(8, store.resolve("n", "ep2", "s", listOf(fallback, subtitle(8)), "series").subtitleIndex)
    }

    @Test fun explicitOffAndDefaultOverrideOldEpisodeChoicesAndUnmappedSelectionsDoNotEraseThem() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        store.remember("n", "ep2", "s", PlaybackOptionGroup.SUBTITLE, 7, listOf(subtitle(7)))
        store.remember("n", "ep1", "s", PlaybackOptionGroup.SUBTITLE, SubtitleOff, emptyList(), "series")
        assertEquals(SubtitleOff, store.resolve("n", "ep2", "s", listOf(subtitle(7)), "series").subtitleIndex)
        store.remember("n", "ep1", "s", PlaybackOptionGroup.SUBTITLE, 999, emptyList(), "series")
        assertEquals(SubtitleOff, store.resolve("n", "ep2", "s", listOf(subtitle(7)), "series").subtitleIndex)
        store.remember("n", "ep1", "s", PlaybackOptionGroup.SUBTITLE, null, emptyList(), "series")
        assertNull(store.resolve("n", "ep2", "s", listOf(subtitle(7)), "series").subtitleIndex)
    }

    @Test fun oldItemKeysSeedOnlyWithoutAnExistingSeriesPreference() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        store.remember("n", "old", "cut", PlaybackOptionGroup.SUBTITLE, 3, listOf(subtitle(3)))
        assertNull(store.resolve("n", "new", "cut", listOf(subtitle(8)), "series").subtitleIndex)
        store.seedSeries("n", "old", "cut", listOf(subtitle(3)), "series")
        assertEquals(8, store.resolve("n", "new", "cut", listOf(subtitle(8)), "series").subtitleIndex)
        store.remember("n", "new", "cut", PlaybackOptionGroup.SUBTITLE, SubtitleOff, emptyList(), "series")
        store.seedSeries("n", "old", "cut", listOf(subtitle(3)), "series")
        assertEquals(SubtitleOff, store.resolve("n", "next", "cut", listOf(subtitle(8)), "series").subtitleIndex)
    }

    @Test fun onlineAndServerSelectionsShareLastDeliberateSeriesPriority() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        val tracks = listOf(subtitle(3))
        store.remember("n", "ep2", "s", PlaybackOptionGroup.SUBTITLE, 3, tracks)
        store.rememberOnline("n", "ep1", "s", "release-A", "series")
        assertEquals("release-A", store.preferredOnline("n", "ep2", "s", tracks, "series"))
        assertNull(store.resolve("n", "ep2", "s", tracks, "series").subtitleIndex)
        store.remember("n", "ep2", "s", PlaybackOptionGroup.SUBTITLE, 3, tracks, "series")
        assertNull(store.preferredOnline("n", "ep1", "s", tracks, "series"))
        store.rememberOnline("n", "ep1", "s", "release-B", "series")
        store.remember("n", "ep2", "s", PlaybackOptionGroup.SUBTITLE, null, tracks, "series")
        assertNull(store.preferredOnline("n", "ep1", "s", tracks, "series"))
        store.rememberOnline("n", "ep1", "s", "release-C", "series")
        store.remember("n", "ep2", "s", PlaybackOptionGroup.SUBTITLE, SubtitleOff, tracks, "series")
        assertNull(store.preferredOnline("n", "ep1", "s", tracks, "series"))
    }

    @Test fun reopeningAnEpisodePrefersItsLastOnlinePickOverAnotherEpisodesRelease() {
        for ((episodeRelease, expected) in listOf("release-B" to "release-B", null to "")) {
            val prefs = memoryPreferences()
            val store = PlaybackTrackPreferences(prefs)
            store.rememberOnline("n", "ep2", "cut", episodeRelease, "series")
            store.rememberOnline("n", "ep1", "cut", "release-A", "series")

            val reopened = PlaybackTrackPreferences(prefs)
            assertEquals(expected, reopened.preferredOnline("n", "ep2", "cut", emptyList(), "series"))
            assertEquals("release-A", reopened.preferredOnline("n", "ep3", "cut", emptyList(), "series"))
            assertEquals("release-A", reopened.preferredOnline("n", "ep2", "other-cut", emptyList(), "series"))

            reopened.remember("n", "ep2", "cut", PlaybackOptionGroup.SUBTITLE, SubtitleOff, emptyList(), "series")
            val reopenedOff = PlaybackTrackPreferences(prefs)
            assertNull(reopenedOff.preferredOnline("n", "ep2", "cut", emptyList(), "series"))
            assertEquals(SubtitleOff, reopenedOff.resolve("n", "ep2", "cut", emptyList(), "series").subtitleIndex)
        }
    }

    @Test fun exactOnlineChoiceNeverLeaksAcrossCutsMoviesOrSeries() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        store.rememberOnline("n", "ep1", "s", null, "series")
        assertEquals("", store.preferredOnline("n", "ep1", "s", emptyList(), "series"))
        assertNull(store.preferredOnline("n", "ep2", "s", emptyList(), "series"))
        assertNull(store.preferredOnline("n", "ep1", "other-cut", emptyList(), "series"))
        assertNull(store.preferredOnline("other", "ep1", "s", emptyList(), "series"))
        store.rememberOnline("n", "movie", "s", "release", null)
        assertEquals("", store.preferredOnline("n", "movie", "s", emptyList(), null))
        assertNull(store.preferredOnline("n", "other-movie", "s", emptyList(), null))
        assertNull(EmbyItem("movie", "Movie", 0, kind = EmbyKind.MOVIE, seriesId = "series").subtitleSeriesId)
    }

    @Test fun inheritsDistinctDisplayLabelsWhenEmbyOmitsTheFormalTrackTitle() {
        val store = PlaybackTrackPreferences(memoryPreferences())
        fun named(id: Int, name: String, language: String) =
            EmbyTrack(id, true, name, "srt", language, null, null, "application/x-subrip", true, null)
        val firstA = named(2, "A.Show.S01E01.GroupA.srt", "zh-Hans")
        val firstB = named(3, "A.Show.S01E01.GroupB.srt", "zh-Hans")
        store.remember("n", "ep1", "cut1", PlaybackOptionGroup.SUBTITLE, 2, listOf(firstA, firstB), "series")
        val laterA = named(7, "A.Show.S02E04.GroupA.srt", "zh-CN")
        val laterB = named(4, "A.Show.S02E04.GroupB.srt", "zh-CN")
        val traditional = named(8, "A.Show.S02E04.GroupA.srt", "zh-TW")
        assertEquals(7, store.resolve("n", "ep4", "cut4", listOf(laterB, traditional, laterA), "series").subtitleIndex)
        assertNull(store.resolve("n", "ep4", "cut4", listOf(laterB, traditional), "series").subtitleIndex)
    }

    private fun audio(index: Int, language: String? = "eng") = EmbyTrack(index, false, "音轨 $index", "aac",
        language, 2, null, "audio/mp4a-latm", false, null)
    private fun subtitle(index: Int, language: String? = "zho", title: String? = "简体") =
        EmbyTrack(index, true, "字幕 $index", "srt", language, null,
            title, "application/x-subrip", true, "https://example.test/$index?token=secret".toHttpUrl())
}

/** Minimal real SharedPreferences contract for persistence tests, without an Android runtime. */
internal fun memoryPreferences(): SharedPreferences {
    val values = mutableMapOf<String, String>()
    val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
        arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
        when (method.name) {
            "putString" -> { values[args!![0] as String] = args[1] as String; proxy }
            "remove" -> { values.remove(args!![0] as String); proxy }
            "apply" -> null
            "commit" -> true
            else -> error("Unexpected editor call: ${method.name}")
        }
    } as SharedPreferences.Editor
    return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "getString" -> values[args!![0] as String] ?: args[1]
            "edit" -> editor
            else -> error("Unexpected preferences call: ${method.name}")
        }
    } as SharedPreferences
}
