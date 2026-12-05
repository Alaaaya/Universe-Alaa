# Channel logos in all 6 themes

Change: every channel now shows its own logo (`MediaEntry.icon`) in all 6 remaining themes
(Royal Blue, Sunset Prayer, Harak, Atlas, Graphite, Aurora).

How:
- Unified binder `bindChannelLogo` in `ProviderUi.kt` binds each channel badge to its own
  `icon` URL (test tag `ChannelLogo.KEY_URL`), with the generic TV drawable as placeholder.
- Browse tiles (generic 5 themes): 44x44 badge tagged `channel-logo-<id>`.
- Fullscreen channel drawer (generic): 48x48 badge tagged `channel-overlay-logo-<index>` via
  `ChannelOverlay.bindLogo`.
- Atlas: keeps its own drawer/browser badges, unified through the same binder
  (`bindAtlasChannelLogo` delegates).

Performance:
- Glide lazy load with cache, placeholder on missing/failed image, no sync network on main
  thread, no full rebuild. Channel-zap speed optimizations untouched.

Proof (JVM/Robolectric only):
- New `ChannelLogoAllThemesTest` (3 tests): all 6 themes show distinct logo URLs per channel
  (`channel-logo-<id>` / `atlas-channel-logo-<id>` / `channel-overlay-logo-<index>` /
  `atlas-drawer-logo-<index>`), fallback keeps the channel name when `icon` is blank.
- Test screenshots (`build/test-artifacts/channel-logos/*.png`) are Robolectric captures.
  Under Robolectric, Glide does not fetch network and the view-draw capture is black
  (verified: 1-3 unique colors, pure black) — they do NOT visually show logos. Logo binding
  is proven by the tag/URL assertions above, not by those PNGs.
- No physical TV/remote, no real provider first-frame measurement.
