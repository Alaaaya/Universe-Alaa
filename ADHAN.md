# Adhan playback + resume after adhan

When a prayer time arrives, the app pauses the channel (if playing),
plays the bundled adhan audio, then resumes the same channel
automatically. If nothing is playing, it plays the adhan and stays
paused. It never switches channel.

## Audio (real voice, not tones)

The app bundles five independently selectable human-voice adhan recordings. Voice 1 is the original bundled clip; the other four were added after the user requested multiple selectable voices. There is no synthetic tone or beep.

| Voice | Bundled file | Source / author | Licence | Duration / format |
|---|---|---|---|---|
| 1 (default) | `app/src/main/assets/adhan.mp3` | "Beautiful adhan" by Adam-synagda, Wikimedia Commons `File:Beautiful_adhan.ogg` (https://commons.wikimedia.org/wiki/File:Beautiful_adhan.ogg) | CC0 1.0 Universal Public Domain Dedication | 154 s; mono MP3, 48 kbps, ~903 KB |
| 2 | `app/src/main/assets/adhan_2.mp3` | "Azan" by Andrewler, Wikimedia Commons `File:Azan.ogg` (https://commons.wikimedia.org/wiki/File:Azan.ogg) | CC BY-SA 4.0 — attribution and share-alike required | 184 s; mono MP3, 64 kbps, ~1.47 MB |
| 3 | `app/src/main/assets/adhan_3.mp3` | "The Adhan - Muslim Call to Prayer - Aaqib Azeez" by Atcovi, Wikimedia Commons `File:The_Adhan_-_Muslim_Call_to_Prayer_-_Aaqib_Azeez.mp3` (https://commons.wikimedia.org/wiki/File:The_Adhan_-_Muslim_Call_to_Prayer_-_Aaqib_Azeez.mp3) | CC BY-SA 4.0 — attribution and share-alike required | 87 s; mono MP3, 64 kbps, ~693 KB |
| 4 | `app/src/main/assets/adhan_4.mp3` | "Muslim calling to prayer" by Aishatu98, Wikimedia Commons `File:Muslim_calling_to_prayer.ogg` (https://commons.wikimedia.org/wiki/File:Muslim_calling_to_prayer.ogg) | CC0 1.0 Universal Public Domain Dedication | 102 s; mono MP3, 64 kbps, ~820 KB |
| 5 | `app/src/main/assets/adhan_5.mp3` | "33937 ejaz215 call-to-prayer-from-the-prophet-s-mo" by ejaz215, Wikimedia Commons `File:33937_ejaz215_call-to-prayer-from-the-prophet-s-mo.ogg` (https://commons.wikimedia.org/wiki/File:33937_ejaz215_call-to-prayer-from-the-prophet-s-mo.ogg) | CC BY 3.0 — attribution required | 187 s; mono MP3, 64 kbps, ~1.49 MB |

Processing for voices 2–5: original Ogg Vorbis / MP3 -> mono MP3 at 44.1 kHz and 64 kbps with ffmpeg. Voice 4 also received +8 dB gain so its quieter recording stays audible on TV speakers; the lyrics/words were not changed. Voice 1 remains the default after upgrades, and selecting another voice only changes `voice_index` in `adhan-settings` preferences.

No Mawaqit CDN clip was bundled. The Mawaqit Home Assistant reference streams its CDN voices without giving a bundling/redistribution licence in the repository, so those clips were not copied into the APK.

## How it works

- Times: existing `PrayerTimes` (mawaqit.net, fixed mosque Ar-Rahma
  Mülheim, Europe/Berlin). Triggers for the 5 daily times it returns
  (Fajr, Dhuhr, Asr, Maghrib, Isha).
- Scheduling: exact `AlarmManager` alarms (`AdhanScheduler`), plus a
  next-midnight reschedule alarm. Rescheduled on prayer-cache refresh,
  on boot / time / timezone change / package replace (`AdhanReceiver`),
  and when the screen attaches. Exact alarms need the user's grant on
  Android 12+ (`SCHEDULE_EXACT_ALARM`); without it the scheduler falls
  back to inexact `setAndAllowWhileIdle`.
- Firing: `AdhanReceiver` starts `AdhanService` (foreground) which
  calls `AdhanManager.playAdhan()` off the UI thread.
- Pause/resume: `PlaybackSession` implements `AdhanChannel`
  (`pauseForAdhan` / `resumeAfterAdhan`). The adhan plays on a
  separate `MediaPlayer` so the channel's ExoPlayer is only paused,
  never rebuilt — channel-zap speed is preserved. On completion,
  error or 180 s timeout, the same channel resumes. Manual pause,
  idle, or no channel: adhan plays, nothing resumes.
- Same-minute dedup prevents double-firing (alarm + refresh race).
- Settings: "تفعيل أذان الصلاة: مفعّل ✓ / معطّل" plus
  "صوت المؤذّن: صوت المؤذّن N" in the settings/theme dialog
  (`UniverseScreen.themeDialog`) and playback options
  (`PlaybackSession.moreMenu`). The toggle defaults ON, the voice
  defaults to voice 1, and both are stored in `adhan-settings`
  preferences (`enabled` and `voice_index`). Turning the toggle off
  cancels all alarms; changing the voice does not change scheduling.

## Limits

- No physical TV/remote test; no real midnight wait — scheduler math
  is unit-tested with a fake clock, audio flow with a fake player.
- Exact-alarm permission may be denied on Android 12+; then alarms
  are inexact and may fire a little late.
- Any selected voice uses one fixed recording for all 5 prayers
  (no separate Fajr variant with "as-salatu khayrun min an-nawm").

## References checked (mawaqit repos)

### home-assistant (https://github.com/mawaqit/home-assistant, Apache-2.0)
- Fetches prayer times via the official `mawaqit==2.7.0` Python client:
  `client.mosques.prayer_times(mosque_uuid)` + `client.mosques.config(mosque_uuid)`
  (mosque identified by UUID, authenticated account). Our app instead
  scrapes `https://mawaqit.net/de/m/arrahma-mulheim` and parses the page's
  `confData` JSON `calendar[month][day]` — same underlying calendar data,
  no UUID/account needed for the single fixed mosque. We did NOT swap to
  the official API: it needs a mosque UUID + account flow and a new
  client, which is a larger change that cannot be validated here without
  credentials; the scrape is already covered by existing tests.
- Scheduling there: whole-year calendar fetched twice a day (12 h),
  15 min retry after failure, listeners also updated at middle of night
  / Fajr and at mosque-timezone midnight. Ours is the Android analogue:
  fetch on open + every 15 min while open, exact alarms per prayer plus
  a next-midnight reschedule alarm, boot/time/timezone rescheduling.
- Prayer names there: `fajr, shuruq, dhuhr, asr, maghrib, isha` (6, incl.
  sunrise); iqama/adhan set is the 5 without shuruq — matches ours (5
  triggers, no adhan at Shuruq).
- Adhan audio there: NOT bundled. `media_source.py` streams from the
  MAWAQIT CDN `https://cdn.mawaqit.net/audio/{voice}.mp3`, voices
  `adhan-maquah` (Makkah), `adhan-madina`, `adhan-quds`, `adhan-afassy`,
  `adhan-algeria`, `adhan-egypt`, `bip`, each also as `{voice}-fajr`
  (Fajr variant, except `bip`). The repo (Apache-2.0) contains no audio
  files and states no redistribution licence for the CDN clips, so we
  did NOT bundle a CDN clip. The bundled voices above are only
  Wikimedia Commons recordings with licences that allow bundling; the
  CDN voices are noted here as an alternative only if streaming
  (instead of bundling) is ever wanted.

### mawaqit-tv-l10n (https://github.com/mawaqit/mawaqit-tv-l10n, MIT)
- Flutter l10n package for Mawaqit TV, 48 `.arb` files (40+ languages),
  incl. `intl_ar.arb` (Arabic, RTL) with 315 keys.
- Arabic prayer names there — `fajr` الفجر, `duhr` الظهر, `asr` العصر,
  `maghrib` المغرب, `isha` العشاء, `shuruk` الشروق, `alAdhan` الأذان,
  `prayerTimes` مواقيت الصلاة — already match our home-screen labels
  exactly (`الفجر، الظهر، العصر، المغرب، العشاء`).
- Adopted for new adhan UI: `enablePrayerReminders` تفعيل أذان الصلاة
  (toggle label in playback menu + theme dialog) and
  `prayerTimeNotificationTitle` أذان أوقات الصلاة (service notification).
  Also noted: `prayerTimeNotificationDesc` استقبل الأذان في أوقات الصلاة،
  حتى عند إغلاق التطبيق — the same promise our exact alarms deliver.
- No audio files or adhan audio assets in the l10n repo (strings only).

### mawaqit-smart-keypad-firmware (https://github.com/mawaqit/mawaqit-smart-keypad-firmware)
- Not relevant to this Android TV app. The repo contains only a README
  stub (`# mawaqit-smart-keypad-firmware`, no code, no prayer-time,
  adhan-audio, scheduling or localization resources). It is hardware
  firmware for a smart keypad device, not Android software. Nothing was
  ported from it.
