package com.meld.core.telemetry

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PlaybackSessionSummary(
    val trackKey: String,
    val resolveDurationMs: Long? = null,
    val losslessReadyMs: Long? = null,
    val opusReadyMs: Long? = null,
    val ttfbMs: Long? = null,
    val cacheHitCount: Int = 0,
    val cacheMissCount: Int = 0,
    val prefetchBytes: Long = 0L,
    val skipLoadingTaps: Int = 0,
    val sourceSwitchAttempts: Int = 0,
    val sourceSwitchesBlocked: Int = 0,
    val interTrackGapMs: Long? = null,
    val rebufferCount: Int = 0,
    val totalRebufferMs: Long = 0L,
    val failureCount: Int = 0,
    val lastOutcome: ResolveOutcome? = null,
)

class InMemoryTelemetrySink(val maxEvents: Int = 512) : TelemetrySink {
    private val events = ArrayDeque<TelemetryEvent>()

    init {
        require(maxEvents >= 0) { "maxEvents must not be negative" }
    }

    override fun emit(event: TelemetryEvent) {
        val safeEvent = TelemetryRedactor.redactEvent(event)
        synchronized(events) {
            if (maxEvents == 0) return@synchronized
            if (events.size == maxEvents) events.removeFirst()
            events.addLast(safeEvent)
        }
    }

    fun snapshot(): List<TelemetryEvent> = synchronized(events) { events.toList() }

    fun forTrack(trackKey: String): List<TelemetryEvent> =
        snapshot().filter { it.trackKey == trackKey }

    fun summaryForTrack(trackKey: String): PlaybackSessionSummary {
        val trackEvents = forTrack(trackKey)
        var resolveDuration: Long? = null
        var losslessReady: Long? = null
        var opusReady: Long? = null
        var ttfb: Long? = null
        var hits = 0
        var misses = 0
        var prefetch = 0L
        var skipTaps = 0
        var switchAttempts = 0
        var blocked = 0
        var gap: Long? = null
        var rebufferMs = 0L
        val rebufferCountsByGeneration = mutableMapOf<Long?, Int>()
        var failures = 0
        var outcome: ResolveOutcome? = null
        for (event in trackEvents) {
            when (event) {
                is TelemetryEvent.ResolveCompleted -> {
                    resolveDuration = event.totalDurationMs
                    losslessReady = event.losslessReadyMs ?: losslessReady
                    opusReady = event.opusReadyMs ?: opusReady
                    outcome = event.outcome
                }
                is TelemetryEvent.CacheLookup -> if (event.hit) hits++ else misses++
                is TelemetryEvent.FirstAudioRendered -> ttfb = event.ttfbMs
                is TelemetryEvent.PrefetchMeasured -> prefetch += event.bytesFetched
                is TelemetryEvent.SkipLoadingTapped -> skipTaps++
                is TelemetryEvent.SourceSwitchAttempted -> {
                    switchAttempts++
                    if (!event.allowed) blocked++
                }
                is TelemetryEvent.InterTrackTransition -> gap = event.gapMs
                is TelemetryEvent.PlaybackRebuffer -> {
                    val current = rebufferCountsByGeneration[event.generationId] ?: 0
                    rebufferCountsByGeneration[event.generationId] = maxOf(current, event.rebufferCount)
                    rebufferMs += event.durationMs
                }
                is TelemetryEvent.PlaybackFailure -> failures++
                else -> Unit
            }
        }
        val rebuffers = rebufferCountsByGeneration.values.sum()
        return PlaybackSessionSummary(trackKey, resolveDuration, losslessReady, opusReady, ttfb, hits, misses,
            prefetch, skipTaps, switchAttempts, blocked, gap, rebuffers, rebufferMs, failures, outcome)
    }

    fun exportJson(pretty: Boolean = false): String =
        (if (pretty) PRETTY_JSON else COMPACT_JSON).encodeToString(snapshot())

    fun exportReadableLog(trackKey: String? = null): String = buildString {
        val selected = if (trackKey == null) snapshot() else forTrack(trackKey)
        selected.forEach { event ->
            append(event.timestampMs)
            append(" [")
            append(TelemetryRedactor.redact(event.trackKey))
            append("] ")
            append(event::class.simpleName)
            append(" ")
            append(TelemetryRedactor.redact(event.toString()))
            append('\n')
        }
    }.trimEnd()

    fun clear() = synchronized(events) { events.clear() }

    private companion object {
        val COMPACT_JSON = Json
        val PRETTY_JSON = Json { prettyPrint = true }
    }
}
