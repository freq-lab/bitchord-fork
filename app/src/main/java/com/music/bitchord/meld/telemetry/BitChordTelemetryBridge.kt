package com.music.bitchord.meld.telemetry

import com.meld.core.telemetry.InMemoryTelemetrySink
import com.meld.core.telemetry.PlaybackSessionSummary
import com.meld.core.telemetry.PlaybackTelemetry
import com.meld.core.telemetry.TelemetryClock

/**
 * Android-owned Phase 0 telemetry bridge.
 *
 * Keeps structured redacted events in a bounded in-memory ring buffer without
 * flooding BitChord's `TrackLog` (which is sized for user-facing "Copy Log"
 * pastes).
 */
object BitChordTelemetryBridge {
    val sink = InMemoryTelemetrySink(maxEvents = 1024)

    val telemetry = PlaybackTelemetry(
        clock = TelemetryClock.SYSTEM,
        initialSinks = listOf(sink),
    )

    fun exportJson(pretty: Boolean = false): String = runCatching { sink.exportJson(pretty) }.getOrDefault("[]")

    fun exportReadableLog(trackKey: String? = null): String = runCatching {
        sink.exportReadableLog(trackKey)
    }.getOrDefault("")

    fun summaryForTrack(trackKey: String): PlaybackSessionSummary = runCatching {
        sink.summaryForTrack(trackKey)
    }.getOrElse { PlaybackSessionSummary(trackKey) }

    fun forgetLastSession() {
        runCatching { telemetry.clearTransientState() }
    }

    internal fun resetForTest() {
        runCatching {
            telemetry.clearTransientState()
            sink.clear()
        }
    }
}
