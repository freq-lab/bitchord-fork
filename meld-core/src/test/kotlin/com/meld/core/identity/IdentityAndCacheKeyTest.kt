package com.meld.core.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityAndCacheKeyTest {
    private val identity = SpotifyTrackRef("abc", "Track", listOf("Artist"), "Album", 180_000L, "US-ABC-24-00001")

    @Test fun spotifyIdentityIsStableAndDistinctForLocalTracks() {
        assertEquals("spotify:abc", identity.canonicalKey)
        assertEquals("spotify-local:abc", identity.copy(isLocal = true).canonicalKey)
    }

    @Test fun cacheKeyContainsStableDimensionsAndSanitizesSeparators() {
        val candidate = PlaybackCandidate(identity, "youtube|signed", CandidateSourceKind.YOUTUBE, qualityTier = QualityTier.MEDIUM_LOSSY, codec = " OpUs ")
        assertEquals("meld:v1:spotify:abc|youtube_signed|medium_lossy|opus", candidate.cacheKey().toStorageKey())
        assertTrue(!candidate.cacheKey().toStorageKey().contains("https"))
    }

    @Test fun leaseValidityUsesSafetyMargin() {
        val candidate = PlaybackCandidate(identity, "drive", CandidateSourceKind.DRIVE_FALLBACK, leaseExpiresAtMs = 100_000L)
        assertTrue(candidate.isLeaseValid(50_000L))
        assertTrue(!candidate.isLeaseValid(75_000L))
        assertTrue(candidate.isLeaseValid(95_000L, safetyMarginMs = 2_000L))
    }

    @Test fun cacheKeyEqualityNormalizesCodecCasingAndWhitespace() {
        val a = CandidateCacheKey("yt:1", "addon", QualityTier.LOSSLESS, " FLAC ")
        val b = CandidateCacheKey("yt:1", "addon", QualityTier.LOSSLESS, "flac")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertEquals(mapOf(a to "cached")[b], "cached")
    }
}
