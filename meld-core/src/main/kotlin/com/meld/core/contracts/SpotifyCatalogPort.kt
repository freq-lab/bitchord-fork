package com.meld.core.contracts

import com.meld.core.identity.PlaybackCandidate
import com.meld.core.identity.SpotifyTrackRef
import com.meld.core.identity.TrackIdentity
import kotlinx.serialization.Serializable

@Serializable
data class SpotifyLibrarySnapshot(
    val tracks: List<SpotifyTrackRef> = emptyList(),
    val playlists: List<SpotifyPlaylistSummary> = emptyList(),
)

@Serializable
data class SpotifyPlaylistSummary(
    val playlistId: String,
    val name: String,
    val tracks: List<SpotifyTrackRef> = emptyList(),
    val trackCount: Int = tracks.size,
)

@Serializable
data class SpotifyMatchMapping(
    val spotifyTrack: SpotifyTrackRef,
    val candidate: PlaybackCandidate,
    val confidence: Float = candidate.confidence,
)

/** Catalog access kept independent from Spotify SDK and network models. */
interface SpotifyCatalogPort {
    suspend fun loadLibrarySnapshot(): SpotifyLibrarySnapshot = SpotifyLibrarySnapshot()
    suspend fun loadPlaylist(playlistId: String): SpotifyPlaylistSummary? = null
    suspend fun findMatch(identity: TrackIdentity): SpotifyMatchMapping? = null
}

/** Durable match storage keyed by the canonical Spotify identity. */
interface SpotifyMatchStore {
    suspend fun get(spotifyTrack: SpotifyTrackRef): SpotifyMatchMapping? = null
    suspend fun put(mapping: SpotifyMatchMapping) = Unit
    suspend fun remove(spotifyTrack: SpotifyTrackRef) = Unit
}
