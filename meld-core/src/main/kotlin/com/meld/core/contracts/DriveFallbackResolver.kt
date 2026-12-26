package com.meld.core.contracts

import com.meld.core.identity.DriveFallbackRef
import com.meld.core.identity.PlaybackCandidate
import com.meld.core.identity.TrackIdentity

enum class DriveFallbackMatchReason {
    ISRC,
    TITLE_ARTIST,
    ALBUM_DURATION,
    FILENAME,
}

data class DriveFallbackMatch(
    val ref: DriveFallbackRef,
    val matchReason: DriveFallbackMatchReason,
    val confidence: Float,
    val candidate: PlaybackCandidate,
)

/** Fallback-only lookup. Implementations stay outside SourceRegistry. */
interface DriveFallbackResolver {
    suspend fun findFallback(identity: TrackIdentity): DriveFallbackMatch?
}
