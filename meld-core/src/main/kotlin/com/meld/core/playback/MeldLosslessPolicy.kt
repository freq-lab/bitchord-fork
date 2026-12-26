package com.meld.core.playback

class MeldLosslessPolicy(
    private val configProvider: () -> MeldLosslessPolicyConfig = { MeldLosslessPolicyConfig() },
) {
    fun currentConfig(): MeldLosslessPolicyConfig = configProvider()

    fun shouldWaitForLosslessOnStart(alreadyCachedLossless: Boolean): Boolean {
        val config = currentConfig()
        return !alreadyCachedLossless && config.mode == LosslessPolicyMode.PRIORITIZE_LOSSLESS
    }

    fun shouldPrewarmOpusUrl(state: TrackLoadState, nowElapsedMs: Long): Boolean {
        val config = currentConfig()
        return state is TrackLoadState.WaitingForLossless &&
            !state.opusPrewarmed &&
            nowElapsedMs - state.startedAtMs >= config.opusPrewarmDelayMs
    }

    fun shouldShowSkipLoadingPill(state: TrackLoadState, nowElapsedMs: Long): Boolean {
        val config = currentConfig()
        return config.mode == LosslessPolicyMode.PRIORITIZE_LOSSLESS &&
            state is TrackLoadState.WaitingForLossless &&
            nowElapsedMs - state.startedAtMs >= config.skipPillShowDelayMs
    }

    fun isStartupBudgetExceeded(state: TrackLoadState, nowElapsedMs: Long): Boolean {
        val config = currentConfig()
        return state is TrackLoadState.WaitingForLossless &&
            nowElapsedMs - state.startedAtMs >= config.startupLosslessBudgetMs
    }

    fun shouldAllowQualityUpgrade(state: TrackLoadState, alreadyPlaying: Boolean): Boolean {
        val config = currentConfig()
        if (state is TrackLoadState.Idle || state is TrackLoadState.PlayingLossless) return false
        if (config.mode == LosslessPolicyMode.INSTANT_LOAD || state.upgradeLocked || state.forcedOpus) return false
        if (alreadyPlaying && !config.allowMidTrackQualityUpgrade) return false
        return true
    }

    fun shouldBlockQueuePrefetchForCurrentTrack(): Boolean = false
}
