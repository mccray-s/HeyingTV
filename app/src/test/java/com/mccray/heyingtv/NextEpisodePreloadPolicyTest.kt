package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextEpisodePreloadPolicyTest {
    @Test fun diskCapacityDefaultsToOneGiBAndEveryStepUsesTheSavedMiBValue() {
        assertEquals(1_024 * MiB, PlaybackPreferences().cacheSize.bytes)
        for (index in 0..16) {
            val size = PlaybackCacheSize.fromIndex(index)
            assertEquals(index * 256 * MiB, size.bytes)
            assertEquals(size, PlaybackCacheSize.fromStored(index * 256))
        }
        assertEquals(PlaybackCacheSize.Off, PlaybackCacheSize.fromStored(0))
        assertEquals(PlaybackCacheSize.Default, PlaybackCacheSize.fromStored(1_100))
        assertEquals(PlaybackCacheSize.Default, PlaybackCacheSize.fromStored(4_352))
    }

    @Test fun invalidSavedThresholdDoesNotEnableEarlyPreloading() {
        assertEquals(80, NextEpisodePreloadPreferences(81).normalized().thresholdPercent)
        assertEquals(75, NextEpisodePreloadPreferences(75).normalized().thresholdPercent)
        assertEquals(0, NextEpisodePreloadPreferences(0).normalized().thresholdPercent)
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
        for (threshold in listOf(75, 80)) {
            val position = threshold * 1_000L
            assertFalse(canReadNextEpisode(threshold, position - 1, 100_000, 100_000, true, 1f))
            assertTrue(canReadNextEpisode(threshold, position, 100_000, 100_000, true, 1f))
            assertFalse(canReadNextEpisode(0, position, 100_000, 100_000, true, 1f))
            assertFalse(canReadNextEpisode(threshold, position, 0, 100_000, true, 1f))
            assertFalse(canReadNextEpisode(threshold, 100_000, 100_000, 100_000, true, 1f))
        }
    }

    @Test fun stallsAndPlaybackSpeedReduceSpeculativeReadsWithoutBlockingTheEndOfTheEpisode() {
        assertFalse(canReadNextEpisode(75, 80_000, 100_000, 100_000, false, 1f))
        assertFalse(canReadNextEpisode(75, 80_000, 100_000, 87_999, true, 1f))
        assertTrue(canReadNextEpisode(75, 80_000, 100_000, 88_000, true, 1f))
        assertFalse(canReadNextEpisode(75, 80_000, 100_000, 88_000, true, 2f))
        assertTrue(canReadNextEpisode(75, 80_000, 100_000, 96_000, true, 2f))
        assertTrue(canReadNextEpisode(95, 99_000, 100_000, 100_000, true, 2f))
    }

    @Test fun fixedCreditsScheduleEarlierOnlyWhenCurrentPlaybackHasEnoughHeadroom() {
        assertFalse(canReadNextEpisode(80, 64_000, 120_000, 80_000, true, 1f))
        assertFalse(canReadNextEpisode(80, 63_999, 120_000, 80_000, true, 1f, automaticAdvanceMs = 80_000))
        assertFalse(canReadNextEpisode(80, 64_000, 120_000, 71_999, true, 1f, automaticAdvanceMs = 80_000))
        assertTrue(canReadNextEpisode(80, 64_000, 120_000, 80_000, true, 3f, automaticAdvanceMs = 80_000))
        assertFalse(canReadNextEpisode(80, 64_000, 120_000, 80_000, false, 1f, automaticAdvanceMs = 80_000))
        assertFalse(canReadNextEpisode(0, 64_000, 120_000, 80_000, true, 1f, automaticAdvanceMs = 80_000))
        assertTrue(canReadNextEpisode(80, 96_000, 120_000, 120_000, true, 1f, automaticAdvanceMs = 80_000))
    }

    @Test fun terminalWindowNeedsTheSameThresholdAndLiveBufferAsNaturalPlayback() {
        assertFalse(canReadNextEpisode(75, 53_999, 100_000, 62_000, true, 1f, 72_000))
        assertFalse(canReadNextEpisode(75, 54_000, 100_000, 61_999, true, 1f, 72_000))
        assertTrue(canReadNextEpisode(75, 54_000, 100_000, 62_000, true, 1f, 72_000))
        assertFalse(canReadNextEpisode(75, 54_000, 100_000, 62_000, true, 1f))
        assertTrue(canReadNextEpisode(75, 75_000, 100_000, 83_000, true, 1f))
    }

    @Test fun progressiveCandidateWaitsForItsWholeBudgetWithoutReadingOrBorrowingForegroundSpace() {
        val candidate = NextEpisodeDiskAllocation(64 * MiB)
        assertEquals(64 * MiB, candidate.reservation(false, 0))
        assertFalse(candidate.canRead(64 * MiB - 1, false, 0))
        assertTrue(candidate.canRead(64 * MiB, false, 0))
        // Pausing after partial progress must still protect both existing and future writes.
        assertEquals(64 * MiB, candidate.reservation(false, 8 * MiB))
        assertFalse(candidate.canRead(8 * MiB, false, 8 * MiB))
    }

    @Test fun settledDiskWarmthReleasesUnusedRoomButProtectsCommittedBytes() {
        val candidate = NextEpisodeDiskAllocation(64 * MiB)
        assertEquals(12 * MiB, candidate.reservation(true, 12 * MiB))
        assertTrue(candidate.canRead(12 * MiB, true, 12 * MiB))
        assertFalse(candidate.canRead(12 * MiB - 1, true, 12 * MiB))
        assertEquals(0L, candidate.reservation(true, 0))
    }

    @Test fun memoryWarmthAfterDiskFailureOrForHlsNeedsNoDiskSpace() {
        val disk = NextEpisodeDiskAllocation(64 * MiB)
        assertFalse(disk.canRead(0, false, 4 * MiB))
        // The failed disk source is discarded; its replacement reads genuine memory input.
        val memory = NextEpisodeDiskAllocation(0)
        assertEquals(0L, memory.reservation(false, 0))
        assertTrue(memory.canRead(0, false, 0))
        assertEquals(0L, memory.reservation(true, 0))
    }

    private companion object {
        const val MiB = 1_048_576L
    }
}
