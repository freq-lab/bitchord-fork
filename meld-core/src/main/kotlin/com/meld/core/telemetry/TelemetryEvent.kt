package com.meld.core.telemetry

import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.QualityTier
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class FailureCategory {
    TIMEOUT,
    NETWORK,
    AUTH,
    NOT_FOUND,
    CODEC_UNSUPPORTED,
    HTTP_ERROR,
    CANCELLED,
    UNKNOWN,
}

@Serializable
enum class ResolveOutcome {
    LOSSLESS_SELECTED,
    OPUS_FALLBACK,
    OPUS_FORCED_SKIP,
    OPUS_INSTANT_LOAD,
    CACHED_HIT,
    DRIVE_FALLBACK,
    FAILED,
    CANCELLED,
}

@Serializable
enum class TelemetryPrefetchMode {
    FULL_TRACK,
    HEAD_PREFIX,
    URL_ONLY,
}

/**
 * Structured Phase 0 playback telemetry events.
 *
 * Every string field that can hold diagnostic detail must be passed through
 * [TelemetryRedactor] before emission so signed URLs, cookies, bearer tokens,
 * and credentials never enter logs or exported snapshots.
 */
@Serializable
sealed interface TelemetryEvent {
    val trackKey: String
    val generationId: Long?
    val timestampMs: Long

    @Serializable
    @SerialName("resolve_started")
    data class ResolveStarted(
        override val trackKey: String,
        override val generationId: Long?,
        val policyMode: String,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("provider_candidate_timed")
    data class ProviderCandidateTimed(
        override val trackKey: String,
        override val generationId: Long?,
        val sourceId: String,
        val sourceKind: CandidateSourceKind,
        val durationMs: Long,
        val matched: Boolean,
        val qualityTier: QualityTier = QualityTier.UNKNOWN,
        val codec: String? = null,
        val confidence: Float? = null,
        val failureCategory: FailureCategory? = null,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("resolve_completed")
    data class ResolveCompleted(
        override val trackKey: String,
        override val generationId: Long?,
        val chosenSourceId: String?,
        val chosenSourceKind: CandidateSourceKind?,
        val qualityTier: QualityTier = QualityTier.UNKNOWN,
        val codec: String? = null,
        val totalDurationMs: Long,
        val losslessReadyMs: Long? = null,
        val opusReadyMs: Long? = null,
        val outcome: ResolveOutcome,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("cache_lookup")
    data class CacheLookup(
        override val trackKey: String,
        override val generationId: Long?,
        val cacheKey: String,
        val hit: Boolean,
        val cachedBytes: Long = 0L,
        val totalBytes: Long? = null,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("first_audio_rendered")
    data class FirstAudioRendered(
        override val trackKey: String,
        override val generationId: Long?,
        val ttfbMs: Long,
        val sourceId: String? = null,
        val qualityTier: QualityTier = QualityTier.UNKNOWN,
        val codec: String? = null,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("prefetch_measured")
    data class PrefetchMeasured(
        override val trackKey: String,
        override val generationId: Long? = null,
        val queueSlot: Int,
        val cacheKey: String,
        val mode: TelemetryPrefetchMode,
        val bytesFetched: Long,
        val durationMs: Long,
        val completed: Boolean,
        val cancelled: Boolean = false,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("skip_loading_tapped")
    data class SkipLoadingTapped(
        override val trackKey: String,
        override val generationId: Long?,
        val waitedMs: Long,
        val opusPrewarmed: Boolean,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("source_switch_attempted")
    data class SourceSwitchAttempted(
        override val trackKey: String,
        override val generationId: Long?,
        val fromSourceId: String?,
        val toSourceId: String?,
        val playbackPositionMs: Long,
        val allowed: Boolean,
        val reason: String,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("inter_track_transition")
    data class InterTrackTransition(
        override val trackKey: String,
        override val generationId: Long?,
        val fromTrackKey: String?,
        val gapMs: Long,
        val fromCodec: String? = null,
        val toCodec: String? = null,
        val crossfadeActive: Boolean = false,
        val automixActive: Boolean = false,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("playback_rebuffer")
    data class PlaybackRebuffer(
        override val trackKey: String,
        override val generationId: Long?,
        val rebufferCount: Int,
        val durationMs: Long,
        override val timestampMs: Long,
    ) : TelemetryEvent

    @Serializable
    @SerialName("playback_failure")
    data class PlaybackFailure(
        override val trackKey: String,
        override val generationId: Long?,
        val sourceId: String?,
        val category: FailureCategory,
        val sanitizedDetail: String,
        override val timestampMs: Long,
    ) : TelemetryEvent
}
