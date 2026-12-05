package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentMarksTest {
    private val intro = PlaybackSegmentKind.Intro
    private val credits = PlaybackSegmentKind.Credits
    private val duration = 100_000L

    @Test fun startAndEndRejectInvalidUnknownEqualInvertedOrOverlappingBoundaries() {
        val empty = PlaybackSegmentMarks()
        assertNull(empty.withStart(intro, -1, duration))
        assertNull(empty.withStart(intro, duration, duration))
        assertNull(empty.withStart(intro, duration + 1, duration))
        assertNull(empty.withStart(intro, 0, 0))
        assertNull(empty.withEnd(intro, 10_000, duration))
        val started = requireNotNull(empty.withStart(intro, 5_000, duration))
        assertNull(started.withEnd(intro, 5_000, duration))
        assertNull(started.withEnd(intro, 4_999, duration))
        assertNull(started.withEnd(intro, duration + 1, duration))
        val both = PlaybackSegmentMarks(PlaybackSegment(5_000, 15_000), PlaybackSegment(80_000, 95_000))
        assertNull(both.withEnd(intro, 80_001, duration))
        assertNull(both.withStart(credits, 14_999, duration))
        assertNull(both.withStart(intro, 15_000, duration))
        assertNotNull(both.withEnd(intro, 80_000, duration))
        assertNotNull(both.withStart(credits, 15_000, duration))
        assertNull(PlaybackSegmentMarks(intro = PlaybackSegment(20_000))
            .withStart(credits, 20_000, duration))
        assertNull(PlaybackSegmentMarks(credits = PlaybackSegment(20_000))
            .withStart(intro, 30_000, duration))
    }

    @Test fun endingAtDurationIsValidAndOnlyMatchingPendingIsCleared() {
        val started = requireNotNull(PlaybackSegmentMarks().withStart(credits, 80_000, duration))
        val ended = requireNotNull(started.withEnd(credits, duration, duration))
        assertEquals(PlaybackSegment(80_000, duration), ended.get(credits))
        assertNull(ended.pendingKind)
        val otherPending = PlaybackSegmentMarks(PlaybackSegment(0), PlaybackSegment(80_000), credits)
        assertEquals(credits, requireNotNull(otherPending.withEnd(intro, 10_000, duration)).pendingKind)
    }

    @Test fun revisingCompleteStartRetainsEndAndDeletionDoesNotEraseOtherPending() {
        val both = PlaybackSegmentMarks(PlaybackSegment(0, 10_000), PlaybackSegment(80_000), credits)
        val revised = requireNotNull(both.withStart(intro, 2_000, duration))
        assertEquals(PlaybackSegment(2_000, 10_000), revised.intro)
        assertEquals(credits, revised.pendingKind)
        assertEquals(PlaybackSegmentMarks(credits = both.credits, pendingKind = credits), both.without(intro))
        assertEquals(PlaybackSegmentMarks(intro = both.intro), both.without(credits))
    }

    @Test fun persistedInitialAndCompleteMarksRoundTripWithoutLosingMilliseconds() {
        val initial = requireNotNull(PlaybackSegmentMarks().withStart(intro, 1_234, duration))
        assertEquals(initial, PlaybackSegmentRecord.decode(PlaybackSegmentRecord.encode(initial), duration))
        assertNull(PlaybackSegmentRecord.decode(PlaybackSegmentRecord.encode(initial), duration).intro?.endMs)
        val complete = PlaybackSegmentMarks(PlaybackSegment(1_234, 9_876), PlaybackSegment(80_001, duration))
        assertEquals(complete, PlaybackSegmentRecord.decode(PlaybackSegmentRecord.encode(complete), duration))
        val longMedia = PlaybackSegmentMarks(credits = PlaybackSegment(3_000_000_000L, 4_000_000_000L))
        assertEquals(longMedia, PlaybackSegmentRecord.decode(PlaybackSegmentRecord.encode(longMedia), 4_000_000_000L))
        assertEquals(PlaybackSegmentMarks(), PlaybackSegmentRecord.decode(PlaybackSegmentRecord.encode(complete), 90_000))
    }

    @Test fun malformedOrUnsafeRecordsCannotBecomeSkipMarks() {
        val invalid = listOf(
            null, "", "[]", "{", "{}",
            """{"version":3,"intro":{"startMs":0,"endMs":100}}""",
            """{"version":1,"credits":{"startMs":10,"toEnd":true}}""",
            """{"version":2,"credits":{"startMs":10,"toEnd":"true"}}""",
            """{"version":2,"credits":{"startMs":10,"toEnd":true,"endMs":100}}""",
            """{"version":2,"credits":{"startMs":100000,"toEnd":true}}""",
            """{"version":2,"intro":{"startMs":10,"toEnd":true}}""",
            """{"version":1,"intro":{"startMs":"0","endMs":100}}""",
            """{"version":1,"intro":{"startMs":0.5,"endMs":100}}""",
            """{"version":1,"intro":{"startMs":null,"endMs":100}}""",
            """{"version":1,"intro":{"startMs":0,"endMs":0}}""",
            """{"version":1,"intro":{"startMs":-1,"endMs":100}}""",
            """{"version":1,"intro":{"startMs":0,"endMs":100001}}""",
            """{"version":1,"intro":{"startMs":0,"endMs":200},"credits":{"startMs":100,"endMs":300}}""",
            """{"version":1,"intro":{"startMs":300},"credits":{"startMs":100}}""",
            """{"version":1,"pendingKind":"Intro"}""",
            """{"version":1,"intro":{"startMs":0,"endMs":100},"pendingKind":"Unknown"}""",
        )
        invalid.forEach { raw ->
            assertEquals(raw, PlaybackSegmentMarks(), PlaybackSegmentRecord.decode(raw, duration, isEpisode = true))
        }
        assertFalse(PlaybackSegmentMarks().isValid(0))
    }

    @Test fun v1MigratesOnlyAnEpisodeEndingAtTheReferenceDuration() {
        fun old(ending: String) = """{"version":1,"credits":{"startMs":92000$ending}}"""
        fun read(raw: String, episode: Boolean = true) =
            PlaybackSegmentRecord.decodeEpisode(raw, duration, duration + 500, episode).credits
        assertEquals(PlaybackSegment(92_000, toEnd = true), read(old(""","endMs":100000""")))
        assertEquals(PlaybackSegment(92_000, 100_500), read(old(""","endMs":100000"""), episode = false))
        assertEquals(PlaybackSegment(92_000, 97_000), read(old(""","endMs":97000""")))
        assertEquals(PlaybackSegment(92_000), read(old("")))
    }

    @Test fun singlePointCreditsSurvivePersistenceAndRemainEndRelativeAcrossEpisodes() {
        val draft = requireNotNull(PlaybackSegmentMarks().withStart(credits, 91_000, duration))
        val marks = requireNotNull(draft.withTerminalCredits(92_000, duration))
        val terminal = requireNotNull(marks.credits)
        assertNull(marks.pendingKind)
        assertNull(marks.withTerminalCredits(duration, duration))
        assertNull(PlaybackSegmentMarks(intro = PlaybackSegment(0, 95_000)).withTerminalCredits(92_000, duration))
        val raw = PlaybackSegmentRecord.encode(marks)
        assertFalse(raw.contains("endMs"))
        assertEquals(marks, PlaybackSegmentRecord.decodeEpisode(raw, duration, duration, isEpisode = true))
        assertNull(PlaybackSegmentRecord.decodeEpisode(raw, duration, duration).credits)
        val encoded = PlaybackSegmentRecord.encodeTemplate(PlaybackSegmentTemplate(terminal, duration), credits)
        val template = requireNotNull(PlaybackSegmentRecord.decodeTemplate(encoded, credits))
        assertEquals(PlaybackSegment(112_000, toEnd = true), template.forPlayback(credits, 120_000))
        assertNull(template.forPlayback(credits, 7_000))
    }

    @Test fun persistedIdentitySeparatesAccountItemSourceDurationAndFraming() {
        val key = PlaybackSegmentKey("namespace", "item", "source", duration)
        val digest = key.storageKey()
        assertEquals(64, digest.length)
        assertTrue(digest.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(digest, key.copy().storageKey())
        listOf(key.copy(namespace = "other"), key.copy(itemId = "other"),
            key.copy(sourceId = "other"), key.copy(durationMs = duration + 1))
            .forEach { assertNotEquals(digest, it.storageKey()) }
        assertNotEquals(PlaybackSegmentKey("ab", "c", "source", duration).storageKey(),
            PlaybackSegmentKey("a", "bc", "source", duration).storageKey())
    }
}
