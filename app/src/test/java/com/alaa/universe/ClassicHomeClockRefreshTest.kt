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
import java.util.Locale
import java.util.TimeZone
import java.text.SimpleDateFormat

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], qualifiers="w1920dp-h1080dp-land-television-mdpi")
class ClassicHomeClockRefreshTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun classicThemeClocksRefreshWithoutRebuildingOrLosingFocus() {
        val c=Robolectric.buildActivity(HomeActivity::class.java).create()
        val s=c.get().screen
        s.provider.testMode=true
        for (theme in listOf("red","gold","blue","royal")) {
            s.homeTheme="classic"; s.theme=theme; s.fixedClock="19:42"; s.home()
            s.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
            s.layout(0,0,1920,1080)
            val stage=s.getChildAt(0)
            val clock=views(s).filterIsInstance<TextView>().first { it.text.toString()=="19:42" }
            val focus=s.findFocus()
            s.fixedClock="19:43"
            val tick=UniverseScreen::class.java.getDeclaredField("prayerTick").apply { isAccessible=true }.get(s) as Runnable
            tick.run()
            assertEquals("clock in $theme", "19:43",clock.text.toString())
            assertSame(stage,s.getChildAt(0)); assertSame(focus,s.findFocus())
        }
        c.destroy()
    }
    @Test fun classicHomeDateRefreshesAcrossMidnight() {
        val c=Robolectric.buildActivity(HomeActivity::class.java).create()
        val s=c.get().screen; s.provider.testMode=true; s.homeTheme="classic"; s.theme="gold"; s.fixedClock=null
        val formatter=SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).apply { timeZone=TimeZone.getDefault() }
        val expected=SimpleDateFormat("dd MMMM yyyy",Locale.getDefault())
        val before=formatter.parse("2026-12-03 23:59")!!; val after=formatter.parse("2026-12-04 00:00")!!
        s.fixedHomeDate=before; s.home()
        val date=s.findViewWithTag<TextView>("classic-home-date"); val stage=s.getChildAt(0)
        assertEquals(expected.format(before),date.text.toString())
        s.fixedHomeDate=after
        val tick=UniverseScreen::class.java.getDeclaredField("prayerTick").apply { isAccessible=true }.get(s) as Runnable
        tick.run()
        assertEquals(expected.format(after),date.text.toString()); assertSame(stage,s.getChildAt(0))
        c.destroy()
    }

}
