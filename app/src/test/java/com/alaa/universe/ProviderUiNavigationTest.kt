package com.alaa.universe

import android.view.KeyEvent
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
class ProviderUiNavigationTest {
 private fun set(p:ProviderUi,name:String,value:Any){ProviderUi::class.java.getDeclaredField(name).apply{isAccessible=true}.set(p,value)}
 private fun get(p:ProviderUi,name:String)=ProviderUi::class.java.getDeclaredField(name).apply{isAccessible=true}.get(p)
 private fun render(p:ProviderUi){ProviderUi::class.java.getDeclaredMethod("renderEpisodes").apply{isAccessible=true}.invoke(p)}
 private fun scenario(test:(UniverseScreen,ProviderUi)->Unit){
  val c=Robolectric.buildActivity(HomeActivity::class.java).create()
  val s=c.get().screen;s.theme="royal";val p=s.provider;p.testMode=true
  try{test(s,p)}finally{c.destroy()}
 }
 private fun buttons(s:UniverseScreen):List<TextView>{val g=s.getChildAt(0) as ViewGroup;return (0 until g.childCount).map{g.getChildAt(it)}.filterIsInstance<TextView>().filter{it.isFocusable}}
 private fun episodes(n:Int)= (1..n).map{MediaEntry("$it","Episode $it","c","episode",season=it)}
 @Test fun atlasSeriesCardOpensEpisodesRestoredFromM3u()=scenario{s,p->
  val context=org.robolectric.RuntimeEnvironment.getApplication()
  val vault=CredentialVault(context,{javax.crypto.spec.SecretKeySpec(ByteArray(16){5},"AES")},"atlas-series-test")
  val fixture="""
    #EXTM3U
    #EXTINF:-1 group-title="Drama",North Sea S01E02
    https://example.test/series/test/test/2.mp4
    #EXTINF:-1 group-title="Drama",North Sea S01E01
    https://example.test/series/test/test/1.mp4
  """.trimIndent()
  try {
    ProviderRepository(vault){fixture}.connect(ProviderLogin("Mixed","",m3uUrl="https://example.test/list"))
    val restored=ProviderRepository(vault){error("Opening M3U episodes must not call the network")}
    val snapshot=restored.cached()!!
    set(p,"manualRepository",restored);set(p,"snapshot",snapshot)
    s.theme=Atlas.ID
    s.catalogue(true)
    val key=snapshot.entries.first { it.kind=="series" }.id
    val stage=s.getChildAt(0) as ViewGroup
    val card=stage.findViewWithTag<android.view.View>("atlas-entry-$key")
    assertEquals("North Sea", card.contentDescription)
    assertTrue(card.performClick())
    @Suppress("UNCHECKED_CAST")
    val worker=get(p,"worker") as java.util.concurrent.ExecutorService
    worker.submit {}.get(10,java.util.concurrent.TimeUnit.SECONDS)
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    assertEquals("series-detail",s.page)
    assertEquals(listOf("North Sea S01E01","North Sea S01E02"), buttons(s).map{it.text.toString()}.filter{it.startsWith("North Sea S")})
  } finally { vault.clear() }
 }
 @Test fun cachedRefreshCannotReplaceFullscreenPlayer()=scenario{s,p->
  s.home();val original=s.getChildAt(0)
  set(p,"episodeList",episodes(12));set(p,"full",true)
  render(p);assertSame(original,s.getChildAt(0));assertEquals(true,get(p,"full"))
 }
 @Test fun foregroundRecoveryLeavesReleasedFullscreen()=scenario{s,p->
  set(p,"full",true);p.stop()
  assertEquals(false,get(p,"full"));assertEquals("home",s.page)
  assertNull(p.playback.player);assertEquals(1,get(p,"detailGeneration"))
 }
 @Test fun seasonPagingKeepsFocusInSeasons()=scenario{s,p->
  set(p,"episodeList",episodes(13));render(p)
  val tenth=buttons(s).first{it.text=="Season 10"};tenth.requestFocus()
  assertTrue(tenth.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
  assertEquals(1,get(p,"seasonOffset"))
  assertTrue(buttons(s).first{it.text=="Season 11"}.hasFocus())
 }
 @Test fun modernBrowseKeepsFocusAndLivePreviewOnRedraw()=scenario{s,p->
  s.theme="aurora";s.arabic=true
  set(p,"snapshot",ProviderSnapshot("Test library",null,
   (1..16).flatMap{listOf(MediaEntry("$it","قناة $it","c","live"),MediaEntry("$it","فيلم $it","c","movie"))},
   listOf(MediaCategory("c","فئة","live"),MediaCategory("c","فئة","movie"))))
  p.browse("live")
  fun view(tag:String)=s.findViewWithTag<android.view.View>(tag)
  val preview=view("provider-preview")
  assertNotNull(preview)
  assertTrue(view("provider-category-c").requestFocus())
  p.browse("live")
  assertSame(preview,view("provider-preview"))
  assertTrue(view("provider-category-c").hasFocus())
  val stage=s.getChildAt(0) as ViewGroup
  val labels=(0 until stage.childCount).mapNotNull{(stage.getChildAt(it) as? TextView)?.text?.toString()}
  assertTrue(labels.contains("اختر قناة لبدء المشاهدة"))
  assertFalse(labels.any{it.contains("Hold OK")||it.contains("Select a channel")})
  p.browse("movie")
  val movieButtons=buttons(s).filter{(it.tag as? String)?.startsWith("provider-entry-")==true}
  assertEquals(10,movieButtons.size)
  assertEquals(movieButtons[4].id,movieButtons[4].nextFocusRightId)
  assertEquals(movieButtons[5].id,movieButtons[0].nextFocusDownId)
  assertTrue(movieButtons[8].requestFocus())
  assertTrue(movieButtons[8].dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_DOWN)))
  assertEquals(10,get(p,"offset"))
  assertTrue((s.findFocus()?.tag as? String)?.startsWith("provider-entry-")==true)
 }
 @Test fun shorterOfflineSeriesClampsStaleOffset()=scenario{s,p->
  set(p,"episodeList",episodes(2));set(p,"seasonOffset",30);set(p,"episodeOffset",30);render(p)
  assertEquals(0,get(p,"seasonOffset"));assertEquals(0,get(p,"episodeOffset"))
  assertTrue(buttons(s).any{it.text=="Season 1"});assertTrue(buttons(s).any{it.text=="Episode 1"})
 }
}
