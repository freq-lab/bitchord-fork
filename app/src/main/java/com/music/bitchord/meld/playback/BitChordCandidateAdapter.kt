package com.music.bitchord.meld.playback

import com.meld.core.identity.CandidateCacheKey
import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.DriveFallbackRef
import com.meld.core.identity.PlaybackCandidate
import com.meld.core.identity.ProviderTrackRef
import com.meld.core.identity.QualityTier
import com.meld.core.identity.SpotifyTrackRef
import com.meld.core.identity.TrackIdentity
import com.meld.core.identity.YouTubeTrackRef
import com.music.bitchord.data.NerdStats
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher

object BitChordCandidateAdapter {
    fun identityOf(mediaId: String, target: TrackMatcher.Target? = null): TrackIdentity {
        val title = target?.title ?: mediaId
        val artists = target?.artist?.let { if (it.isBlank()) emptyList() else listOf(it) } ?: emptyList()
        val album = target?.album
        val durationMs = target?.durationSec?.toLong()?.times(1000L)
        val isrc = null
        return when {
            mediaId.startsWith(DriveFallbackRef.ORIGIN_PREFIX) -> DriveFallbackRef(
                fileId = mediaId.removePrefix(DriveFallbackRef.ORIGIN_PREFIX), title = title,
                artists = artists, album = album, durationMs = durationMs, isrc = isrc,
            )
            mediaId.startsWith("spotify-local:") -> SpotifyTrackRef(
                spotifyId = mediaId.removePrefix("spotify-local:"), title = title,
                artists = artists, album = album, durationMs = durationMs, isrc = isrc, isLocal = true,
            )
            mediaId.startsWith("spotify:") -> SpotifyTrackRef(
                spotifyId = mediaId.removePrefix("spotify:"), title = title,
                artists = artists, album = album, durationMs = durationMs, isrc = isrc,
            )
            else -> SourceRegistry.parseTrackKey(mediaId)?.let { (configId, trackId) ->
                ProviderTrackRef(
                    sourceConfigId = configId, providerTrackId = trackId, title = title,
                    artists = artists, album = album, durationMs = durationMs, isrc = isrc,
                )
            } ?: YouTubeTrackRef(
                videoId = mediaId.removePrefix("yt:"), title = title,
                artists = artists, album = album, durationMs = durationMs, isrc = isrc,
            )
        }
    }

    fun toCandidateSourceKind(kind: SourceKind?): CandidateSourceKind = when (kind) {
        SourceKind.ADDON -> CandidateSourceKind.DIRECT_ADDON
        SourceKind.CUSTOM_MODULE, SourceKind.MODULE -> CandidateSourceKind.MODULE
        SourceKind.JIOSAAVN -> CandidateSourceKind.JIOSAAVN
        SourceKind.YOUTUBE, null -> CandidateSourceKind.YOUTUBE
    }

    fun toQualityTier(
        format: StreamFormat?,
        mimeType: String? = null,
        bitrateKbps: Int? = null,
        sampleRateHz: Int? = null,
        bitDepth: Int? = null,
    ): QualityTier {
        val lossless = format?.isLossless == true || NerdStats.isLosslessMime(mimeType)
        val atmos = format?.isDolbyAtmos == true || NerdStats.isDolbyAtmosMime(mimeType)
        val rate = sampleRateHz ?: format?.sampleRateHz
        val depth = bitDepth ?: format?.bitDepth
        val bitrate = bitrateKbps ?: format?.kbps
        return when {
            lossless && (depth ?: 0) > 16 -> QualityTier.HI_RES_LOSSLESS
            lossless && (rate ?: 0) > 48_000 -> QualityTier.HI_RES_LOSSLESS
            lossless -> QualityTier.LOSSLESS
            atmos -> QualityTier.DOLBY_ATMOS
            (bitrate ?: 0) >= NerdStats.HI_QUALITY_KBPS -> QualityTier.HIGH_LOSSY
            (bitrate ?: 0) in (NerdStats.LOW_QUALITY_MAX_KBPS + 1) until NerdStats.HI_QUALITY_KBPS -> QualityTier.MEDIUM_LOSSY
            (bitrate ?: 0) in 1..NerdStats.LOW_QUALITY_MAX_KBPS -> QualityTier.LOW_LOSSY
            else -> QualityTier.UNKNOWN
        }
    }

    fun fromSourceStream(
        identity: TrackIdentity,
        stream: SourceStream,
        sourceKind: SourceKind?,
        videoId: String? = null,
        isManifest: Boolean = false,
        leaseExpiresAtMs: Long? = null,
    ): PlaybackCandidate {
        val format = stream.format
        val sourceId = stream.sourceConfigId ?: sourceKindName(sourceKind)
        return PlaybackCandidate(
            identity = identity,
            sourceId = sourceId,
            sourceKind = toCandidateSourceKind(sourceKind),
            videoId = videoId,
            providerTrackId = (identity as? ProviderTrackRef)?.providerTrackId,
            qualityTier = toQualityTier(format),
            codec = format.codec,
            bitrateKbps = format.kbps,
            sampleRateHz = format.sampleRateHz,
            bitDepth = format.bitDepth,
            isManifest = isManifest,
            leaseExpiresAtMs = leaseExpiresAtMs,
        )
    }

    fun youtubeFallbackCandidate(
        identity: TrackIdentity,
        videoId: String,
        bitrateKbps: Int? = null,
        codec: String = "opus",
    ): PlaybackCandidate = PlaybackCandidate(
        identity = identity,
        sourceId = "youtube",
        sourceKind = CandidateSourceKind.YOUTUBE,
        videoId = videoId,
        qualityTier = toQualityTier(StreamFormat(codec = codec, kbps = bitrateKbps), mimeType = null),
        codec = codec,
        bitrateKbps = bitrateKbps,
    )

    fun cacheKeyFor(identity: TrackIdentity, sourceId: String, qualityTier: QualityTier, codec: String?): CandidateCacheKey =
        CandidateCacheKey(identity.canonicalKey, sourceId, qualityTier, codec ?: PlaybackCandidate.UNKNOWN_CODEC)

    private fun sourceKindName(kind: SourceKind?): String = when (kind) {
        SourceKind.ADDON -> "addon"
        SourceKind.CUSTOM_MODULE, SourceKind.MODULE -> "module"
        SourceKind.JIOSAAVN -> "jiosaavn"
        SourceKind.YOUTUBE, null -> "youtube"
    }
}
