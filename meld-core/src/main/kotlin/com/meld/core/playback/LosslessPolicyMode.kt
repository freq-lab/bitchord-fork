package com.meld.core.playback

enum class LosslessPolicyMode { PRIORITIZE_LOSSLESS, INSTANT_LOAD }

data class MeldLosslessPolicyConfig(
    val mode: LosslessPolicyMode = LosslessPolicyMode.PRIORITIZE_LOSSLESS,
    val startupLosslessBudgetMs: Long = 15_000L,
    val opusPrewarmDelayMs: Long = 500L,
    val skipPillShowDelayMs: Long = 800L,
    val allowMidTrackQualityUpgrade: Boolean = false,
)
