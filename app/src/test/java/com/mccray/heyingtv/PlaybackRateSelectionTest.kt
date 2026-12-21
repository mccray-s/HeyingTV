package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRateSelectionTest {
    private val prefs = memoryPreferences()
    private val first = EmbyItem("e1", "Test", 0, EmbyKind.EPISODE, seriesId = "series", seasonNumber = 1)
    private val next = first.copy(id = "e2", seasonNumber = 2)
    private fun open(item: EmbyItem = first, namespace: String = "user-a") =
        PlaybackRateSelection(prefs, namespace, item).also { it.resolveSeries(item.seriesId) }

    @Test fun choiceFollowsSeriesAcrossSeasonsAndRestartsButDoesNotLeak() {
        val initial = open()
        assertTrue(initial.forSeries)
        assertNull(initial.customRate)
        initial.rememberApplied(1.5f)
        assertEquals(1.5f, open(next).customRate)
        assertEquals(1.5f, open(first).customRate)
        assertNull(open(next.copy(seriesId = "other")).customRate)
        assertNull(open(next, "user-b").customRate)
        assertNull(open(EmbyItem("series", "Test", 0, EmbyKind.MOVIE)).customRate)
    }

    @Test fun explicitNormalSpeedAndFollowGlobalAreDifferent() {
        open().rememberApplied(1f)
        assertEquals(1f, open(next).customRate)
        open(next).rememberApplied(null)
        assertNull(open().customRate)
    }

    @Test fun unknownSeriesUsesOnlyTheEpisodeUntilItsIdentityArrives() {
        open().rememberApplied(1.75f)
        val unresolved = open(next.copy(seriesId = null))
        assertFalse(unresolved.forSeries)
        assertNull(unresolved.customRate)
        unresolved.resolveSeries(first.seriesId)
        assertEquals(1.75f, unresolved.customRate)
        assertTrue(unresolved.forSeries)
    }

    @Test fun manualChoiceWinsOverLateMetadataIncludingExplicitReset() {
        open().rememberApplied(1.75f)
        val item = next.copy(seriesId = null)
        val early = open(item)
        early.rememberApplied(1.25f)
        assertEquals(1.25f, open(item).customRate)
        early.resolveSeries(first.seriesId)
        assertEquals(1.25f, open().customRate)
        assertNull(open(item).customRate)
        val reset = open(item)
        reset.rememberApplied(null)
        reset.resolveSeries(first.seriesId)
        assertNull(open().customRate)
    }

    @Test fun movieOverridesAreIndependentAndUnsupportedValuesAreIgnored() {
        val movie = EmbyItem("movie", "Test", 0, EmbyKind.MOVIE, seriesId = "series")
        open(movie).rememberApplied(0.75f)
        open(movie).rememberApplied(3f)
        assertEquals(0.75f, open(movie).customRate)
        assertNull(open(movie.copy(id = "other")).customRate)
        assertNull(open().customRate)
    }

    @Test fun newerEpisodeChoiceSurvivesExitBeforeSeriesIdentification() {
        open().rememberApplied(1.75f)
        open(next.copy(seriesId = null)).rememberApplied(1.25f)
        assertEquals(1.25f, open(next).customRate)
        assertEquals(1.25f, open().customRate)
    }

    @Test fun followGlobalSurvivesExitBeforeSeriesIdentification() {
        open().rememberApplied(1.5f)
        open(next.copy(seriesId = null)).rememberApplied(null)
        assertNull(open(next).customRate)
        assertNull(open().customRate)
    }

    @Test fun delayedEpisodeCannotRestoreAnOlderChoiceAfterSeriesReset() {
        open(next.copy(seriesId = null)).rememberApplied(1.5f)
        open().rememberApplied(null)
        assertNull(open(next).customRate)
        assertNull(open().customRate)
    }

    @Test fun resolvingOutOfOrderDoesNotOverwriteTheLatestChoice() {
        val pending = open(next.copy(seriesId = null))
        pending.rememberApplied(1.5f)
        open().rememberApplied(1.25f)
        pending.resolveSeries(first.seriesId)
        assertEquals(1.25f, pending.customRate)
        assertEquals(1.25f, open().customRate)
    }

    @Test fun legacyItemChoiceCanMigrateWithoutOverwritingASavedSeries() {
        val itemKey = danmakuBindingKey("playback-rate-v1", "user-a", "item", next.id)
        prefs.edit().putString(itemKey, "1.25").apply()
        assertEquals(1.25f, open(next).customRate)
        assertEquals(1.25f, open().customRate)
        open().rememberApplied(1.75f)
        prefs.edit().putString(itemKey, "1.5").apply()
        assertEquals(1.75f, open(next).customRate)
        assertNull(prefs.getString(itemKey, null))
    }
}
