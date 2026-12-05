package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AtlasAdhanFillTest {
    private fun all(v:View):List<View> = listOf(v)+if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))} else emptyList()
    private fun layout(v:View){
        v.measure(View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1920,1080)
    }
    private fun field(p:Any,n:String,v:Any){p.javaClass.getDeclaredField(n).apply{isAccessible=true}.set(p,v)}
    private fun shot(v:View,path:String){
        layout(v)
        val b=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(path).parentFile?.mkdirs()
        File(path).outputStream().use{assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it))}
        b.recycle()
    }

    @Test fun atlasSettingsShowsFiveVoicesAndPersistsChoice() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
        val s=controller.get().screen
        try {
            s.provider.testMode=true
            s.theme=Atlas.ID
            s.homeTheme="classic"
            controller.start().resume().visible()
            s.openThemes()
            layout(s)
            // Toggle + 5 voices visible under the adhan card.
            val toggle=s.findViewWithTag<TextView>("atlas-adhan-toggle")
            assertNotNull("atlas adhan toggle must be visible",toggle)
            assertTrue(toggle!!.text.toString().contains("تفعيل أذان الصلاة"))
            val rows=(0..4).map{ i ->
                val r=s.findViewWithTag<TextView>("atlas-adhan-voice-$i")
                assertNotNull("voice row $i must be visible",r)
                assertTrue("voice $i label",r!!.text.toString().contains(AdhanVoices.ALL[i].label))
                assertTrue("voice $i on screen",r.top>=0 && r.bottom<=1080 && r.left>=0 && r.right<=1920)
                r
            }
            assertEquals(5,rows.size)
            // Default is voice 1 selected.
            assertEquals(0,AdhanPrefs.voiceIndex(controller.get()))
            assertTrue(rows[0].text.toString().contains("✓"))
            // Choose voice 4 -> saved, checkmark moves.
            rows[3].performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(3,AdhanPrefs.voiceIndex(controller.get()))
            val after=s.findViewWithTag<TextView>("atlas-adhan-voice-3")
            assertNotNull(after)
            assertTrue(after!!.text.toString().contains("✓"))
            shot(s,"build/test-artifacts/adhan-picker/atlas-settings-5-voices.png")
            // Focus graph reaches the picker (re-found: the click rebuilt the settings rows).
            val firstVoice=s.findViewWithTag<TextView>("atlas-adhan-voice-0")
            assertNotNull("voice-0 row must exist after rebuild",firstVoice)
            assertTrue(firstVoice!!.requestFocus())
            assertEquals("atlas-adhan-voice-0",s.findFocus()?.tag)
            controller.pause().stop()
        } finally { controller.destroy() }
    }

    @Test fun fullscreenPlayerFillsEdgeToEdgeWithFillScaling() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
        val a=controller.get()
        val s=a.screen
        try {
            s.theme="royal"
            val p=s.provider
            p.testMode=true
            controller.start().resume().visible()
            val exo=ExoPlayer.Builder(a).build()
            field(p.playback,"player",exo)
            val item=MediaEntry("fixture-live","Al Jazeera HD","news","live")
            field(p.playback,"entry",item)
            field(p,"selected",item)
            ProviderUi::class.java.getDeclaredMethod("fullscreen").apply{isAccessible=true}.invoke(p)
            layout(s)
            shadowOf(Looper.getMainLooper()).idle()
            val player=all(s).filterIsInstance<PlayerView>().single()
            assertEquals("fullscreen-player",player.tag)
            // Video surface covers the whole 1920x1080 design canvas.
            assertEquals(0,player.left)
            assertEquals(0,player.top)
            assertEquals(1920,player.width)
            assertEquals(1080,player.height)
            // Default scaling is Fill (center-crop) persisted across attaches.
            assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL,player.resizeMode)
            assertEquals(AspectRatioFrameLayout.RESIZE_MODE_FILL,p.playback.savedResizeMode())
            // No permanent side panel reserves width: channel list is absent until opened.
            assertTrue(all(s).none{it is ChannelOverlay})
            val overlay=all(s).filterIsInstance<FullscreenControls>().single()
            // Overlay is transparent chrome above video, not a layout reservation.
            assertEquals(0,overlay.left)
            assertEquals(0,overlay.top)
            assertEquals(1920,overlay.width)
            assertEquals(1080,overlay.height)
            shot(s,"build/test-artifacts/fullscreen-fill/fullscreen-fill.png")
            // Controls auto-hide after 4s leaving pure video.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(4100))
            assertEquals(View.INVISIBLE,overlay.visibility)
            shot(s,"build/test-artifacts/fullscreen-fill/fullscreen-fill-hidden.png")
            exo.release()
            controller.pause().stop()
        } finally { controller.destroy() }
    }
}
