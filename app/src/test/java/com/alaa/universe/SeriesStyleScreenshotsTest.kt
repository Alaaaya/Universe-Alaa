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

/** Renders each series page style at 1920x1080 to PNG files for the deliverable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SeriesStyleScreenshotsTest {

    private fun seriesEntry() = MediaEntry(
        id = "s1", name = "الفرنساوي", categoryId = "1", kind = "series",
        plot = "تدور أحداث المسلسل حول عصابة تبحث عن حقيبة بداخلها أدلة تدين بأحد أقوى رجال المدينة.",
        releaseYear = 2026
    )

    private fun episode(i: Int) = MediaEntry(
        id = "e$i", name = "4K-AR-DO - الفرنساوي - S01E${"%02d".format(i)} - Episode $i",
        categoryId = "1", kind = "episode", season = 1, durationSeconds = 2700L, episodeNumber = i
    )

    private fun render(style: String, withProgress: Boolean) {
        val c = Robolectric.buildActivity(HomeActivity::class.java).create()
        try {
            val s = c.get().screen
            s.theme = "atlas"
            val p = s.provider
            p.testMode = true
            setPrivate(p, "snapshot", ProviderSnapshot(
                "Fixture", null,
                listOf(seriesEntry()) + (1..12).map { episode(it) },
                listOf(MediaCategory("1", "series category 1", "series"))
            ))
            SeriesPageStyles.set(s.context, style)
            setPrivate(p, "selected", seriesEntry())
            setPrivate(p, "episodeList", (1..12).map { episode(it) })
            if (withProgress) {
                val store = callPrivate(p, "progressStore") as PlaybackProgressStore
                store.save(episode(3), 75000L, 2700000L)
            }
            callPrivate(p, "renderEpisodes")
            val width = 1920
            val height = 1080
            s.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            s.layout(0, 0, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            s.draw(Canvas(bitmap))
            val dir = File(System.getProperty("user.dir"), "screenshots").apply { mkdirs() }
            val name = "series-$style${if (withProgress) "-resume" else ""}.png"
            FileOutputStream(File(dir, name)).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            c.destroy()
        }
    }

    private fun setPrivate(obj: Any, field: String, value: Any?) {
        obj.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(obj, value)
    }

    private fun callPrivate(obj: Any, method: String): Any? {
        val m = obj.javaClass.getDeclaredMethod(method)
        m.isAccessible = true
        return m.invoke(obj)
    }

    @Test fun screenshots() {
        SeriesPageStyles.VALUES.filter { it != "default" }.forEach { render(it, withProgress = true) }
    }
}
