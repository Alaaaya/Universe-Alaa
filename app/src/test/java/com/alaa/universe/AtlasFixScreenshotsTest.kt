package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Verifies the fix-all-screens Atlas fixes at 1920x1080 with long provider category names. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AtlasFixScreenshotsTest {
    private fun set(obj: Any, field: String, value: Any?) {
        obj.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(obj, value)
    }
    private fun layout(s: UniverseScreen) {
        s.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        s.layout(0, 0, 1920, 1080); shadowOf(Looper.getMainLooper()).idle()
        s.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)); s.layout(0, 0, 1920, 1080)
    }
    private fun shot(s: UniverseScreen, name: String) {
        layout(s)
        val dir = File("build/fixall-captures").apply { mkdirs() }
        val b = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        s.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        b.recycle()
    }
    private fun load(s: UniverseScreen) {
        val longLiveCats = listOf(
            "4K| RELAX UHD 3840P HEVC PREMIUM", "UK| GENERAL RAW 60FPS SPORTS PACK",
            "UK| GENERAL HD RAW SPECIAL", "UK| PRIME RAW 50FPS MOVIES EXTRA LONG NAME",
            "8K SPORT ON AIR 8K", "ASIA MOVIES (MULTI DUB KOREAN CHINESE INDIAN DUBBED)"
        )
        val longMovieCats = listOf(
            "TOP KIDS BLURAY (MULTI AUDIO JAPANESE ENGLISH)", "TOP MOVIES BLURAY 4K 3840P UHD PREMIUM",
            "IR - PERSIAN SUB/DUB COLLECTION", "ASIA MOVIES (MULTI DUB) PREMIUM PACK",
            "8K MOVIES 8K 8192P ULTRA HD", "PREMIUM ARABIC MOVIES COLLECTION 2026",
            "HINDI DUBBED MOVIES BOLLYWOOD COLLECTION", "TURKISH SERIES DUBBED ARABIC"
        )
        val live = (1..18).map { i -> MediaEntry("l$i", "Channel $i", ((i - 1) % longLiveCats.size + 1).toString(), "live") }
        val movies = (1..12).map { i -> MediaEntry("m$i", "8K - Thanksgiving ($i)", ((i - 1) % longMovieCats.size + 1).toString(), "movie", releaseYear = 2026) }
        val series = (1..12).map { i -> MediaEntry("s$i", "مسلسلات وانتش ال فائقة الجودة ($i)", ((i - 1) % longMovieCats.size + 1).toString(), "series", releaseYear = 2026, episodeNumber = i) }
        val cats = longLiveCats.mapIndexed { idx, n -> MediaCategory("${idx + 1}", n, "live") } +
            longMovieCats.mapIndexed { idx, n -> MediaCategory("${idx + 1}", n, "movie") } +
            longMovieCats.mapIndexed { idx, n -> MediaCategory("${idx + 1}", n, "series") }
        set(s.provider, "snapshot", ProviderSnapshot("Fixture", null, live + movies + series, cats))
    }
    @Test fun atlasLiveMoviesSeries() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).create()
        val s = c.get().screen
        s.provider.testMode = true; s.theme = Atlas.ID; s.homeTheme = "classic"
        c.start().resume().visible()
        load(s)
        s.home(); shot(s, "fixall-home")
        s.catalogue(false) // movies
        assertEquals("movies", s.page); shot(s, "fixall-movies")
        // Cards must exist (no empty pane), counter must show real range.
        val cards = (s.getChildAt(0) as ViewGroup).let { stage ->
            fun walk(v: View, out: MutableList<View>): List<View> {
                out.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), out); return out
            }
            walk(stage, mutableListOf()).filter { it.tag?.toString()?.startsWith("atlas-entry-") == true }
        }
        assertTrue("expected VOD cards, got ${cards.size}", cards.isNotEmpty())
        val texts = mutableListOf<String>()
        fun walkTxt(v: View) { if (v is TextView) texts.add(v.text.toString()); if (v is ViewGroup) for (i in 0 until v.childCount) walkTxt(v.getChildAt(i)) }
        walkTxt(s)
        assertFalse("0–0 counter must not show", texts.any { it.contains("0–0") })
        assertFalse("0 / 0 must not show", texts.any { it.trim() == "0 / 0" })
        s.catalogue(true) // series
        assertEquals("series", s.page); shot(s, "fixall-series")
        s.categories() // live
        shot(s, "fixall-live")
        c.pause().stop().destroy()
    }
}
