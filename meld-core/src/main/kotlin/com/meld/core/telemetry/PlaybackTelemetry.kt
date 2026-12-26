package com.meld.core.telemetry

import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.QualityTier
import java.util.concurrent.CopyOnWriteArrayList

class PlaybackTelemetry(
    private val clock: TelemetryClock = TelemetryClock.SYSTEM,
    initialSinks: List<TelemetrySink> = emptyList(),
) : PlaybackTelemetryRecorder {
    private val sinks = CopyOnWriteArrayList<TelemetrySink>().apply { addAll(initialSinks) }

    private data class TransitionKey(val generationId: Long?, val trackKey: String)
    private data class PendingTransition(
        val startedAtMs: Long,
        val fromTrackKey: String?,
        val fromCodec: String?,
        val crossfadeActive: Boolean,
        val automixActive: Boolean,
    )

    private val trackingLock = Any()
    private val pendingTransitions = boundedMap<TransitionKey, PendingTransition>()
    private val renderedTransitions = boundedMap<TransitionKey, Boolean>()
    private val rebufferStartedAt = boundedMap<TransitionKey, Long>()
    private val rebufferCounts = boundedMap<TransitionKey, Int>()

    fun addSink(sink: TelemetrySink) { sinks.addIfAbsent(sink) }
    fun removeSink(sink: TelemetrySink) { sinks.remove(sink) }

    override fun recordResolveStarted(trackKey: String, generationId: Long?, policyMode: String) = emit(
        TelemetryEvent.ResolveStarted(safe(trackKey), generationId, safe(policyMode), clock.wallClockMs()),
    )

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
    ) = emit(
        TelemetryEvent.ProviderCandidateTimed(
            safe(trackKey),
            generationId,
            safe(sourceId),
            sourceKind,
            durationMs,
            matched,
            qualityTier,
            safeOrNull(codec),
            confidence,
            failureCategory,
            clock.wallClockMs(),
        ),
    )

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
    ) = emit(
        TelemetryEvent.ResolveCompleted(
            safe(trackKey),
            generationId,
            safeOrNull(chosenSourceId),
            chosenSourceKind,
            qualityTier,
            safeOrNull(codec),
            totalDurationMs,
            losslessReadyMs,
            opusReadyMs,
            outcome,
            clock.wallClockMs(),
        ),
    )

    override fun recordCacheLookup(
        trackKey: String,
        generationId: Long?,
        cacheKey: String,
        hit: Boolean,
        cachedBytes: Long,
        totalBytes: Long?,
    ) = emit(
        TelemetryEvent.CacheLookup(safe(trackKey), generationId, safe(cacheKey), hit, cachedBytes, totalBytes, clock.wallClockMs()),
    )

    override fun recordFirstAudioRendered(
        trackKey: String,
        generationId: Long?,
        ttfbMs: Long,
        sourceId: String?,
        qualityTier: QualityTier,
        codec: String?,
    ) = emit(
        TelemetryEvent.FirstAudioRendered(safe(trackKey), generationId, ttfbMs, safeOrNull(sourceId), qualityTier, safeOrNull(codec), clock.wallClockMs()),
    )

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
    ) = emit(
        TelemetryEvent.PrefetchMeasured(safe(trackKey), generationId, queueSlot, safe(cacheKey), mode, bytesFetched, durationMs, completed, cancelled, clock.wallClockMs()),
    )

    override fun recordSkipLoadingTapped(trackKey: String, generationId: Long?, waitedMs: Long, opusPrewarmed: Boolean) = emit(
        TelemetryEvent.SkipLoadingTapped(safe(trackKey), generationId, waitedMs, opusPrewarmed, clock.wallClockMs()),
    )

    override fun recordSourceSwitchAttempted(
        trackKey: String,
        generationId: Long?,
        fromSourceId: String?,
        toSourceId: String?,
        playbackPositionMs: Long,
        allowed: Boolean,
        reason: String,
    ) = emit(
        TelemetryEvent.SourceSwitchAttempted(
            safe(trackKey),
            generationId,
            safeOrNull(fromSourceId),
            safeOrNull(toSourceId),
            playbackPositionMs,
            allowed,
            safe(reason),
            clock.wallClockMs(),
        ),
    )

    override fun recordInterTrackTransition(
        fromTrackKey: String?,
        toTrackKey: String,
        generationId: Long?,
        gapMs: Long,
        fromCodec: String?,
        toCodec: String?,
        crossfadeActive: Boolean,
        automixActive: Boolean,
    ) = emit(
        TelemetryEvent.InterTrackTransition(
            safe(toTrackKey),
            generationId,
            safeOrNull(fromTrackKey),
            gapMs,
            safeOrNull(fromCodec),
            safeOrNull(toCodec),
            crossfadeActive,
            automixActive,
            clock.wallClockMs(),
        ),
    )

    override fun recordPlaybackRebuffer(trackKey: String, generationId: Long?, rebufferCount: Int, durationMs: Long) = emit(
        TelemetryEvent.PlaybackRebuffer(safe(trackKey), generationId, rebufferCount, durationMs, clock.wallClockMs()),
    )

    override fun recordPlaybackFailure(
        trackKey: String,
        generationId: Long?,
        sourceId: String?,
        category: FailureCategory,
        detail: String,
    ) = emit(
        TelemetryEvent.PlaybackFailure(safe(trackKey), generationId, safeOrNull(sourceId), category, safe(detail), clock.wallClockMs()),
    )

    fun markTransitionStarted(
        fromTrackKey: String?,
        toTrackKey: String,
        generationId: Long?,
        fromCodec: String?,
        crossfadeActive: Boolean = false,
        automixActive: Boolean = false,
    ) {
        val safeTo = safe(toTrackKey)
        val key = TransitionKey(generationId, safeTo)
        val pending = PendingTransition(clock.elapsedMs(), safeOrNull(fromTrackKey), safeOrNull(fromCodec), crossfadeActive, automixActive)
        synchronized(trackingLock) {
            pendingTransitions[key] = pending
            renderedTransitions.remove(key)
        }
    }

    fun markFirstAudioIfPending(
        trackKey: String,
        generationId: Long?,
        sourceId: String?,
        qualityTier: QualityTier,
        codec: String?,
    ) {
        val safeTrack = safe(trackKey)
        val key = TransitionKey(generationId, safeTrack)
        val now = clock.elapsedMs()
        val pending = synchronized(trackingLock) {
            if (renderedTransitions.putIfAbsent(key, true) != null) return
            pendingTransitions.remove(key)
        }
        val ttfb = pending?.let { (now - it.startedAtMs).coerceAtLeast(0L) } ?: 0L
        recordFirstAudioRendered(safeTrack, generationId, ttfb, sourceId, qualityTier, codec)
        if (pending != null) {
            recordInterTrackTransition(
                pending.fromTrackKey,
                safeTrack,
                generationId,
                ttfb,
                pending.fromCodec,
                codec,
                pending.crossfadeActive,
                pending.automixActive,
            )
        }
    }

    fun markRebufferStarted(trackKey: String, generationId: Long?) {
        val key = TransitionKey(generationId, safe(trackKey))
        val now = clock.elapsedMs()
        synchronized(trackingLock) {
            rebufferStartedAt.putIfAbsent(key, now)
        }
    }

    fun markRebufferEnded(trackKey: String, generationId: Long?) {
        val safeTrack = safe(trackKey)
        val key = TransitionKey(generationId, safeTrack)
        val now = clock.elapsedMs()
        val (duration, count) = synchronized(trackingLock) {
            val started = rebufferStartedAt.remove(key) ?: return
            val dur = (now - started).coerceAtLeast(0L)
            val nextCount = (rebufferCounts[key] ?: 0) + 1
            rebufferCounts[key] = nextCount
            dur to nextCount
        }
        recordPlaybackRebuffer(safeTrack, generationId, count, duration)
    }

    fun clearTransientState() {
        synchronized(trackingLock) {
            pendingTransitions.clear()
            renderedTransitions.clear()
            rebufferStartedAt.clear()
            rebufferCounts.clear()
        }
    }

    private fun safe(value: String): String = TelemetryRedactor.redact(value)
    private fun safeOrNull(value: String?): String? = value?.let(TelemetryRedactor::redact)

    private fun emit(event: TelemetryEvent) {
        val safeEvent = TelemetryRedactor.redactEvent(event)
        sinks.forEach { sink ->
            try {
                sink.emit(safeEvent)
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val MAX_TRACKED_SESSIONS = 256

        private fun <K, V> boundedMap(): LinkedHashMap<K, V> =
            object : LinkedHashMap<K, V>(32, 0.75f, false) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
                    size > MAX_TRACKED_SESSIONS
            }
    }
}
