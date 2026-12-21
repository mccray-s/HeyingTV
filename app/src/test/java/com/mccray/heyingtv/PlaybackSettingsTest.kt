package com.mccray.heyingtv

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class PlaybackSettingsTest {
    @Test fun segmentDelaysDefaultToImmediatePersistIndependentlyAndReset() {
        val prefs = settingsPreferences(mutableMapOf("segment_intro_mode" to "Auto"))
        val settings = PlaybackSettings(prefs)
        val defaults = PlaybackPreferences(introMode = PlaybackSegmentMode.Auto)
        assertEquals(defaults, settings.value)
        val custom = defaults.copy(introDelaySeconds = 1, episodeCreditsDelaySeconds = 5, movieCreditsDelaySeconds = 30)
        settings.update(custom)
        assertEquals(custom, PlaybackSettings(prefs).value)
        settings.update(custom.copy(introMode = PlaybackSegmentMode.Off))
        assertEquals(1, PlaybackSettings(prefs).value.introDelaySeconds)
        settings.resetPlayback()
        assertEquals(PlaybackPreferences(), PlaybackSettings(prefs).value)
    }

    @Test fun invalidSegmentDelaysAreSafe() {
        val settings = PlaybackSettings(settingsPreferences(mutableMapOf(
            "segment_intro_delay" to "3", "segment_episode_credits_delay" to -1, "segment_movie_credits_delay" to 31,
        )))
        assertEquals(PlaybackPreferences(), settings.value)
        settings.update(settings.value.copy(introDelaySeconds = -1, episodeCreditsDelaySeconds = 32))
        assertEquals(PlaybackPreferences(episodeCreditsDelaySeconds = 30), settings.value)
    }

    @Test fun autoPictureInPictureIsOptInAndSurvivesRestartUntilReset() {
        val prefs = settingsPreferences(mutableMapOf())
        val settings = PlaybackSettings(prefs)
        assertFalse(settings.value.autoPictureInPicture)
        settings.update(settings.value.copy(autoPictureInPicture = true))
        assertTrue(PlaybackSettings(prefs).value.autoPictureInPicture)
        settings.resetPlayback()
        assertFalse(PlaybackSettings(prefs).value.autoPictureInPicture)
        assertFalse(PlaybackSettings(settingsPreferences(mutableMapOf("auto_pip" to "true"))).value.autoPictureInPicture)
    }

    @Test fun onlyActiveEligiblePlaybackCanAutomaticallyEnterPip() {
        assertTrue(autoPipAllowed(true, true, true))
        assertFalse(autoPipAllowed(false, true, true))
        assertFalse(autoPipAllowed(true, false, true))
        assertFalse(autoPipAllowed(true, true, false))
    }

    @Test fun pictureInPictureBoundsAreSafeForWideVerticalAndUnknownVideo() {
        assertEquals(1_778, pipAspectThousandths(16f / 9))
        assertEquals(1_778, pipAspectThousandths(0f))
        assertEquals(1_778, pipAspectThousandths(Float.NaN))
        assertEquals(2_380, pipAspectThousandths(3f))
        assertEquals(420, pipAspectThousandths(.2f))
    }

    @Test fun dismissingPipFinishesOnceInEitherCallbackOrder() {
        for (stopFirst in listOf(false, true)) {
            val pip = PipDismissal()
            assertFalse(pip.update(pinned = true))
            assertFalse(pip.update(pinned = stopFirst, stopping = stopFirst))
            assertTrue(pip.update(pinned = false, stopping = !stopFirst))
            assertFalse(pip.update(pinned = false, stopping = true))
        }
    }

    @Test fun expandingPipOrHidingTheActivityDoesNotEndPlayback() {
        val pip = PipDismissal()
        assertFalse(pip.update(pinned = false, stopping = true))
        pip.start()
        assertFalse(pip.update(pinned = true))
        assertFalse(pip.update(pinned = true, stopping = true))
        assertTrue(pip.stopped)
        pip.start()
        assertFalse(pip.stopped)
        assertFalse(pip.update(pinned = false))
        assertFalse(pip.update(pinned = false, resumed = true))
        assertFalse(pip.update(pinned = false, stopping = true))
    }

    @Test fun resumeBeforePipExitDoesNotTurnTheNextHomePressIntoDismissal() {
        val pip = PipDismissal()
        assertFalse(pip.update(pinned = true))
        assertFalse(pip.update(pinned = true, resumed = true))
        assertFalse(pip.update(pinned = false, resumed = true))
        assertFalse(pip.update(pinned = false, stopping = true))
    }

    @Test fun defaultRateSurvivesOtherEditsAndResetRestoresNormalSpeed() {
        val prefs = settingsPreferences(mutableMapOf())
        val settings = PlaybackSettings(prefs)
        assertEquals(1f, settings.value.defaultPlaybackRate)
        for (rate in playbackRates) {
            settings.update(settings.value.copy(defaultPlaybackRate = rate))
            settings.update(settings.value.copy(showRemainingTime = !settings.value.showRemainingTime))
            assertEquals(rate, PlaybackSettings(prefs).value.defaultPlaybackRate)
        }
        settings.resetPlayback()
        assertEquals(1f, PlaybackSettings(prefs).value.defaultPlaybackRate)
    }

    @Test fun invalidRateSettingsFallBackToNormalSpeed() {
        for (invalid in listOf("0", "NaN", "1.11", "3", 1, false)) {
            val prefs = settingsPreferences(mutableMapOf("default_playback_rate" to invalid))
            val settings = PlaybackSettings(prefs)
            assertEquals(1f, settings.value.defaultPlaybackRate)
            settings.update(settings.value.copy(defaultPlaybackRate = Float.POSITIVE_INFINITY))
            assertEquals(1f, settings.value.defaultPlaybackRate)
        }
    }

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
        assertEquals(PlaybackSegmentMode.Prompt, restored.movieCreditsMode)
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
        assertEquals(PlaybackSegmentMode.Prompt, settings.value.movieCreditsMode)
    }

    @Test fun anExplicitLegacyMovieChoiceIsPreservedButTheNewGlobalModeWins() {
        val prefs = settingsPreferences(mutableMapOf("segment_movie_credits_prompt" to false))
        val settings = PlaybackSettings(prefs)
        assertEquals(PlaybackSegmentMode.Off, settings.value.movieCreditsMode)
        settings.update(settings.value.copy(movieCreditsMode = PlaybackSegmentMode.Auto))
        assertEquals(PlaybackSegmentMode.Auto, PlaybackSettings(prefs).value.movieCreditsMode)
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
            episodeCreditsMode = PlaybackSegmentMode.Auto, autoplayNextEpisode = false, movieCreditsMode = PlaybackSegmentMode.Prompt)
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
            "segment_intro_order", "segment_credits_order", "segment_movie_credits_prompt")) assertFalse(key, values.containsKey(key))
    }

    @Test fun legacyCaptionSelectionsMigrateAndSurviveUnrelatedUpdates() {
        for ((brightness, color) in listOf(
            "Dim" to PlaybackCaptionColor.Gray,
            "Soft" to PlaybackCaptionColor.SoftWhite,
            "White" to PlaybackCaptionColor.White,
        )) {
            val values = mutableMapOf<String, Any>(
                "caption_size" to "ExtraLarge",
                "caption_position" to "Lower",
                "caption_brightness" to brightness,
            )
            val prefs = settingsPreferences(values)
            val settings = PlaybackSettings(prefs)
            val expected = PlaybackCaptionPreferences().withStyle(PlaybackCaptionStyle(
                size = PlaybackCaptionSize.ExtraLarge,
                position = PlaybackCaptionPosition.Lower,
                color = color,
            ))
            assertEquals(expected, settings.value.captions)
            settings.update(settings.value.copy(seekStepSeconds = 30))
            assertEquals(expected, PlaybackSettings(prefs).value.captions)
            for (key in listOf("caption_size", "caption_position", "caption_brightness")) {
                assertFalse(key, values.containsKey(key))
            }
        }
    }

    @Test fun eachNonDefaultLegacyCaptionSelectionActivatesCustomTheme() {
        for ((key, selection) in listOf(
            "caption_size" to "Small",
            "caption_position" to "Lower",
            "caption_brightness" to "Dim",
            "caption_brightness" to "Soft",
        )) {
            val captions = PlaybackSettings(settingsPreferences(mutableMapOf(key to selection))).value.captions
            assertEquals(PlaybackCaptionTheme.Custom, captions.theme)
            assertEquals(captions.customStyle, captions.effectiveStyle)
        }
    }

    @Test fun defaultLegacyCaptionsStayOutlinedAndSameValueSaveRemovesOldKeys() {
        val values = mutableMapOf<String, Any>(
            "caption_size" to "Default",
            "caption_position" to "Default",
            "caption_brightness" to "White",
        )
        val prefs = settingsPreferences(values)
        val settings = PlaybackSettings(prefs)
        assertEquals(PlaybackCaptionPreferences(), settings.value.captions)
        settings.update(settings.value)
        assertFalse(values.containsKey("caption_size"))
        assertFalse(values.containsKey("caption_position"))
        assertFalse(values.containsKey("caption_brightness"))
        assertEquals(PlaybackCaptionPreferences(), PlaybackSettings(prefs).value.captions)
    }

    @Test fun customStyleAndOverrideSurvivePresetSwitchesAndReloads() {
        val prefs = settingsPreferences(mutableMapOf())
        var settings = PlaybackSettings(prefs)
        val custom = PlaybackCaptionStyle(
            font = PlaybackCaptionFont.Monospace,
            size = PlaybackCaptionSize.Large,
            position = PlaybackCaptionPosition.Higher,
            color = PlaybackCaptionColor.Cyan,
            background = PlaybackCaptionColor.Gray,
            opacity = PlaybackCaptionOpacity.High,
            edge = PlaybackCaptionEdge.Shadow,
            edgeColor = PlaybackCaptionColor.SoftWhite,
        )
        val customized = PlaybackCaptionPreferences(overrideStyledText = true).withStyle(custom)
        assertEquals(PlaybackCaptionTheme.Custom, customized.theme)
        settings.update(settings.value.copy(captions = customized))
        for (theme in PlaybackCaptionTheme.entries) {
            settings.update(settings.value.copy(captions = settings.value.captions.copy(theme = theme)))
            settings = PlaybackSettings(prefs)
            assertEquals(customized.copy(theme = theme), settings.value.captions)
        }
        assertEquals(custom, settings.value.captions.effectiveStyle)
    }

    @Test fun invalidCaptionEnumsAndTypesUseDefaultsWithoutRevivingLegacySelections() {
        val values = mutableMapOf<String, Any>(
            "caption_theme" to 7,
            "caption_custom_font" to "unknown",
            "caption_custom_size" to "unknown",
            "caption_custom_position" to false,
            "caption_custom_color" to 7,
            "caption_custom_background" to "unknown",
            "caption_custom_opacity" to "unknown",
            "caption_custom_edge" to "unknown",
            "caption_custom_edge_color" to "unknown",
            "caption_override_styled_text" to "true",
            "caption_size" to "ExtraLarge",
            "caption_brightness" to "Dim",
        )
        assertEquals(PlaybackCaptionPreferences(), PlaybackSettings(settingsPreferences(values)).value.captions)
        assertEquals(PlaybackCaptionPreferences(), PlaybackSettings(settingsPreferences(mutableMapOf(
            "caption_size" to 7, "caption_position" to "unknown", "caption_brightness" to false,
        ))).value.captions)
    }

    @Test fun playbackResetPreservesCaptionAndOnlineSubtitlePreferences() {
        val prefs = settingsPreferences(mutableMapOf())
        val settings = PlaybackSettings(prefs)
        val captions = PlaybackCaptionPreferences(overrideStyledText = true).withStyle(PlaybackCaptionStyle(
            color = PlaybackCaptionColor.Yellow,
            size = PlaybackCaptionSize.ExtraLarge,
        ))
        val sources = OnlineSubtitleSources(assrt = false, openSubtitles = true)
        settings.update(settings.value.copy(
            seekStepSeconds = 60,
            hideAfterSeconds = 0,
            introMode = PlaybackSegmentMode.Auto,
            autoplayNextEpisode = false,
            captions = captions,
            onlineSubtitles = true,
            onlineSubtitleSources = sources,
        ))
        settings.resetPlayback()
        val expected = PlaybackPreferences(captions = captions, onlineSubtitles = true, onlineSubtitleSources = sources)
        assertEquals(expected, settings.value)
        assertEquals(expected, PlaybackSettings(prefs).value)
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
