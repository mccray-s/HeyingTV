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
        assertNull(resolve(listOf(audio(4))))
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

    private fun audio(index: Int, language: String? = "eng") = EmbyTrack(index, false, "音轨 $index", "aac",
        language, 2, null, "audio/mp4a-latm", false, null)
    private fun subtitle(index: Int) = EmbyTrack(index, true, "字幕 $index", "srt", "zho", null,
        "简体", "application/x-subrip", true, "https://example.test/$index?token=secret".toHttpUrl())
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
