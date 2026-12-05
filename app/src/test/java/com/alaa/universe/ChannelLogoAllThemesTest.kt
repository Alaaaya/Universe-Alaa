package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
class ChannelLogoAllThemesTest {
 private fun set(p:ProviderUi,name:String,value:Any){ProviderUi::class.java.getDeclaredField(name).apply{isAccessible=true}.set(p,value)}
 private class Case(val name:String,val theme:String,val home:String)
 private val cases=listOf(
  Case("royal","royal","classic"),
  Case("prayer","royal","prayer"),
  Case("harak","harak","classic"),
  Case("atlas",Atlas.ID,"classic"),
  Case("graphite","graphite","classic"),
  Case("aurora","aurora","classic"),
 )
 private fun entries()=listOf(
  MediaEntry("c1","قناة شمال","c","live",icon="https://example.test/logo/c1.png"),
  MediaEntry("c2","قناة جنوب","c","live",icon="https://example.test/logo/c2.png"),
  MediaEntry("c3","قناة شرق","c","live",icon="https://example.test/logo/c3.png"),
  MediaEntry("c4","قناة بلا شعار","c","live",icon=""),
 )
 private fun layout(v:View){
  v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
  v.layout(0,0,1920,1080)
 }
 private fun snapshot() = ProviderSnapshot("Test library",null,entries(),listOf(MediaCategory("c","قنوات","live")))

 @Test fun everyThemeShowsEachChannelsOwnLogoAndKeepsNameOnFallback(){
  for(c in cases){
   val act=Robolectric.buildActivity(HomeActivity::class.java).create()
   val s=act.get().screen
   try{
    s.theme=c.theme; s.homeTheme=c.home
    val p=s.provider; p.testMode=true
    set(p,"snapshot",snapshot())
    p.browse("live")
    val prefix=if(c.theme==Atlas.ID)"atlas-channel-logo-" else "channel-logo-"
    val seen=mutableSetOf<String>()
    for(e in entries()){
     val badge=s.findViewWithTag<ImageView>(prefix+e.id)
     assertNotNull("${c.name}: badge for ${e.id}",badge)
     val url=badge!!.getTag(ChannelLogo.KEY_URL) as? String
     assertEquals("${c.name}: logo url for ${e.id}",e.icon.trim(),url)
     seen.add(url!!)
     assertNotNull("${c.name}: fallback placeholder for ${e.id}",badge.drawable)
     // Channel name stays visible beside its own logo (fallback keeps the name too)
     val rowTag=if(c.theme==Atlas.ID)"atlas-entry-${e.id}" else "provider-entry-${e.id}"
     val row=s.findViewWithTag<View>(rowTag) as? TextView
     assertNotNull("${c.name}: row for ${e.id}",row)
     if(c.theme==Atlas.ID) assertEquals(e.name,row!!.contentDescription) else assertEquals(e.name,row!!.text.toString())
    }
    // Distinct channels render distinct logo URLs (blank fallback is the empty one)
    assertEquals(setOf("https://example.test/logo/c1.png","https://example.test/logo/c2.png","https://example.test/logo/c3.png",""),seen)
    // Screenshots for each theme (badges show placeholder; Glide network is not exercised under Robolectric)
    val out=File("build/test-artifacts/channel-logos").apply{mkdirs()}
    layout(s)
    val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
    s.draw(Canvas(b))
    File(out,"${c.name}-browse.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()
   } finally { act.destroy() }
  }
 }

 @Test fun overlayDrawerShowsEachChannelsOwnLogo(){
  val act=Robolectric.buildActivity(HomeActivity::class.java).setup()
  val s=act.get().screen
  try{
   val p=s.provider; p.testMode=true
   val chans=entries()
   // Generic drawer binder, exactly as openChannelList wires it for non-Atlas themes
   val bind=ProviderUi::class.java.declaredMethods.first{it.name=="bindChannelLogo"&&it.parameterCount==4}.apply{isAccessible=true}
   val binder: (MediaEntry,ImageView)->Unit = { e,img -> bind.invoke(p,e,img,0xffffffff.toInt(),64) }
   val overlay=ChannelOverlay(act.get(),chans,"c1",0xffffffff.toInt(),{},{},atlasLogo=null,roomy=false,bindLogo=binder)
   act.get().setContentView(overlay)
   for((i,e) in chans.withIndex()){
    val badge=overlay.findViewWithTag<ImageView>("channel-overlay-logo-$i")
    assertNotNull("drawer badge $i",badge)
    assertEquals(e.icon.trim(),badge!!.getTag(ChannelLogo.KEY_URL) as? String)
    assertNotNull(badge.drawable)
   }
   val out=File("build/test-artifacts/channel-logos").apply{mkdirs()}
   layout(overlay)
   val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
   overlay.draw(Canvas(b))
   File(out,"drawer-generic.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()
  } finally { act.destroy() }
 }

 @Test fun atlasDrawerShowsEachChannelsOwnLogo(){
  val act=Robolectric.buildActivity(HomeActivity::class.java).setup()
  val s=act.get().screen
  try{
   val p=s.provider; p.testMode=true
   val chans=entries()
   val bind=ProviderUi::class.java.declaredMethods.first{it.name=="bindAtlasChannelLogo"&&it.parameterCount==4}.apply{isAccessible=true}
   val binder: (MediaEntry,ImageView)->Unit = { e,img -> bind.invoke(p,e,img,0xffe9bd70.toInt(),80) }
   val overlay=ChannelOverlay(act.get(),chans,"c1",0xffe9bd70.toInt(),{},{},atlasLogo=binder,roomy=false)
   act.get().setContentView(overlay)
   for((i,e) in chans.withIndex()){
    val badge=overlay.findViewWithTag<ImageView>("atlas-drawer-logo-$i")
    assertNotNull("atlas drawer badge $i",badge)
    assertEquals(e.icon.trim(),badge!!.getTag(ChannelLogo.KEY_URL) as? String)
    assertNotNull(badge.drawable)
   }
   val out=File("build/test-artifacts/channel-logos").apply{mkdirs()}
   layout(overlay)
   val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
   overlay.draw(Canvas(b))
   File(out,"drawer-atlas.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)};b.recycle()
  } finally { act.destroy() }
 }
}
