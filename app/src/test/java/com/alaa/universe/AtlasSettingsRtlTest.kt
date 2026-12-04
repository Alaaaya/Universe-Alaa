package com.alaa.universe

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
class AtlasSettingsRtlTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    @Test fun settingsArabicIsRightAlignedAndFocusLinksRemainDirectional() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val screen=controller.get().screen
        screen.provider.testMode=true;screen.theme=Atlas.ID;screen.homeTheme="classic";screen.openThemes()
        screen.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY)); screen.layout(0,0,1920,1080)
        val texts=views(screen).filterIsInstance<TextView>()
        val arabic=texts.filter{ t->t.text.any{it in '\u0600'..'\u06ff'} }
        assertTrue(arabic.size>=9)
        arabic.forEach{assertEquals("alignment of ${it.text}",Gravity.RIGHT,it.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)}
        val red=texts.first{it.isClickable && it.text.toString()=="أزرق ملكي"}
        val gold=texts.first{it.isClickable && it.text.toString()=="صلاة الغروب"}
        val tool=texts.first{it.isClickable && it.text.toString()=="إدارة مصدر المشاهدة"}
        assertTrue("theme column left of tool column",red.right<tool.left)
        assertEquals(gold.id,red.nextFocusDownId)
        assertEquals(tool.id,red.nextFocusRightId)
        assertEquals(red.id,tool.nextFocusLeftId)
        assertTrue(red.paddingRight>0 && tool.paddingRight>0)
        val atlas=texts.first{it.isClickable && it.text.toString()=="أطلس · Atlas"}
        assertEquals(atlas,screen.findFocus())
        controller.pause().stop().destroy()
    }
}
