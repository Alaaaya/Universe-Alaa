# Universe — Channel startup speed (zap) optimization

Branch: `mirsa/instant-catalogue28` — base `a1f62bd`; the 14 styles added in `7ee32de` were removed completely, leaving only the 6 pre-existing styles plus this channel-zap speed optimization.

## What was slow

On every live channel switch (DPAD up/down, hidden zap, drawer pick, digit zap) the old path:

1. `ProviderUi.zap()` → `playChecked()` → `PlaybackSession.play()`
   - `checkpoint()` built a `PlaybackProgressStore` on **every** call — SHA-256 hash + SharedPreferences
     construction, even for live channels that have no resume point
     (`PlaybackProgressStore.save()` then early-returns for live anyway).
   - track-override clearing (`clearOverridesOfType` audio+text) ran for every live zap.
2. If fullscreen was open, `zap()` called `fullscreen()` — a **full rebuild**:
   `reset()` destroyed the whole `Stage` (including the `PlayerView`), then created a new
   `PlayerView`, ~30 new control views, a new status `TextView`, Glide artwork and `initialFocus()`.
   Re-attaching a new `PlayerView` to the same `ExoPlayer` re-creates the video surface,
   causing decoder re-init / black flash / rebuffer on every zap.
3. `ChannelOverlay` slid its window by **one row** at the edge, so
   holding DPAD rebuilt the whole drawer (views + Glide logos) on every step.
4. `FullscreenControls.update()` ran every 500 ms even while concealed:
   `findViewWithTag` + string building for nothing.
5. Network failure detection was slow for zapping: connect 15 s / read 20 s.

## What changed

- `PlaybackSession`: `checkpoint()` returns immediately for live; track-override clearing
  skipped for live; connect 10 s / read 15 s.
- `ProviderUi`: new `refreshFullscreen()` — zap / episode skip / drawer pick / auto-next
  now reuse the existing `PlayerView` surface and `FullscreenControls`; only the header
  title/subtitle, favorite state and artwork are rebound via `showChannel()`.
  Full `fullscreen()` rebuild only happens when there is no reusable controls instance
  or the media kind changes. Favorite toggling and artwork read the *current* entry,
  so zapping no longer leaves them bound to the previous channel.
- `FullscreenControls`: `showChannel()` retitles existing labels (generic, Atlas and Harak,
  all tagged) and rebinds artwork — no view rebuild. `update()` exits immediately while
  `INVISIBLE`.
- `ChannelOverlay`: page-aligned window (`windowStart` jumps whole pages), so stepping
  inside a page never re-renders.

## Measured (JVM/Robolectric only — honest limits)

Median of 5, Robolectric (`FullscreenControlsTest.zapFastPathBeatsFullRebuild`):

| path | median |
|---|---|
| old: full `fullscreen()` rebuild (incl. layout) | ≈ 100 ms |
| new: `showChannel()` fast switch | < 1 ms |

View-tree invariants asserted: zap reuses the **same** `FullscreenControls` and the
**same** `PlayerView` instance, title updates, hidden zap keeps controls `INVISIBLE`.

Full unit suite after removing the 14 cine styles: 204 tests, 0 failures, 5 skipped (`./gradlew :app:testDebugUnitTest :app:assembleDebug`).

## Limits

- No physical TV / remote, no real provider, no Android device in this environment
  (no adb/emulator on the build machine): **first-frame and real channel-switch times
  on a device are still unmeasured**. ExoPlayer's own network + decoder time to first
  frame depends on the provider CDN and the TV hardware — only the client-side rebuild
  cost above was removed.
- Behaviour change for slow networks: connect/read timeouts are now 10 s / 15 s. Inactivity
  timeouts only; a reachable stream that delivers bytes is unaffected.
- The 14 cine styles added in `7ee32de` are removed completely; the 6 pre-existing styles are kept untouched.
