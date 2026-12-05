package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.media3.ui.PlayerView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CineThemesTest {
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup)(0 until v.childCount).flatMap{views(v.getChildAt(it))}else emptyList()
    private fun set(obj:Any,field:String,value:Any?){
        obj.javaClass.getDeclaredField(field).apply{isAccessible=true}.set(obj,value)
    }
    private fun layout(s:UniverseScreen,w:Int=1920,h:Int=1080){
        s.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        s.layout(0,0,w,h);shadowOf(Looper.getMainLooper()).idle()
        s.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));s.layout(0,0,w,h)
    }
    private fun shot(s:UniverseScreen,name:String){
        layout(s);val path=File("build/test-artifacts/cine-themes").apply{mkdirs()}
        val b=Bitmap.createBitmap(s.width,s.height,Bitmap.Config.ARGB_8888);s.draw(Canvas(b))
        File(path,"$name.png").outputStream().use{assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it))};b.recycle()
    }
    private fun load(s:UniverseScreen){
        val kinds=listOf("live","movie","series")
        val cats=listOf("Sports","News","Kids","Docs","Music","Culture","Cinema","Shows","Travel","Local")
        val entries=kinds.flatMap{kind->(1..if(kind=="live")9000 else 24).map{i->
            val prefix=when(kind){"live"->"Channel";"movie"->"Movie";else->"Series"}
            MediaEntry("$kind-$i","$prefix ${String.format(Locale.US,"%04d",i)}",((i-1)%cats.size+1).toString(),kind)
        }}
        set(s.provider,"snapshot",ProviderSnapshot("Cine test library",null,entries,kinds.flatMap{kind->cats.mapIndexed{i,n->MediaCategory("${i+1}",n,kind)}}))
    }

    @Test fun allCineThemesRenderBoundedScreens(){
        val c=Robolectric.buildActivity(HomeActivity::class.java).create();val a=c.get();val s=a.screen
        s.provider.testMode=true;c.start().resume().visible();load(s)
        for(d in CineThemes.ALL){
            s.theme=d.id;s.homeTheme="classic";s.arabic=false
            s.home();layout(s)
            assertEquals("cine-home-0",s.findFocus()?.tag)
            assertTrue(views(s).filterIsInstance<TextView>().any{it.text.toString()=="9000"})
            val homeChildren=(s.getChildAt(0) as Stage).childCount
            assertTrue("${d.id} home children=$homeChildren",homeChildren<220)
            shot(s,"${d.id}-home")

            s.categories();layout(s)
            assertEquals("categories",s.page)
            assertTrue(views(s).filterIsInstance<PlayerView>().any{it.tag=="cine-preview"})
            assertTrue(views(s).any{it.tag?.toString()?.startsWith("cine-category-")==true})
            assertTrue(views(s).any{it.tag?.toString()?.startsWith("cine-entry-")==true})
            assertTrue(views(s).any{it.tag=="cine-search"})
            assertTrue(views(s).any{it.tag=="cine-sort"})
            shot(s,"${d.id}-live")

            s.catalogue(false);layout(s);assertEquals("movies",s.page);shot(s,"${d.id}-movies")
            s.catalogue(true);layout(s);assertEquals("series",s.page);shot(s,"${d.id}-series")

            // Movie detail uses the themed generic path plus the hero/meta panel.
            s.catalogue(false);layout(s)
            val target=views(s).firstOrNull{it.tag?.toString()?.startsWith("cine-entry-")==true} as? View
            assertNotNull("no cine entry for ${d.id}",target)
            set(s.provider,"selected",MediaEntry("movie-1","Movie 0001","1","movie"))
            s.provider.detail(false);layout(s);shot(s,"${d.id}-detail")

            s.openThemes();layout(s);shot(s,"${d.id}-settings")

            // Channel drawer: construct the bounded overlay directly and capture it.
            val channels=(1..9000).map{i->MediaEntry("live-$i","Channel ${String.format(Locale.US,"%04d",i)}","1","live")}
            val overlay=ChannelOverlay(a,channels,"live-5000",d.accent,{},{},cineTheme=d.id)
            overlay.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
            overlay.layout(0,0,1920,1080)
            val rows=views(overlay).filter{it.tag?.toString()?.startsWith("cine-drawer-row-")==true}
            assertEquals("${d.id} drawer rows",8,rows.size)
            val path=File("build/test-artifacts/cine-themes").apply{mkdirs()}
            val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);overlay.draw(Canvas(b))
            File(path,"${d.id}-drawer.png").outputStream().use{assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it))};b.recycle()
        }
        c.pause().stop().destroy()
    }

    @Test fun perfBoundedWithLargeCatalogue(){
        val out=File("build/test-artifacts").apply{mkdirs()}
        val big=(1..100000).map{i->MediaEntry("big-$i","Channel $i","1","live")}
        val lines=mutableListOf<String>()
        var t0=System.nanoTime()
        val indexed=BrowseIndex.indexLive(big)
        val t1=System.nanoTime()
        val page=BrowseIndex.page(indexed,99990,10)
        val t2=System.nanoTime()
        val pos=BrowseIndex.positionOf(indexed,"big-100000")
        val t3=System.nanoTime()
        assertEquals(10,page.size);assertEquals(99999,pos)

        val c=Robolectric.buildActivity(HomeActivity::class.java).create();val a=c.get();val s=a.screen
        s.provider.testMode=true;c.start().resume().visible()
        s.theme="flix";s.homeTheme="classic";s.arabic=false
        set(s.provider,"snapshot",ProviderSnapshot("Perf library",null,big,listOf(MediaCategory("1","All","live"))))
        var t4=System.nanoTime()
        s.categories();layout(s)
        val t5=System.nanoTime()
        assertEquals("categories",s.page)
        assertTrue(views(s).any{it.tag?.toString()?.startsWith("cine-entry-")==true})
        val stageChildren=(s.getChildAt(0) as Stage).childCount
        assertTrue("stage children=$stageChildren",stageChildren<220)

        val overlay=ChannelOverlay(a,big,"big-50000",CineThemes.ALL[0].accent,{},{},cineTheme="flix")
        val t6=System.nanoTime()
        overlay.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
        overlay.layout(0,0,1920,1080)
        val t7=System.nanoTime()
        val rows=views(overlay).filter{it.tag?.toString()?.startsWith("cine-drawer-row-")==true}
        assertEquals(8,rows.size)

        fun ms(a:Long,b:Long)=((b-a)/1_000_000.0).toString()
        lines.add("cine-perf (Robolectric/JVM, 100000 synthetic live entries)")
        lines.add("indexLive build ms: "+ms(t0,t1))
        lines.add("BrowseIndex.page(100k, offset 99990, 10) ms: "+ms(t1,t2))
        lines.add("BrowseIndex.positionOf(last) ms: "+ms(t2,t3))
        lines.add("provider.browse live render+layout (100k) ms: "+ms(t4,t5))
        lines.add("ChannelOverlay construct+measure+layout (100k) ms: "+ms(t6,t7))
        lines.add("bounded: page=10, drawerRows=8, stageChildren="+stageChildren)
        File(out,"cine-perf.txt").writeText(lines.joinToString("\n")+"\n")
        c.pause().stop().destroy()
    }
}
