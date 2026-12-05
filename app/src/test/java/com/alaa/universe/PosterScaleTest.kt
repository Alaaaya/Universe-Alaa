package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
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
class PosterScaleTest {
    private fun setField(p:Any,n:String,v:Any){p.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(p,v)}
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))} else emptyList()
    private fun shot(v:View,path:String){
        v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1920,1080)
        val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(path).parentFile?.mkdirs()
        File(path).outputStream().use{assertTrue(path,b.compress(Bitmap.CompressFormat.PNG,100,it))}
        b.recycle()
    }
    private fun movieSnapshot(): ProviderSnapshot {
        val entries = (1..10).map { i ->
            MediaEntry("m$i","8K - Movie $i","c1","movie","https://cdn.invalid/p$i.jpg",extension="mp4",categoryIds=setOf("c1"))
        }
        return ProviderSnapshot("Fixture", null, entries,
            listOf(MediaCategory("c1","TOP MOVIES","movie")))
    }
    private fun seriesSnapshot(): ProviderSnapshot {
        val entries = (1..10).map { i ->
            MediaEntry("s$i","4K-SH - Series $i","sc1","series","https://cdn.invalid/s$i.jpg",extension="mp4",categoryIds=setOf("sc1"))
        }
        return ProviderSnapshot("Fixture", null, entries,
            listOf(MediaCategory("sc1","Arabic","series")))
    }
    private fun scenario(theme:String, snap:ProviderSnapshot, mode:String, out:String): List<ImageView> {
        val c=Robolectric.buildActivity(HomeActivity::class.java).create().start().resume().visible()
        val s=c.get().screen
        s.theme=theme
        val p=s.provider
        p.testMode=true
        setField(p,"snapshot",snap)
        // Harak/Graphite/etc: ensureBrowseIndex uses visibility from repo (empty = all visible).
        p.browse(mode)
        shadowOf(Looper.getMainLooper()).idle()
        val posters = all(s).filterIsInstance<ImageView>().filter { (it.tag as? String)?.startsWith("poster-artwork-")==true }
        println("THEME=$theme MODE=$mode posters=${posters.size}")
        posters.forEach { img ->
            val ratio = img.width.toDouble()/img.height.toDouble()
            println("  ${img.tag} ${img.width}x${img.height} ratio=$ratio scale=${img.scaleType}")
            assertEquals("FIT_CENTER for ${img.tag}", ImageView.ScaleType.FIT_CENTER, img.scaleType)
            // Portrait 2:3 => ratio ~0.667
            assertTrue("poster ${img.tag} ratio $ratio should be ~0.667", ratio in 0.60..0.74)
            assertTrue("poster ${img.tag} should be portrait", img.height > img.width)
        }
        shot(s,out)
        assertTrue("expected posters for $theme/$mode", posters.size >= 3)
        return posters
    }
    @Test fun atlasMoviePostersAreFullPortrait() {
        val posters = scenario(Atlas.ID, movieSnapshot(), "movie", "app/build/poster-atlas-movies.png")
        assertEquals(10, posters.size)
    }
    @Test fun royalMoviePostersAreFullPortrait() {
        scenario("royal", movieSnapshot(), "movie", "app/build/poster-royal-movies.png")
    }
    @Test fun atlasSeriesPostersAreFullPortrait() {
        scenario(Atlas.ID, seriesSnapshot(), "series", "app/build/poster-atlas-series.png")
    }
}
