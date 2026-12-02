package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextEpisodePreloadPolicyTest {
    @Test fun preloadStartsWithRequestedDefaultsAndKeepsExplicitPreferences() {
        val defaults = NextEpisodePreloadPreferences()
        assertEquals(80, defaults.thresholdPercent)
        assertEquals(30_000L, defaults.durationMs)
        assertEquals(64L * MiB, defaults.maxBytes)
        val saved = NextEpisodePreloadPreferences(thresholdPercent = 0, durationSeconds = 120, cacheMiB = 16)
        assertEquals(saved.copy(cacheMiB = 32), saved.normalized())
        assertEquals(saved.copy(cacheMiB = 512), saved.copy(cacheMiB = 512).normalized())
        assertEquals(defaults, NextEpisodePreloadPreferences(81, 33, 20).normalized())
    }

    @Test fun enablingPreloadStartsAtEightyInEitherDirectionAndLaterStepsAreFivePercent() {
        assertEquals(80, stepPreloadThreshold(0, -1))
        assertEquals(80, stepPreloadThreshold(0, 1))
        assertEquals(75, stepPreloadThreshold(80, -1))
        assertEquals(85, stepPreloadThreshold(80, 1))
        assertEquals(0, stepPreloadThreshold(5, -1))
        assertEquals(95, stepPreloadThreshold(95, 1))
    }

    @Test fun largeCacheChoiceCannotTakeMemoryNeededByTheLivePlayer() {
        assertEquals(32 * MiB, preloadByteBudget(32 * MiB, 256 * MiB, 64 * MiB))
        assertEquals(64 * MiB, preloadByteBudget(512 * MiB, 256 * MiB, 64 * MiB))
        assertEquals(0L, preloadByteBudget(512 * MiB, 256 * MiB, 212 * MiB))
        assertEquals(512 * MiB, preloadByteBudget(512 * MiB, 2_048 * MiB, 256 * MiB))
    }

    @Test fun exactThresholdUsesTheActualPositionEvenWhenTheEpisodeIsFullyBuffered() {
        assertFalse(canReadNextEpisode(85, 84_999, 100_000, 100_000, true, 1f))
        assertTrue(canReadNextEpisode(85, 85_000, 100_000, 100_000, true, 1f))
        assertFalse(canReadNextEpisode(0, 85_000, 100_000, 100_000, true, 1f))
        assertFalse(canReadNextEpisode(85, 85_000, 0, 100_000, true, 1f))
        assertFalse(canReadNextEpisode(85, 100_000, 100_000, 100_000, true, 1f))
    }

    @Test fun stallsAndPlaybackSpeedReduceSpeculativeReadsWithoutBlockingTheEndOfTheEpisode() {
        assertFalse(canReadNextEpisode(75, 80_000, 100_000, 100_000, false, 1f))
        assertFalse(canReadNextEpisode(75, 80_000, 100_000, 87_999, true, 1f))
        assertTrue(canReadNextEpisode(75, 80_000, 100_000, 88_000, true, 1f))
        assertFalse(canReadNextEpisode(75, 80_000, 100_000, 88_000, true, 2f))
        assertTrue(canReadNextEpisode(75, 80_000, 100_000, 96_000, true, 2f))
        assertTrue(canReadNextEpisode(95, 99_000, 100_000, 100_000, true, 2f))
    }

    private companion object {
        const val MiB = 1_048_576L
    }
}
