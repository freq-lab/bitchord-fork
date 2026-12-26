package com.meld.core.identity

import kotlinx.serialization.Serializable

/**
 * Canonical identity of a track across catalogues.
 *
 * Unlike BitChord's upstream YouTube-centric model where `videoId` doubles as
 * both identity and playback source, [TrackIdentity] keeps the canonical library
 * identity independent of whichever [PlaybackCandidate] ultimately supplies the
 * audio stream.
 */
@Serializable
sealed interface TrackIdentity {
    /** Stable cross-catalogue key (e.g. `spotify:<id>`, `yt:<id>`, `drive-fallback:<id>`). */
    val canonicalKey: String
    val title: String
    val artists: List<String>
    val album: String?
    val durationMs: Long?
    val isrc: String?
}

@Serializable
data class SpotifyTrackRef(
    val spotifyId: String,
    override val title: String,
    override val artists: List<String> = emptyList(),
    override val album: String? = null,
    override val durationMs: Long? = null,
    override val isrc: String? = null,
    val isLocal: Boolean = false,
) : TrackIdentity {
    override val canonicalKey: String
        get() = if (isLocal) "spotify-local:$spotifyId" else "spotify:$spotifyId"
}

@Serializable
data class YouTubeTrackRef(
    val videoId: String,
    override val title: String,
    override val artists: List<String> = emptyList(),
    override val album: String? = null,
    override val durationMs: Long? = null,
    override val isrc: String? = null,
) : TrackIdentity {
    override val canonicalKey: String
        get() = "yt:$videoId"
}

@Serializable
data class ProviderTrackRef(
    val sourceConfigId: String,
    val providerTrackId: String,
    override val title: String,
    override val artists: List<String> = emptyList(),
    override val album: String? = null,
    override val durationMs: Long? = null,
    override val isrc: String? = null,
) : TrackIdentity {
    override val canonicalKey: String
        get() = "src:$sourceConfigId:$providerTrackId"
}

/**
 * Fallback-only Google Drive track reference. Kept outside BitChord's
 * `SourceRegistry` with a distinct origin prefix so cache keys and listening
 * history stay unambiguous.
 */
@Serializable
data class DriveFallbackRef(
    val fileId: String,
    override val title: String,
    override val artists: List<String> = emptyList(),
    override val album: String? = null,
    override val durationMs: Long? = null,
    override val isrc: String? = null,
) : TrackIdentity {
    override val canonicalKey: String
        get() = "$ORIGIN_PREFIX$fileId"

    companion object {
        const val ORIGIN_PREFIX = "drive-fallback:"
    }
}
