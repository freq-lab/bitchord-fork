package com.meld.core.playback

import com.meld.core.identity.*
import com.meld.core.telemetry.*
import org.junit.Assert.*
import org.junit.Test

class MeldLosslessPolicyTest {
    private val track = YouTubeTrackRef("x", "x")
    private fun waiting(start: Long = 100L, prewarmed: Boolean = false) =
        TrackLoadState.WaitingForLossless(LoadGeneration(1), track.canonicalKey, start, prewarmed)

    @Test fun defaultPrioritizesLossless() {
        val p = MeldLosslessPolicy()
        assertEquals(LosslessPolicyMode.PRIORITIZE_LOSSLESS, p.currentConfig().mode)
        assertTrue(p.shouldWaitForLosslessOnStart(false))
        assertFalse(p.shouldWaitForLosslessOnStart(true))
    }

    @Test fun instantLoadDoesNotWaitOrUpgrade() {
        val p = MeldLosslessPolicy { MeldLosslessPolicyConfig(mode = LosslessPolicyMode.INSTANT_LOAD) }
        assertFalse(p.shouldWaitForLosslessOnStart(false))
        assertFalse(p.shouldAllowQualityUpgrade(waiting(), false))
    }

    @Test fun delaysAreAppliedExactly() {
        val p = MeldLosslessPolicy()
        assertFalse(p.shouldPrewarmOpusUrl(waiting(), 599L))
        assertTrue(p.shouldPrewarmOpusUrl(waiting(), 600L))
        assertFalse(p.shouldShowSkipLoadingPill(waiting(), 899L))
        assertTrue(p.shouldShowSkipLoadingPill(waiting(), 900L))
    }

    @Test fun midTrackUpgradeIsDisabledByDefault() {
        val p = MeldLosslessPolicy()
        assertTrue(p.shouldAllowQualityUpgrade(waiting(), false))
        assertFalse(p.shouldAllowQualityUpgrade(waiting(), true))
        assertFalse(p.shouldAllowQualityUpgrade(TrackLoadState.SkipRequested(LoadGeneration(1), "x", 1, false), false))
    }

    @Test fun queuePrefetchNeverBlocked() {
        assertFalse(MeldLosslessPolicy().shouldBlockQueuePrefetchForCurrentTrack())
    }
}
