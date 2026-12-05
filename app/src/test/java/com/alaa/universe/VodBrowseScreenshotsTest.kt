package com.alaa.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import java.io.File
import java.io.FileOutputStream
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VodBrowseScreenshotsTest {

    private fun movie(i: Int) = MediaEntry("m$i", "8K - Thanksgiving ($i)", "1", "movie", releaseYear = 2026)
    private fun series(i: Int) = MediaEntry("s$i", "4K-AR - الفرنساوي ($i)", "1", "series", releaseYear = 2026, episodeNumber = i)

    private fun setPrivate(obj: Any, field: String, value: Any?) {
        obj.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(obj, value)
    }

    private fun render(style: String, kind: String) {
        val c = Robolectric.buildActivity(HomeActivity::class.java).create()
        try {
            val s = c.get().screen
            s.theme = "atlas"
            val p = s.provider
            p.testMode = true
            setPrivate(p, "snapshot", ProviderSnapshot(
                "Fixture", null,
                (1..12).map { movie(it) } + (1..12).map { series(it) },
                listOf(MediaCategory("1", "8K MOVIES", "movie"), MediaCategory("1", "مسلسلات عربية فاي", "series"))
            ))
            VodBrowseStyles.set(s.context, style)
            setPrivate(p, "mode", kind); setPrivate(p, "category", ""); setPrivate(p, "offset", 0); setPrivate(p, "catOffset", 0)
            val m = p.javaClass.getDeclaredMethod("browse", String::class.java, Boolean::class.javaPrimitiveType)
            m.isAccessible = true; m.invoke(p, kind, false)
            val w = 1920; val h = 1080
            s.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            s.layout(0, 0, w, h)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            s.draw(Canvas(bitmap))
            val dir = File(System.getProperty("user.dir"), "screenshots").apply { mkdirs() }
            val name = "vod-${style}-${kind}.png"
            FileOutputStream(File(dir, name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { c.destroy() }
    }

    @Test fun screenshots() {
        for (style in listOf("cinematic", "posterwall", "tiles", "gold")) {
            render(style, "movie")
            render(style, "series")
        }
    }
}
