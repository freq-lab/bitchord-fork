package com.meld.core.playback

import com.meld.core.identity.*
import com.meld.core.telemetry.*
import org.junit.Assert.*
import org.junit.Test

class MeldTrackLoadCoordinatorTest {
    private class FakeClock(var elapsed: Long = 0L) : TelemetryClock {
        override fun elapsedMs() = elapsed
        override fun wallClockMs() = elapsed
    }

    private class Recorder : PlaybackTelemetryRecorder {
        val completed = mutableListOf<ResolveOutcome>()
        val switches = mutableListOf<Boolean>()
        var skips = 0
        override fun recordResolveStarted(trackKey: String, generationId: Long?, policyMode: String) = Unit
        override fun recordProviderCandidateTimed(trackKey: String, generationId: Long?, sourceId: String, sourceKind: CandidateSourceKind, durationMs: Long, matched: Boolean, qualityTier: QualityTier, codec: String?, confidence: Float?, failureCategory: FailureCategory?) = Unit
        override fun recordResolveCompleted(trackKey: String, generationId: Long?, chosenSourceId: String?, chosenSourceKind: CandidateSourceKind?, qualityTier: QualityTier, codec: String?, totalDurationMs: Long, losslessReadyMs: Long?, opusReadyMs: Long?, outcome: ResolveOutcome) { completed += outcome }
        override fun recordCacheLookup(trackKey: String, generationId: Long?, cacheKey: String, hit: Boolean, cachedBytes: Long, totalBytes: Long?) = Unit
        override fun recordFirstAudioRendered(trackKey: String, generationId: Long?, ttfbMs: Long, sourceId: String?, qualityTier: QualityTier, codec: String?) = Unit
        override fun recordPrefetchMeasured(trackKey: String, queueSlot: Int, cacheKey: String, mode: TelemetryPrefetchMode, bytesFetched: Long, durationMs: Long, completed: Boolean, cancelled: Boolean, generationId: Long?) = Unit
        override fun recordSkipLoadingTapped(trackKey: String, generationId: Long?, waitedMs: Long, opusPrewarmed: Boolean) { skips++ }
        override fun recordSourceSwitchAttempted(trackKey: String, generationId: Long?, fromSourceId: String?, toSourceId: String?, playbackPositionMs: Long, allowed: Boolean, reason: String) { switches += allowed }
        override fun recordInterTrackTransition(fromTrackKey: String?, toTrackKey: String, generationId: Long?, gapMs: Long, fromCodec: String?, toCodec: String?, crossfadeActive: Boolean, automixActive: Boolean) = Unit
        override fun recordPlaybackRebuffer(trackKey: String, generationId: Long?, rebufferCount: Int, durationMs: Long) = Unit
        override fun recordPlaybackFailure(trackKey: String, generationId: Long?, sourceId: String?, category: FailureCategory, detail: String) = Unit
    }

    private val track = YouTubeTrackRef("id", "Track")
    private val lossless = PlaybackCandidate(track, "flac-source", CandidateSourceKind.DIRECT_ADDON, qualityTier = QualityTier.LOSSLESS, codec = "flac")
    private val opus = PlaybackCandidate(track, "yt-source", CandidateSourceKind.YOUTUBE, qualityTier = QualityTier.MEDIUM_LOSSY, codec = "opus")

    @Test fun fullLosslessFlow() {
        val clock = FakeClock(100)
        val recorder = Recorder()
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy(), recorder, clock)
        val g = c.beginTrackLoad(track)
        assertTrue(c.state.value is TrackLoadState.WaitingForLossless)
        assertTrue(c.onLosslessResolved(g, lossless))
        assertTrue(c.onLosslessStarted(g, lossless))
        assertTrue(c.state.value is TrackLoadState.PlayingLossless)
        assertFalse(c.canApplyQualityUpgrade(g, 1000, lossless.sourceId, opus.sourceId))
        assertTrue(recorder.switches.isNotEmpty())
    }

    @Test fun cachedLosslessIsReadyImmediately() {
        val recorder = Recorder()
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy(), recorder)
        val g = c.beginTrackLoad(track, cachedLossless = lossless)
        assertEquals(TrackLoadState.ReadyLossless(g, track.canonicalKey, lossless), c.state.value)
        assertTrue(recorder.completed.contains(ResolveOutcome.CACHED_HIT))
    }

    @Test fun skipCancelsAndLocksUpgrade() {
        val clock = FakeClock(100)
        val recorder = Recorder()
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy(), recorder, clock)
        val g = c.beginTrackLoad(track)
        var cancelled = false
        assertTrue(c.registerLosslessCancelHandler(g) { cancelled = true })
        clock.elapsed = 1000
        assertTrue(c.requestSkipLoadingToOpus(g))
        assertTrue(cancelled)
        assertFalse(c.canApplyQualityUpgrade(g, 0, null, opus.sourceId))
        assertTrue(c.onOpusStarted(g, opus))
        assertTrue((c.state.value as TrackLoadState.PlayingOpus).forcedOpus)
        assertEquals(1, recorder.skips)
    }

    @Test fun staleResponseAndRapidSkipAreIgnored() {
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy())
        val g1 = c.beginTrackLoad(track)
        var cancelled = 0
        c.registerLosslessCancelHandler(g1) { cancelled++ }
        val g2 = c.beginTrackLoad(YouTubeTrackRef("two", "Two"))
        assertEquals(1, cancelled)
        assertFalse(c.onLosslessResolved(g1, lossless))
        assertTrue(c.onLosslessResolved(g2, lossless.copy(identity = YouTubeTrackRef("two", "Two"))))
    }

    @Test fun losslessFailureFallsBackToOpus() {
        val recorder = Recorder()
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy(), recorder)
        val g = c.beginTrackLoad(track)
        assertTrue(c.onLosslessFailed(g, FailureCategory.NETWORK, "down"))
        assertFalse(c.canApplyQualityUpgrade(g, 0, null, opus.sourceId))
        assertTrue(c.onOpusStarted(g, opus))
        assertEquals(ResolveOutcome.OPUS_FALLBACK, recorder.completed.last())
    }

    @Test fun instantLoadLocksEvenBeforeOpusArrives() {
        val recorder = Recorder()
        val c = MeldTrackLoadCoordinator(
            MeldLosslessPolicy { MeldLosslessPolicyConfig(mode = LosslessPolicyMode.INSTANT_LOAD) },
            recorder,
        )
        val g = c.beginTrackLoad(track)
        assertFalse(c.canApplyQualityUpgrade(g, 0, null, opus.sourceId))
        assertTrue(c.onOpusStarted(g, opus))
        assertFalse(c.canApplyQualityUpgrade(g, 0, opus.sourceId, lossless.sourceId))
        assertEquals(ResolveOutcome.OPUS_INSTANT_LOAD, recorder.completed.last())
    }
    @Test fun prewarmAndResetAreGenerationScoped() {
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy())
        val g = c.beginTrackLoad(track)
        assertTrue(c.markOpusPrewarmed(g))
        assertTrue((c.state.value as TrackLoadState.WaitingForLossless).opusPrewarmed)
        c.reset()
        assertEquals(TrackLoadState.Idle, c.state.value)
        assertFalse(c.markOpusPrewarmed(g))
    }

    @Test fun cachedOpusStartsInstantlyAndStaysLocked() {
        val recorder = Recorder()
        val c = MeldTrackLoadCoordinator(
            MeldLosslessPolicy { MeldLosslessPolicyConfig(mode = LosslessPolicyMode.INSTANT_LOAD) },
            recorder,
        )
        val g = c.beginTrackLoad(track, cachedOpus = opus)
        assertEquals(TrackLoadState.PlayingOpus(g, track.canonicalKey, opus, forcedOpus = false), c.state.value)
        assertFalse(c.canApplyQualityUpgrade(g, 1, opus.sourceId, lossless.sourceId))
    }

    @Test fun failureAfterReadyLosslessFallsBackToOpus() {
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy())
        val g = c.beginTrackLoad(track, cachedLossless = lossless)
        assertTrue(c.state.value is TrackLoadState.ReadyLossless)
        assertTrue(c.onLosslessFailed(g, FailureCategory.HTTP_ERROR, "expired lease"))
        assertTrue(c.onOpusStarted(g, opus))
        assertTrue(c.state.value is TrackLoadState.PlayingOpus)
        assertFalse(c.canApplyQualityUpgrade(g, 500, opus.sourceId, lossless.sourceId))
    }

    @Test fun multipleCancelHandlersAllRunAndThrowingHandlerDoesNotAbortBeginLoad() {
        val c = MeldTrackLoadCoordinator(MeldLosslessPolicy())
        val g1 = c.beginTrackLoad(track)
        var count = 0
        assertTrue(c.registerLosslessCancelHandler(g1) { count++; error("boom") })
        assertTrue(c.registerLosslessCancelHandler(g1) { count++ })
        val g2 = c.beginTrackLoad(YouTubeTrackRef("two", "Two"))
        assertEquals(2, count)
        assertEquals(g2, c.state.value.generation)
    }

    @Test fun reentrantTelemetrySinkAndStaleAttributionStaySafe() {
        val sink = InMemoryTelemetrySink()
        val telemetry = PlaybackTelemetry(initialSinks = listOf(sink))
        lateinit var coordinator: MeldTrackLoadCoordinator
        telemetry.addSink(object : TelemetrySink {
            override fun emit(event: TelemetryEvent) {
                coordinator.state.value
            }
        })
        coordinator = MeldTrackLoadCoordinator(MeldLosslessPolicy(), telemetry)
        val g1 = coordinator.beginTrackLoad(track, cachedOpus = opus)
        assertTrue((coordinator.state.value as TrackLoadState.WaitingForLossless).opusPrewarmed)
        val track2 = YouTubeTrackRef("two", "Two")
        coordinator.beginTrackLoad(track2)
        assertFalse(coordinator.canApplyQualityUpgrade(g1, 100, opus.sourceId, lossless.sourceId))
        assertEquals(0, sink.summaryForTrack(track2.canonicalKey).sourceSwitchAttempts)
    }
}


