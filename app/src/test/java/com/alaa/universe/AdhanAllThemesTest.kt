package com.alaa.universe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File
import java.time.Instant
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdhanAllThemesTest {
    private fun layout(v:View){
        v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1920,1080)
    }
    private fun shot(v:View,path:String){
        layout(v)
        val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(path).parentFile?.mkdirs()
        File(path).outputStream().use{assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it))}
        b.recycle()
    }

    private class FakeChannel(var playing:Boolean):AdhanChannel {
        var pauseCalls=0; var resumeCalls=0; var pausedFlag=false
        override fun isPlayingForAdhan()=playing
        override fun pauseForAdhan():Boolean{pauseCalls++; if(!playing)return false; playing=false; pausedFlag=true; return true}
        override fun resumeAfterAdhan(){resumeCalls++; if(pausedFlag){pausedFlag=false; playing=true}}
    }
    private class FakeAudio(private val okVal:Boolean=true):AdhanAudioPlayer {
        var played=0; var released=0
        override fun playBlocking():Boolean{played++; return okVal}
        override fun release(){released++}
    }

    private fun resetAdhan(ctx:Context){
        AdhanPrefs.setEnabled(ctx,true)
        ctx.getSharedPreferences("adhan-settings",Context.MODE_PRIVATE).edit().remove("last_played").remove("voice_index").apply()
        AdhanManager.channel=null; AdhanManager.clockOverride=null; AdhanManager.audioFactory=null
    }

    private fun verifyPlayback(ctx:Context, expectedVoice:Int, themeLabel:String){
        // Playback at prayer time is theme-independent: it only reads AdhanPrefs.
        AdhanPrefs.setEnabled(ctx,true)
        ctx.getSharedPreferences("adhan-settings",Context.MODE_PRIVATE).edit().remove("last_played").apply()
        assertEquals("voice persisted in $themeLabel",expectedVoice,AdhanPrefs.voiceIndex(ctx))
        assertEquals("asset for $themeLabel",AdhanVoices.ALL[expectedVoice].asset,AdhanVoices.assetAt(AdhanPrefs.voiceIndex(ctx)))
        val channel=FakeChannel(playing=true)
        val audio=FakeAudio(true)
        AdhanManager.channel=channel
        AdhanManager.audioFactory={audio}
        AdhanManager.clockOverride={Date.from(Instant.parse("2026-12-03T11:30:00Z")).time}
        try{
            assertTrue("playAdhan in $themeLabel",AdhanManager.playAdhan(ctx,prayerIndex=1))
            assertEquals(1,channel.pauseCalls)
            assertEquals(1,audio.played)
            assertEquals(1,channel.resumeCalls)
            assertTrue(channel.playing)
        } finally {
            AdhanManager.channel=null; AdhanManager.clockOverride=null; AdhanManager.audioFactory=null
            ctx.getSharedPreferences("adhan-settings",Context.MODE_PRIVATE).edit().remove("last_played").apply()
        }
    }

    @Test fun adhanPickerAndPlaybackWorkInAllSixThemes(){
        // 6 visible options: Royal Blue, Sunset Prayer, Harak, Atlas, Graphite, Aurora.
        data class ThemeCase(val name:String,val theme:String,val homeTheme:String,val atlas:Boolean)
        val cases=listOf(
            ThemeCase("royal","royal","classic",false),
            ThemeCase("prayer","royal","prayer",false),
            ThemeCase("harak","harak","classic",false),
            ThemeCase("graphite","graphite","classic",false),
            ThemeCase("aurora","aurora","classic",false),
            ThemeCase("atlas",Atlas.ID,"classic",true)
        )
        assertEquals(6,cases.size)
        assertEquals(5,AdhanVoices.ALL.size)
        cases.forEachIndexed{idx,c ->
            val ctx=RuntimeEnvironment.getApplication()
            resetAdhan(ctx)
            // Vary the chosen voice per theme so persistence is proved, not just default.
            val target=(idx+1)%AdhanVoices.ALL.size
            val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
            val activity=controller.get()
            val s=activity.screen
            try{
                s.provider.testMode=true
                s.theme=c.theme
                s.homeTheme=c.homeTheme
                controller.start().resume().visible()
                shadowOf(Looper.getMainLooper()).idle()
                s.openThemes()
                shadowOf(Looper.getMainLooper()).idle()
                layout(s)
                if(c.atlas){
                    val toggle=s.findViewWithTag<TextView>("atlas-adhan-toggle")
                    assertNotNull("atlas toggle in ${c.name}",toggle)
                    assertTrue(toggle!!.text.toString().contains("تفعيل أذان الصلاة"))
                    val rows=(0..4).map{i->
                        val r=s.findViewWithTag<TextView>("atlas-adhan-voice-$i")
                        assertNotNull("atlas voice $i in ${c.name}",r)
                        assertTrue(r!!.text.toString().contains(AdhanVoices.ALL[i].label))
                        r
                    }
                    assertEquals(5,rows.size)
                    rows[target].performClick()
                    shadowOf(Looper.getMainLooper()).idle()
                    assertEquals(target,AdhanPrefs.voiceIndex(activity))
                    val after=s.findViewWithTag<TextView>("atlas-adhan-voice-$target")
                    assertNotNull(after)
                    assertTrue(after!!.text.toString().contains("✓"))
                } else {
                    val prefix=if(c.theme=="harak")"harak-"else"theme-" // harak settings tags use the harak- prefix
                    val toggle=s.findViewWithTag<TextView>(prefix+"adhan-toggle")
                    assertNotNull("toggle in ${c.name}",toggle)
                    assertTrue(toggle!!.text.toString().contains("تفعيل أذان الصلاة"))
                    val voiceBtn=s.findViewWithTag<TextView>(prefix+"adhan-voice")
                    assertNotNull("voice button in ${c.name}",voiceBtn)
                    assertTrue("default label in ${c.name}: ${voiceBtn!!.text}",voiceBtn.text.toString().contains(AdhanVoices.ALL[0].label))
                    voiceBtn.performClick()
                    shadowOf(Looper.getMainLooper()).idle()
                    val dialog=ShadowAlertDialog.getLatestAlertDialog()
                    assertNotNull("picker dialog in ${c.name}",dialog)
                    assertTrue("dialog showing in ${c.name}",dialog.isShowing)
                    val lv=dialog.listView
                    assertNotNull(lv)
                    assertEquals("5 voices in dialog ${c.name}",5,lv.adapter.count)
                    assertEquals(AdhanVoices.labels().toList(),(0 until lv.adapter.count).map{lv.adapter.getItem(it).toString()})
                    assertEquals(0,lv.checkedItemPosition)
                    lv.performItemClick(null,target,target.toLong())
                    shadowOf(Looper.getMainLooper()).idle()
                    assertEquals("persisted in ${c.name}",target,AdhanPrefs.voiceIndex(activity))
                    // Dialog dismisses and the settings rebuild shows the new label.
                    assertFalse("dialog dismissed in ${c.name}",dialog.isShowing)
                    layout(s)
                    val updated=s.findViewWithTag<TextView>(prefix+"adhan-voice")
                    assertNotNull("updated voice button in ${c.name}",updated)
                    assertTrue("updated label in ${c.name}: ${updated!!.text}",updated.text.toString().contains(AdhanVoices.ALL[target].label))
                }
                // Screenshot evidence for at least royal + atlas (we capture all 6).
                shot(s,"build/test-artifacts/adhan-all-themes/${c.name}-5-voices.png")
                // Playback at prayer time must work with the voice chosen in this theme.
                verifyPlayback(activity,target,c.name)
                // Switching themes must keep the same persisted choice (shared prefs).
                assertEquals(target,AdhanPrefs.voiceIndex(activity))
            } finally {
                controller.pause().stop().destroy()
                AdhanManager.channel=null; AdhanManager.clockOverride=null; AdhanManager.audioFactory=null
            }
        }
    }
}
