package com.meld.core.playback

import com.meld.core.identity.PlaybackCandidate
import com.meld.core.identity.TrackIdentity
import com.meld.core.telemetry.FailureCategory
import com.meld.core.telemetry.PlaybackTelemetryRecorder
import com.meld.core.telemetry.ResolveOutcome
import com.meld.core.telemetry.TelemetryClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MeldTrackLoadCoordinator(
    private val policy: MeldLosslessPolicy,
    private val telemetry: PlaybackTelemetryRecorder = PlaybackTelemetryRecorder.NO_OP,
    private val clock: TelemetryClock = TelemetryClock.SYSTEM,
) {
    private val lock = Any()
    private val generations = LoadGenerationCounter()
    private val _state = MutableStateFlow<TrackLoadState>(TrackLoadState.Idle)
    private val losslessCancelHandlers = mutableListOf<() -> Unit>()
    private var instantLoadPending: LoadGeneration? = null
    private var loadStartedAtMs: Long = 0L

    val state: StateFlow<TrackLoadState> = _state.asStateFlow()
    val stateFlow: StateFlow<TrackLoadState> = state

    fun beginTrackLoad(
        identity: TrackIdentity,
        cachedLossless: PlaybackCandidate? = null,
        cachedOpus: PlaybackCandidate? = null,
    ): LoadGeneration {
        val config = policy.currentConfig()
        val waitForLossless = policy.shouldWaitForLosslessOnStart(alreadyCachedLossless = cachedLossless != null)
        val nowMs = clock.elapsedMs()
        val telemetryActions = mutableListOf<() -> Unit>()
        var previousCancels: List<() -> Unit> = emptyList()

        val generation = synchronized(lock) {
            previousCancels = takeCancelHandlersLocked()
            instantLoadPending = null
            val gen = generations.next()
            val key = identity.canonicalKey
            loadStartedAtMs = nowMs
            telemetryActions += { telemetry.recordResolveStarted(key, gen.value, config.mode.name) }
            when {
                cachedLossless != null -> {
                    telemetryActions += {
                        telemetry.recordCacheLookup(key, gen.value, cachedLossless.cacheKey().toStorageKey(), true)
                        telemetry.recordResolveCompleted(
                            trackKey = key,
                            generationId = gen.value,
                            chosenSourceId = cachedLossless.sourceId,
                            chosenSourceKind = cachedLossless.sourceKind,
                            qualityTier = cachedLossless.qualityTier,
                            codec = cachedLossless.normalizedCodec(),
                            totalDurationMs = 0L,
                            losslessReadyMs = 0L,
                            outcome = ResolveOutcome.CACHED_HIT,
                        )
                    }
                    _state.value = TrackLoadState.ReadyLossless(gen, key, cachedLossless)
                }
                waitForLossless -> {
                    _state.value = TrackLoadState.WaitingForLossless(
                        generation = gen,
                        trackKey = key,
                        startedAtMs = nowMs,
                        opusPrewarmed = cachedOpus != null,
                    )
                }
                cachedOpus != null -> {
                    _state.value = TrackLoadState.PlayingOpus(gen, key, cachedOpus, forcedOpus = false)
                    telemetryActions += {
                        telemetry.recordCacheLookup(key, gen.value, cachedOpus.cacheKey().toStorageKey(), true)
                        telemetry.recordResolveCompleted(
                            trackKey = key,
                            generationId = gen.value,
                            chosenSourceId = cachedOpus.sourceId,
                            chosenSourceKind = cachedOpus.sourceKind,
                            qualityTier = cachedOpus.qualityTier,
                            codec = cachedOpus.normalizedCodec(),
                            totalDurationMs = 0L,
                            opusReadyMs = 0L,
                            outcome = ResolveOutcome.OPUS_INSTANT_LOAD,
                        )
                    }
                }
                else -> {
                    instantLoadPending = gen
                    _state.value = TrackLoadState.LosslessFailed(
                        gen,
                        key,
                        FailureCategory.CANCELLED,
                        "instant load awaiting opus",
                    )
                }
            }
            gen
        }
        invokeCancelsSafely(previousCancels)
        telemetryActions.forEach { it() }
        return generation
    }

    fun registerLosslessCancelHandler(generation: LoadGeneration, onCancel: () -> Unit): Boolean {
        val registered = synchronized(lock) {
            val current = _state.value
            if (current.generation != generation || current !is TrackLoadState.WaitingForLossless) {
                false
            } else {
                losslessCancelHandlers += onCancel
                true
            }
        }
        if (!registered) invokeCancelsSafely(listOf(onCancel))
        return registered
    }

    fun markOpusPrewarmed(generation: LoadGeneration): Boolean = synchronized(lock) {
        val current = _state.value
        if (current !is TrackLoadState.WaitingForLossless || current.generation != generation) return@synchronized false
        _state.value = current.copy(opusPrewarmed = true)
        true
    }

    fun requestSkipLoadingToOpus(generation: LoadGeneration? = null): Boolean {
        var handlers: List<() -> Unit> = emptyList()
        var telemetryAction: (() -> Unit)? = null
        val skipped = synchronized(lock) {
            val current = _state.value
            if (current !is TrackLoadState.WaitingForLossless || (generation != null && current.generation != generation)) {
                return@synchronized false
            }
            val waitedMs = (clock.elapsedMs() - current.startedAtMs).coerceAtLeast(0L)
            handlers = takeCancelHandlersLocked()
            _state.value = TrackLoadState.SkipRequested(current.generation, current.trackKey, waitedMs, current.opusPrewarmed)
            telemetryAction = {
                telemetry.recordSkipLoadingTapped(current.trackKey, current.generation.value, waitedMs, current.opusPrewarmed)
            }
            true
        }
        invokeCancelsSafely(handlers)
        telemetryAction?.invoke()
        return skipped
    }

    fun onLosslessResolved(generation: LoadGeneration, candidate: PlaybackCandidate): Boolean {
        var telemetryAction: (() -> Unit)? = null
        val resolved = synchronized(lock) {
            val current = _state.value
            if (current !is TrackLoadState.WaitingForLossless || current.generation != generation) return@synchronized false
            val readyMs = (clock.elapsedMs() - current.startedAtMs).coerceAtLeast(0L)
            losslessCancelHandlers.clear()
            _state.value = TrackLoadState.ReadyLossless(generation, current.trackKey, candidate)
            telemetryAction = {
                telemetry.recordResolveCompleted(
                    trackKey = current.trackKey,
                    generationId = generation.value,
                    chosenSourceId = candidate.sourceId,
                    chosenSourceKind = candidate.sourceKind,
                    qualityTier = candidate.qualityTier,
                    codec = candidate.normalizedCodec(),
                    totalDurationMs = readyMs,
                    losslessReadyMs = readyMs,
                    outcome = ResolveOutcome.LOSSLESS_SELECTED,
                )
            }
            true
        }
        telemetryAction?.invoke()
        return resolved
    }

    fun onLosslessFailed(generation: LoadGeneration, category: FailureCategory, detail: String): Boolean {
        var handlers: List<() -> Unit> = emptyList()
        var telemetryAction: (() -> Unit)? = null
        val failed = synchronized(lock) {
            val current = _state.value
            val canFail = current.generation == generation &&
                (current is TrackLoadState.WaitingForLossless || current is TrackLoadState.ReadyLossless)
            if (!canFail) return@synchronized false
            val trackKey = current.trackKey ?: return@synchronized false
            handlers = takeCancelHandlersLocked()
            _state.value = TrackLoadState.LosslessFailed(generation, trackKey, category, detail)
            telemetryAction = {
                telemetry.recordPlaybackFailure(trackKey, generation.value, null, category, detail)
            }
            true
        }
        invokeCancelsSafely(handlers)
        telemetryAction?.invoke()
        return failed
    }

    /**
     * Marks lossless unavailable for [generation] (e.g., normal YouTube fallback or no lossless
     * catalogue match) without inflating [TelemetryEvent.PlaybackFailure] error counts.
     */
    fun onLosslessUnavailable(generation: LoadGeneration, reason: String = "no_lossless_candidate"): Boolean {
        var handlers: List<() -> Unit> = emptyList()
        val transitioned = synchronized(lock) {
            val current = _state.value
            if (current.generation != generation || current !is TrackLoadState.WaitingForLossless) {
                return@synchronized false
            }
            handlers = takeCancelHandlersLocked()
            _state.value = TrackLoadState.LosslessFailed(generation, current.trackKey, FailureCategory.NOT_FOUND, reason)
            true
        }
        invokeCancelsSafely(handlers)
        return transitioned
    }

    fun onLosslessStarted(generation: LoadGeneration, candidate: PlaybackCandidate): Boolean {
        var telemetryAction: (() -> Unit)? = null
        val started = synchronized(lock) {
            val current = _state.value
            if (current.generation != generation || (current !is TrackLoadState.ReadyLossless && current !is TrackLoadState.WaitingForLossless)) {
                return@synchronized false
            }
            val key = current.trackKey ?: candidate.identity.canonicalKey
            if (current is TrackLoadState.WaitingForLossless) {
                val readyMs = (clock.elapsedMs() - current.startedAtMs).coerceAtLeast(0L)
                telemetryAction = {
                    telemetry.recordResolveCompleted(
                        trackKey = key,
                        generationId = generation.value,
                        chosenSourceId = candidate.sourceId,
                        chosenSourceKind = candidate.sourceKind,
                        qualityTier = candidate.qualityTier,
                        codec = candidate.normalizedCodec(),
                        totalDurationMs = readyMs,
                        losslessReadyMs = readyMs,
                        outcome = ResolveOutcome.LOSSLESS_SELECTED,
                    )
                }
            }
            losslessCancelHandlers.clear()
            _state.value = TrackLoadState.PlayingLossless(generation, key, candidate)
            true
        }
        telemetryAction?.invoke()
        return started
    }

    fun onOpusStarted(generation: LoadGeneration, candidate: PlaybackCandidate): Boolean {
        var telemetryAction: (() -> Unit)? = null
        val started = synchronized(lock) {
            val current = _state.value
            if (current.generation != generation) return@synchronized false
            val outcome = when {
                current is TrackLoadState.SkipRequested -> ResolveOutcome.OPUS_FORCED_SKIP
                current is TrackLoadState.LosslessFailed && instantLoadPending != generation -> ResolveOutcome.OPUS_FALLBACK
                instantLoadPending == generation -> ResolveOutcome.OPUS_INSTANT_LOAD
                else -> return@synchronized false
            }
            val elapsedMs = (clock.elapsedMs() - loadStartedAtMs).coerceAtLeast(0L)
            val key = current.trackKey ?: candidate.identity.canonicalKey
            instantLoadPending = null
            _state.value = TrackLoadState.PlayingOpus(
                generation,
                key,
                candidate,
                forcedOpus = current is TrackLoadState.SkipRequested,
                upgradeLocked = true,
            )
            telemetryAction = {
                telemetry.recordResolveCompleted(
                    trackKey = key,
                    generationId = generation.value,
                    chosenSourceId = candidate.sourceId,
                    chosenSourceKind = candidate.sourceKind,
                    qualityTier = candidate.qualityTier,
                    codec = candidate.normalizedCodec(),
                    totalDurationMs = elapsedMs,
                    opusReadyMs = elapsedMs,
                    outcome = outcome,
                )
            }
            true
        }
        telemetryAction?.invoke()
        return started
    }

    fun canApplyQualityUpgrade(
        generation: LoadGeneration,
        playbackPositionMs: Long,
        fromSourceId: String?,
        toSourceId: String?,
        upstreamAllowed: Boolean = true,
        overrideReason: String? = null,
    ): Boolean {
        val current = synchronized(lock) { _state.value }
        val isMatchingGen = current.generation == generation
        val alreadyPlaying = current is TrackLoadState.PlayingLossless ||
            current is TrackLoadState.PlayingOpus ||
            playbackPositionMs > 0L
        val policyAllowed = isMatchingGen && policy.shouldAllowQualityUpgrade(current, alreadyPlaying)
        val allowed = upstreamAllowed && policyAllowed
        val reason = when {
            !isMatchingGen -> "stale_generation"
            current.forcedOpus -> "forced_opus"
            current.upgradeLocked -> "upgrade_locked"
            !policyAllowed && alreadyPlaying -> "mid_track_upgrade_disabled"
            !policyAllowed -> "policy_denied"
            !upstreamAllowed -> overrideReason ?: "upstream_denied"
            else -> overrideReason ?: "allowed"
        }
        val attributedTrackKey = if (isMatchingGen) current.trackKey ?: "unknown" else "stale_generation:${generation.value}"
        telemetry.recordSourceSwitchAttempted(
            trackKey = attributedTrackKey,
            generationId = generation.value,
            fromSourceId = fromSourceId,
            toSourceId = toSourceId,
            playbackPositionMs = playbackPositionMs,
            allowed = allowed,
            reason = reason,
        )
        return allowed
    }

    fun reset() {
        val handlers = synchronized(lock) {
            val existing = takeCancelHandlersLocked()
            instantLoadPending = null
            _state.value = TrackLoadState.Idle
            existing
        }
        invokeCancelsSafely(handlers)
    }

    private fun takeCancelHandlersLocked(): List<() -> Unit> {
        if (losslessCancelHandlers.isEmpty()) return emptyList()
        val copy = losslessCancelHandlers.toList()
        losslessCancelHandlers.clear()
        return copy
    }

    private fun invokeCancelsSafely(handlers: List<() -> Unit>) {
        handlers.forEach { handler ->
            try {
                handler()
            } catch (_: Throwable) {
            }
        }
    }
}
