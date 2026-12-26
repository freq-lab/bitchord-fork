package com.meld.core.telemetry

import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.QualityTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTelemetryTest {
    private class FakeClock : TelemetryClock {
        var elapsed = 100L
        override fun elapsedMs() = elapsed
        override fun wallClockMs() = elapsed + 1_000L
    }

    @Test fun sanitizesEventsAndSwallowsSinkFailures() {
        val sink = InMemoryTelemetrySink()
        val failingSink = object : TelemetrySink {
            override fun emit(event: TelemetryEvent) { error("sink failure") }
        }
        val recorder = PlaybackTelemetry(FakeClock(), listOf(sink, failingSink))
        recorder.recordPlaybackFailure("track?token=secret", 1L, "src", FailureCategory.AUTH, "Authorization: Bearer abc")
        val event = sink.snapshot().single() as TelemetryEvent.PlaybackFailure
        assertTrue(!event.trackKey.contains("secret"))
        assertEquals("Authorization: Bearer <redacted>", event.sanitizedDetail)
    }

    @Test fun emitsFirstAudioAndTransitionOncePerGeneration() {
        val clock = FakeClock()
        val sink = InMemoryTelemetrySink()
        val recorder = PlaybackTelemetry(clock, listOf(sink))
        recorder.markTransitionStarted("from", "to", 7L, "flac", crossfadeActive = true)
        clock.elapsed = 145L
        recorder.markFirstAudioIfPending("to", 7L, "youtube", QualityTier.MEDIUM_LOSSY, "opus")
        recorder.markFirstAudioIfPending("to", 7L, "youtube", QualityTier.MEDIUM_LOSSY, "opus")
        val events = sink.snapshot()
        assertEquals(2, events.size)
        assertEquals(45L, (events[0] as TelemetryEvent.FirstAudioRendered).ttfbMs)
        assertEquals(true, (events[1] as TelemetryEvent.InterTrackTransition).crossfadeActive)
    }

    @Test fun measuresRebufferAndBuildsSummary() {
        val clock = FakeClock()
        val sink = InMemoryTelemetrySink()
        val recorder = PlaybackTelemetry(clock, listOf(sink))
        recorder.recordCacheLookup("track", null, "cacheKey=ok", true)
        recorder.recordCacheLookup("track", null, "miss", false)
        recorder.markRebufferStarted("track", 2L)
        clock.elapsed += 30
        recorder.markRebufferEnded("track", 2L)
        recorder.recordResolveCompleted("track", 2L, "src", CandidateSourceKind.YOUTUBE, totalDurationMs = 55L, outcome = ResolveOutcome.OPUS_FALLBACK)
        val summary = sink.summaryForTrack("track")
        assertEquals(1, summary.cacheHitCount)
        assertEquals(1, summary.cacheMissCount)
        assertEquals(1, summary.rebufferCount)
        assertEquals(30L, summary.totalRebufferMs)
        assertEquals(ResolveOutcome.OPUS_FALLBACK, summary.lastOutcome)
        assertTrue(sink.exportJson().contains("resolve_completed"))
    }

    @Test fun redactsCodecFieldsAndDirectSinkEmitsInJsonAndReadableExport() {
        val sink = InMemoryTelemetrySink(maxEvents = 4)
        val recorder = PlaybackTelemetry(FakeClock(), listOf(sink))
        recorder.recordFirstAudioRendered("yt:1", 1L, 12L, "src", QualityTier.LOSSLESS, "flac?sig=CODECSECRET")
        recorder.recordInterTrackTransition("yt:1", "yt:2", 2L, 5L, "sp_dc=FROMSECRET", "Authorization: Bearer TOSECRET")
        // Defense-in-depth: direct sink emit without going through PlaybackTelemetry.
        sink.emit(
            TelemetryEvent.PlaybackFailure(
                trackKey = "yt:3?token=DIRECTKEY",
                generationId = 3L,
                sourceId = "Cookie: SID=DIRECTSRC",
                category = FailureCategory.AUTH,
                sanitizedDetail = "https://rr1.googlevideo.com/a?lsig=DIRECTDETAIL",
                timestampMs = 1L,
            ),
        )
        val json = sink.exportJson()
        val log = sink.exportReadableLog()
        listOf("CODECSECRET", "FROMSECRET", "TOSECRET", "DIRECTKEY", "DIRECTSRC", "DIRECTDETAIL").forEach { secret ->
            assertTrue("Leaked $secret in json", !json.contains(secret))
            assertTrue("Leaked $secret in readable log", !log.contains(secret))
        }
    }

    @Test fun ringBufferEvictsOldestAtCapacity() {
        val sink = InMemoryTelemetrySink(maxEvents = 2)
        val recorder = PlaybackTelemetry(FakeClock(), listOf(sink))
        recorder.recordResolveStarted("t1", 1L, "PRIORITIZE_LOSSLESS")
        recorder.recordResolveStarted("t2", 2L, "PRIORITIZE_LOSSLESS")
        recorder.recordResolveStarted("t3", 3L, "PRIORITIZE_LOSSLESS")
        assertEquals(listOf("t2", "t3"), sink.snapshot().map { it.trackKey })
    }
}
