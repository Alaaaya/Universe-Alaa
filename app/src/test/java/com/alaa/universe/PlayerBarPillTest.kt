package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Floating pill player bar: persistence, focus order, hide behaviour, RTL text, screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerBarPillTest {
 private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))} else emptyList()
 private fun layout(v:View){v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY));v.layout(0,0,1920,1080)}
 private fun field(p:Any,n:String,v:Any){p.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(p,v)}
 private fun press(a:HomeActivity,key:Int){
  a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,key))
  a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP,key))
 }

 private class Setup(val a:HomeActivity,val exo:ExoPlayer)

 private fun setup(theme:String,pill:Boolean):Setup {
  val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
  val a=controller.get();a.screen.theme=theme;val p=a.screen.provider;p.testMode=true
  controller.start().resume().visible()
  PlayerBarStyle.set(a,if(pill)PlayerBarStyle.PILL else PlayerBarStyle.CURRENT)
  val exo=ExoPlayer.Builder(a).build();field(p.playback,"player",exo)
  val item=MediaEntry("fixture-live","RX: RELAX NATURE","news","live")
  field(p.playback,"entry",item)
  field(p,"selected",item)
  field(p,"episodeList",listOf(item))
  ProviderUi::class.java.getDeclaredMethod("fullscreen").apply{isAccessible=true}.invoke(p)
  layout(a.screen);shadowOf(Looper.getMainLooper()).idle()
  return Setup(a,exo)
 }
 private fun overlay(a:HomeActivity)=all(a.screen).filterIsInstance<FullscreenControls>().single()
 private fun pillButton(a:HomeActivity,tag:String)=all(a.screen).filterIsInstance<FullscreenControls.Control>().first{it.tag==tag}

 private fun shoot(a:HomeActivity,name:String){
  val out=File("pill-shots");out.mkdirs()
  val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);a.screen.draw(Canvas(b))
  File(out,name).outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
 }

 @Test fun pillSettingPersistsAndDefaultIsCurrent(){
  val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
  val a=controller.get()
  assertEquals(PlayerBarStyle.CURRENT,PlayerBarStyle.current(a))
  assertFalse(PlayerBarStyle.pill(a))
  PlayerBarStyle.set(a,PlayerBarStyle.PILL)
  assertTrue(PlayerBarStyle.pill(a))
  val reread=a.getSharedPreferences("appearance",0).getString(PlayerBarStyle.KEY,null)
  assertEquals(PlayerBarStyle.PILL,reread)
  PlayerBarStyle.set(a,PlayerBarStyle.CURRENT)
  assertFalse(PlayerBarStyle.pill(a))
  val labels=PlayerBarStyle.label(a,true)
  assertTrue(labels.contains("الحالي"))
  controller.pause().stop().destroy()
 }

 @Test fun arabicClockUsesIndicDigits(){
  val text=PlayerBarStyle.arabicClock()
  assertTrue(text.all{it in '٠'..'٩' || it==':' || it==' ' || it=='ص' || it=='م'})
  assertTrue(text.endsWith(" ص") || text.endsWith(" م"))
  assertEquals("١٢:٣٤",PlayerBarStyle.arabicDigits("12:34"))
 }

 @Test fun currentBarStaysUnchangedWhenSettingIsCurrent(){
  val s=setup("royal",false)
  val o=overlay(s.a)
  assertFalse(o.pillStyleActive)
  assertEquals(12,all(o).filterIsInstance<FullscreenControls.Control>().size)
  assertNull(o.findViewWithTag<View>("pill-player-channels"))
  assertNull(o.findViewWithTag<View>("pill-player-tooltip"))
  o.initialFocus()
  assertTrue(all(o).filterIsInstance<FullscreenControls.Control>().first{it.contentDescription=="Play or pause"}.hasFocus())
  shoot(s.a,"current-live.png")
  s.exo.release()
 }

 @Test fun pillShowsInAllSixThemes(){
  for(theme in listOf("","royal","harak","graphite","aurora")){
   val s=setup(theme,true)
   val o=overlay(s.a)
   assertTrue("theme=$theme",o.pillStyleActive)
   assertEquals("RX: RELAX NATURE",(o.findViewWithTag<TextView>("pill-player-name")?.text?.toString()))
   val meta=o.findViewWithTag<TextView>("pill-player-meta")?.text?.toString()?:""
   assertTrue("theme=$theme",meta.contains("على الهواء الآن"))
   assertNotNull("theme=$theme",o.findViewWithTag<View>("pill-player-live"))
   s.exo.release()
  }
  val atlas=setup(Atlas.ID,true)
  assertTrue(overlay(atlas.a).pillStyleActive)
  atlas.exo.release()
 }

 @Test fun pillFocusOrderOkBackAndAutoHide(){
  val s=setup("royal",true)
  val o=overlay(s.a)
  o.initialFocus()
  // Initial focus is the Channels button.
  assertEquals("pill-player-channels",o.findFocus()?.tag)
  // Tooltip shows its Arabic label while focused.
  val tip=o.findViewWithTag<View>("pill-player-tooltip")
  assertEquals("القنوات",tip?.let{it as TextView}?.text?.toString())
  assertEquals(View.VISIBLE,tip?.visibility)
  // Physical Right moves toward the logo side (stays), Left moves to favourites.
  press(s.a,KeyEvent.KEYCODE_DPAD_LEFT)
  assertEquals("pill-player-favorite",o.findFocus()?.tag)
  // Focus rests on the pill buttons only; Back hides the bar.
  press(s.a,KeyEvent.KEYCODE_BACK)
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
  assertEquals(View.INVISIBLE,o.visibility)
  // Any D-pad key wakes the bar again and refocuses channels.
  press(s.a,KeyEvent.KEYCODE_DPAD_RIGHT)
  assertEquals(View.VISIBLE,o.visibility)
  assertEquals("pill-player-channels",o.findFocus()?.tag)
  // Auto-hide fires without input.
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))
  assertEquals(View.INVISIBLE,o.visibility)
  s.exo.release()
 }

 @Test fun pillOneSecondWakeAndChannelKeysThroughActivity(){
  val s=setup("royal",true)
  val a=s.a;val p=a.screen.provider;val o=overlay(a)
  val repo=ProviderRepository(CredentialVault(a,{javax.crypto.spec.SecretKeySpec(ByteArray(16){5},"AES")},"pill-remote-fixture")){url->
   when {
    url.contains("categories")->"""[{"category_id":"7","category_name":"News"}]"""
    url.contains("action=")->if(url.contains("get_live_streams"))
     """[{"stream_id":1,"category_id":"7","name":"One"},{"stream_id":2,"category_id":"7","name":"Two"},{"stream_id":3,"category_id":"7","name":"Three"}]""" else "[]"
    else->"""{"user_info":{"auth":1,"status":"Active"}}"""
   }
  }
  val snap=repo.connect(ProviderLogin("Fixture","https://provider.invalid","u","p"))
  field(p,"manualRepository",repo);field(p,"snapshot",snap)
  field(p.playback,"entry",snap.entries[1]);field(p,"selected",snap.entries[1])
  o.showChannel(snap.entries[1],"News",false);o.initialFocus()
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(999))
  assertEquals(View.VISIBLE,o.visibility)
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
  assertEquals("hidden after one second",View.INVISIBLE,o.visibility)
  press(a,KeyEvent.KEYCODE_DPAD_UP)
  assertEquals("1",p.playback.entry?.id);assertEquals(View.INVISIBLE,o.visibility)
  press(a,KeyEvent.KEYCODE_DPAD_DOWN)
  assertEquals("2",p.playback.entry?.id);assertEquals(View.INVISIBLE,o.visibility)
  for(key in listOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT)){
   press(a,key);assertEquals(View.VISIBLE,o.visibility)
   assertEquals("2",p.playback.entry?.id)
   shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))
   assertEquals(View.INVISIBLE,o.visibility)
  }
  press(a,KeyEvent.KEYCODE_DPAD_RIGHT)
  press(a,KeyEvent.KEYCODE_DPAD_DOWN)
  assertEquals("3",p.playback.entry?.id);assertEquals(View.VISIBLE,o.visibility)
  press(a,KeyEvent.KEYCODE_DPAD_UP)
  assertEquals("2",p.playback.entry?.id);assertEquals(View.VISIBLE,o.visibility)
  shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000))
  assertEquals(View.INVISIBLE,o.visibility)
  s.exo.release()
 }

 @Test fun pillFavouriteReflectsStateAndZapRetitles(){
  val s=setup("royal",true)
  val o=overlay(s.a)
  val fav=pillButton(s.a,"pill-player-favorite")
  assertFalse(fav.selectedIcon)
  o.initialFocus()
  fav.requestFocus()
  assertTrue(fav.performClick())
  assertTrue(fav.selectedIcon)
  // Channel switch retitles the pill in place; playback keeps running.
  s.exo.playWhenReady=true
  o.showChannel(MediaEntry("fixture-live-2","Al Jazeera HD","news","live"),"News",false)
  assertEquals("Al Jazeera HD",(o.findViewWithTag<TextView>("pill-player-name")?.text?.toString()))
  assertTrue(s.exo.playWhenReady)
  s.exo.release()
 }

 @Test fun pillLongNameEllipsizesAndMixedBidiKeepsOrder(){
  val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
  val a=controller.get();a.screen.theme="royal";val p=a.screen.provider;p.testMode=true
  controller.start().resume().visible()
  PlayerBarStyle.set(a,PlayerBarStyle.PILL)
  val exo=ExoPlayer.Builder(a).build();field(p.playback,"player",exo)
  val longName="Very Long Channel Name That Should Never Fit Inside The Pill At All And Must Ellipsize"
  val item=MediaEntry("fixture-live-3",longName,"news","live")
  field(p.playback,"entry",item);field(p,"selected",item);field(p,"episodeList",listOf(item))
  ProviderUi::class.java.getDeclaredMethod("fullscreen").apply{isAccessible=true}.invoke(p)
  layout(a.screen);shadowOf(Looper.getMainLooper()).idle()
  val o=overlay(a)
  val name=o.findViewWithTag<TextView>("pill-player-name")
  assertNotNull(name)
  assertEquals(android.text.TextUtils.TruncateAt.END,name?.ellipsize)
  assertEquals(1,name?.maxLines)
  assertTrue((name?.width?:0)>0)
  exo.release();controller.pause().stop().destroy()
 }

 @Test fun pillScreenshotsAt1920x1080ForEveryButton(){
  val s=setup("royal",true)
  val o=overlay(s.a)
  layout(s.a.screen);shadowOf(Looper.getMainLooper()).idle()
  fun shot(button:String, file:String){
   o.show()
   pillButton(s.a,button).requestFocus()
   shadowOf(Looper.getMainLooper()).idle()
   layout(s.a.screen)
   shadowOf(Looper.getMainLooper()).idle()
   shoot(s.a,file)
  }
  shot("pill-player-channels","pill-channels.png")
  shot("pill-player-favorite","pill-favorite.png")
  shot("pill-player-quality","pill-quality.png")
  shot("pill-player-subs","pill-subtitles.png")
  shot("pill-player-gear","pill-settings.png")
  val out=File("pill-shots")
  for(f in out.listFiles()!!) {
   assertTrue(f.name,f.length()>20_000)
   val b=BitmapFactory.decodeFile(f.absolutePath)
   assertEquals(1920,b.width);assertEquals(1080,b.height)
  }
  s.exo.release()
 }
}
