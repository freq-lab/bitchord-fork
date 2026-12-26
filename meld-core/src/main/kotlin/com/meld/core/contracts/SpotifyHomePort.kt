package com.meld.core.contracts

import com.meld.core.identity.SpotifyTrackRef
import kotlinx.serialization.Serializable

@Serializable
enum class HomeSourceMode {
    YOUTUBE_ONLY,
    BLENDED,
    SPOTIFY_ONLY,
}

@Serializable
data class HomeShelf(
    val id: String,
    val title: String,
    val tracks: List<SpotifyTrackRef> = emptyList(),
    val sourceMode: HomeSourceMode = HomeSourceMode.BLENDED,
)

interface SpotifyHomePort {
    suspend fun shelves(mode: HomeSourceMode = HomeSourceMode.BLENDED): List<HomeShelf> = emptyList()
}
