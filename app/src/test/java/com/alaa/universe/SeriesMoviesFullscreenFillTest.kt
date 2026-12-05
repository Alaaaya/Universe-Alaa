package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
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

/**
 * RESIZE_MODE_FILL must cover Live + Movies + Series (episodes): the fullscreen
 * PlayerView sits at 0,0 / 1920x1080 with no permanent side panel, so no
 * letterbox or pillarbox bars remain on any side (both axes).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],qualifiers="w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeriesMoviesFullscreenFillTest {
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

    @Test fun liveMovieAndSeriesPlayersAllFillEdgeToEdge() {
        val controller=Robolectric.buildActivity(HomeActivity::class.java).create()
        val a=controller.get(); a.screen.theme=Atlas.ID
        val p=a.screen.provider; p.testMode=true
        controller.start().resume().visible()
        val exo=ExoPlayer.Builder(a).build(); field(p.playback,"player",exo)
        try {
            val cases = listOf(
                Triple("live", MediaEntry("live-1","Live News","news","live"), MediaEntry("live-1","Live News","news","live")),
                Triple("movie", MediaEntry("movie-1","Feature Film","cinema","movie"), MediaEntry("movie-1","Feature Film","cinema","movie")),
                Triple("series", MediaEntry("ep-1","S1E1 · The Sea Will Overflow","drama","episode",season=1),
                    MediaEntry("series-1","The Sea Will Overflow","drama","series"))
            )
            for ((label, item, selected) in cases) {
                field(p.playback,"entry",item)
                field(p,"selected",selected)
                field(p,"episodeList",listOf(item))
                ProviderUi::class.java.getDeclaredMethod("fullscreen").apply{isAccessible=true}.invoke(p)
                layout(a.screen); shadowOf(Looper.getMainLooper()).idle()
                val target=a.screen.findViewWithTag<PlayerView>("fullscreen-player")
                assertNotNull("$label fullscreen PlayerView must exist",target)
                target!!
                // Edge-to-edge geometry on both axes.
                assertEquals("$label player left",0,target.left)
                assertEquals("$label player top",0,target.top)
                assertEquals("$label player width covers full screen",1920,target.width)
                assertEquals("$label player height covers full screen",1080,target.height)
                // FILL scaling: material fills the surface, no fit-to-bounds bars.
                assertEquals("$label resizeMode must be FILL",
                    AspectRatioFrameLayout.RESIZE_MODE_FILL,target.resizeMode)
                assertEquals("$label savedResizeMode must be FILL",
                    AspectRatioFrameLayout.RESIZE_MODE_FILL,p.playback.savedResizeMode())
                // Video surface + controller overlay both span the full frame, so no
                // permanent side panel reserves a strip of the screen.
                assertTrue("$label player parent spans full width",
                    (target.parent as View).width==1920)
                val overlay=all(a.screen).filterIsInstance<FullscreenControls>().single()
                assertEquals("$label overlay width covers full screen",1920,overlay.width)
                assertEquals("$label overlay height covers full screen",1080,overlay.height)
                if (label=="series") {
                    shot(a.screen,"build/test-artifacts/fullscreen-series-movies/series-playback-fill.png")
                    // Controls auto-hide, leaving pure edge-to-edge video.
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(4100))
                    assertEquals(View.INVISIBLE,overlay.visibility)
                    shot(a.screen,"build/test-artifacts/fullscreen-series-movies/series-playback-fill-hidden.png")
                }
                if (label=="movie") {
                    shot(a.screen,"build/test-artifacts/fullscreen-series-movies/movie-playback-fill.png")
                }
                if (label=="live") {
                    shot(a.screen,"build/test-artifacts/fullscreen-series-movies/live-playback-fill.png")
                }
                // Return to browse for the next case (fresh fullscreen() rebuild).
                p.javaClass.getDeclaredField("full").apply{isAccessible=true}.set(p,false)
            }
        } finally {
            exo.release()
            controller.pause().stop().destroy()
        }
    }
}
