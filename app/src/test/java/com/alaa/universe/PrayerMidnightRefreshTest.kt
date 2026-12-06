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
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], qualifiers="w1920dp-h1080dp-land-television-mdpi")
class PrayerMidnightRefreshTest {
    private fun all(v:View):List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    @Test fun dateChangesAtLocalMidnightWithoutRebuildingPrayerHome() {
        val tz=java.util.TimeZone.getDefault() // device zone (Step 4: no more Europe/Berlin)
        val fmt=java.text.SimpleDateFormat("dd MMMM yyyy",java.util.Locale.getDefault()).apply{timeZone=tz}
        val cal=java.util.Calendar.getInstance(tz)
        cal.set(java.util.Calendar.HOUR_OF_DAY,23);cal.set(java.util.Calendar.MINUTE,59);cal.set(java.util.Calendar.SECOND,0);cal.set(java.util.Calendar.MILLISECOND,0)
        val before=Date(cal.timeInMillis);cal.add(java.util.Calendar.MINUTE,2);val after=Date(cal.timeInMillis)
        val c=Robolectric.buildActivity(HomeActivity::class.java).create()
        val s=c.get().screen
        s.provider.testMode=true; s.homeTheme="prayer"
        s.fixedPrayerDate=before; s.home()
        val stage=s.getChildAt(0)
        val date=s.findViewWithTag<TextView>("prayer-date")
        assertNotNull(date);assertEquals(fmt.format(before),date!!.text.toString())
        s.fixedPrayerDate=after
        val tick=UniverseScreen::class.java.getDeclaredField("prayerTick").apply { isAccessible=true }.get(s) as Runnable
        tick.run()
        assertSame(stage,s.getChildAt(0))
        assertEquals(fmt.format(after),date.text.toString())
        c.destroy()
    }
}
