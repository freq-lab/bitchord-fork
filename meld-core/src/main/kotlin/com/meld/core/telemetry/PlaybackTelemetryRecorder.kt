package com.meld.core.telemetry

import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.QualityTier

interface TelemetryClock {
    /** Monotonic elapsed milliseconds (e.g. `SystemClock.elapsedRealtime()` on Android). */
    fun elapsedMs(): Long

    /** Wall-clock epoch milliseconds for human-readable timestamps. */
    fun wallClockMs(): Long

    companion object {
        val SYSTEM: TelemetryClock = object : TelemetryClock {
            override fun elapsedMs(): Long = System.nanoTime() / 1_000_000L
            override fun wallClockMs(): Long = System.currentTimeMillis()
        }
    }
}

interface TelemetrySink {
    fun emit(event: TelemetryEvent)
}

/**
 * Narrow recording contract used by playback coordinators and BitChord thin hooks.
 *
 * Implementations must sanitize all free-text fields via [TelemetryRedactor] and
 * swallow sink exceptions so telemetry can never interfere with audio playback.
 */
interface PlaybackTelemetryRecorder {
    fun recordResolveStarted(trackKey: String, generationId: Long?, policyMode: String)

    fun recordProviderCandidateTimed(
        trackKey: String,
        generationId: Long?,
        sourceId: String,
        sourceKind: CandidateSourceKind,
        durationMs: Long,
        matched: Boolean,
        qualityTier: QualityTier = QualityTier.UNKNOWN,
        codec: String? = null,
        confidence: Float? = null,
        failureCategory: FailureCategory? = null,
    )

    fun recordResolveCompleted(
        trackKey: String,
        generationId: Long?,
        chosenSourceId: String?,
        chosenSourceKind: CandidateSourceKind?,
        qualityTier: QualityTier = QualityTier.UNKNOWN,
        codec: String? = null,
        totalDurationMs: Long,
        losslessReadyMs: Long? = null,
        opusReadyMs: Long? = null,
        outcome: ResolveOutcome,
    )

    fun recordCacheLookup(
        trackKey: String,
        generationId: Long?,
        cacheKey: String,
        hit: Boolean,
        cachedBytes: Long = 0L,
        totalBytes: Long? = null,
    )

    fun recordFirstAudioRendered(
        trackKey: String,
        generationId: Long?,
        ttfbMs: Long,
        sourceId: String? = null,
        qualityTier: QualityTier = QualityTier.UNKNOWN,
        codec: String? = null,
    )

    fun recordPrefetchMeasured(
        trackKey: String,
        queueSlot: Int,
        cacheKey: String,
        mode: TelemetryPrefetchMode,
        bytesFetched: Long,
        durationMs: Long,
        completed: Boolean,
        cancelled: Boolean = false,
        generationId: Long? = null,
    )

    fun recordSkipLoadingTapped(
        trackKey: String,
        generationId: Long?,
        waitedMs: Long,
        opusPrewarmed: Boolean,
    )

    fun recordSourceSwitchAttempted(
        trackKey: String,
        generationId: Long?,
        fromSourceId: String?,
        toSourceId: String?,
        playbackPositionMs: Long,
        allowed: Boolean,
        reason: String,
    )

    fun recordInterTrackTransition(
        fromTrackKey: String?,
        toTrackKey: String,
        generationId: Long?,
        gapMs: Long,
        fromCodec: String? = null,
        toCodec: String? = null,
        crossfadeActive: Boolean = false,
        automixActive: Boolean = false,
    )

    fun recordPlaybackRebuffer(
        trackKey: String,
        generationId: Long?,
        rebufferCount: Int,
        durationMs: Long,
    )

    fun recordPlaybackFailure(
        trackKey: String,
        generationId: Long?,
        sourceId: String?,
        category: FailureCategory,
        detail: String,
    )

    companion object {
        val NO_OP: PlaybackTelemetryRecorder = object : PlaybackTelemetryRecorder {
            override fun recordResolveStarted(trackKey: String, generationId: Long?, policyMode: String) = Unit
            override fun recordProviderCandidateTimed(
                trackKey: String,
                generationId: Long?,
                sourceId: String,
                sourceKind: CandidateSourceKind,
                durationMs: Long,
                matched: Boolean,
                qualityTier: QualityTier,
                codec: String?,
                confidence: Float?,
                failureCategory: FailureCategory?,
            ) = Unit
            override fun recordResolveCompleted(
                trackKey: String,
                generationId: Long?,
                chosenSourceId: String?,
                chosenSourceKind: CandidateSourceKind?,
                qualityTier: QualityTier,
                codec: String?,
                totalDurationMs: Long,
                losslessReadyMs: Long?,
                opusReadyMs: Long?,
                outcome: ResolveOutcome,
            ) = Unit
            override fun recordCacheLookup(
                trackKey: String,
                generationId: Long?,
                cacheKey: String,
                hit: Boolean,
                cachedBytes: Long,
                totalBytes: Long?,
            ) = Unit
            override fun recordFirstAudioRendered(
                trackKey: String,
                generationId: Long?,
                ttfbMs: Long,
                sourceId: String?,
                qualityTier: QualityTier,
                codec: String?,
            ) = Unit
            override fun recordPrefetchMeasured(
                trackKey: String,
                queueSlot: Int,
                cacheKey: String,
                mode: TelemetryPrefetchMode,
                bytesFetched: Long,
                durationMs: Long,
                completed: Boolean,
                cancelled: Boolean,
                generationId: Long?,
            ) = Unit
            override fun recordSkipLoadingTapped(
                trackKey: String,
                generationId: Long?,
                waitedMs: Long,
                opusPrewarmed: Boolean,
            ) = Unit
            override fun recordSourceSwitchAttempted(
                trackKey: String,
                generationId: Long?,
                fromSourceId: String?,
                toSourceId: String?,
                playbackPositionMs: Long,
                allowed: Boolean,
                reason: String,
            ) = Unit
            override fun recordInterTrackTransition(
                fromTrackKey: String?,
                toTrackKey: String,
                generationId: Long?,
                gapMs: Long,
                fromCodec: String?,
                toCodec: String?,
                crossfadeActive: Boolean,
                automixActive: Boolean,
            ) = Unit
            override fun recordPlaybackRebuffer(
                trackKey: String,
                generationId: Long?,
                rebufferCount: Int,
                durationMs: Long,
            ) = Unit
            override fun recordPlaybackFailure(
                trackKey: String,
                generationId: Long?,
                sourceId: String?,
                category: FailureCategory,
                detail: String,
            ) = Unit
        }
    }
}
