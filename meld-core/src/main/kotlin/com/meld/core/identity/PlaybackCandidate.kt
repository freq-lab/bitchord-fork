package com.meld.core.identity

import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class CandidateSourceKind {
    DIRECT_ADDON,
    MODULE,
    JIOSAAVN,
    YOUTUBE,
    DRIVE_FALLBACK,
    LOCAL,
}

@Serializable
enum class QualityTier {
    HI_RES_LOSSLESS,
    LOSSLESS,
    DOLBY_ATMOS,
    HIGH_LOSSY,
    MEDIUM_LOSSY,
    LOW_LOSSY,
    UNKNOWN;

    val isLossless: Boolean
        get() = this == HI_RES_LOSSLESS || this == LOSSLESS
}

/**
 * A resolved or planned playback candidate for a [TrackIdentity].
 *
 * Notice what is intentionally absent here: raw signed stream URLs and auth
 * headers. Signed URLs are ephemeral leases managed by the transport/resolver
 * layer and must never become part of durable cache identity or telemetry.
 */
@Serializable
data class PlaybackCandidate(
    val identity: TrackIdentity,
    val sourceId: String,
    val sourceKind: CandidateSourceKind,
    val videoId: String? = null,
    val providerTrackId: String? = null,
    val qualityTier: QualityTier = QualityTier.UNKNOWN,
    val codec: String? = null,
    val bitrateKbps: Int? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val confidence: Float = 1.0f,
    val isManifest: Boolean = false,
    /** Monotonic or wall-clock expiry timestamp for the signed stream lease, if bounded. */
    val leaseExpiresAtMs: Long? = null,
) {
    val isLossless: Boolean
        get() = qualityTier.isLossless || normalizedCodec() in LOSSLESS_CODECS

    fun normalizedCodec(): String =
        codec?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { UNKNOWN_CODEC } ?: UNKNOWN_CODEC

    /**
     * Whether this candidate's renewable stream lease is still safe to open.
     * Candidates without a stated expiry (e.g. local files) remain valid.
     */
    fun isLeaseValid(nowMs: Long, safetyMarginMs: Long = DEFAULT_LEASE_SAFETY_MARGIN_MS): Boolean {
        val expiresAt = leaseExpiresAtMs ?: return true
        return nowMs + safetyMarginMs < expiresAt
    }

    fun cacheKey(): CandidateCacheKey = CandidateCacheKey(
        canonicalTrackKey = identity.canonicalKey,
        sourceId = sourceId,
        qualityTier = qualityTier,
        codec = normalizedCodec(),
    )

    companion object {
        const val UNKNOWN_CODEC = "unknown"
        const val DEFAULT_LEASE_SAFETY_MARGIN_MS = 30_000L
        private val LOSSLESS_CODECS = setOf("flac", "alac", "wav", "aiff", "ape", "wv", "dsf", "dff", "pcm")
    }
}
