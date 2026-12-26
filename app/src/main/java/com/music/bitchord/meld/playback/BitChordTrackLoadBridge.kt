package com.music.bitchord.meld.playback

import com.meld.core.playback.LoadGeneration
import com.meld.core.playback.LosslessPolicyMode
import com.meld.core.playback.MeldTrackLoadCoordinator
import com.meld.core.playback.PrefetchDirective
import com.meld.core.playback.PrefetchQueueItem
import com.meld.core.playback.TrackLoadState
import com.meld.core.telemetry.FailureCategory
import com.meld.core.telemetry.ResolveOutcome
import com.meld.core.telemetry.TelemetryPrefetchMode
import com.meld.core.telemetry.TelemetryRedactor
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceStream
import com.music.bitchord.data.sources.StreamFormat
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.meld.telemetry.BitChordTelemetryBridge
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Exception-safe, non-blocking Android facade for BitChord's playback monoliths.
 *
 * In Phase 0 & Phase 1 every hook called from upstream BitChord classes is strictly
 * observational so existing playback behavior remains unchanged while telemetry,
 * dual identity, generation tracking, and shadow prefetch planning are verified.
 */
object BitChordTrackLoadBridge {
    private val losslessPolicy = BitChordLosslessPolicyAdapter()
    private val coordinator = MeldTrackLoadCoordinator(losslessPolicy.policy, BitChordTelemetryBridge.telemetry)
    private val prefetch = BitChordPrefetchAdapter()

    private val trackMetaLock = Any()
    private var lastTrackKey: String? = null
    private var lastCodec: String? = null

    private val firstAudioRenderedForGen = AtomicLong(-1L)

    val state: StateFlow<TrackLoadState> = coordinator.state

    fun currentGeneration(): LoadGeneration? = runCatching { state.value.generation }.getOrNull()

    fun setLosslessModeForSession(mode: LosslessPolicyMode) {
        runCatching { losslessPolicy.setModeForSession(mode) }
    }

    fun lastPrefetchPlan(): List<PrefetchDirective> = runCatching { prefetch.lastPlan() }.getOrDefault(emptyList())

    /**
     * Clears session-scoped playback state on warm same-process `PlaybackService.onCreate()`,
     * matching `NerdStats.forgetLastSession()` and `QualityUpgrade.forgetLastSession()`.
     */
    fun forgetLastSession() {
        runCatching {
            coordinator.reset()
            prefetch.resetForTest()
            BitChordTelemetryBridge.forgetLastSession()
            synchronized(trackMetaLock) {
                lastTrackKey = null
                lastCodec = null
            }
            firstAudioRenderedForGen.set(-1L)
        }
    }

    fun onMediaTransition(
        fromMediaId: String?,
        toMediaId: String?,
        target: TrackMatcher.Target? = null,
        fromCodec: String? = null,
        crossfadeActive: Boolean = false,
        automixActive: Boolean = false,
    ): LoadGeneration? = runCatching {
        if (toMediaId == null) return@runCatching null
        val identity = BitChordCandidateAdapter.identityOf(toMediaId, target)
        val (resolvedFrom, resolvedFromCodec) = synchronized(trackMetaLock) {
            val prevKey = fromMediaId?.let { BitChordCandidateAdapter.identityOf(it).canonicalKey } ?: lastTrackKey
            val prevCodec = fromCodec ?: lastCodec
            lastTrackKey = identity.canonicalKey
            lastCodec = null
            prevKey to prevCodec
        }
        val generation = coordinator.beginTrackLoad(identity)
        BitChordTelemetryBridge.telemetry.markTransitionStarted(
            fromTrackKey = resolvedFrom,
            toTrackKey = identity.canonicalKey,
            generationId = generation.value,
            fromCodec = resolvedFromCodec,
            crossfadeActive = crossfadeActive,
            automixActive = automixActive,
        )
        generation
    }.getOrNull()

    fun onPlaybackStateChanged(
        mediaId: String?,
        isReady: Boolean,
        isBuffering: Boolean,
        isEnded: Boolean,
        isIdle: Boolean = false,
    ) {
        runCatching {
            val activeState = state.value
            val key = mediaId?.let { BitChordCandidateAdapter.identityOf(it).canonicalKey } ?: activeState.trackKey ?: return@runCatching
            val generation = activeState.generation?.takeIf { activeState.trackKey == key }?.value
            // Initial startup buffering before first audio belongs to TTFB, not mid-playback rebuffer count.
            val hasRenderedFirstAudio = generation != null && firstAudioRenderedForGen.get() == generation
            if (isBuffering && hasRenderedFirstAudio) {
                BitChordTelemetryBridge.telemetry.markRebufferStarted(key, generation)
            }
            if (isReady || isEnded || isIdle) {
                BitChordTelemetryBridge.telemetry.markRebufferEnded(key, generation)
            }
        }
    }

    fun onFirstAudioRendered(
        mediaId: String?,
        sourceId: String?,
        mimeType: String?,
        bitrateKbps: Int?,
        sampleRateHz: Int?,
        bitDepth: Int?,
    ) {
        runCatching {
            if (mediaId == null) return@runCatching
            // Skip pre-decoder ticks (e.g. resolveLocalBitrate before audioFormat settles)
            // so we never latch an empty UNKNOWN first-audio event.
            if (mimeType == null && bitrateKbps == null) return@runCatching
            val activeState = state.value
            val activeGen = activeState.generation?.value
            if (activeGen != null && firstAudioRenderedForGen.get() == activeGen && activeState.trackKey == BitChordCandidateAdapter.identityOf(mediaId).canonicalKey) {
                return@runCatching
            }
            val key = BitChordCandidateAdapter.identityOf(mediaId).canonicalKey
            val generation = activeState.generation?.takeIf { activeState.trackKey == key }?.value
            val codec = mimeType?.substringAfterLast('/')?.lowercase()
            if (activeState.trackKey == key) {
                synchronized(trackMetaLock) {
                    if (lastTrackKey == key && codec != null) lastCodec = codec
                }
                if (generation != null) firstAudioRenderedForGen.set(generation)
            }
            val tier = BitChordCandidateAdapter.toQualityTier(null, mimeType, bitrateKbps, sampleRateHz, bitDepth)
            BitChordTelemetryBridge.telemetry.markFirstAudioIfPending(key, generation, sourceId, tier, codec)
        }
    }

    fun onProviderCandidateTimed(
        mediaId: String?,
        sourceId: String,
        sourceKind: SourceKind?,
        durationMs: Long,
        matched: Boolean,
        format: StreamFormat? = null,
        error: Throwable? = null,
    ) {
        runCatching {
            val key = mediaId?.let { BitChordCandidateAdapter.identityOf(it).canonicalKey } ?: return@runCatching
            val activeState = state.value
            val generation = activeState.generation?.takeIf { activeState.trackKey == key }?.value
            BitChordTelemetryBridge.telemetry.recordProviderCandidateTimed(
                trackKey = key,
                generationId = generation,
                sourceId = sourceId,
                sourceKind = BitChordCandidateAdapter.toCandidateSourceKind(sourceKind),
                durationMs = durationMs,
                matched = matched,
                qualityTier = BitChordCandidateAdapter.toQualityTier(format),
                codec = format?.codec,
                failureCategory = error?.let(TelemetryRedactor::classifyFailure),
            )
        }
    }

    fun onResolveCompleted(
        mediaId: String,
        target: TrackMatcher.Target? = null,
        stream: SourceStream?,
        sourceKind: SourceKind?,
        durationMs: Long,
        fellBackToYouTube: Boolean,
        youtubeBitrateKbps: Int? = null,
    ) {
        runCatching {
            val identity = BitChordCandidateAdapter.identityOf(mediaId, target)
            val activeState = state.value
            val matchingGen = activeState.generation?.takeIf { activeState.trackKey == identity.canonicalKey }

            if (matchingGen == null) {
                recordPassiveResolve(identity, mediaId, stream, sourceKind, durationMs, fellBackToYouTube, youtubeBitrateKbps, generationId = null)
                return@runCatching
            }

            when {
                fellBackToYouTube -> {
                    val ytCandidate = BitChordCandidateAdapter.youtubeFallbackCandidate(identity, mediaId.removePrefix("yt:"), youtubeBitrateKbps)
                    if (activeState is TrackLoadState.WaitingForLossless) {
                        // Normal fallback without inflating PlaybackFailure error counts.
                        coordinator.onLosslessUnavailable(matchingGen, "fell_back_to_youtube")
                    }
                    if (!coordinator.onOpusStarted(matchingGen, ytCandidate)) {
                        recordPassiveResolve(identity, mediaId, null, null, durationMs, fellBackToYouTube = true, youtubeBitrateKbps, generationId = matchingGen.value)
                    }
                }
                stream != null -> {
                    val candidate = BitChordCandidateAdapter.fromSourceStream(identity, stream, sourceKind)
                    val transitioned = if (candidate.isLossless) {
                        coordinator.onLosslessResolved(matchingGen, candidate)
                    } else {
                        // Lossy substitute (e.g. JioSaavn 320kbps AAC or module MP3):
                        // do not misreport as LOSSLESS_SELECTED.
                        if (activeState is TrackLoadState.WaitingForLossless) {
                            coordinator.onLosslessUnavailable(matchingGen, "lossy_substitute_selected")
                        }
                        coordinator.onOpusStarted(matchingGen, candidate)
                    }
                    if (!transitioned) {
                        recordPassiveResolve(identity, mediaId, stream, sourceKind, durationMs, fellBackToYouTube = false, youtubeBitrateKbps, generationId = matchingGen.value)
                    }
                }
                else -> coordinator.onLosslessUnavailable(matchingGen, "no_stream_resolved")
            }
        }
    }

    private fun recordPassiveResolve(
        identity: com.meld.core.identity.TrackIdentity,
        mediaId: String,
        stream: SourceStream?,
        sourceKind: SourceKind?,
        durationMs: Long,
        fellBackToYouTube: Boolean,
        youtubeBitrateKbps: Int?,
        generationId: Long?,
    ) {
        if (fellBackToYouTube) {
            val yt = BitChordCandidateAdapter.youtubeFallbackCandidate(identity, mediaId.removePrefix("yt:"), youtubeBitrateKbps)
            BitChordTelemetryBridge.telemetry.recordResolveCompleted(
                trackKey = identity.canonicalKey,
                generationId = generationId,
                chosenSourceId = yt.sourceId,
                chosenSourceKind = yt.sourceKind,
                qualityTier = yt.qualityTier,
                codec = yt.normalizedCodec(),
                totalDurationMs = durationMs,
                opusReadyMs = durationMs,
                outcome = ResolveOutcome.OPUS_FALLBACK,
            )
        } else if (stream != null) {
            val candidate = BitChordCandidateAdapter.fromSourceStream(identity, stream, sourceKind)
            BitChordTelemetryBridge.telemetry.recordResolveCompleted(
                trackKey = identity.canonicalKey,
                generationId = generationId,
                chosenSourceId = candidate.sourceId,
                chosenSourceKind = candidate.sourceKind,
                qualityTier = candidate.qualityTier,
                codec = candidate.normalizedCodec(),
                totalDurationMs = durationMs,
                losslessReadyMs = if (candidate.isLossless) durationMs else null,
                opusReadyMs = if (!candidate.isLossless) durationMs else null,
                outcome = if (candidate.isLossless) ResolveOutcome.LOSSLESS_SELECTED else ResolveOutcome.OPUS_FALLBACK,
            )
        }
    }

    fun onCacheLookup(
        mediaId: String,
        cacheKey: String,
        hit: Boolean,
        cachedBytes: Long = 0L,
        totalBytes: Long? = null,
    ) {
        runCatching {
            val key = BitChordCandidateAdapter.identityOf(mediaId).canonicalKey
            val activeState = state.value
            val generation = activeState.generation?.takeIf { activeState.trackKey == key }?.value
            BitChordTelemetryBridge.telemetry.recordCacheLookup(key, generation, cacheKey, hit, cachedBytes, totalBytes)
        }
    }

    fun onPrefetchQueued(
        upcomingIds: List<Pair<String, TrackMatcher.Target?>>,
        downloadedIds: Set<String> = emptySet(),
        currentTrackHoldingBandwidth: Boolean = false,
        onMeteredNetwork: Boolean = false,
    ) {
        runCatching {
            prefetch.planShadowQueue(
                upcoming = upcomingIds.map { (id, target) ->
                    PrefetchQueueItem(
                        identity = BitChordCandidateAdapter.identityOf(id, target),
                        preferredCandidate = null,
                        isDownloadedLocally = id in downloadedIds,
                    )
                },
                onMeteredNetwork = onMeteredNetwork,
                currentTrackHoldingBandwidth = currentTrackHoldingBandwidth,
                policyMode = losslessPolicy.currentConfig().mode,
            )
        }
    }

    fun onPrefetchMeasured(
        mediaId: String,
        queueSlot: Int,
        cacheKey: String,
        isFullTrack: Boolean,
        bytesFetched: Long,
        durationMs: Long,
        completed: Boolean,
        cancelled: Boolean = false,
    ) {
        runCatching {
            prefetch.recordPrefetchMeasurement(
                mediaId = mediaId,
                queueSlot = queueSlot,
                cacheKey = cacheKey,
                mode = if (isFullTrack) TelemetryPrefetchMode.FULL_TRACK else TelemetryPrefetchMode.HEAD_PREFIX,
                bytesFetched = bytesFetched,
                durationMs = durationMs,
                completed = completed,
                cancelled = cancelled,
            )
        }
    }

    fun onQualityUpgradeObserved(
        mediaId: String,
        fromSourceId: String?,
        toSourceId: String?,
        playbackPositionMs: Long,
        allowedByUpstream: Boolean,
        reason: String,
    ) {
        runCatching {
            val key = BitChordCandidateAdapter.identityOf(mediaId).canonicalKey
            val activeState = state.value
            val matchingGen = activeState.generation?.takeIf { activeState.trackKey == key }
            if (matchingGen != null) {
                coordinator.canApplyQualityUpgrade(
                    generation = matchingGen,
                    playbackPositionMs = playbackPositionMs,
                    fromSourceId = fromSourceId,
                    toSourceId = toSourceId,
                    upstreamAllowed = allowedByUpstream,
                    overrideReason = reason,
                )
            } else {
                BitChordTelemetryBridge.telemetry.recordSourceSwitchAttempted(
                    trackKey = key,
                    generationId = null,
                    fromSourceId = fromSourceId,
                    toSourceId = toSourceId,
                    playbackPositionMs = playbackPositionMs,
                    allowed = allowedByUpstream,
                    reason = reason,
                )
            }
        }
    }

    fun onPlaybackFailure(mediaId: String?, sourceId: String?, error: Throwable) {
        runCatching {
            val activeState = state.value
            val key = mediaId?.let { BitChordCandidateAdapter.identityOf(it).canonicalKey } ?: activeState.trackKey ?: "unknown"
            val generation = activeState.generation?.takeIf { activeState.trackKey == key }?.value
            BitChordTelemetryBridge.telemetry.recordPlaybackFailure(
                trackKey = key,
                generationId = generation,
                sourceId = sourceId,
                category = TelemetryRedactor.classifyFailure(error),
                detail = error.message.orEmpty(),
            )
        }
    }

    fun requestSkipLoadingToOpus(): Boolean = runCatching { coordinator.requestSkipLoadingToOpus() }.getOrDefault(false)

    fun resetForTest() {
        runCatching {
            coordinator.reset()
            prefetch.resetForTest()
            BitChordTelemetryBridge.resetForTest()
            losslessPolicy.setModeForSession(LosslessPolicyMode.PRIORITIZE_LOSSLESS)
            synchronized(trackMetaLock) {
                lastTrackKey = null
                lastCodec = null
            }
            firstAudioRenderedForGen.set(-1L)
        }
    }
}
