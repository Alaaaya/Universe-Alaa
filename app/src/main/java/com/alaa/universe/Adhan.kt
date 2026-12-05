package com.alaa.universe

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Adhan playback at prayer time with automatic channel resume.
 *
 * - Times come from [PrayerTimes] (mawaqit.net, fixed mosque, Europe/Berlin).
 * - When a prayer time arrives, the channel (if playing) is paused, the bundled
 *   adhan clip (assets/adhan.mp3) is played via a separate MediaPlayer, and the
 *   exact same channel is resumed afterwards. If nothing is playing we just
 *   play the adhan and stay paused.
 * - Scheduling uses exact AlarmManager alarms so the adhan can fire even when
 *   the app was closed; boot/time-change reschedules. On Android 12+ exact
 *   alarms need the user's grant, otherwise we fall back to inexact.
 *
 * Audio: assets/adhan.mp3 is a real human-voice adhan recording
 * ("Beautiful adhan", Adam-synagda, CC0 1.0, Wikimedia Commons
 * File:Beautiful_adhan.ogg, 2m34s), transcoded to mono MP3 48 kbps.
 * Source/license noted in ADHAN.md. Not a tone/beep.
 */
data class AdhanVoice(val asset: String, val label: String)

object AdhanVoices {
    val ALL: List<AdhanVoice> = listOf(
        AdhanVoice("adhan.mp3", "صوت المؤذّن 1"),
        AdhanVoice("adhan_2.mp3", "صوت المؤذّن 2"),
        AdhanVoice("adhan_3.mp3", "صوت المؤذّن 3"),
        AdhanVoice("adhan_4.mp3", "صوت المؤذّن 4"),
        AdhanVoice("adhan_5.mp3", "صوت المؤذّن 5")
    )

    fun labels(): Array<String> = ALL.map { it.label }.toTypedArray()

    fun assetAt(index: Int): String = ALL.getOrElse(index) { ALL.first() }.asset
}

object AdhanPrefs {
    private const val PREFS = "adhan-settings"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST = "last_played"
    private const val KEY_VOICE_INDEX = "voice_index"
    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)
    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }
    fun lastPlayed(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LAST, null)
    fun voiceIndex(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_VOICE_INDEX, 0)
            .coerceIn(0, AdhanVoices.ALL.lastIndex)

    fun setVoiceIndex(context: Context, index: Int): Int {
        val normalized = index.coerceIn(0, AdhanVoices.ALL.lastIndex)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_VOICE_INDEX, normalized).apply()
        return normalized
    }

    fun setLastPlayed(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LAST, value).apply()
    }
}

/** Shared Arabic voice picker used by both settings surfaces. */
object AdhanVoicePicker {
    fun show(context: Context, onSelected: () -> Unit = {}) {
        PremiumDialogs.builder(context)
            .setTitle("اختيار صوت المؤذّن")
            .setSingleChoiceItems(AdhanVoices.labels(), AdhanPrefs.voiceIndex(context)) { dialog, which ->
                AdhanPrefs.setVoiceIndex(context, which)
                dialog.dismiss()
                onSelected()
            }
            .show()
    }
}

/** Channel side of the pause/resume handshake. PlaybackSession implements this. */
interface AdhanChannel {
    fun isPlayingForAdhan(): Boolean
    fun pauseForAdhan(): Boolean
    fun resumeAfterAdhan()
}

/** Blocking adhan audio player abstraction so the pause/resume flow is unit-testable. */
interface AdhanAudioPlayer {
    fun playBlocking(): Boolean
    fun release()
}

class MediaAdhanAudioPlayer(private val context: Context) : AdhanAudioPlayer {
    private var player: MediaPlayer? = null
    override fun playBlocking(): Boolean = try {
        val latch = CountDownLatch(1)
        var ok = false
        val mp = MediaPlayer()
        player = mp
        mp.setOnCompletionListener { ok = true; latch.countDown() }
        mp.setOnErrorListener { _, _, _ -> latch.countDown(); true }
        val afd = context.assets.openFd(AdhanVoices.assetAt(AdhanPrefs.voiceIndex(context)))
        afd.use { fd ->
            mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            mp.prepare()
        }
        mp.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
        mp.start()
        // Timeout guards against a stuck asset; 3 minutes is well beyond any adhan clip.
        if (!latch.await(180, TimeUnit.SECONDS)) {
            try { mp.stop() } catch (_: Exception) {}
            ok = false
        }
        ok
    } catch (e: Exception) {
        Log.w("AdhanAudio", "adhan playback failed: ${e.message}")
        false
    }
    override fun release() {
        try { player?.release() } catch (_: Exception) {}
        player = null
    }
}

object AdhanManager {
    @Volatile var channel: AdhanChannel? = null
    /** Test hook: deterministic "now" in millis. Production uses System time. */
    internal var clockOverride: (() -> Long)? = null
    /** Test hook: fake audio player factory. Production uses MediaPlayer. */
    internal var audioFactory: ((Context) -> AdhanAudioPlayer)? = null
    private const val TAG = "AdhanManager"

    fun attach(candidate: AdhanChannel) { channel = candidate }
    fun detach(candidate: AdhanChannel) { if (channel === candidate) channel = null }

    private fun nowMillis(): Long = clockOverride?.invoke() ?: System.currentTimeMillis()
    private fun minuteKey(nowMillis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Berlin") }
        return fmt.format(Date(nowMillis))
    }

    /**
     * Plays the adhan once. Returns true when an adhan was (attempted to be) played.
     * Runs blocking audio on the caller thread; callers from UI must post off-thread.
     * Never throws; always restores the channel even when audio fails.
     */
    fun playAdhan(context: Context, prayerIndex: Int = 0): Boolean {
        if (!AdhanPrefs.isEnabled(context)) return false
        val key = minuteKey(nowMillis()) + ":" + prayerIndex
        // Dedup: same prayer in the same minute must not double-fire (alarm + tick).
        if (AdhanPrefs.lastPlayed(context) == key) return false
        AdhanPrefs.setLastPlayed(context, key)
        var resumed = false
        var paused = false
        try {
            paused = runCatching { channel?.pauseForAdhan() ?: false }.getOrDefault(false)
            val factory = audioFactory ?: { c: Context -> MediaAdhanAudioPlayer(c) }
            val audio = factory(context)
            try {
                audio.playBlocking()
            } finally {
                try { audio.release() } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            Log.w(TAG, "adhan play failed: ${e.message}")
        } finally {
            if (paused) {
                try { channel?.resumeAfterAdhan(); resumed = true }
                catch (e: Exception) { Log.w(TAG, "resume failed: ${e.message}") }
            }
        }
        return true
    }
}

object AdhanScheduler {
    const val FIRE_ACTION = "com.alaa.universe.ADHAN_FIRE"
    const val RESCHEDULE_ACTION = "com.alaa.universe.ADHAN_RESCHEDULE"
    private const val BASE_REQUEST = 2400
    private val BERLIN: TimeZone = TimeZone.getTimeZone("Europe/Berlin")
    private const val TAG = "AdhanScheduler"

    private fun prayerMillis(date: Date, hhmm: String): Long? {
        val parts = hhmm.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        val cal = Calendar.getInstance(BERLIN)
        cal.time = date
        cal.set(Calendar.HOUR_OF_DAY, h)
        cal.set(Calendar.MINUTE, m)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun nextMidnightMillis(nowMillis: Long): Long {
        val cal = Calendar.getInstance(BERLIN)
        cal.timeInMillis = nowMillis
        cal.add(Calendar.DATE, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * Pure, testable computation: which future prayer alarms should be set?
     * Returns millis for each prayer still ahead today, or [next midnight] when all passed.
     */
    fun nextAlarmMillis(values: List<String>, nowMillis: Long): List<Long> {
        val now = Date(nowMillis)
        val future = values.mapNotNull { prayerMillis(now, it) }.filter { it > nowMillis }.sorted()
        return if (future.isNotEmpty()) future else listOf(nextMidnightMillis(nowMillis))
    }

    @Suppress("DEPRECATION")
    private fun setAlarm(context: Context, requestCode: Int, triggerMillis: Long, prayerIndex: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, AdhanReceiver::class.java).apply {
            action = FIRE_ACTION
            putExtra("prayer_index", prayerIndex)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getBroadcast(context, requestCode, intent, flags)
        try {
            val exactAllowed = if (Build.VERSION.SDK_INT >= 31) {
                try { am.canScheduleExactAlarms() } catch (_: Exception) { false }
            } else true
            if (exactAllowed) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
            } else {
                // No exact-alarm grant (Android 12+): best effort inexact.
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
            }
        } catch (e: Exception) {
            Log.w(TAG, "alarm set failed: ${e.message}")
        }
    }

    private fun cancelAlarm(context: Context, requestCode: Int, prayerIndex: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, AdhanReceiver::class.java).apply {
            action = FIRE_ACTION
            putExtra("prayer_index", prayerIndex)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pi = PendingIntent.getBroadcast(context, requestCode, intent, flags)
        try { am.cancel(pi); pi.cancel() } catch (_: Exception) {}
    }

    /** Schedules adhan alarms from the cached prayer times. Returns alarms scheduled. */
    fun schedule(context: Context, nowMillis: Long = System.currentTimeMillis()): Int {
        if (!AdhanPrefs.isEnabled(context)) { cancel(context); return 0 }
        val snapshot = runCatching { PrayerTimes.snapshot(context, Date(nowMillis)) }.getOrNull() ?: return 0
        val values = snapshot.values
        if (values.isEmpty()) return 0
        // Cancel every slot first so stale times never fire twice.
        for (i in 0 until 6) cancelAlarm(context, BASE_REQUEST + i, i)
        val alarms = nextAlarmMillis(values, nowMillis)
        alarms.forEachIndexed { idx, trigger ->
            val prayerIdx = if (alarms.size == 1 && alarms[0] == nextMidnightMillis(nowMillis)) -1
                else values.indexOfFirst { prayerMillis(Date(nowMillis), it) == trigger }.coerceAtLeast(0)
            setAlarm(context, BASE_REQUEST + idx, trigger, prayerIdx)
        }
        // Plus one midnight reschedule alarm so the next day gets scheduled even if
        // the app never reopens before midnight.
        setAlarm(context, BASE_REQUEST + 5, nextMidnightMillis(nowMillis), -1)
        return alarms.size
    }

    fun cancel(context: Context) {
        for (i in 0 until 6) cancelAlarm(context, BASE_REQUEST + i, i)
    }
}

class AdhanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action == AdhanScheduler.FIRE_ACTION) {
            if (!AdhanPrefs.isEnabled(context)) return
            val idx = intent.getIntExtra("prayer_index", 0)
            // Refresh times so tomorrow is covered, then reschedule for tomorrow.
            runCatching { PrayerTimes.refresh(context.applicationContext) { } }
            runCatching { AdhanScheduler.schedule(context.applicationContext) }
            runCatching {
                val svc = Intent(context.applicationContext, AdhanService::class.java).apply {
                    putExtra("prayer_index", idx)
                }
                if (Build.VERSION.SDK_INT >= 26) context.applicationContext.startForegroundService(svc)
                else context.applicationContext.startService(svc)
            }
            return
        }
        // Boot / clock / timezone / package replace: rebuild alarms from cache.
        runCatching { AdhanScheduler.schedule(context.applicationContext) }
    }
}

class AdhanService : Service() {
    private val binder = Binder()
    override fun onBind(intent: Intent?): IBinder = binder
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel("adhan_playback", "Adhan", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Plays the adhan at prayer time"
            mgr.createNotificationChannel(channel)
            val notif = if (Build.VERSION.SDK_INT >= 26) {
                Notification.Builder(this, "adhan_playback").setContentTitle("أذان أوقات الصلاة").setSmallIcon(android.R.drawable.ic_dialog_info).build()
            } else Notification()
            try { startForeground(1, notif) } catch (_: Exception) {}
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val idx = intent?.getIntExtra("prayer_index", 0) ?: 0
        Thread({
            try { AdhanManager.playAdhan(applicationContext, idx) }
            finally {
                stopSelf()
                if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }, "adhan-service").apply { isDaemon = true; start() }
        return START_NOT_STICKY
    }
}
