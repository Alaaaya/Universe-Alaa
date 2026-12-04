package com.alaa.universe

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PremiumDialogsTest {
 private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList()
 private fun layout(v:View,w:Int,h:Int){v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,if(h<=300)View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST));v.layout(0,0,w,v.measuredHeight)}
 @Test fun nativeDialogMatrix(){
    val out=File("build/test-artifacts/qa-0.4.9").apply{mkdirs()}
    for(device in listOf("phone","tv"))for(theme in listOf("red","gold","blue","royal","prayer","harak")){
        val w=if(device=="tv")1920 else 960;val h=if(device=="tv")1080 else 540
        RuntimeEnvironment.setQualifiers("w"+w+"dp-h"+h+"dp-land"+(if(device=="tv")"-television" else "")+"-mdpi")
        val ctrl=Robolectric.buildActivity(Activity::class.java).setup();val a=ctrl.get()
        a.getSharedPreferences("appearance",0).edit().putString("theme",if(theme=="prayer")"red" else theme).putString("home",if(theme=="prayer")"prayer" else "classic").commit()
        val s=UniverseScreen(a);a.setContentView(s);s.provider.testMode=true;s.home();s.provider.loginDialog()
        val d=ShadowAlertDialog.getLatestAlertDialog();assertTrue(d.isShowing)
        val decor=d.window!!.decorView
        val fields=all(decor).filterIsInstance<EditText>();assertEquals(5,fields.size);assertFalse(fields.last().transformationMethod is android.text.method.PasswordTransformationMethod)
        assertTrue(fields.all{it.background!=null});assertTrue(all(decor).filterIsInstance<ScrollView>().isNotEmpty())
        fun shot(suffix:String,maxH:Int=h){
            layout(decor,minOf(660,w-32),maxH)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
            layout(decor,minOf(660,w-32),maxH)
            val bmp=Bitmap.createBitmap(decor.width,decor.height,Bitmap.Config.ARGB_8888);decor.draw(Canvas(bmp))
            File(out,"$device-$theme-$suffix.png").outputStream().use{bmp.compress(Bitmap.CompressFormat.PNG,100,it)};bmp.recycle()
        }
        shot("xtream")
        val scroll=all(decor).filterIsInstance<ScrollView>().last()
        fields[3].isFocusableInTouchMode=true;fields[3].requestFocus()
        scroll.fullScroll(View.FOCUS_DOWN);shot("xtream-bottom")
        assertTrue("Scroll must reach password",scroll.scrollY>0 || scroll.height>=scroll.getChildAt(0).height)
        scroll.fullScroll(View.FOCUS_UP)
        val mTab=all(decor).filterIsInstance<Button>().first{it.text.toString().contains("M3U")};mTab.performClick()
        assertEquals(View.VISIBLE,(fields.last().parent as View).visibility)
        assertEquals(View.GONE,(fields[1].parent as View).visibility)
        shot("m3u")
        val pos=if(device=="phone")all(decor).filterIsInstance<Button>().first{it.text.toString() in listOf("Connect","ربط")} else d.getButton(-1)
        pos.isFocusableInTouchMode=true;assertTrue(pos.requestFocus());assertTrue(pos.isFocused)
        if(device=="phone"&&theme=="harak"){
            fields.last().requestFocus();shot("keyboard-resized",300)
            val sc=all(decor).filterIsInstance<ScrollView>().last();sc.fullScroll(View.FOCUS_DOWN);shot("keyboard-bottom",300)
            assertTrue("scroll content=${sc.getChildAt(0).height} decor=${decor.height}",sc.getChildAt(0)is ViewGroup&&(sc.getChildAt(0) as ViewGroup).childCount>0);assertTrue("button bottom=${pos.bottom} decor=${decor.height}",pos.bottom<=decor.height)
            decor.layoutDirection=View.LAYOUT_DIRECTION_RTL;shot("rtl")
        }
        d.dismiss();s.provider.close();ctrl.pause().stop().destroy()
    }
 }
 @Test fun connectionErrorStaysVisibleAndPreservesPairingStatus(){
    val a=Robolectric.buildActivity(Activity::class.java).setup().get()
    val s=UniverseScreen(a);a.setContentView(s);s.provider.testMode=true;s.home();s.provider.loginDialog()
    val d=ShadowAlertDialog.getLatestAlertDialog();val decor=d.window!!.decorView
    val looper=shadowOf(android.os.Looper.getMainLooper());looper.idle()
    val views=all(decor);val buttons=views.filterIsInstance<Button>()
    val help=decor.findViewWithTag<TextView>("playlist-connection-status")
    assertEquals(View.GONE,help.visibility)
    assertEquals(Harak.GOLD,PremiumDialogs.accent(a))
    val labelsBefore=views.filterIsInstance<TextView>().filter{it!==help&&it !is Button&&it !is EditText}.map{it.text.toString()}
    buttons.first{it.text.toString().contains("M3U")}.performClick()
    val url=views.filterIsInstance<EditText>().last();url.setText("not a URL")
    val connect=buttons.first{it.text.toString()=="ربط"};connect.performClick()
    val deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5)
    while(!connect.isEnabled&&System.nanoTime()<deadline){Thread.sleep(10);looper.idle()}
    assertTrue(connect.isEnabled);assertTrue(d.isShowing);assertEquals(View.VISIBLE,help.visibility)
    assertTrue(help.text.toString().startsWith("تحقّق من رابط القائمة"));assertEquals("not a URL",url.text.toString())
    assertEquals(labelsBefore,views.filterIsInstance<TextView>().filter{it!==help&&it !is Button&&it !is EditText}.map{it.text.toString()})
    d.dismiss();s.provider.close()
 }
 @Test fun modernDialogsFollowThemeAccent(){
    val a=Robolectric.buildActivity(Activity::class.java).setup().get()
    val prefs=a.getSharedPreferences("appearance",0)
    mapOf("graphite" to 0xff7fe7ff.toInt(),"aurora" to 0xffd3b5ff.toInt()).forEach{(theme,accent)->
        prefs.edit().putString("theme",theme).commit();assertEquals(accent,PremiumDialogs.accent(a))
    }
 }
 @Test fun sharedActionsAndMenusKeepNativeBehavior(){
    val a=Robolectric.buildActivity(Activity::class.java).setup().get();var chosen=-1
    val d=PremiumDialogs.builder(a).setTitle("Audio").setItems(arrayOf("Auto","English")){_,n->chosen=n}.show()
    d.listView.performItemClick(null,1,1);assertEquals(1,chosen)
    var removed=false
    val confirm=PremiumDialogs.builder(a).setTitle("Remove playlist?").setPositiveButton("Remove"){_,_->removed=true}.setNegativeButton("Cancel",null).show()
    shadowOf(android.os.Looper.getMainLooper()).idle();assertNotNull(confirm.getButton(-1).background);confirm.getButton(-1).performClick();shadowOf(android.os.Looper.getMainLooper()).idle();assertTrue(removed)
 }
}
