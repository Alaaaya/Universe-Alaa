package com.alaa.universe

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
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeriesMoviesSelectionUiTest {
    private fun setField(p:Any,n:String,v:Any){p.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(p,v)}
    private fun getField(p:Any,n:String):Any?{val f=p.javaClass.getDeclaredField(n).apply{isAccessible=true};return f.get(p)}
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))} else emptyList()
    private fun shot(v:View,path:String){
        v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1920,1080)
        val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(path).parentFile?.mkdirs()
        File(path).outputStream().use{assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it))}
        b.recycle()
    }

    private fun scenario(theme:String, kind:String, categoryTag:String, allTag:String,
                         categoryId:String, expectedIds:Set<String>, out:String){
        val c=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val s=c.get().screen
        s.theme=theme
        val p=s.provider
        p.testMode=true
        val entries = listOf(
            MediaEntry("e1","Series Alpha","prim",kind,categoryIds=setOf("prim","ev77")),
            MediaEntry("e2","Series Beta","prim",kind,categoryIds=setOf("prim","ev77")),
            MediaEntry("e3","Series Gamma","ev77",kind),
            MediaEntry("e4","Other One","news",kind)
        )
        val cats = listOf(
            MediaCategory("prim","UK| PPV",kind),
            MediaCategory("ev77","UK| PPV EVENT 77",kind),
            MediaCategory("news","UK| News",kind)
        )
        setField(p,"snapshot",ProviderSnapshot("Fixture", null, entries, cats))
        try{
            p.browse(kind)
            shadowOf(Looper.getMainLooper()).idle()
            val sel=s.findViewWithTag<View>(categoryTag)
            assertNotNull("category row $categoryTag must exist",sel)
            sel!!.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            // The selection must stay: category field and filtered list.
            assertEquals(categoryId,getField(p,"category"))
            val list=getField(p,"currentList") as List<MediaEntry>
            assertEquals(expectedIds,list.map{it.id}.toSet())
            // Counter must never read the empty 0-0/0 state for a non-empty category.
            val texts=all(s).filterIsInstance<TextView>().map{it.text.toString()}
            assertTrue("empty counter must not show: $texts",texts.none{it=="0-0/0" || it=="0–0 / 0"})
            assertTrue("counter must show the category total: $texts",texts.any{it.contains("/ 3")})
            shot(s,out)
            // A later redraw must not bounce back to All.
            p.browse(kind)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(categoryId,getField(p,"category"))
            val again=getField(p,"currentList") as List<MediaEntry>
            assertEquals(expectedIds,again.map{it.id}.toSet())
            // All still lists everything.
            val allRow=s.findViewWithTag<View>(allTag)
            assertNotNull("All row $allTag must exist",allRow)
            allRow!!.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("",getField(p,"category"))
            val everything=getField(p,"currentList") as List<MediaEntry>
            assertEquals(4,everything.size)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun atlasSeriesCategoryStaysSelectedWithScreenshot(){
        scenario(Atlas.ID,"series","atlas-category-ev77","atlas-category-",
            "ev77",setOf("e1","e2","e3"),
            "build/test-artifacts/category-selection/atlas-series-category-ev77.png")
    }

    @Test fun royalSeriesCategoryStaysSelected(){
        scenario("royal","series","provider-category-ev77","provider-category-",
            "ev77",setOf("e1","e2","e3"),
            "build/test-artifacts/category-selection/royal-series-category-ev77.png")
    }

    @Test fun atlasMovieCategoryStaysSelectedWithScreenshot(){
        scenario(Atlas.ID,"movie","atlas-category-ev77","atlas-category-",
            "ev77",setOf("e1","e2","e3"),
            "build/test-artifacts/category-selection/atlas-movie-category-ev77.png")
    }

    @Test fun royalMovieCategoryStaysSelected(){
        scenario("royal","movie","provider-category-ev77","provider-category-",
            "ev77",setOf("e1","e2","e3"),
            "build/test-artifacts/category-selection/royal-movie-category-ev77.png")
    }
}
