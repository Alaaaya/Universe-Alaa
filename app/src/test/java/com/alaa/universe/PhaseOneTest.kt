package com.alaa.universe
import android.graphics.*
import android.view.*
import android.os.Looper
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import java.io.File
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhaseOneTest {
 private fun activity()=Robolectric.buildActivity(HomeActivity::class.java).setup().visible().get().also{it.screen.theme="royal";it.screen.previewFixtures=true;it.screen.provider.testMode=true;it.screen.fixedClock="19:42";it.screen.home();layout(it)}
 private fun layout(a:HomeActivity){a.screen.measure(View.MeasureSpec.makeMeasureSpec(1920,1073741824),View.MeasureSpec.makeMeasureSpec(1080,1073741824));a.screen.layout(0,0,1920,1080);shadowOf(Looper.getMainLooper()).idle()}
 private fun key(a:HomeActivity,c:Int){a.dispatchKeyEvent(KeyEvent(0,c));a.dispatchKeyEvent(KeyEvent(1,c));layout(a)}
 private fun shot(a:HomeActivity,n:String){layout(a);val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);a.screen.draw(Canvas(b));val out=File("build/test-artifacts/red-shots").apply{mkdirs()};File(out,"$n.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}}

 @Test fun prayerTheme(){
  val a=activity()
  // Synthetic, deterministic confData avoids depending on an untracked external HTML scrape.
  val row=org.json.JSONArray().put("05:00").put("06:00").put("12:00").put("15:00").put("18:00").put("20:00")
  val calendar=org.json.JSONArray();repeat(10){calendar.put(org.json.JSONObject())};calendar.put(9,org.json.JSONObject().put("29",row))
  val fixture=org.json.JSONObject().put("times",org.json.JSONArray().put("05:00").put("12:00").put("15:00").put("18:00").put("20:00")).put("calendar",calendar)
  val config=PrayerTimes.extract("<script>var confData = $fixture;</script>")
  val key=PrayerTimes.date()
  assertEquals(5,PrayerTimes.times(config,key,key)!!.size)
  a.getSharedPreferences("prayer-cache",0).edit().putString("config",config.toString()).putString("date",key).commit()
  assertNotNull(PrayerTimes.snapshot(a))
  assertEquals(5,PrayerTimes.times(config,"2026-10-29","2026-10-28")!!.size)
  assertNull(PrayerTimes.times(org.json.JSONObject("{}"),key,key))
  a.screen.homeTheme="prayer";a.screen.fixedClock=null;a.screen.home();layout(a)
  val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);a.screen.draw(Canvas(b))
  File("build/test-artifacts/prayer-theme").apply{mkdirs()};File("build/test-artifacts/prayer-theme/home.png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
  val stage=a.screen.getChildAt(0) as android.view.ViewGroup
  val settings=(0 until stage.childCount).map{stage.getChildAt(it)}.first{it.contentDescription=="الإعدادات" // prayer home tiles are Arabic (Step 4)}
  assertTrue(settings.requestFocus());key(a,23);assertEquals("themes",a.screen.page);a.finish()
 }
 @Test fun redAllScreens(){
  val a=activity();a.screen.theme="red";a.screen.home();assertEquals("red",a.screen.theme)
  shot(a,"home");a.screen.categories();shot(a,"categories");a.screen.live();shot(a,"channels")
  a.screen.catalogue(false);shot(a,"movies");a.screen.movieDetail();shot(a,"movie-detail")
  a.screen.catalogue(true);shot(a,"series");a.screen.seriesDetail();shot(a,"series-detail")
  for(theme in listOf("gold","blue")){a.screen.theme=theme;a.screen.home();assertEquals(theme,a.screen.theme)}
  a.finish()
 }
 @Test fun moviesAndSeriesScreens(){
  val a=activity();a.screen.catalogue(false);shot(a,"movies");key(a,23);assertEquals("movie-detail",a.screen.page);shot(a,"movie-detail");assertTrue(a.screen.back())
  a.screen.catalogue(true);shot(a,"series");key(a,23);assertEquals("series-detail",a.screen.page);shot(a,"series-detail")
  key(a,22);assertNotNull(a.screen.findFocus());a.finish()
 }
 @Test fun homeNavigationAndThemes(){
  val a=activity();assertEquals("royal",a.screen.theme);shot(a,"home-en");shot(a,"home-gold")
  val labels=mutableSetOf(a.screen.findFocus()?.contentDescription.toString())
  repeat(5){key(a,22);labels.add(a.screen.findFocus()?.contentDescription.toString())}
  assertEquals(6,labels.size)
  a.screen.arabic=true;a.screen.home();shot(a,"home-ar")
  assertEquals(View.LAYOUT_DIRECTION_LTR,a.screen.layoutDirection)
  a.screen.theme="gold";a.screen.home();shot(a,"legacy-gold");a.finish()
 }
 @Test fun categoriesAndChannels(){
  val a=activity();key(a,23);assertEquals("categories",a.screen.page);shot(a,"categories-en")
  repeat(3){key(a,20)};shot(a,"categories-focused");key(a,23)
  assertEquals("live",a.screen.page);shot(a,"channels-category");a.screen.categories();layout(a);repeat(3){key(a,19)};key(a,23);shot(a,"channels-en")
  assertTrue(a.screen.back());assertEquals("categories",a.screen.page)
  assertTrue(a.screen.back());assertEquals("home",a.screen.page)
  a.screen.arabic=true;a.screen.categories();shot(a,"categories-ar");a.screen.live();shot(a,"channels-ar");a.finish()
 }
 @Test fun scrollAndFullscreen(){
  val a=activity();a.screen.live();layout(a)
  val labels=mutableSetOf(a.screen.findFocus()?.contentDescription)
  repeat(15){key(a,20);labels.add(a.screen.findFocus()?.contentDescription)}
  assertEquals(16,labels.size);shot(a,"channels-scrolled")
  key(a,23);key(a,23);assertTrue(a.screen.fullscreen);assertTrue(a.screen.back())
  key(a,22);key(a,23);a.finish()
 }
}
