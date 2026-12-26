package com.meld.core.playback

import com.meld.core.identity.CandidateCacheKey
import com.meld.core.identity.CandidateSourceKind
import com.meld.core.identity.PlaybackCandidate
import com.meld.core.identity.TrackIdentity

enum class PrefetchDepth { FULL_TRACK, HEAD_PREFIX, URL_ONLY, NONE }

data class PrefetchBudget(
    val flacHeadPrefixBytes: Long = 4L * 1024 * 1024,
    val lossyHeadPrefixBytes: Long = 1L * 1024 * 1024,
    val maxConcurrentLosslessDownloads: Int = 1,
    val maxConcurrentLossyDownloads: Int = 2,
    val prefetchDelayMs: Long = 1_500L,
)

data class CachedEntryState(
    val isComplete: Boolean,
    val cachedBytes: Long = 0L,
    val isStaleYouTubeOpus: Boolean = false,
)

data class PrefetchQueueItem(
    val identity: TrackIdentity,
    val preferredCandidate: PlaybackCandidate?,
    val isDownloadedLocally: Boolean = false,
    val isPinnedToYouTubeOriginal: Boolean = false,
)

data class PrefetchDirective(
    val queueSlot: Int,
    val identity: TrackIdentity,
    val preferredCandidate: PlaybackCandidate?,
    val cacheKey: CandidateCacheKey?,
    val depth: PrefetchDepth,
    val targetBytes: Long?,
    val priority: Int,
    val bypassStaleYouTubeCache: Boolean,
    val concurrencyGroup: ConcurrencyGroup,
)

enum class ConcurrencyGroup { LOSSLESS, LOSSY, METADATA_ONLY }

data class PrefetchPlanDiff(
    val toCancel: List<PrefetchDirective>,
    val toStart: List<PrefetchDirective>,
    val unchanged: List<PrefetchDirective>,
)

class MeldPrefetchPlanner(private val budget: PrefetchBudget = PrefetchBudget()) {
    fun plan(
        upcoming: List<PrefetchQueueItem>,
        cachedStates: Map<CandidateCacheKey, CachedEntryState> = emptyMap(),
        onMeteredNetwork: Boolean = false,
        currentTrackHoldingBandwidth: Boolean = false,
        policyMode: LosslessPolicyMode = LosslessPolicyMode.PRIORITIZE_LOSSLESS,
    ): List<PrefetchDirective> {
        val eligible = upcoming
            .filterNot { it.isDownloadedLocally }
            .distinctBy { it.identity.canonicalKey }
            .take(3)

        return eligible.mapIndexed { index, item ->
            val slot = index + 1
            // A YouTube-pinned track never substitutes a lossless addon copy.
            val candidate = if (item.isPinnedToYouTubeOriginal && item.preferredCandidate?.sourceKind != CandidateSourceKind.YOUTUBE) {
                null
            } else {
                item.preferredCandidate
            }
            val key = candidate?.cacheKey()
            val lossless = candidate?.isLossless == true
            val group = when {
                candidate == null -> ConcurrencyGroup.METADATA_ONLY
                lossless -> ConcurrencyGroup.LOSSLESS
                else -> ConcurrencyGroup.LOSSY
            }
            val exact = key?.let(cachedStates::get)
            val staleYouTubeOpus = lossless && !item.isPinnedToYouTubeOriginal && cachedStates.any { (cachedKey, state) ->
                cachedKey.canonicalTrackKey == item.identity.canonicalKey && state.isStaleYouTubeOpus
            }
            val constrained = onMeteredNetwork || currentTrackHoldingBandwidth
            val target = if (lossless) budget.flacHeadPrefixBytes else budget.lossyHeadPrefixBytes
            val prefixAlreadySatisfied = exact != null && (exact.isComplete || exact.cachedBytes >= target)

            val depth = when {
                candidate == null -> PrefetchDepth.URL_ONLY
                slot == 1 -> when {
                    exact?.isComplete == true -> PrefetchDepth.NONE
                    constrained && prefixAlreadySatisfied -> PrefetchDepth.NONE
                    constrained -> PrefetchDepth.HEAD_PREFIX
                    policyMode == LosslessPolicyMode.INSTANT_LOAD && lossless -> PrefetchDepth.HEAD_PREFIX
                    else -> PrefetchDepth.FULL_TRACK
                }
                slot == 2 -> when {
                    prefixAlreadySatisfied -> PrefetchDepth.NONE
                    constrained -> PrefetchDepth.URL_ONLY
                    else -> PrefetchDepth.HEAD_PREFIX
                }
                else -> if (exact?.isComplete == true) PrefetchDepth.NONE else PrefetchDepth.URL_ONLY
            }
            val targetBytes = when (depth) {
                PrefetchDepth.HEAD_PREFIX -> target
                else -> null
            }
            PrefetchDirective(
                queueSlot = slot,
                identity = item.identity,
                preferredCandidate = candidate,
                cacheKey = key,
                depth = depth,
                targetBytes = targetBytes,
                priority = when (slot) {
                    1 -> 100
                    2 -> 50
                    else -> 10
                },
                bypassStaleYouTubeCache = staleYouTubeOpus,
                concurrencyGroup = group,
            )
        }
    }

    /**
     * Diffs active (non-[PrefetchDepth.NONE]) directives keyed by canonical track +
     * candidate cache key so promoting a track from slot 2 to slot 1 upgrades it
     * cleanly instead of treating the same track as an unrelated cancel+restart
     * when its work scope has not changed.
     */
    fun diff(previous: List<PrefetchDirective>, next: List<PrefetchDirective>): PrefetchPlanDiff {
        val activePrev = previous.filter { it.depth != PrefetchDepth.NONE }.associateBy(::workKey)
        val activeNext = next.filter { it.depth != PrefetchDepth.NONE }.associateBy(::workKey)
        val unchanged = mutableListOf<PrefetchDirective>()
        val toStart = mutableListOf<PrefetchDirective>()
        val toCancel = mutableListOf<PrefetchDirective>()

        for ((key, nextDir) in activeNext) {
            val prevDir = activePrev[key]
            if (prevDir != null && sameWorkScope(prevDir, nextDir)) {
                unchanged += nextDir
            } else {
                toStart += nextDir
            }
        }
        for ((key, prevDir) in activePrev) {
            val nextDir = activeNext[key]
            if (nextDir == null) {
                toCancel += prevDir
            }
        }
        return PrefetchPlanDiff(toCancel = toCancel, toStart = toStart, unchanged = unchanged)
    }

    private fun workKey(directive: PrefetchDirective): String =
        "${directive.identity.canonicalKey}|${directive.cacheKey?.toStorageKey() ?: "metadata"}"

    private fun sameWorkScope(a: PrefetchDirective, b: PrefetchDirective): Boolean =
        a.depth == b.depth &&
            a.targetBytes == b.targetBytes &&
            a.bypassStaleYouTubeCache == b.bypassStaleYouTubeCache
}
