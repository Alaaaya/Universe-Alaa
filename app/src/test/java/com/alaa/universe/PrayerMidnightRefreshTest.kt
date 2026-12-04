package com.alaa.universe

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], qualifiers="w1920dp-h1080dp-land-television-mdpi")
class PrayerMidnightRefreshTest {
    private fun all(v:View):List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    @Test fun dateChangesAtBerlinMidnightWithoutRebuildingPrayerHome() {
        val c=Robolectric.buildActivity(HomeActivity::class.java).create()
        val s=c.get().screen
        s.provider.testMode=true; s.homeTheme="prayer"
        s.fixedPrayerDate=Date.from(Instant.parse("2026-12-03T22:59:00Z")); s.home()
        val stage=s.getChildAt(0)
        val date=all(s).filterIsInstance<TextView>().first { it.text.toString()=="03 December 2026" }
        s.fixedPrayerDate=Date.from(Instant.parse("2026-12-03T23:00:00Z"))
        val tick=UniverseScreen::class.java.getDeclaredField("prayerTick").apply { isAccessible=true }.get(s) as Runnable
        tick.run()
        assertSame(stage,s.getChildAt(0))
        assertEquals("04 December 2026",date.text.toString())
        c.destroy()
    }
}
