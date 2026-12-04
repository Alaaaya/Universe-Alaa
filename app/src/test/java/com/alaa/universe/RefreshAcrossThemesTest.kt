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

/** Regression for the full app's browse-refresh fix. No provider or real device is involved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
class RefreshAcrossThemesTest {
 private fun set(p:ProviderUi,name:String,value:Any) = ProviderUi::class.java.getDeclaredField(name).apply{isAccessible=true}.set(p,value)
 private fun redraw(p:ProviderUi) = ProviderUi::class.java.getDeclaredMethod("redrawBrowsePage").apply{isAccessible=true}.invoke(p)
 private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup) (0 until v.childCount).flatMap{views(v.getChildAt(it))} else emptyList()
 private fun texts(v:View)=views(v).filterIsInstance<TextView>().map{it.text.toString()}
 private fun snapshot(after:Boolean):ProviderSnapshot {
  val prefix=if(after) "NEW" else "OLD"
  val entries=listOf(MediaEntry("l", "${prefix} LIVE CHANNEL", "c", "live"),MediaEntry("m", "${prefix} MOVIE", "c", "movie"),MediaEntry("s", "${prefix} SERIES", "c", "series"))
  return ProviderSnapshot("fixture", null, entries, listOf("live","movie","series").map{MediaCategory("c","${prefix} CATEGORY",it)})
 }
 @Test fun refreshedListsStayOnTheirPageAndShowNewEntriesAcrossThemes(){
  val themes=listOf("red","gold","blue","royal","harak",Atlas.ID)
  for(theme in themes) for(kind in listOf("live","movie","series")) {
   val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
   val s=controller.get().screen; val p=s.provider; p.testMode=true
   try {
    s.theme=theme; s.homeTheme="classic"; set(p,"snapshot",snapshot(false))
    if(kind=="live") s.live() else s.catalogue(kind=="series")
    val page=s.page
    val old=if(kind=="live") "OLD LIVE CHANNEL" else if(kind=="movie") "OLD MOVIE" else "OLD SERIES"
    val updated=old.replace("OLD","NEW")
    assertTrue("$theme $kind initial item missing", texts(s).contains(old))
    set(p,"snapshot",snapshot(true)); redraw(p)
    assertEquals("$theme $kind changed page",page,s.page)
    assertTrue("$theme $kind refreshed item missing: ${texts(s)}",texts(s).contains(updated))
    assertFalse("$theme $kind stale item remains",texts(s).contains(old))
   } finally {controller.destroy()}
  }
 }
 @Test fun redrawDoesNotReplaceFullscreenOrOtherPages(){
  for(theme in listOf("red","gold","blue","royal","harak",Atlas.ID)) {
   val controller=Robolectric.buildActivity(HomeActivity::class.java).create(); val s=controller.get().screen;val p=s.provider;p.testMode=true
   try {
    s.theme=theme;s.homeTheme="classic";set(p,"snapshot",snapshot(false));s.live()
    set(p,"full",true); val playerPage=s.getChildAt(0);set(p,"snapshot",snapshot(true));redraw(p)
    assertSame("$theme full screen should not be replaced",playerPage,s.getChildAt(0))
    set(p,"full",false);s.openThemes(); val settings=s.getChildAt(0);redraw(p)
    assertEquals("themes",s.page);assertSame("$theme settings should not be replaced",settings,s.getChildAt(0))
   } finally {controller.destroy()}
  }
 }
 @Test fun refreshedCategoryPickerShowsNewCategoryAcrossNonAtlasThemes(){
  for(theme in listOf("red","gold","blue","royal","harak")) {
   val controller=Robolectric.buildActivity(HomeActivity::class.java).create(); val s=controller.get().screen;val p=s.provider;p.testMode=true
   try {
    s.theme=theme;s.homeTheme="classic";set(p,"snapshot",snapshot(false));s.categories()
    assertEquals("categories",s.page);assertTrue("$theme initial category missing",texts(s).any{it.contains("OLD CATEGORY")})
    set(p,"snapshot",snapshot(true));redraw(p)
    assertEquals("categories",s.page);assertTrue("$theme refreshed category missing",texts(s).any{it.contains("NEW CATEGORY")});assertFalse(texts(s).any{it.contains("OLD CATEGORY")})
   } finally {controller.destroy()}
  }
 }
}
