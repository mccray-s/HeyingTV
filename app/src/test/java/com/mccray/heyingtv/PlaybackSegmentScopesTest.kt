package com.mccray.heyingtv

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSegmentScopesTest {
    private val intro = PlaybackSegmentKind.Intro
    private val credits = PlaybackSegmentKind.Credits
    private val season = PlaybackSegmentScope.Season
    private val series = PlaybackSegmentScope.Series
    private val duration = 1_200_000L
    private val order = PlaybackSegmentSourcePreferences()
    private val first = PlaybackSegmentKey("account", "s1e1", "cut-a", duration, "show", 1)
    private val second = first.copy(itemId = "s1e2", sourceId = "cut-b")
    private val followingSeason = first.copy(itemId = "s2e1", seasonNumber = 2)

    @Test fun seasonRulesShareOnlyWithinASeasonWhileSeriesRulesReachTheNextSeason() {
        val firstSeason = requireNotNull(first.templateKey(season, intro))
        val show = first.templateKey(series, intro)
        assertEquals(firstSeason, second.templateKey(season, intro))
        assertNotEquals(firstSeason, followingSeason.templateKey(season, intro))
        assertEquals(show, followingSeason.templateKey(series, intro))
        assertNotEquals(show, first.copy(namespace = "other account").templateKey(series, intro))
        assertNotEquals(show, first.copy(seriesId = "other show").templateKey(series, intro))
        assertNull(first.copy(seasonNumber = 0).templateKey(series, intro))
        assertNull(first.copy(seasonNumber = null).templateKey(season, intro))
        assertEquals(show, first.copy(seasonNumber = null).templateKey(series, intro))
        assertNotEquals(first.draftKey(firstSeason, first.storageKey()), second.draftKey(firstSeason, second.storageKey()))
    }

    @Test fun exactEpisodeOverridesSeasonAndSeasonOverridesSeriesPerSegmentWithoutJoiningBoundaries() {
        val custom = PlaybackSegment(45_000, 70_000)
        val seasonIntro = PlaybackSegment(20_000, 30_000)
        val seriesIntro = PlaybackSegment(0, 90_000)
        val seriesCredits = PlaybackSegment(1_130_000, 1_180_000)
        val rules = PlaybackSegmentRules(
            episode = PlaybackSegmentMarks(intro = custom),
            season = PlaybackSegmentMarks(intro = seasonIntro),
            series = PlaybackSegmentMarks(intro = seriesIntro, credits = seriesCredits),
        )
        fun effective(local: PlaybackSegmentRules) = resolvePlaybackSegments(duration, local, emptyMap(), order)
        assertEquals(custom, effective(rules).intro?.candidate?.segments?.singleOrNull())
        assertEquals(seriesCredits, effective(rules).credits?.candidate?.segments?.singleOrNull())
        assertEquals(seasonIntro, effective(rules.copy(episode = PlaybackSegmentMarks())).intro?.candidate?.segments?.singleOrNull())
        assertEquals(seriesIntro, effective(rules.copy(episode = PlaybackSegmentMarks(), season = PlaybackSegmentMarks()))
            .intro?.candidate?.segments?.singleOrNull())
        val draft = PlaybackSegment(25_000)
        assertEquals(seasonIntro, effective(rules.copy(episode = PlaybackSegmentMarks(draft))).intro?.candidate?.segments?.singleOrNull())
        val overlap = PlaybackSegment(51_000, 56_000)
        val invalidMix = effective(rules.copy(series = PlaybackSegmentMarks(credits = overlap)))
        assertEquals(PlaybackSegmentStatus.NoData, invalidMix.introStatus)
        assertTrue(requireNotNull(invalidMix.intro).candidate.allowsAutoSkip)
        assertFalse(requireNotNull(invalidMix.credits).candidate.allowsPrompt)
    }

    @Test fun explicitlySharedTimesWorkAtDifferentLengthsWithoutJumpingPastTheFollowingScene() {
        val ending = PlaybackSegment(1_130_000, 1_185_000)
        val template = PlaybackSegmentTemplate(ending, duration)
        val restored = requireNotNull(PlaybackSegmentRecord.decodeTemplate(
            PlaybackSegmentRecord.encodeTemplate(template, credits), credits,
        ))
        val projected = requireNotNull(restored.forPlayback(credits, 1_240_000))
        assertEquals(PlaybackSegment(1_170_000, 1_225_000), projected)
        val resolved = resolvePlaybackSegments(1_240_000, PlaybackSegmentRules(season = PlaybackSegmentMarks(credits = projected)),
            emptyMap(), order)
        val prompt = requireNotNull(resolved.actionAt(1_170_000, true, true, true))
        assertEquals(PlaybackSegmentCue.SkipCredits, prompt.cue)
        assertEquals(1_225_000L, prompt.range.endMs)
        assertTrue(prompt.automatic)
        assertNull(resolved.actionAt(1_225_000, true, true, true))
        assertEquals(PlaybackSegment(1_930_000, 1_985_000), restored.forPlayback(credits, 2_000_000))
        assertNull(restored.forPlayback(credits, 60_000))
        val opening = PlaybackSegment(15_000, 47_000)
        assertEquals(opening, PlaybackSegmentTemplate(opening, duration).forPlayback(intro, 1_240_000))
        assertNull(PlaybackSegmentTemplate(opening, duration).forPlayback(intro, 0))
        val incomplete = PlaybackSegmentTemplate(PlaybackSegment(1_140_000), duration)
        assertNull(PlaybackSegmentRecord.decodeTemplate(PlaybackSegmentRecord.encodeTemplate(incomplete, credits), credits))
    }

    @Test fun preparationUsesTheSameResolvedActionAndPreservesColdOpen() {
        val opening = PlaybackSegment(0, 42_000)
        fun start(mark: PlaybackSegment?) = resolvePlaybackSegments(duration,
            PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro = mark)), emptyMap(), order)
            .actionAt(0, true, true, false)?.takeIf { it.automatic }?.range
        assertEquals(opening, start(opening))
        assertNull(start(PlaybackSegment(18_000, 102_000)))
        assertNull(start(opening.copy(endMs = null)))
    }

    @Test fun onlyAnExplicitTrustedTerminalEndingCanShortenNextEpisodePreparation() {
        val finalCredits = PlaybackSegment(duration - 180_000, toEnd = true)
        val promptOnly = PlaybackSegment(finalCredits.startMs)
        fun resolve(mark: PlaybackSegment?, shared: Boolean = false) = resolvePlaybackSegments(duration,
            if (shared) PlaybackSegmentRules(season = PlaybackSegmentMarks(credits = mark))
            else PlaybackSegmentRules(episode = PlaybackSegmentMarks(credits = mark)), emptyMap(), order)
        assertEquals(finalCredits.copy(endMs = duration), resolve(finalCredits).terminalCredits())
        assertNull(resolve(PlaybackSegment(finalCredits.startMs, duration)).terminalCredits())
        assertNull(resolve(promptOnly).terminalCredits())
        assertNull(resolve(null).terminalCredits())
        assertEquals(finalCredits.copy(endMs = duration), resolve(finalCredits, shared = true).terminalCredits())
        val sharedPrompt = requireNotNull(resolve(finalCredits, shared = true).actionAt(duration - 1, true, true, true))
        assertEquals(PlaybackSegmentCue.NextEpisode, sharedPrompt.cue)
        assertTrue(sharedPrompt.automatic)
    }

    @Test fun oldCreditsEndingAtTheFileEndDoesNotEraseAValidIntroWhenTimelineRoundingChanges() {
        val saved = PlaybackSegmentMarks(PlaybackSegment(0, 35_000), PlaybackSegment(duration - 120_000, duration))
        val read = PlaybackSegmentRecord.decodeEpisode(PlaybackSegmentRecord.encode(saved), duration, duration - 31)
        assertEquals(saved.intro, read.intro)
        assertEquals(duration - 31, read.credits?.endMs)
    }

    @Test fun ranksTwoKindsIndependentlyAndNeverPromotesAnUnverifiedCutToAutomatic() {
        val introFromDb = PlaybackSegment(43_000, 128_000)
        val embyTiming = PlaybackSegment(25_000, 80_000)
        val myCredits = PlaybackSegment(1_100_000, 1_180_000)
        val remote = mapOf(
            PlaybackSegmentSource.TheIntroDb to PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(introFromDb), true)),
            PlaybackSegmentSource.Emby to PlaybackSegmentData(intro = PlaybackSegmentCandidate(listOf(embyTiming), true)),
        )
        val local = PlaybackSegmentRules(episode = PlaybackSegmentMarks(credits = myCredits))
        val result = resolvePlaybackSegments(duration, local, remote, order)
        assertEquals(PlaybackSegmentSource.Emby, result.intro?.source)
        assertEquals(embyTiming, result.intro?.candidate?.segments?.singleOrNull())
        assertEquals(myCredits, result.credits?.candidate?.segments?.singleOrNull())
        assertEquals(PlaybackSegmentStatus.Conflict, result.introStatus)
        assertFalse(requireNotNull(result.intro).candidate.allowsPrompt)
        val ambiguous = remote.getValue(PlaybackSegmentSource.TheIntroDb).copy(
            intro = PlaybackSegmentCandidate(listOf(introFromDb), allowsPrompt = false), status = PlaybackSegmentStatus.Unverified,
        )
        val fallback = resolvePlaybackSegments(duration, local, remote + (PlaybackSegmentSource.TheIntroDb to ambiguous), order)
        assertEquals(PlaybackSegmentSource.Emby, fallback.intro?.source)
        val noFallback = resolvePlaybackSegments(duration, local, mapOf(PlaybackSegmentSource.TheIntroDb to ambiguous), order)
        assertFalse(requireNotNull(noFallback.intro).candidate.allowsAutoSkip)
        val promptOnly = resolvePlaybackSegments(duration, local.copy(episodeDisabled = setOf(intro)), remote, order)
        assertEquals(embyTiming, promptOnly.intro?.candidate?.segments?.singleOrNull())
        assertFalse(requireNotNull(promptOnly.intro).candidate.allowsAutoSkip)
        assertFalse(requireNotNull(promptOnly.intro).candidate.allowsPrompt)
    }

    @Test fun explicitSharedIntroTakesPriorityAndHonorsGlobalAuto() {
        val template = PlaybackSegment(0, 120_000)
        val confirmed = PlaybackSegment(15_000, 45_000)
        val local = PlaybackSegmentRules(season = PlaybackSegmentMarks(intro = template))
        val chapters = mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData(
            intro = PlaybackSegmentCandidate(listOf(confirmed), allowsAutoSkip = true),
        ))
        val resolved = resolvePlaybackSegments(duration, local, chapters, order)
        val action = requireNotNull(resolved.actionAt(0, true, true, true))
        assertEquals(template, action.range)
        assertEquals(PlaybackSegmentMode.Auto, action.modeFor(PlaybackPreferences(introMode = PlaybackSegmentMode.Auto), true))
        val sharedDisabled = order.withSourceSettings(intro, order.intro.toggle(PlaybackSegmentSource.Local))
        val fallback = resolvePlaybackSegments(duration, local, chapters, sharedDisabled)
        assertEquals(confirmed, fallback.actionAt(15_000, true, true, true)?.range)
    }

    @Test fun editingADraftDoesNotSupersedeTheSavedSeasonRule() {
        val saved = PlaybackSegment(0, 15_000)
        val draft = PlaybackSegment(2_000)
        val local = PlaybackSegmentRules(season = PlaybackSegmentMarks(intro = saved),
            sharedDrafts = mapOf(season to PlaybackSegmentMarks(intro = draft, pendingKind = intro)))
        assertEquals(PlaybackSegmentDraft(startMs = 2_000), local.draft(intro))
        assertEquals(saved, local.at(season).intro)
        val resolved = resolvePlaybackSegments(duration, local, emptyMap(), order)
        assertEquals(saved, resolved.actionAt(5_000, true, true, false)?.range)
    }

    @Test fun independentEndFirstDraftNeverReplacesConfirmedRulesOrPlayback() {
        val saved = PlaybackSegment(0, 15_000)
        val draft = PlaybackSegmentDraft(endMs = 20_000)
        val local = PlaybackSegmentRules(
            season = PlaybackSegmentMarks(intro = saved),
            editorDrafts = mapOf(intro to draft),
        )
        assertEquals(draft, local.draft(intro))
        assertNull(draft.complete(intro, duration, true))
        assertEquals(saved, local.at(season).intro)
        val action = requireNotNull(resolvePlaybackSegments(duration, local, emptyMap(), order)
            .actionAt(5_000, true, true, false))
        assertEquals(saved, action.range)
        assertTrue(action.automatic)
        assertEquals(PlaybackSegment(1_000, 20_000), draft.copy(startMs = 1_000).complete(intro, duration, true))
    }

    @Test fun explicitEditorDraftWinsLegacyStartsWithoutLeakingEitherIntoSavedMarks() {
        val local = PlaybackSegmentRules(
            episode = PlaybackSegmentMarks(intro = PlaybackSegment(2_000), pendingKind = intro),
            sharedDrafts = mapOf(season to PlaybackSegmentMarks(intro = PlaybackSegment(3_000), pendingKind = intro)),
            editorDrafts = mapOf(intro to PlaybackSegmentDraft(endMs = 10_000)),
        )
        assertEquals(PlaybackSegmentDraft(endMs = 10_000), local.draft(intro))
        assertNull(local.at(PlaybackSegmentScope.Episode).intro)
        assertNull(local.at(season).intro)
        assertNull(resolvePlaybackSegments(duration, local, emptyMap(), order).actionAt(5_000, true, true, false))
    }

    @Test fun terminalDraftRequiresExplicitEpisodeCreditsAndBoundedEndRemainsBounded() {
        val terminal = PlaybackSegmentDraft(startMs = 90_000, toEnd = true)
        assertEquals(PlaybackSegment(90_000, toEnd = true), terminal.complete(credits, 100_000, true))
        assertNull(terminal.complete(intro, 100_000, true))
        assertNull(terminal.complete(credits, 100_000, false))
        assertNull(terminal.copy(endMs = 100_000).complete(credits, 100_000, true))
        val bounded = PlaybackSegmentDraft(90_000, 100_000)
        assertEquals(PlaybackSegment(90_000, 100_000), bounded.complete(credits, 100_000, true))
        assertNull(bounded.copy(startMs = 100_000).complete(credits, 100_000, true))
        assertNull(bounded.copy(startMs = -1).complete(credits, 100_000, true))
        assertNull(bounded.copy(endMs = 89_000).complete(credits, 100_000, true))
    }

    @Test fun independentDraftPersistenceRoundTripsBothEndpointsAndRejectsCorruption() {
        for (draft in listOf(PlaybackSegmentDraft(), PlaybackSegmentDraft(endMs = 25_000),
            PlaybackSegmentDraft(startMs = 30_000), PlaybackSegmentDraft(30_000, 25_000),
            PlaybackSegmentDraft(90_000, toEnd = true))) {
            assertEquals(draft, PlaybackSegmentRecord.decodeDraft(
                PlaybackSegmentRecord.encodeDraft(draft), credits, 100_000, true))
        }
        for (raw in listOf("""{"version":2,"endMs":20000}""", """{"version":1,"endMs":"20000"}""",
            """{"version":1,"startMs":-1}""", """{"version":1,"endMs":100001}""",
            """{"version":1,"toEnd":"true"}""", """{"version":1,"toEnd":true,"endMs":100000}""")) {
            assertNull(raw, PlaybackSegmentRecord.decodeDraft(raw, credits, 100_000, true))
        }
    }

    @Test fun editorDraftIdentityDoesNotBorrowRoundedDurationsOrAnotherSourceOrAccount() {
        val key = first.editorDraftKey(intro)
        assertNotEquals(key, first.copy(durationMs = duration + 1).editorDraftKey(intro))
        assertNotEquals(key, first.copy(sourceId = "cut-other").editorDraftKey(intro))
        assertNotEquals(key, first.copy(namespace = "another-account").editorDraftKey(intro))
        assertNotEquals(key, first.copy(itemId = "another-item").editorDraftKey(intro))
        assertNotEquals(key, first.editorDraftKey(credits))
    }

    @Test fun confirmedLocalScopeDoesNotWaitForLowerPriorityProviders() {
        val candidate = PlaybackSegment(0, 120_000)
        val local = PlaybackSegmentRules(episode = PlaybackSegmentMarks(intro = candidate))
        val pending = mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData(status = PlaybackSegmentStatus.Loading))
        val resolved = resolvePlaybackSegments(duration, local, pending, order)
        assertEquals(candidate, resolved.actionAt(0, true, true, false)?.range)
        assertTrue(requireNotNull(resolved.intro).candidate.allowsAutoSkip)
    }

    @Test fun missingSeasonIdentityCannotSkipBeforeTheSeasonOverrideLoads() {
        val seriesMark = PlaybackSegment(0, 90_000)
        val seasonMark = PlaybackSegment(32_000, 65_000)
        val episodeMark = PlaybackSegment(0, 10_000)
        val chapters = mapOf(PlaybackSegmentSource.Emby to PlaybackSegmentData(
            intro = PlaybackSegmentCandidate(listOf(PlaybackSegment(0, 50_000))),
        ))
        val partial = PlaybackSegmentRules(series = PlaybackSegmentMarks(intro = seriesMark))
        fun resolve(local: PlaybackSegmentRules, pending: Boolean) =
            resolvePlaybackSegments(duration, local, chapters, order, episodeIdentityPending = pending)
        assertNull(resolve(PlaybackSegmentRules(), true).actionAt(0, true, true, false))
        assertNull(resolve(partial, true).actionAt(0, true, true, false))
        assertEquals(episodeMark, resolve(partial.copy(episode = PlaybackSegmentMarks(intro = episodeMark)), true)
            .actionAt(0, true, true, false)?.range)
        val hydrated = resolve(partial.copy(season = PlaybackSegmentMarks(intro = seasonMark)), false)
        assertNull(hydrated.actionAt(0, true, true, false))
        assertEquals(seasonMark, hydrated.actionAt(32_000, true, true, false)?.range)
    }

    @Test fun preparedIntroRequiresKnownMatchingRuntimeAndCurrentAutoMode() {
        val opening = PlaybackSegment(0, 35_000)
        val stream = EmbyStream(
            EmbyItem("s1e2", "第二集", 0, EmbyKind.EPISODE), EmbyMethod.DirectPlay,
            "https://example.invalid/video.mp4".toHttpUrl(), hls = false, sourceVideo = null,
            startPositionMs = 0, sourceId = "cut-b", playSessionId = "session", liveStreamId = null,
            audioStreamIndex = null, tracks = emptyList(), choice = EmbyTrackChoice(), sourceDurationMs = duration,
        )
        val intro = PlaybackStartupIntro(opening, duration, 3, order)
        val plan = PreparedNextEpisode(
            NextEpisodeTarget(1, stream.item.id, NextEpisodePreloadPreferences(), PlaybackCacheSize.Off,
                segmentRevision = 3, introMode = PlaybackSegmentMode.Auto, originSourceId = "cut-a"),
            stream, emptyList(), intro,
        )
        assertEquals(35_000L, plan.startPositionMs)
        assertEquals(5_000L, plan.targetDurationMs)
        assertTrue(plan.matches(plan.target, 0, play = true))
        assertFalse(plan.matches(plan.target, 0, play = false))
        assertFalse(plan.matches(plan.target, 1, play = true))
        listOf(
            plan.target.copy(introMode = PlaybackSegmentMode.Off),
            plan.target.copy(episodeCreditsMode = PlaybackSegmentMode.Auto),
            plan.target.copy(autoplayNextEpisode = false),
            plan.target.copy(segmentRevision = 4),
            plan.target.copy(originSourceId = "different-cut"),
            plan.target.copy(preferredSourceId = "remembered-cut"),
            plan.target.copy(segmentSources = order.copy(intro = order.intro.toggle(PlaybackSegmentSource.Emby))),
        ).forEach { assertFalse(plan.matches(it, 0, play = true)) }
        val normal = plan.copy(target = plan.target.copy(introMode = PlaybackSegmentMode.Off), startupIntro = null)
        assertEquals(0L, normal.startPositionMs)
        assertEquals(12_000L, normal.targetDurationMs)
        assertTrue(normal.matches(normal.target, 0, play = false))
        assertEquals(opening, intro.confirm(duration, true, 35_000, 3, PlaybackSegmentMode.Auto, order))
        assertNull(intro.confirm(0, true, 35_000, 3, PlaybackSegmentMode.Auto, order))
        assertNull(intro.confirm(35_000, true, 35_000, 3, PlaybackSegmentMode.Auto, order))
        assertNull(intro.confirm(duration, false, 35_000, 3, PlaybackSegmentMode.Auto, order))
        assertNull(intro.confirm(duration, true, 0, 3, PlaybackSegmentMode.Auto, order))
        assertNull(intro.confirm(duration, true, 35_000, 4, PlaybackSegmentMode.Auto, order))
        assertNull(intro.confirm(duration, true, 35_000, 3, PlaybackSegmentMode.Prompt, order))
        assertNull(intro.confirm(duration, true, 35_000, 3, PlaybackSegmentMode.Auto,
            order.copy(intro = order.intro.toggle(PlaybackSegmentSource.Episode))))
        assertNull(intro.confirm(duration + 1, true, 35_000, 3, PlaybackSegmentMode.Auto, order))
    }

}
