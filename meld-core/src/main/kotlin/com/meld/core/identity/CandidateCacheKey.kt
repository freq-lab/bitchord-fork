package com.meld.core.identity

import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Composite cache key separating cached audio by canonical track identity,
 * source, quality tier, and codec.
 *
 * Keying on track ID alone allows a cached YouTube Opus stream to collide with
 * or block a higher-tier FLAC copy (the `heldByYouTube` trap). Keying on a
 * signed URL causes cache misses every time the lease refreshes. This key avoids
 * both failure modes.
 */
@Serializable
data class CandidateCacheKey(
    val canonicalTrackKey: String,
    val sourceId: String,
    val qualityTier: QualityTier,
    val codec: String,
) {
    val normalizedCodec: String
        get() = normalizeCodec(codec)

    /** Deterministic storage-safe key string with no URL or credential material. */
    fun toStorageKey(): String {
        val safeTrack = sanitizeSegment(canonicalTrackKey)
        val safeSource = sanitizeSegment(sourceId)
        val safeTier = qualityTier.name.lowercase(Locale.ROOT)
        val safeCodec = sanitizeSegment(normalizedCodec)
        return "meld:v1:$safeTrack|$safeSource|$safeTier|$safeCodec"
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CandidateCacheKey) return false
        return canonicalTrackKey == other.canonicalTrackKey &&
            sourceId == other.sourceId &&
            qualityTier == other.qualityTier &&
            normalizedCodec == other.normalizedCodec
    }

    override fun hashCode(): Int {
        var result = canonicalTrackKey.hashCode()
        result = 31 * result + sourceId.hashCode()
        result = 31 * result + qualityTier.hashCode()
        result = 31 * result + normalizedCodec.hashCode()
        return result
    }

    companion object {
        private val UNSAFE_SEGMENT = Regex("""[^A-Za-z0-9._:@/-]""")

        private fun normalizeCodec(raw: String): String =
            raw.trim().lowercase(Locale.ROOT).ifEmpty { PlaybackCandidate.UNKNOWN_CODEC }

        private fun sanitizeSegment(raw: String): String =
            raw.trim().replace('|', '_').replace(UNSAFE_SEGMENT, "_").ifEmpty { "unknown" }
    }
}
