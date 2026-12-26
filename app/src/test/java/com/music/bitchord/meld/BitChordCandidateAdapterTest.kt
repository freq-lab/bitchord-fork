package com.music.bitchord.meld

import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.DriveFallbackRef
import com.meld.core.identity.ProviderTrackRef
import com.meld.core.identity.QualityTier
import com.meld.core.identity.SpotifyTrackRef
import com.meld.core.identity.YouTubeTrackRef
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.meld.playback.BitChordCandidateAdapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BitChordCandidateAdapterTest {
    private val target = TrackMatcher.Target("Song", "Artist", durationSec = 180)

    @Test fun sourceKindsMapEveryEnum() {
        assertEquals(CandidateSourceKind.DIRECT_ADDON, BitChordCandidateAdapter.toCandidateSourceKind(SourceKind.ADDON))
        assertEquals(CandidateSourceKind.MODULE, BitChordCandidateAdapter.toCandidateSourceKind(SourceKind.CUSTOM_MODULE))
        assertEquals(CandidateSourceKind.MODULE, BitChordCandidateAdapter.toCandidateSourceKind(SourceKind.MODULE))
        assertEquals(CandidateSourceKind.JIOSAAVN, BitChordCandidateAdapter.toCandidateSourceKind(SourceKind.JIOSAAVN))
        assertEquals(CandidateSourceKind.YOUTUBE, BitChordCandidateAdapter.toCandidateSourceKind(SourceKind.YOUTUBE))
    }

    @Test fun qualityTiersFollowNerdStatsThresholds() {
        assertEquals(QualityTier.HI_RES_LOSSLESS, BitChordCandidateAdapter.toQualityTier(StreamFormat("flac", sampleRateHz = 96_000, bitDepth = 24)))
        assertEquals(QualityTier.LOSSLESS, BitChordCandidateAdapter.toQualityTier(StreamFormat("flac", sampleRateHz = 44_100, bitDepth = 16)))
        assertEquals(QualityTier.DOLBY_ATMOS, BitChordAdapterAtmos())
        assertEquals(QualityTier.HIGH_LOSSY, BitChordCandidateAdapter.toQualityTier(StreamFormat("aac", kbps = 320)))
        assertEquals(QualityTier.MEDIUM_LOSSY, BitChordCandidateAdapter.toQualityTier(StreamFormat("opus", kbps = 160)))
        assertEquals(QualityTier.LOW_LOSSY, BitChordCandidateAdapter.toQualityTier(StreamFormat("opus", kbps = 64)))
    }

    private fun BitChordAdapterAtmos(): QualityTier = BitChordCandidateAdapter.toQualityTier(null, mimeType = "audio/eac3-joc")

    @Test fun identityParsingKeepsCanonicalOrigins() {
        assertTrue(BitChordCandidateAdapter.identityOf("yt:abc", target) is YouTubeTrackRef)
        assertEquals("yt:abc", BitChordCandidateAdapter.identityOf("yt:abc", target).canonicalKey)
        assertTrue(BitChordCandidateAdapter.identityOf("spotify:sp1", target) is SpotifyTrackRef)
        assertTrue(BitChordCandidateAdapter.identityOf("spotify-local:sp2", target) is SpotifyTrackRef)
        assertTrue(BitChordCandidateAdapter.identityOf("drive-fallback:file1", target) is DriveFallbackRef)
        assertTrue(BitChordCandidateAdapter.identityOf("src:addon::track1", target) is ProviderTrackRef)
        assertEquals("src:addon:track1", BitChordCandidateAdapter.identityOf("src:addon::track1", target).canonicalKey)
    }

    @Test fun signedUrlNeverEntersCandidateCacheKey() {
        val identity = BitChordCandidateAdapter.identityOf("yt:abc", target)
        val stream = SourceStream(
            url = "https://googlevideo.com/audio?expire=123&sig=secret",
            headers = mapOf("Authorization" to "Bearer secret"),
            format = StreamFormat("flac", sampleRateHz = 96_000, bitDepth = 24),
            sourceConfigId = "addon-1",
        )
        val candidate = BitChordCandidateAdapter.fromSourceStream(identity, stream, SourceKind.ADDON)
        val key = candidate.cacheKey().toStorageKey()
        assertFalse(key.contains("googlevideo"))
        assertFalse(key.contains("secret"))
        assertFalse(key.contains("Authorization"))
    }
}
