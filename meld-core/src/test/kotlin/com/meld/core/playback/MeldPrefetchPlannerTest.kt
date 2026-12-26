package com.meld.core.playback

import com.meld.core.identity.*
import org.junit.Assert.*
import org.junit.Test

class MeldPrefetchPlannerTest {
    private val track = YouTubeTrackRef("id", "Track")
    private val flac = PlaybackCandidate(track, "addon", CandidateSourceKind.DIRECT_ADDON, qualityTier = QualityTier.LOSSLESS, codec = "flac")
    private val opus = PlaybackCandidate(track, "youtube", CandidateSourceKind.YOUTUBE, qualityTier = QualityTier.MEDIUM_LOSSY, codec = "opus")

    @Test fun asymmetricTwoTrackPlanUsesFullThenPrefix() {
        val other = YouTubeTrackRef("id2", "Track 2")
        val third = YouTubeTrackRef("id3", "Track 3")
        val a = flac.copy(identity = other)
        val b = opus.copy(identity = third)
        val plan = MeldPrefetchPlanner().plan(listOf(PrefetchQueueItem(other, a), PrefetchQueueItem(third, b)))
        assertEquals(PrefetchDepth.FULL_TRACK, plan[0].depth)
        assertEquals(PrefetchDepth.HEAD_PREFIX, plan[1].depth)
        assertNull(plan[0].targetBytes)
        assertEquals(1L * 1024 * 1024, plan[1].targetBytes ?: 0L)
        val flacThirdPlan = MeldPrefetchPlanner().plan(listOf(PrefetchQueueItem(other, a), PrefetchQueueItem(third, flac.copy(identity = third))))
        assertEquals(4L * 1024 * 1024, flacThirdPlan[1].targetBytes ?: 0L)
    }

    @Test fun meteredOrHeldBandwidthDegradesDownloads() {
        val item = PrefetchQueueItem(track, flac)
        assertEquals(PrefetchDepth.HEAD_PREFIX, MeldPrefetchPlanner().plan(listOf(item), onMeteredNetwork = true).single().depth)
        assertEquals(PrefetchDepth.HEAD_PREFIX, MeldPrefetchPlanner().plan(listOf(item), currentTrackHoldingBandwidth = true).single().depth)
        val nextTrack = YouTubeTrackRef("id-next", "Track Next")
        val third = PrefetchQueueItem(nextTrack, flac.copy(identity = nextTrack))
        assertEquals(PrefetchDepth.URL_ONLY, MeldPrefetchPlanner().plan(listOf(item, third), onMeteredNetwork = true)[1].depth)
        // Duplicate track entries in the upcoming queue are deduplicated.
        assertEquals(1, MeldPrefetchPlanner().plan(listOf(item, item)).size)
    }

    @Test fun staleYoutubeDoesNotSatisfyLossless() {
        val staleKey = opus.cacheKey()
        val plan = MeldPrefetchPlanner().plan(
            listOf(PrefetchQueueItem(track, flac)),
            mapOf(staleKey to CachedEntryState(isComplete = true, isStaleYouTubeOpus = true)),
        )
        assertTrue(plan.single().bypassStaleYouTubeCache)
        assertEquals(PrefetchDepth.FULL_TRACK, plan.single().depth)
    }

    @Test fun addonSpotifyAndDownloadedRules() {
        val spotify = SpotifyTrackRef("sp", "Spotify")
        val addon = ProviderTrackRef("addon", "p", "Addon")
        val fourth = YouTubeTrackRef("yt4", "Fourth")
        val local = PrefetchQueueItem(track, flac, isDownloadedLocally = true)
        val plan = MeldPrefetchPlanner().plan(
            listOf(
                local,
                PrefetchQueueItem(spotify, flac.copy(identity = spotify)),
                PrefetchQueueItem(addon, flac.copy(identity = addon)),
                PrefetchQueueItem(fourth, opus.copy(identity = fourth)),
            ),
        )
        assertEquals(3, plan.size)
        assertEquals(spotify.canonicalKey, plan[0].identity.canonicalKey)
        assertEquals(1, plan[0].queueSlot)
        assertEquals(PrefetchDepth.FULL_TRACK, plan[0].depth)
        assertEquals(100, plan[0].priority)

        assertEquals(addon.canonicalKey, plan[1].identity.canonicalKey)
        assertEquals(2, plan[1].queueSlot)
        assertEquals(PrefetchDepth.HEAD_PREFIX, plan[1].depth)
        assertEquals(50, plan[1].priority)

        assertEquals(fourth.canonicalKey, plan[2].identity.canonicalKey)
        assertEquals(3, plan[2].queueSlot)
        assertEquals(PrefetchDepth.URL_ONLY, plan[2].depth)
    }

    @Test fun pinnedYouTubeOriginalNeverSubstitutesLosslessAndSlotPromotionDiffsCleanly() {
        val planner = MeldPrefetchPlanner()
        val pinnedPlan = planner.plan(
            listOf(PrefetchQueueItem(track, flac, isPinnedToYouTubeOriginal = true)),
            mapOf(opus.cacheKey() to CachedEntryState(isComplete = true, isStaleYouTubeOpus = true)),
        )
        assertFalse(pinnedPlan.single().bypassStaleYouTubeCache)
        assertEquals(PrefetchDepth.URL_ONLY, pinnedPlan.single().depth)

        val t1 = YouTubeTrackRef("t1", "One")
        val t2 = YouTubeTrackRef("t2", "Two")
        val prev = planner.plan(listOf(PrefetchQueueItem(t1, flac.copy(identity = t1)), PrefetchQueueItem(t2, opus.copy(identity = t2))))
        val next = planner.plan(listOf(PrefetchQueueItem(t2, opus.copy(identity = t2))))
        val diff = planner.diff(prev, next)
        assertEquals(listOf(t1.canonicalKey), diff.toCancel.map { it.identity.canonicalKey })
        assertEquals(listOf(t2.canonicalKey), diff.toStart.map { it.identity.canonicalKey })
    }

    @Test fun exactCacheCanSuppressWorkAndDiffCancelsMutation() {
        val first = PrefetchQueueItem(track, flac)
        val planner = MeldPrefetchPlanner()
        val full = planner.plan(listOf(first))
        val complete = planner.plan(listOf(first), mapOf(flac.cacheKey() to CachedEntryState(true)))
        assertEquals(PrefetchDepth.NONE, complete.single().depth)
        val replacement = planner.plan(listOf(PrefetchQueueItem(YouTubeTrackRef("new", "new"), flac.copy(identity = YouTubeTrackRef("new", "new")))))
        val diff = planner.diff(full, replacement)
        assertEquals(1, diff.toCancel.size)
        assertEquals(1, diff.toStart.size)
    }
}
