package com.music.bitchord.meld

import com.meld.core.playback.TrackLoadState
import com.meld.core.telemetry.ResolveOutcome
import com.meld.core.telemetry.TelemetryEvent
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.meld.playback.BitChordTrackLoadBridge
import com.music.bitchord.meld.telemetry.BitChordTelemetryBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BitChordTrackLoadBridgeTest {
    @Before fun reset() = BitChordTrackLoadBridge.resetForTest()

    @Test fun transitionFirstAudioAndMidPlaybackRebufferEmitTelemetry() {
        BitChordTrackLoadBridge.onMediaTransition(null, "yt:first")
        // Initial buffering before first audio must NOT count as a mid-playback rebuffer.
        BitChordTrackLoadBridge.onPlaybackStateChanged("yt:first", isReady = false, isBuffering = true, isEnded = false)
        BitChordTrackLoadBridge.onPlaybackStateChanged("yt:first", isReady = true, isBuffering = false, isEnded = false)
        assertTrue(BitChordTelemetryBridge.sink.snapshot().none { it is TelemetryEvent.PlaybackRebuffer })

        BitChordTrackLoadBridge.onFirstAudioRendered("yt:first", "youtube", "audio/opus", 160, 48_000, 16)
        // Buffering AFTER first audio rendered counts as a rebuffer.
        BitChordTrackLoadBridge.onPlaybackStateChanged("yt:first", isReady = false, isBuffering = true, isEnded = false)
        Thread.sleep(2)
        BitChordTrackLoadBridge.onPlaybackStateChanged("yt:first", isReady = true, isBuffering = false, isEnded = false)

        // Next transition automatically inherits prior trackKey & codec.
        BitChordTrackLoadBridge.onMediaTransition(null, "yt:second")
        BitChordTrackLoadBridge.onFirstAudioRendered("yt:second", "addon-1", "audio/flac", null, 96_000, 24)

        val events = BitChordTelemetryBridge.sink.snapshot()
        assertTrue(events.any { it is TelemetryEvent.FirstAudioRendered && it.trackKey == "yt:first" })
        assertTrue(events.any { it is TelemetryEvent.PlaybackRebuffer && it.trackKey == "yt:first" && it.rebufferCount == 1 })
        val secondTransition = events.filterIsInstance<TelemetryEvent.InterTrackTransition>().last { it.trackKey == "yt:second" }
        assertEquals("yt:first", secondTransition.fromTrackKey)
        assertEquals("opus", secondTransition.fromCodec)
        assertEquals("flac", secondTransition.toCodec)
    }

    @Test fun providerResolveAndPrefetchMeasurementAreRecordedWithoutMutatingActiveTrack() {
        val activeGen = BitChordTrackLoadBridge.onMediaTransition(null, "yt:resolve")
        assertNotNull(activeGen)
        BitChordTrackLoadBridge.onProviderCandidateTimed("yt:resolve", "addon-1", SourceKind.ADDON, 12, true, StreamFormat("flac"))
        // Background resolve for another track must NOT overwrite active track's state.
        BitChordTrackLoadBridge.onResolveCompleted(
            mediaId = "yt:next",
            stream = null,
            sourceKind = null,
            durationMs = 20,
            fellBackToYouTube = true,
            youtubeBitrateKbps = 160,
        )
        assertEquals(activeGen, BitChordTrackLoadBridge.currentGeneration())
        assertTrue(BitChordTrackLoadBridge.state.value is TrackLoadState.WaitingForLossless)

        BitChordTrackLoadBridge.onResolveCompleted(
            mediaId = "yt:resolve",
            stream = SourceStream("https://host/signed?sig=abc", StreamFormat("flac"), sourceConfigId = "addon-1"),
            sourceKind = SourceKind.ADDON,
            durationMs = 12,
            fellBackToYouTube = false,
        )
        BitChordTrackLoadBridge.onPrefetchQueued(listOf("yt:next" to null))
        BitChordTrackLoadBridge.onPrefetchMeasured("yt:next", 1, "safe-key", false, 100, 4, true)
        val events = BitChordTelemetryBridge.sink.snapshot()
        assertTrue(events.any { it is TelemetryEvent.ProviderCandidateTimed })
        assertTrue(events.any { it is TelemetryEvent.ResolveCompleted && it.trackKey == "yt:resolve" && it.outcome == ResolveOutcome.LOSSLESS_SELECTED })
        assertTrue(events.any { it is TelemetryEvent.ResolveCompleted && it.trackKey == "yt:next" && it.outcome == ResolveOutcome.OPUS_FALLBACK })
        assertTrue(events.any { it is TelemetryEvent.PrefetchMeasured })
    }

    @Test fun youtubeFallbackAndLossySubstituteDoNotEmitFakeFailureOrLossless() {
        BitChordTrackLoadBridge.onMediaTransition(null, "yt:fallback")
        // Early pre-decoder tick with null mime/bitrate must not latch FirstAudioRendered.
        BitChordTrackLoadBridge.onFirstAudioRendered("yt:fallback", "youtube", null, null, null, null)
        assertTrue(BitChordTelemetryBridge.sink.snapshot().none { it is TelemetryEvent.FirstAudioRendered })

        BitChordTrackLoadBridge.onResolveCompleted(
            mediaId = "yt:fallback",
            stream = null,
            sourceKind = null,
            durationMs = 35,
            fellBackToYouTube = true,
            youtubeBitrateKbps = 160,
        )
        assertTrue(BitChordTrackLoadBridge.state.value is TrackLoadState.PlayingOpus)
        val events = BitChordTelemetryBridge.sink.snapshot()
        assertTrue(events.any { it is TelemetryEvent.ResolveCompleted && it.trackKey == "yt:fallback" && it.outcome == ResolveOutcome.OPUS_FALLBACK })
        assertTrue(events.none { it is TelemetryEvent.PlaybackFailure })

        // Lossy substitute (JioSaavn 320kbps AAC) must not report LOSSLESS_SELECTED.
        BitChordTrackLoadBridge.onMediaTransition(null, "yt:jiosaavn")
        BitChordTrackLoadBridge.onResolveCompleted(
            mediaId = "yt:jiosaavn",
            stream = SourceStream("https://saavn.example/track.m4a", StreamFormat("aac", kbps = 320), sourceConfigId = "jiosaavn"),
            sourceKind = SourceKind.JIOSAAVN,
            durationMs = 15,
            fellBackToYouTube = false,
        )
        val saavnEvents = BitChordTelemetryBridge.sink.forTrack("yt:jiosaavn")
        assertTrue(saavnEvents.any { it is TelemetryEvent.ResolveCompleted && it.outcome == ResolveOutcome.OPUS_FALLBACK })
        assertTrue(saavnEvents.none { it is TelemetryEvent.ResolveCompleted && it.outcome == ResolveOutcome.LOSSLESS_SELECTED })

        // Warm service restart resets session state cleanly.
        BitChordTrackLoadBridge.forgetLastSession()
        assertEquals(TrackLoadState.Idle, BitChordTrackLoadBridge.state.value)
    }

    @Test fun qualityUpgradeIsLockedAfterSkipAndFailureIsRedacted() {
        BitChordTrackLoadBridge.onMediaTransition(null, "yt:locked")
        assertTrue(BitChordTrackLoadBridge.requestSkipLoadingToOpus())
        BitChordTrackLoadBridge.onQualityUpgradeObserved("yt:locked", "youtube", "addon", 1000, true, "signed https://googlevideo.com/a?sig=secret")
        BitChordTrackLoadBridge.onPlaybackFailure("yt:locked", "addon", IllegalStateException("failed https://googlevideo.com/a?sig=secret"))
        val events = BitChordTelemetryBridge.sink.snapshot()
        val switch = events.filterIsInstance<TelemetryEvent.SourceSwitchAttempted>().lastOrNull()
        assertNotNull(switch)
        assertFalse(switch!!.allowed)
        val failure = events.filterIsInstance<TelemetryEvent.PlaybackFailure>().last()
        assertFalse(failure.sanitizedDetail.contains("secret"))
        assertFalse(failure.sanitizedDetail.contains("sig="))
        assertTrue(failure.sanitizedDetail.contains("<redacted-query>"))
    }
}
