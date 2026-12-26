package com.meld.core.playback

import com.meld.core.identity.PlaybackCandidate
import com.meld.core.telemetry.FailureCategory

sealed interface TrackLoadState {
    val generation: LoadGeneration?
    val trackKey: String?
    val forcedOpus: Boolean
    val upgradeLocked: Boolean

    data object Idle : TrackLoadState {
        override val generation: LoadGeneration? = null
        override val trackKey: String? = null
        override val forcedOpus: Boolean = false
        override val upgradeLocked: Boolean = false
    }

    data class WaitingForLossless(
        override val generation: LoadGeneration,
        override val trackKey: String,
        val startedAtMs: Long,
        val opusPrewarmed: Boolean = false,
    ) : TrackLoadState {
        override val forcedOpus: Boolean = false
        override val upgradeLocked: Boolean = false
    }

    data class ReadyLossless(
        override val generation: LoadGeneration,
        override val trackKey: String,
        val candidate: PlaybackCandidate,
    ) : TrackLoadState {
        override val forcedOpus: Boolean = false
        override val upgradeLocked: Boolean = false
    }

    data class PlayingLossless(
        override val generation: LoadGeneration,
        override val trackKey: String,
        val candidate: PlaybackCandidate,
    ) : TrackLoadState {
        override val forcedOpus: Boolean = false
        override val upgradeLocked: Boolean = false
    }

    data class SkipRequested(
        override val generation: LoadGeneration,
        override val trackKey: String,
        val waitedMs: Long,
        val opusPrewarmed: Boolean,
    ) : TrackLoadState {
        override val forcedOpus: Boolean = true
        override val upgradeLocked: Boolean = true
    }

    data class LosslessFailed(
        override val generation: LoadGeneration,
        override val trackKey: String,
        val category: FailureCategory,
        val reason: String,
    ) : TrackLoadState {
        override val forcedOpus: Boolean = false
        override val upgradeLocked: Boolean = true
    }

    data class PlayingOpus(
        override val generation: LoadGeneration,
        override val trackKey: String,
        val candidate: PlaybackCandidate,
        override val forcedOpus: Boolean,
        override val upgradeLocked: Boolean = true,
    ) : TrackLoadState
}
