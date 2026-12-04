package com.alaa.universe

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
class PrayerAtlasSettingsTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun row(screen:UniverseScreen, name:String) = views(screen).filterIsInstance<TextView>().first { it.isClickable && it.text.toString()==name }
    private fun normalColor(v:View):Int = ((v.background as StateListDrawable).getStateDrawable(2) as GradientDrawable).color!!.defaultColor
    @Test fun selectingPrayerFromAtlasShowsPrayerAsActiveWhenReturningToSettings() {
        val c=Robolectric.buildActivity(HomeActivity::class.java).create()
        val s=c.get().screen
        s.provider.testMode=true;s.theme=Atlas.ID;s.homeTheme="classic"
        s.openThemes()
        row(s,"صلاة الغروب").performClick()
        assertEquals("prayer",s.homeTheme)
        assertEquals(Atlas.ID,s.theme)
        s.openThemes()
        assertEquals(0xff35264e.toInt(),normalColor(row(s,"صلاة الغروب")))
        assertEquals(Atlas.tile,normalColor(row(s,"أطلس · Atlas")))
        assertTrue(views(s).filterIsInstance<TextView>().any { it.text.toString()=="صلاة الغروب" && !it.isClickable })
        row(s,"أطلس · Atlas").performClick()
        assertEquals("classic",s.homeTheme)
        s.openThemes()
        assertEquals(0xff35264e.toInt(),normalColor(row(s,"أطلس · Atlas")))
        assertTrue(views(s).filterIsInstance<TextView>().any { it.text.toString()=="أطلس" && !it.isClickable })
        c.destroy()
    }
}
