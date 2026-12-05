package com.alaa.universe

import android.app.AlarmManager
import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
class AdhanPlaybackTest {

    private fun context(): Context = RuntimeEnvironment.getApplication()

    private class FakeChannel(var playing: Boolean) : AdhanChannel {
        var pauseCalls = 0
        var resumeCalls = 0
        var pausedFlag = false
        override fun isPlayingForAdhan() = playing
        override fun pauseForAdhan(): Boolean {
            pauseCalls++
            if (!playing) return false
            playing = false
            pausedFlag = true
            return true
        }
        override fun resumeAfterAdhan() {
            resumeCalls++
            if (pausedFlag) { pausedFlag = false; playing = true }
        }
    }

    private class FakeAudio(private val okVal: Boolean, private val throwIt: Boolean = false) : AdhanAudioPlayer {
        var played = 0
        var released = 0
        override fun playBlocking(): Boolean {
            played++
            if (throwIt) throw RuntimeException("boom")
            return okVal
        }
        override fun release() { released++ }
    }

    @Before fun reset() {
        AdhanPrefs.setEnabled(context(), true)
        context().getSharedPreferences("adhan-settings", Context.MODE_PRIVATE).edit().remove("last_played").remove("voice_index").apply()
        AdhanManager.channel = null
        AdhanManager.clockOverride = null
        AdhanManager.audioFactory = null
    }

    @Test fun scheduler_onlySchedulesFuturePrayers() {
        // 2026-12-03 11:00 Berlin == 10:00 UTC. Fajr 05:30 passed, Dhuhr 12:30 ahead.
        val now = Date.from(Instant.parse("2026-12-03T10:00:00Z")).time
        val alarms = AdhanScheduler.nextAlarmMillis(listOf("05:30", "12:30", "15:00", "17:30", "19:45"), now)
        assertEquals(4, alarms.size)
        // First future is 12:30 Berlin == 11:30 UTC
        assertEquals(Date.from(Instant.parse("2026-12-03T11:30:00Z")).time, alarms[0])
        assertTrue(alarms.all { it > now })
    }

    @Test fun scheduler_allPassed_fallsBackToMidnightReschedule() {
        val now = Date.from(Instant.parse("2026-12-03T21:00:00Z")).time // 22:00 Berlin
        val alarms = AdhanScheduler.nextAlarmMillis(listOf("05:30", "12:30", "15:00", "17:30", "19:45"), now)
        assertEquals(1, alarms.size)
        // Next Berlin midnight == 2026-12-03T23:00Z
        assertEquals(Date.from(Instant.parse("2026-12-03T23:00:00Z")).time, alarms[0])
    }

    @Test fun adhan_pausesChannelAndResumesAfter() {
        val ctx = context()
        val channel = FakeChannel(playing = true)
        val audio = FakeAudio(okVal = true)
        AdhanManager.channel = channel
        AdhanManager.audioFactory = { audio }
        AdhanManager.clockOverride = { Date.from(Instant.parse("2026-12-03T11:30:00Z")).time }
        assertTrue(AdhanManager.playAdhan(ctx, prayerIndex = 1))
        assertEquals(1, channel.pauseCalls)
        assertEquals(1, audio.played)
        assertEquals(1, channel.resumeCalls)
        assertTrue(channel.playing)
    }

    @Test fun adhan_noChannelPlaying_staysPaused() {
        val ctx = context()
        val channel = FakeChannel(playing = false)
        val audio = FakeAudio(okVal = true)
        AdhanManager.channel = channel
        AdhanManager.audioFactory = { audio }
        AdhanManager.clockOverride = { Date.from(Instant.parse("2026-12-03T11:30:00Z")).time }
        assertTrue(AdhanManager.playAdhan(ctx))
        assertEquals(1, channel.pauseCalls)
        assertEquals(0, channel.resumeCalls)
        assertFalse(channel.playing)
    }

    @Test fun adhan_audioFailure_stillResumesChannel() {
        val ctx = context()
        val channel = FakeChannel(playing = true)
        val audio = FakeAudio(okVal = false, throwIt = true)
        AdhanManager.channel = channel
        AdhanManager.audioFactory = { audio }
        AdhanManager.clockOverride = { Date.from(Instant.parse("2026-12-03T11:30:00Z")).time }
        assertTrue(AdhanManager.playAdhan(ctx))
        assertEquals(1, channel.resumeCalls)
        assertTrue(channel.playing)
    }

    @Test fun adhan_voice_defaultsToBundledFirstVoice() {
        val ctx = context()
        assertEquals(0, AdhanPrefs.voiceIndex(ctx))
        assertEquals("adhan.mp3", AdhanVoices.assetAt(AdhanPrefs.voiceIndex(ctx)))
        assertEquals(5, AdhanVoices.ALL.size)
    }

    @Test fun adhan_voice_selectionPersistsAndClamps() {
        val ctx = context()
        assertEquals(3, AdhanPrefs.setVoiceIndex(ctx, 3))
        assertEquals(3, AdhanPrefs.voiceIndex(ctx))
        assertEquals("adhan_4.mp3", AdhanVoices.assetAt(AdhanPrefs.voiceIndex(ctx)))
        assertEquals(AdhanVoices.ALL.lastIndex, AdhanPrefs.setVoiceIndex(ctx, 999))
        assertEquals(0, AdhanPrefs.setVoiceIndex(ctx, -5))
    }

    @Test fun adhan_toggleOff_skipsPlayback() {
        val ctx = context()
        AdhanPrefs.setEnabled(ctx, false)
        val channel = FakeChannel(playing = true)
        val audio = FakeAudio(okVal = true)
        AdhanManager.channel = channel
        AdhanManager.audioFactory = { audio }
        assertFalse(AdhanManager.playAdhan(ctx))
        assertEquals(0, channel.pauseCalls)
        assertEquals(0, audio.played)
    }

    @Test fun adhan_sameMinute_deduped() {
        val ctx = context()
        val channel = FakeChannel(playing = false)
        val audio = FakeAudio(okVal = true)
        AdhanManager.channel = channel
        AdhanManager.audioFactory = { audio }
        AdhanManager.clockOverride = { Date.from(Instant.parse("2026-12-03T11:30:00Z")).time }
        assertTrue(AdhanManager.playAdhan(ctx, prayerIndex = 1))
        assertFalse(AdhanManager.playAdhan(ctx, prayerIndex = 1))
        assertEquals(1, audio.played)
    }

    @Test fun scheduler_disabled_cancelsAndSchedulesNothing() {
        val ctx = context()
        AdhanPrefs.setEnabled(ctx, false)
        val scheduled = AdhanScheduler.schedule(ctx, Date.from(Instant.parse("2026-12-03T10:00:00Z")).time)
        assertEquals(0, scheduled)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadow = Shadows.shadowOf(am)
        assertEquals(0, shadow.scheduledAlarms.size)
    }
}
