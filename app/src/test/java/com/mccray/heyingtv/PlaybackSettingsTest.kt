package com.mccray.heyingtv

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class PlaybackSettingsTest {
    @Test fun legacyIntroMigratesButCreditsNeverEnableAutomaticSkipping() {
        val prefs = settingsPreferences(mutableMapOf(
            "auto_skip_local_intro" to true,
            "auto_skip_local_credits" to true,
            "auto_next_at_fixed_credits" to true,
        ))
        val restored = PlaybackSettings(prefs).value
        assertEquals(PlaybackSegmentMode.Auto, restored.introMode)
        assertEquals(PlaybackSegmentMode.Prompt, restored.episodeCreditsMode)
        assertTrue(restored.autoplayNextEpisode)
        assertFalse(restored.movieCreditsPrompt)
    }

    @Test fun invalidNewModesDoNotReviveLegacyAutoAndInvalidBooleansUseDefaults() {
        val settings = PlaybackSettings(settingsPreferences(mutableMapOf(
            "auto_skip_local_intro" to true,
            "segment_intro_mode" to "invalid",
            "segment_episode_credits_mode" to 7,
            "autoplay_next_episode" to "false",
            "segment_movie_credits_prompt" to 1,
        )))
        assertEquals(PlaybackSegmentMode.Prompt, settings.value.introMode)
        assertEquals(PlaybackSegmentMode.Prompt, settings.value.episodeCreditsMode)
        assertTrue(settings.value.autoplayNextEpisode)
        assertFalse(settings.value.movieCreditsPrompt)
    }

    @Test fun savingKeepsIndependentModesAndDisabledSourcesButRemovesLegacyKeys() {
        val values = mutableMapOf<String, Any>(
            "auto_skip_local_intro" to true,
            // Corrupt legacy credits values must also be ignored rather than read as booleans.
            "auto_skip_local_credits" to "invalid",
            "auto_next_at_fixed_credits" to 1,
            "segment_intro_order" to "IntroDb,Emby",
            "segment_credits_order" to "TheIntroDb,Emby",
            "segment_intro_disabled" to setOf("TheIntroDb", "unknown"),
            "segment_credits_disabled" to setOf("Emby", "Local"),
        )
        val prefs = settingsPreferences(values)
        val settings = PlaybackSettings(prefs)
        val desired = settings.value.copy(introMode = PlaybackSegmentMode.Off,
            episodeCreditsMode = PlaybackSegmentMode.Auto, autoplayNextEpisode = false, movieCreditsPrompt = true)
        assertFalse(settings.value.onlineSubtitles)
        assertTrue(settings.value.onlineSubtitleSources.assrt)
        assertFalse(settings.value.onlineSubtitleSources.openSubtitles)
        val updated = desired.copy(onlineSubtitles = true, onlineSubtitleSources = OnlineSubtitleSources(assrt = false, openSubtitles = true))
        settings.update(updated)
        val restored = PlaybackSettings(prefs).value
        assertEquals(updated, restored)
        assertEquals(setOf(PlaybackSegmentSource.TheIntroDb), restored.segmentSources.intro.disabled)
        assertEquals(setOf(PlaybackSegmentSource.Emby, PlaybackSegmentSource.Local), restored.segmentSources.credits.disabled)
        for (key in listOf("auto_skip_local_intro", "auto_skip_local_credits", "auto_next_at_fixed_credits",
            "segment_intro_order", "segment_credits_order")) assertFalse(key, values.containsKey(key))
    }

    private fun settingsPreferences(values: MutableMap<String, Any>): SharedPreferences {
        val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putString", "putStringSet", "putBoolean", "putInt" -> {
                    values[args!![0] as String] = checkNotNull(args[1])
                    proxy
                }
                "remove" -> { values.remove(args!![0] as String); proxy }
                "apply" -> null
                else -> error("Unexpected editor call: ${method.name}")
            }
        } as SharedPreferences.Editor
        return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "getAll" -> values.toMap()
                "getString", "getStringSet", "getBoolean", "getInt" -> values[args!![0] as String] ?: args[1]
                "edit" -> editor
                else -> error("Unexpected preferences call: ${method.name}")
            }
        } as SharedPreferences
    }
}
