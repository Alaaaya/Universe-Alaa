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
class CategorySelectionUiTest {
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
    private fun snapshot() = ProviderSnapshot("Fixture", null,
        listOf(
            MediaEntry("s1","PPV Alpha","prim","live",categoryIds=setOf("prim","ev77")),
            MediaEntry("s2","PPV Beta","prim","live",categoryIds=setOf("prim","ev77")),
            MediaEntry("s3","PPV Gamma","ev77","live"),
            MediaEntry("s4","News One","news","live")
        ),
        listOf(
            MediaCategory("prim","UK| PPV","live"),
            MediaCategory("ev77","UK| PPV EVENT 77","live"),
            MediaCategory("news","UK| News","live")
        ))

    private fun scenario(theme:String, categoryTag:String, allTag:String, out:String){
        val c=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val s=c.get().screen
        s.theme=theme
        val p=s.provider
        p.testMode=true
        setField(p,"snapshot",snapshot())
        try{
            p.browse("live")
            shadowOf(Looper.getMainLooper()).idle()
            val sel=s.findViewWithTag<View>(categoryTag)
            assertNotNull("category row $categoryTag must exist",sel)
            sel!!.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            // The selection must stay: category field and filtered list.
            assertEquals("ev77",getField(p,"category"))
            val list=getField(p,"currentList") as List<MediaEntry>
            assertEquals(setOf("s1","s2","s3"),list.map{it.id}.toSet())
            // Counter must never read the empty 0-0/0 state for a non-empty category.
            val texts=all(s).filterIsInstance<TextView>().map{it.text.toString()}
            assertTrue("empty counter must not show: $texts",texts.none{it=="0-0/0" || it=="0–0 / 0"})
            assertTrue("counter must show the category total: $texts",texts.any{it.contains("/ 3")})
            shot(s,out)
            // A later redraw must not bounce back to All.
            p.browse("live")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("ev77",getField(p,"category"))
            val again=getField(p,"currentList") as List<MediaEntry>
            assertEquals(setOf("s1","s2","s3"),again.map{it.id}.toSet())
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

    @Test fun atlasCategoryStaysSelectedWithChannelsAndScreenshot(){
        scenario(Atlas.ID,"atlas-category-ev77","atlas-category-",
            "build/test-artifacts/category-selection/atlas-category-ev77.png")
    }

    @Test fun classicCategoryStaysSelectedWithChannelsAndScreenshot(){
        scenario("royal","provider-category-ev77","provider-category-",
            "build/test-artifacts/category-selection/royal-category-ev77.png")
    }
}
