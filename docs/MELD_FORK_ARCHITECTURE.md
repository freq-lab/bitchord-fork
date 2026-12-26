# Meld × BitChord Fork Architecture (`bitchord-fork`)

This fork builds on [`kushagrasinghx/BitChord`](https://github.com/kushagrasinghx/BitChord) (Android-first) to preserve BitChord's Apple Music UI, bit-perfect audio/DSP/Automix pipeline, and multi-provider lossless ecosystem while layering Meld's playback caching architecture, unified Spotify integration, Spotify Home/recommendations, and Google Drive fallback cleanly on top.

## Fork Hygiene & Rebase Boundary

BitChord's `PlaybackService.kt` (~12.8k lines) and `AudioCache.kt` (~2.5k lines) change frequently upstream. All fork logic MUST obey these rules:

1. **Pure Kotlin logic lives in `:meld-core`** (`meld-core/src/main/kotlin/com/meld/core/**`) with zero Android, Compose, or `PlaybackService` dependencies.
2. **BitChord-facing Android adapters live in `com.music.bitchord.meld.*`** (`app/src/main/java/com/music/bitchord/meld/**`).
3. **Edits inside upstream BitChord monoliths are strictly 1–4 line delegation hooks** tagged with `// meld-hook: ...` so upstream rebases stay mechanical and low-conflict.

### Thin-Hook Seam Map

| Upstream BitChord File | Fork Seam |
| --- | --- |
| `PlaybackService.kt` | `BitChordTrackLoadBridge` (transitions, state/rebuffer, first audio, resolve timing, quality upgrade observation, playback errors, warm restart reset) |
| `AudioCache.kt` | `BitChordTrackLoadBridge` / `BitChordPrefetchAdapter` (queue shadow planning, delta read-ahead measurement, exception-safe cache lookup metrics) |
| `DirectSourceGate.kt` | Untouched in Phase 0/1; wired to `BitChordLosslessPolicyAdapter` in Phase 2 |
| `QualityUpgrade.kt` | Untouched in Phase 0/1; wired to `MeldTrackLoadCoordinator` generation lock in Phase 2 |
| `SourceResolver.kt` | `BitChordTrackLoadBridge` / `BitChordCandidateAdapter` (per-provider candidate timing) |
| `TrackLog.kt` | Read-only `currentTrackId()` accessor for coroutine-bound provider attribution |

## Delivery Phases & Acceptance Gates

- **Phase 0 (Telemetry):** Passive, redacted structured playback telemetry (`PlaybackTelemetry`, `TelemetryRedactor`, `InMemoryTelemetrySink`, `TrackLog` bridge) capturing resolve/provider timings, lossless vs. Opus ready times, cache hits/misses, TTFB, prefetch bytes/durations, `Skip Loading` taps, source-switch attempts, inter-track gaps, rebuffers, and failures — never logging signed URLs, cookies, or credentials.
- **Phase 1 (Seams & Dual Identity):** `:meld-core` module, canonical `TrackIdentity` (`SpotifyTrackRef`, `YouTubeTrackRef`, `ProviderTrackRef`, `DriveFallbackRef`), `PlaybackCandidate`, composite `CandidateCacheKey`, monotonic `LoadGeneration` state machine (`MeldTrackLoadCoordinator`), `MeldLosslessPolicy`, asymmetric 2-track `MeldPrefetchPlanner`, and passive BitChord adapters. **Gate:** Existing BitChord playback behavior is unchanged and all upstream + fork tests pass.
- **Phase 2 (Track #1 Policy + Live Pill):** Activate `Prioritize Lossless` default, `Instant Load` toggle, parallel Opus URL pre-warm, and the transient frosted **"Skip Loading · Play Opus"** pill in `NowPlayingScreen.kt`'s `BestPartPill` slot. **Gate:** Tapping the pill cancels lossless wait and permanently locks out mid-song `QualityUpgrade` swaps for that `LoadGeneration`.
- **Phase 3 (Asymmetric 2-Track Prefetch):** Activate `MeldPrefetchPlanner` over BitChord's `AudioCache` + `SmartTrackBuffer` (Track #2 full lossless priority, Track #3 URL + head prefix, codec-aware budgets, stale YouTube Opus bypass). **Gate:** Gapless matrix verified across FLAC→FLAC, Opus→Opus, mixed codec, crossfade off, and Automix on.
- **Phase 4 (Unified Meld Spotify Engine & Home):** Port Meld's TOTP auth, remote `SpotifyHashRegistry`, `SpotifyApi`, durable SQLite library snapshot, unified BitChord `LibraryScreen`, and Spotify `HomeLayout` shelves (`YouTube` / `Blended` / `Spotify Only`).
- **Phase 5 (Google Drive Fallback Only):** Port Drive indexing and authenticated playback strictly behind `DriveFallbackResolver` (`drive-fallback:<fileId>`), outside `SourceRegistry`, activating only for `spotify:local:` or normal source failure.
