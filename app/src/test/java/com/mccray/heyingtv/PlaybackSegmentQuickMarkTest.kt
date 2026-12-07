package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackSegmentQuickMarkTest {
    private val intro = PlaybackSegmentKind.Intro
    private val credits = PlaybackSegmentKind.Credits
    private val duration = 1_000L

    @Test fun recommendationUsesOpeningPositionAndChoosesCreditsAtMidpoint() {
        assertEquals(intro, recommendedQuickSegmentKind(100L, duration))
        assertEquals(credits, recommendedQuickSegmentKind(900L, duration))
        assertEquals(credits, recommendedQuickSegmentKind(500L, duration))
        assertEquals(intro, recommendedQuickSegmentKind(50L, 101L))
        assertEquals(credits, recommendedQuickSegmentKind(51L, 101L))
        assertEquals(intro, recommendedQuickSegmentKind(Long.MAX_VALUE / 2, Long.MAX_VALUE))
    }

    @Test fun explicitKindOverridesRecommendationWithoutChangingTheLockedBoundary() {
        assertEquals(PlaybackSegment(0L, 900L), quickPlaybackSegment(intro, 900L, duration, true))
        assertEquals(PlaybackSegment(100L, toEnd = true), quickPlaybackSegment(credits, 100L, duration, true))
        assertEquals(PlaybackSegment(0L, 100L), quickPlaybackSegment(intro, 100L, duration, false))
        assertEquals(PlaybackSegment(900L, duration), quickPlaybackSegment(credits, 900L, duration, false))
    }

    @Test fun zeroStartsOnlyCreditsAndEofNeverCreatesAMark() {
        for (episode in listOf(true, false)) {
            assertNull(quickPlaybackSegment(intro, 0L, duration, episode))
            assertEquals(
                if (episode) PlaybackSegment(0L, toEnd = true) else PlaybackSegment(0L, duration),
                quickPlaybackSegment(credits, 0L, duration, episode),
            )
            for (kind in PlaybackSegmentKind.entries) {
                assertNull(quickPlaybackSegment(kind, duration, duration, episode))
                assertNull(quickPlaybackSegment(kind, -1L, duration, episode))
                assertNull(quickPlaybackSegment(kind, duration + 1L, duration, episode))
                assertNull(quickPlaybackSegment(kind, 0L, 0L, episode))
                assertNull(quickPlaybackSegment(kind, 0L, -1L, episode))
            }
        }
    }

    @Test fun editorPrefillsPanelOnlySharedTemplatesButNotProviderReferences() {
        val segment = PlaybackSegment(0L, 100L)
        val reference = PlaybackSegmentCandidate(segments = listOf(segment), allowsPrompt = false)
        for (scope in listOf(PlaybackSegmentScope.Season, PlaybackSegmentScope.Series)) {
            val resolved = PlaybackResolvedSegments(intro = PlaybackResolvedSegment(
                PlaybackSegmentSource.Local, reference, scope,
            ))
            assertEquals(PlaybackSegmentDraft(0L, 100L), segmentEditorDraft(null, resolved, intro))
        }
        val provider = PlaybackResolvedSegments(intro = PlaybackResolvedSegment(
            PlaybackSegmentSource.TheIntroDb, reference,
        ))
        assertEquals(PlaybackSegmentDraft(), segmentEditorDraft(null, provider, intro))
    }
}
