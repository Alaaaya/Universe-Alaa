# Universe-Alaa — THEMES-FIX changelog

Branch: **universe/themes-fix** (from unified 1.0.2, base commit `2a9ecc2`).
No push / merge / publish. 6 step commits (one per step) + 3 test-only commits after Step 6 (d2247ab, 7c4af21, 5d3c789).

## Commits

### Step 1 — 2a885aa — crash + invisible text
- `PrayerBackdrop`: `prayer_scenery.jpg` moved to `drawable-nodpi`; decoded once in a
  `companion object` at 960x540 `RGB_565`, off the main thread; saturation/contrast/gradient
  baked once; preallocated `Paint`, no allocations in `onDraw`.
- `GlassContour`/`NeonRim`: rendered sizes cached as bitmaps; `setShadowLayer` replaced by
  a pre-rendered glow.
- Colour literals without alpha prefixed `0xFF` (Siderail `0xc9c4d6`, `0xa9a3b8`,
  `0x7dffab`, `0x3B2A6B`, `0x4B3A8B`; Cinematic `0xe8e2ff`). Repo grepped for other
  6-digit `0x` colours.
- `Stage` background bitmap cache moved to a `companion object` keyed by theme+waves,
  `RGB_565`.
- Removed `screen.provider.start()` on first Back at home (`HomeActivity.kt`).

### Step 2 — 6ccccd6 — LTR layout and focus links
- Deleted `s.mirrorAtlasScene()` from the 4 browse styles (Cinematic, Poster wall, Tiles,
  Gold). Poster wall grid `x=520+col*288`, rail on the left at `x=96`, natural L/R links.
- Atlas authored in LTR coordinates; `mirrorAtlasScene()` and its call sites deleted;
  focus links set against real positions; Settings `Gravity.RIGHT` loop removed.
- Series styles: Tiles/Gold grids `x=96+col*348` (column 0 left); progress bar fills from
  left; pill buttons left-to-right; Cinematic buttons LTR (autoplay -> restart -> resume);
  Siderail rail on the left with `eps.nextFocusRight = selected season`.
- Pill bar: logo 454, info 556-1000, divider 1010, actions `1030+i*90` in order Channels,
  Fav, Quality, Subs, Gear; links `i-1`/`i+1`; meta `TEXT_DIRECTION_FIRST_STRONG`,
  gravity LEFT.
- All `TextView`s (`UniverseScreen.text`, `ProviderUi.text`, `PremiumDialogs.walk`):
  gravity LEFT|CENTER_VERTICAL, `TEXT_ALIGNMENT_VIEW_START`; `TEXT_DIRECTION_RTL` removed.
- Dead `arabic=true` mirror branches and dead red/gold/blue theme branches removed.
- Test expectations updated: `AtlasSettingsRtlTest`, `AtlasThemeTest`, `PlayerBarPillTest`.

### Step 3 — 4517826 — navigation and focus restore
- Harak VOD player: rewind/pause/forward Up=Back, Down=progress; progress Up=pause,
  Down=re-laid bottom row; duplicate bottom-row buttons hidden; reapplied in `update()`.
- Atlas header Back<->Sort links set after layout.
- Categories past 10 in Cinematic/Tiles/Gold: Left/Right paging on first/last chip
  (discarded `coerceAtMost` fixed).
- Seasons: Siderail pages 3 seasons; Cinematic chips capped to fit with Left/Right paging;
  Gold/Tiles chips limited to free width.
- Back restores exact focus: `nextCardFocus=i` on movie/series click; `nextEpisodeFocus=i`
  on episode click; `back()` from player derives card index/page from `playback.entry`;
  Live Back keeps `catOffset` and focuses the selected category row; left from
  cards/episodes goes to the SELECTED category/season, not the first.
- `vodStageSetup`: no more `"|prev:"` tag mutation; `previousFocus` restored by tag on redraw.
- Settings: after any action the acted-on row is refocused by tag (generic + Atlas);
  Atlas Settings reuses the existing `universe-back`, never a second one.
- Harak home: last focused tag (nav/tile/poster) restored instead of always Play;
  detail opened from home returns to home via `detailOrigin`.
- Harak default series page: first season Left reaches the sidebar.
- `homeIndex` mapped by action name (one order for all homes).
- Held D-pad: repeat throttle (`repeatCount>0 && repeatCount%3!=0` consumed); whole pages
  on repeat.
- Cinematic hero: buttons act on the current `heroEntry`; heart toggles add/remove and
  updates its label; `heroPlay` left -> `heroFav`; disabled restart not focusable.

### Step 4 — 6533c4a — overlaps and coverage
- Styled series pages (all 4): only `BackButton`, no theme header chrome; content from
  `x>=96, y>=130`.
- Browse header: one row, title at `x=96`, sort/search right-aligned ending 1824, nav on
  its own row `y=110` from `x>=130`. Fixed Atlas "رف المشاهدة" title hidden under sort.
- Harak home posters: heading y=700, posters y=760, h=300, image 180x270; 4deg rotation
  removed; hardcoded "HD" replaced by `VodBrowseStyles.badgeFor`, hidden when null.
- `harakSettings()` with `Harak.chrome` + `Harak.button`, Arabic labels.
- Harak detail Play: `Harak.button(primary=true)`.
- Clocks refresh each minute aligned to the minute boundary on all homes.
- Harak search pill focusable -> quick search.
- Atlas login dialog: `StateListDrawable` focus on fields/tabs/buttons; VOD player gets
  Atlas dock styling; default series footer no longer over row 10; procedural poster `GONE`
  when artwork loads.
- Prayer home: Arabic labels, device time zone (not Europe/Berlin), `AlaaMark` instead of
  "AP", card keeps its own colour on focus with white ring + label scrim, edges inside the
  96x54 safe frame; Settings shows which base theme is active under Prayer.
- Royal: fake weather/location block removed; expiry "Expires in N days" or hidden.
- `themeId` passed into `FullscreenControls` and `ChannelOverlay` (no more accent-colour
  sniffing); drawer uses theme-aware rows.
- Hardcoded "4K"/"عربي" pills: real data via `badgeFor` or removed.

### Step 5 — 7688139 — strings and Latin digits
- `local(en, ar)` for every label, toast, menu and accessibility text; Arabic themes
  (Harak, Atlas, Prayer) fully Arabic, English themes fully English. Covers toasts
  (catalogue unavailable, could not save order, playlist updated/updating, refresh failed,
  category unavailable), Playback speed/Off/Auto, sort/item/EPG menus, detail/player
  subtitles, remove-playlist confirm.
- Danger button via explicit `danger=true` / `dangerButton()`, not `text.contains("Remove")`.
- Quick search via `PremiumDialogs.builder` with focus selector.
- First-letter placeholder is code-point safe.
- Digits Latin everywhere: `arDigits` now returns the plain string; `arabicClock` removed.
  `arWord(n)` unchanged in shape: word + Latin digits.

### Step 6 — c9cf502 — visual system
- One icon set: Material Symbols Rounded 400 as vector drawables (15 new:
  play_arrow, pause, replay, skip_next, skip_previous, forward, favorite family +
  check_circle, fiber_manual_record, swap_vert, info, more_vert, hd, subtitles, tv,
  volume_up); player `Control` glyphs redrawn from the same paths.
- Focus language everywhere: 4px accent ring + fill lifted ~6%, scale only on containers.
  Tiles focused #C2410C; Siderail focused #3B3170 + lavender ring; dialog primary focused =
  white fill + accent 3dp stroke + accent text; non-primary = #29364A + 3dp white stroke;
  Harak idle stroke #3A3122, focused fill #2A2418, gold 3px.
- `DesignTokens.kt`: 8px grid, safe frame 96x54, gutter 24, radii 12/18/24, strokes 2/4,
  type 20/24/28/36/48/64.
- Emoji scrubbed in hero/search/footer/login/live paths (icons now vectors; Siderail play is
  text "تشغيل", footer arrows replaced by words).
- Dead `stage.setBackgroundColor` removed.

### Test-only commits (after Step 6, no app-source changes after c9cf502)
- d2247ab — Tests: FullscreenControls call sites updated for the Step 4 `themeId` param.
- 7c4af21 — Tests: stale expectations updated to the themes-fix spec (Latin digits,
  royal English menus, LTR-only focus links, harak Arabic picker and `harak-` tags,
  prayer Arabic tiles, atlas Arabic menus, device time zone for prayer date).
- 5d3c789 — Tests: fix compile errors introduced by 7c4af21 (inline `//` comments had
  eaten closing braces in AtlasThemeTest and PhaseOneTest; `Date(cal.time)` -> 
  `Date(cal.timeInMillis)` in PrayerMidnightRefreshTest). Test-source only; the APK
  is unchanged by these commits (verified: same SHA-256 before/after).

## Build + tests (final, after rerun_after_tests_fix)
- `./gradlew :app:assembleDebug` — BUILD SUCCESSFUL. Re-verified after 5d3c789:
  BUILD SUCCESSFUL in 22s (UP-TO-DATE, main source unchanged since c9cf502).
  Debug APK: `Universe-themes-fix-debug.apk` (12,431,160 bytes,
  SHA-256 201cbe73c5bed7a32a51cac52dc3ec006747907275f55562c8de3c90585122c0,
  identical to `app/build/outputs/apk/debug/app-debug.apk`).
- `./gradlew :app:testDebugUnitTest` — **278 tests: 261 passed, 12 failed, 5 skipped**
  (BUILD FAILED in 3m48s because of the 12 failures below; log `rerun-after-tests-fix.log`).
  Robolectric/hosted JVM tests only; no physical TV.
  Before the test-expectation fixes the same run showed 20 failures (step6-full-tests.log);
  8 were stale expectations fixed by 7c4af21 (AdhanAllThemes, AtlasTheme dock, PhaseOne
  prayer, PrayerMidnight, SeriesPageStyles, ThemePicker x2, VodBrowseStyles).
  The remaining 12 fail identically on the unmodified base (2a9ecc2) — pre-existing,
  source not touched by this branch:
  - MoviePlaybackTest (5): liveAndEpisodeMimeUnchanged, vodInfoOverridesExtensionAndStreamUrlFollows,
    movieStreamUrlUsesExtensionAndMime, movieStreamUrlHonorsUppercaseExtensionLowercaseAndLiveTs,
    oneShotRetrySwapsMp4MkvAndPersists
  - HideCategoriesManualTest (4): hideSkipsFetchingFasterLoading, hidePersistsAndExcludesAndUnhideRestores,
    longPressMenuOffersMoveAndHide_forCategories, providerUiHidesCategoryRowAndSettingsListsIt
  - MoviesCategoryLoadTest (2): moviesPluralMembershipLoads, loadCategoryEntriesVodPlural
  - ProviderReorderTest (1): longPressMenuOffersMoveAndFavoriteToggleAndCategoryMoveOnly
    (expects category menu count 1, source yields 2 = Move + Hide; Hide label already on base.
    Confirmed by running this single test on base-check: 1 test, 1 failed, same line 177.)
  Base evidence: base-check filtered run of the 11 MoviePlayback/HideCategories/
  MoviesCategoryLoad tests (base-tests.log: 13 tests, 11 failed) + the ProviderReorder
  single-test run on base (reorder-base.log: 1 test, 1 failed).

## Screenshots (18, all 1920x1080)
Hosted Robolectric renders (test data, not a real playlist, no broadcast video):
- `vod-{cinematic,posterwall,tiles,gold}-{movie,series}.png` — 4 browse styles x 2
- `series-{cinematic,tiles,siderail,gold}-resume.png` — 4 series styles
- `pill-{channels,favorite,quality,subtitles,settings}.png`, `current-live.png` — pill bar
- NOT covered by any harness: the 6 theme home screens (Royal, Prayer, Harak, Atlas,
  Graphite, Aurora), detail page, player live/VOD, settings, login dialog.

## Contrast (measured from code colours, WCAG)
Threshold: >= 4.5:1 normal text, >= 3:1 large text.

| Pair | Ratio | Verdict |
|---|---|---|
| Royal focused white on #1F3F78 | 10.29 | pass (was 2.68) |
| Royal idle #E2EAF6 on #020C1C | 16.17 | pass |
| Harak focused (FG on #2A2418) | 13.30 | pass (was 1.13) |
| Harak idle (FG on #121116) | 16.24 | pass |
| Harak primary INK on GOLD | 9.98 | pass |
| Atlas focused ink on #EDDAFF | 14.81 | pass |
| Atlas idle fg on #21253E | 13.77 | pass |
| Atlas muted on panel | 9.15 | pass |
| Graphite/Aurora focused white on #24425A | 10.49 | pass (was 1.30) |
| Tiles focused white on #C2410C | 5.18 | pass (was 2.61) |
| Siderail focused white on #3B3170 | 11.29 | pass |
| Dialog non-primary white on #29364A | 12.20 | pass |
| Dialog primary focused: gold on white | 2.03 | FAIL — spec-literal, see note 1 |
| Dialog primary focused: royal #518DF4 on white | 3.25 | large-text only |
| Dialog primary focused: graphite #7FE7FF on white | 1.42 | FAIL — spec-literal, see note 1 |

## D-pad walk (code-walk + hosted tests, no physical remote)
Screens walked by focus-link inspection and hosted navigation tests (`ProviderUiNavigationTest`,
`AtlasSettingsRtlTest`, `PlayerBarPillTest`, `FullscreenControlsTest`, `HarakThemeTest`,
`RefreshAcrossThemesTest`, `AdhanAllThemesTest`):
- Home (all 6 themes): LTR rows/columns; Up/Down/Left/Right chained; no traps; Back
  restores last focused tag (Harak) / homeIndex (others).
- Live (categories + channels + preview): LTR; cards Left -> selected category row;
  Right -> Fullscreen; Back keeps `catOffset`, focuses selected category; player Back
  restores the channel that was playing (`playback.entry`).
- Movies/Series grid + 4 browse styles: 5-col grids LTR; Cinematic/Tiles/Gold category
  chips page Left/Right past item 10; hero buttons act on the current poster; heart
  toggles.
- Detail: Play<->Fav wired; Back returns to the exact card (home or grid) via
  `nextCardFocus` / `detailOrigin`.
- Series (4 styles): episodes Left -> selected season; Back -> exact episode via
  `nextEpisodeFocus`; season paging inside safe frame.
- Player live pill: Channels->Fav->Quality->Subs->Gear LTR, all reachable, no trap.
- Player VOD (Harak + Atlas dock): Up/Down no longer inverted; no Down trap; progress
  navigation re-laid.
- Settings: painted after any action, focus returns to the acted-on row by tag; no
  double Back button in Atlas.
- Dialogs: every control focusable with visible states (Atlas login `StateListDrawable`
  included); Back restores focus.
- Held D-pad repeats throttled (every 3rd repeat); paging moves whole pages.
- NO lost-focus / trap found by code walk on the screens above. Physical remote not used.

## Heap note (Prayer home)
Old: 4096x2304 ARGB decode on the main thread per home() ~= 37.7 MB allocation, repeated
every return to home. New: single cached 960x540 RGB_565 bitmap = 960*540*2 = 1,036,800 B
(~1.0 MB) held in a companion object, decoded off the main thread, filter/gradient baked
once, no per-draw allocations. `dumpsys meminfo` was NOT run: no emulator or physical TV
attached to the build machine.

## Remaining gaps (honest)
1. Dialog primary focused uses accent text on white exactly as specified, but measured
   contrast fails the stated bar for light accents (gold 2.03, cyan 1.42; royal 3.25
   large-text only). Suggested fix: DARK_INK text on the white fill, keep the accent ring.
2. Atlas still uses TWO accents: lavender (browse/home, `Atlas.mint` #D8B9FF) and gold
   (#E9BD70) remaining in the login dialog text, the live dock (`CINEMA_GOLD`), the
   channel drawer (`ChannelOverlay`) and the Atlas channel logo. Not unified in this pass.
3. Unicode-as-icon remnants (partial scrub only): check marks "✓" (login tabs, adhan
   toggle, voice label, speed menu), "★" rating, and the `CategoryIcons` emoji map
   (region/sport/kids/news/documentary/etc.). The prompt asked for zero unicode-as-icon;
   these were not in the 6 edited files and remain.
4. Screenshot coverage is partial (browse + series + pill only; no theme-home/detail/
   player/settings/login screenshots; all hosted renders, no real TV).
5. Harak idle stroke #3A3122 on #121116 = 1.47:1 — acceptable for an unfocused edge
   (focus cue is the 3px gold ring), not text.
6. Harak idle stroke fg... (see table).

## NOT tested on a real TV
- Overscan clipping (96x54 safe frame is by design; not verified on a panel).
- API 23-24 bidi isolates for Arabic inside LTR rows.
- Old-Android shadow/glow rendering (pre-rendered, not verified on device).
- Arabic text widths / ellipsizing on device fonts.
- Real remote key-repeat behaviour and end-to-end D-pad walk with a handset.
- Real provider playlists, EPG, playback and adaptive quality on a TV box.
- `dumpsys meminfo` heap on Prayer home.
- Unit tests are Robolectric/hosted JVM only; no physical TV, no real provider.
