package com.music.bitchord.meld.playback

import com.meld.core.identity.CandidateCacheKey
import com.meld.core.playback.CachedEntryState
import com.meld.core.playback.LosslessPolicyMode
import com.meld.core.playback.MeldPrefetchPlanner
import com.meld.core.playback.PrefetchDirective
import com.meld.core.playback.PrefetchPlanDiff
import com.meld.core.playback.PrefetchQueueItem
import com.meld.core.telemetry.TelemetryPrefetchMode
import com.music.bitchord.meld.telemetry.BitChordTelemetryBridge
import java.util.concurrent.atomic.AtomicReference

class BitChordPrefetchAdapter(
    private val planner: MeldPrefetchPlanner = MeldPrefetchPlanner(),
) {
    private val previous = AtomicReference<List<PrefetchDirective>>(emptyList())

    fun planShadowQueue(
        upcoming: List<PrefetchQueueItem>,
        cachedStates: Map<CandidateCacheKey, CachedEntryState> = emptyMap(),
        onMeteredNetwork: Boolean = false,
        currentTrackHoldingBandwidth: Boolean = false,
        policyMode: LosslessPolicyMode = LosslessPolicyMode.PRIORITIZE_LOSSLESS,
    ): PrefetchPlanDiff {
        val next = planner.plan(
            upcoming = upcoming,
            cachedStates = cachedStates,
            onMeteredNetwork = onMeteredNetwork,
            currentTrackHoldingBandwidth = currentTrackHoldingBandwidth,
            policyMode = policyMode,
        )
        val old = previous.getAndSet(next)
        return planner.diff(old, next)
    }

    fun recordPrefetchMeasurement(
        mediaId: String,
        queueSlot: Int,
        cacheKey: String,
        mode: TelemetryPrefetchMode,
        bytesFetched: Long,
        durationMs: Long,
        completed: Boolean,
        cancelled: Boolean = false,
    ) {
        runCatching {
            BitChordTelemetryBridge.telemetry.recordPrefetchMeasured(
                trackKey = BitChordCandidateAdapter.identityOf(mediaId).canonicalKey,
                queueSlot = queueSlot,
                cacheKey = cacheKey,
                mode = mode,
                bytesFetched = bytesFetched,
                durationMs = durationMs,
                completed = completed,
                cancelled = cancelled,
            )
        }
    }

    fun lastPlan(): List<PrefetchDirective> = previous.get()

    internal fun resetForTest() {
        previous.set(emptyList())
    }
}
