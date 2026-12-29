package com.ahmedsoliman.asmusic.core

import com.ahmedsoliman.asmusic.core.PlaybackRules.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRulesTest {
    @Test fun sleepFadeNeverBoostsQuietOrDuckedTracks() {
        assertEquals(0.4f, PlaybackRules.timedGain(0.4f, null), 0.001f)
        assertEquals(0.4f, PlaybackRules.timedGain(0.4f, 30), 0.001f)
        assertEquals(0.2f, PlaybackRules.timedGain(0.4f, 10), 0.001f)
        assertEquals(0f, PlaybackRules.timedGain(0.4f, 0), 0.001f)
    }

    @Test fun carPagesAreDisjointAndHandleFullLibraryRequests() {
        val all = (1..5).toList()
        assertEquals(all, PlaybackRules.carPage(all, 0, Int.MAX_VALUE))
        assertEquals(listOf(3, 4), PlaybackRules.carPage(all, 1, 2))
        assertEquals(listOf(5), PlaybackRules.carPage(all, 2, 2))
        assertTrue(PlaybackRules.carPage(all, Int.MAX_VALUE, Int.MAX_VALUE).isEmpty())
        assertTrue(PlaybackRules.carPage(all, 0, 0).isEmpty())
    }

    @Test fun screenOffOverridesStaleVisibilityButKeepsFades() {
        assertEquals(5000L, PlaybackRules.tickDelayMs(true, true, false, 60000, 200000, 0))
        assertEquals(250L, PlaybackRules.tickDelayMs(true, true, false, 199000, 200000, 4000))
    }

    @Test fun coverSamplesUseDimensionsInsteadOfCompressedSize() {
        assertEquals(1, CoverSizing.sample(600, 600, 1024))
        assertEquals(1, CoverSizing.sample(1024, 768, 1024))
        assertEquals(4, CoverSizing.sample(3000, 4000, 1024))
        assertEquals(8, CoverSizing.sample(8000, 4000, 1536))
    }

    @Test fun callResumeHonorsTimeoutFocusAndStableEnd() {
        fun decide(ms: Long, samples: Int, enabled: Boolean = true, busy: Boolean = false) =
            PlaybackRules.callAction(ms, samples, enabled, busy)
        assertEquals(PlaybackRules.CallAction.WAIT, decide(3_600_000L, 2))
        assertEquals(PlaybackRules.CallAction.RESUME, decide(3_600_000L, 3))
        assertEquals(PlaybackRules.CallAction.STAY_PAUSED, decide(7_200_000L, 0))
        assertEquals(PlaybackRules.CallAction.STAY_PAUSED, decide(7_200_001L, 3))
        assertEquals(PlaybackRules.CallAction.STAY_PAUSED, decide(5000L, 3, busy = true))
        assertEquals(PlaybackRules.CallAction.STAY_PAUSED, decide(5000L, 3, enabled = false))
    }


    // ------------------------------------------------------------- crossfade

    @Test fun noFadeWhenOff() {
        assertEquals(1f, PlaybackRules.fadeFactor(0, 200_000, 0), 0f)
        assertEquals(1f, PlaybackRules.fadeFactor(199_999, 200_000, 0), 0f)
    }

    @Test fun fadesInAtTheStartAndOutAtTheEnd() {
        assertEquals(0f, PlaybackRules.fadeFactor(0, 200_000, 4000), 0.001f)
        assertEquals(0.5f, PlaybackRules.fadeFactor(2000, 200_000, 4000), 0.001f)
        assertEquals(1f, PlaybackRules.fadeFactor(100_000, 200_000, 4000), 0.001f)
        assertEquals(0.25f, PlaybackRules.fadeFactor(199_000, 200_000, 4000), 0.001f)
    }

    @Test fun unknownDurationNeverMutes() {
        assertEquals(1f, PlaybackRules.fadeFactor(0, 0, 4000), 0f)
        assertEquals(1f, PlaybackRules.fadeFactor(500, -1, 4000), 0f)
    }

    // ------------------------------------------------------------- sleep timer

    @Test fun sleepFadesOnlyInTheLast20Seconds() {
        assertEquals(1f, PlaybackRules.sleepVolume(600), 0f)
        assertEquals(1f, PlaybackRules.sleepVolume(20), 0f)
        assertEquals(0.5f, PlaybackRules.sleepVolume(10), 0.001f)
        assertEquals(0f, PlaybackRules.sleepVolume(0), 0f)
    }

    @Test fun sleepChipRoundsUp() {
        assertEquals(30, PlaybackRules.sleepMinutesShown(30 * 60))
        assertEquals(30, PlaybackRules.sleepMinutesShown(29 * 60 + 1))
        assertEquals(1, PlaybackRules.sleepMinutesShown(1))
        assertEquals(0, PlaybackRules.sleepMinutesShown(0))
    }

    /** Runs the timer loop the way PlayerController does and checks what it would do. */
    @Test fun sleepTimerWakesAboutOncePerMinuteAndEndsOnTime() {
        var left = 30 * 60
        var wakes = 0
        var elapsed = 0
        val chips = mutableListOf<Int>()
        while (left > 0) {
            val chunk = PlaybackRules.sleepChunkS(left)
            assertTrue("chunk must be positive", chunk > 0)
            assertTrue("never overshoot", chunk <= left)
            elapsed += chunk; left -= chunk; wakes++
            chips += PlaybackRules.sleepMinutesShown(left)
        }
        assertEquals(30 * 60, elapsed)
        // 29 minute-steps + 1 step to the fade + 20 fade seconds, not 1,800 wake-ups
        assertTrue("wakes=$wakes", wakes <= 51)
        assertEquals(chips.sortedDescending(), chips)       // chip counts down, never up
        assertEquals(0, chips.last())
    }

    @Test fun sleepTimerStillFadesSecondBySecond() {
        for (s in 1..20) assertEquals(1, PlaybackRules.sleepChunkS(s))
        assertEquals(1, PlaybackRules.sleepChunkS(21))
        assertEquals(40, PlaybackRules.sleepChunkS(60))
    }

    // ------------------------------------------------------------- online queue

    @Test fun nextAndPreviousMoveOneSong() {
        assertEquals(Step.Play(2), PlaybackRules.streamStep(1, 1, 5, RepeatMode.OFF, false))
        assertEquals(Step.Play(0), PlaybackRules.streamStep(1, -1, 5, RepeatMode.OFF, false))
    }

    @Test fun endOfQueueStopsWithoutRepeatOrRadio() {
        assertEquals(Step.Stop, PlaybackRules.streamStep(4, 1, 5, RepeatMode.OFF, false))
        assertEquals(Step.Stop, PlaybackRules.streamStep(0, -1, 5, RepeatMode.OFF, false))
        assertEquals(Step.Stop, PlaybackRules.streamStep(0, 1, 0, RepeatMode.ALL, true))
    }

    @Test fun repeatAllWrapsToTheFirstSong() {
        assertEquals(Step.Play(0), PlaybackRules.streamStep(4, 1, 5, RepeatMode.ALL, false))
        assertEquals(Step.Play(3), PlaybackRules.streamStep(2, 1, 5, RepeatMode.ALL, false))
    }

    @Test fun repeatOneReplaysTheSameSongButPreviousStillWorks() {
        assertEquals(Step.Play(2), PlaybackRules.streamStep(2, 1, 5, RepeatMode.ONE, false))
        assertEquals(Step.Play(1), PlaybackRules.streamStep(2, -1, 5, RepeatMode.ONE, false))
    }

    @Test fun radioWaitsForMoreSongsInsteadOfStopping() {
        assertEquals(Step.WaitForRadio(5), PlaybackRules.streamStep(4, 1, 5, RepeatMode.OFF, true))
        // going back past the start never waits for the radio
        assertEquals(Step.Stop, PlaybackRules.streamStep(0, -1, 5, RepeatMode.OFF, true))
    }

    @Test fun radioIsExtendedTwoSongsBeforeTheEnd() {
        assertFalse(PlaybackRules.shouldExtendRadio(2, 1, 5))
        assertTrue(PlaybackRules.shouldExtendRadio(3, 1, 5))
        assertTrue(PlaybackRules.shouldExtendRadio(5, 1, 5))
        assertFalse(PlaybackRules.shouldExtendRadio(3, -1, 5))
    }

    /** A whole listening session through a 3-song queue with repeat all. */
    @Test fun repeatAllLoopsForever() {
        var i = 0
        val played = mutableListOf(i)
        repeat(7) {
            val s = PlaybackRules.streamStep(i, 1, 3, RepeatMode.ALL, false) as Step.Play
            i = s.index; played += i
        }
        assertEquals(listOf(0, 1, 2, 0, 1, 2, 0, 1), played)
    }

    // ------------------------------------------------------------- broken files

    @Test fun brokenLocalFilesAreSkippedAtMostFiveInARow() {
        assertTrue(PlaybackRules.skipBrokenLocal(1, hasNext = true))
        assertTrue(PlaybackRules.skipBrokenLocal(5, hasNext = true))
        assertFalse(PlaybackRules.skipBrokenLocal(6, hasNext = true))
        assertFalse(PlaybackRules.skipBrokenLocal(1, hasNext = false))
    }

    @Test fun previousRestartsUnlessTheSongJustBegan() {
        assertTrue(PlaybackRules.previousGoesBack(1500))
        assertFalse(PlaybackRules.previousGoesBack(60_000))
    }

    // ------------------------------------------------------------- battery

    @Test fun tickerParksWhilePaused() {
        assertNull(PlaybackRules.tickDelayMs(false, true, true, 0, 200_000, 0))
        assertNull(PlaybackRules.tickDelayMs(false, false, false, 0, 200_000, 4000))
    }

    @Test fun tickerIsFastOnlyWhenSomethingNeedsIt() {
        // app open: smooth seek bar
        assertEquals(250L, PlaybackRules.tickDelayMs(true, true, true, 60_000, 200_000, 0))
        // screen on, app hidden: widgets only
        assertEquals(1000L, PlaybackRules.tickDelayMs(true, false, true, 60_000, 200_000, 0))
        // screen off, no crossfade: slowest
        assertEquals(5000L, PlaybackRules.tickDelayMs(true, false, false, 60_000, 200_000, 0))
    }

    @Test fun tickerNeverSleepsThroughACrossfade() {
        // screen off, 4 s crossfade: inside the fade-in → fast
        assertEquals(250L, PlaybackRules.tickDelayMs(true, false, false, 1000, 200_000, 4000))
        // 3 s before the fade-out starts → wakes right on time, not 5 s later
        assertEquals(3000L, PlaybackRules.tickDelayMs(true, false, false, 193_000, 200_000, 4000))
        // inside the fade-out → fast
        assertEquals(250L, PlaybackRules.tickDelayMs(true, false, false, 197_000, 200_000, 4000))
        // far from both → slowest
        assertEquals(5000L, PlaybackRules.tickDelayMs(true, false, false, 60_000, 200_000, 4000))
    }

    @Test fun screenOffSongUsesFarFewerWakeUps() {
        val dur = 240_000L
        var pos = 0L
        var wakes = 0
        while (pos < dur) {
            pos += PlaybackRules.tickDelayMs(true, false, false, pos, dur, 0)!!
            wakes++
        }
        // was 960 wake-ups for a 4-minute song
        assertTrue("wakes=$wakes", wakes <= 48)
    }

    @Test fun sessionIsSavedEveryTenSecondsWhateverTheTickRate() {
        assertFalse(PlaybackRules.shouldSaveSession(9_999, 0))
        assertTrue(PlaybackRules.shouldSaveSession(10_000, 0))
    }

    @Test fun stopAtEndOfSongWakesJustBeforeTheEnd() {
        assertEquals(30_000L, PlaybackRules.endOfTrackWaitMs(0, 200_000))
        assertEquals(800L, PlaybackRules.endOfTrackWaitMs(198_000, 200_000))
        assertEquals(0L, PlaybackRules.endOfTrackWaitMs(199_000, 200_000))
        assertEquals(1000L, PlaybackRules.endOfTrackWaitMs(5000, 0))
    }

    @Test fun downloadTickerSlowsDownWhileWaiting() {
        assertEquals(1000L, PlaybackRules.downloadTickMs(working = true))
        assertEquals(5000L, PlaybackRules.downloadTickMs(working = false))
    }

    @Test fun nextLineShowsOnlyAKnownDifferentSong() {
        assertEquals(2, PlaybackRules.streamUpNext(1, 4, RepeatMode.OFF, radio = false))
        assertEquals(0, PlaybackRules.streamUpNext(3, 4, RepeatMode.ALL, radio = false))
        assertEquals(null, PlaybackRules.streamUpNext(3, 4, RepeatMode.OFF, radio = false))
        assertEquals(null, PlaybackRules.streamUpNext(3, 4, RepeatMode.OFF, radio = true))   // still loading
        assertEquals(null, PlaybackRules.streamUpNext(1, 4, RepeatMode.ONE, radio = false))
        assertEquals(null, PlaybackRules.streamUpNext(0, 1, RepeatMode.ALL, radio = false))
    }

    @Test fun jumpingStaysInsideTheSong() {
        assertEquals(40_000L, PlaybackRules.jumpTo(30_000, 200_000, 10_000))
        assertEquals(0L, PlaybackRules.jumpTo(4_000, 200_000, -10_000))
        assertEquals(199_000L, PlaybackRules.jumpTo(195_000, 200_000, 10_000))
        assertEquals(15_000L, PlaybackRules.jumpTo(5_000, 0, 10_000))   // length not known yet
    }

    @Test fun onePartOverAndOver() {
        assertEquals(10_000L to 20_000L, PlaybackRules.part(10_000, 20_000, 200_000))
        assertEquals("marked the wrong way round", 10_000L to 20_000L, PlaybackRules.part(20_000, 10_000, 200_000))
        assertEquals("keeps clear of the end", 190_000L to 199_500L, PlaybackRules.part(190_000, 200_000, 200_000))
        assertEquals(null, PlaybackRules.part(10_000, 10_400, 200_000))
        assertEquals(500L, PlaybackRules.partWaitMs(0, 60_000, 1f))
        assertEquals(100L, PlaybackRules.partWaitMs(59_800, 60_000, 2f))
        assertEquals(15L, PlaybackRules.partWaitMs(60_100, 60_000, 1f))
    }

    @Test fun aPlayIsCountedOnlyWhenItWasHeard() {
        assertFalse(PlaybackRules.countsAsPlay(0, 200_000))          // the app only opened on it
        assertFalse(PlaybackRules.countsAsPlay(12_000, 200_000))     // skipped
        assertTrue(PlaybackRules.countsAsPlay(30_000, 200_000))
        assertTrue(PlaybackRules.countsAsPlay(21_000, 40_000))       // half of a short one
        assertFalse(PlaybackRules.countsAsPlay(1_500, 3_000))
        assertTrue(PlaybackRules.countsAsPlay(30_000, 0))            // length not known yet
    }

    @Test fun aDeadOnlineSongDoesNotStopTheStation() {
        assertTrue(PlaybackRules.skipDeadStream(1, byItself = true, connected = true))
        assertFalse(PlaybackRules.skipDeadStream(1, byItself = false, connected = true))   // they tapped it: say so
        assertFalse(PlaybackRules.skipDeadStream(1, byItself = true, connected = false))   // no internet: wait
        assertFalse(PlaybackRules.skipDeadStream(4, byItself = true, connected = true))
    }
}
