package com.music.bitchord.meld.playback

import com.meld.core.playback.LosslessPolicyMode
import com.meld.core.playback.MeldLosslessPolicy
import com.meld.core.playback.MeldLosslessPolicyConfig
import com.meld.core.playback.TrackLoadState
import com.music.bitchord.playback.DirectSourceGate
import java.util.concurrent.atomic.AtomicReference

class BitChordLosslessPolicyAdapter {
    private val configRef = AtomicReference(
        MeldLosslessPolicyConfig(
            mode = LosslessPolicyMode.PRIORITIZE_LOSSLESS,
            startupLosslessBudgetMs = DirectSourceGate.LOOKUP_TIMEOUT_MS,
            allowMidTrackQualityUpgrade = false,
        ),
    )

    val policy: MeldLosslessPolicy = MeldLosslessPolicy { configRef.get() }

    fun setModeForSession(mode: LosslessPolicyMode) {
        configRef.updateAndGet { it.copy(mode = mode) }
    }

    fun setConfigForSession(value: MeldLosslessPolicyConfig) {
        configRef.set(value)
    }

    fun currentConfig(): MeldLosslessPolicyConfig = configRef.get()

    fun shouldShowSkipLoadingPill(state: TrackLoadState, nowElapsedMs: Long): Boolean =
        policy.shouldShowSkipLoadingPill(state, nowElapsedMs)

    fun shouldBlockQueuePrefetchForCurrentTrack(): Boolean = policy.shouldBlockQueuePrefetchForCurrentTrack()
}
