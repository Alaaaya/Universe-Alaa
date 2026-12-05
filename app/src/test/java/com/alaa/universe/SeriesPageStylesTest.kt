package com.alaa.universe

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import org.junit.Assert.*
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
class SeriesPageStylesTest {

    private fun seriesEntry() = MediaEntry(
        id = "s1", name = "الفرنساوي", categoryId = "1", kind = "series",
        plot = "تدور أحداث المسلسل حول عصابة تبحث عن حقيبة بداخلها أدلة تدين بأحد أقوى رجال المدينة.",
        releaseYear = 2026
    )

    private fun episode(i: Int) = MediaEntry(
        id = "e$i", name = "4K-AR-DO - الفرنساوي - S01E${"%02d".format(i)} - Episode $i",
        categoryId = "1", kind = "episode", season = 1, durationSeconds = 2700L, episodeNumber = i
    )

    private fun snapshot() = ProviderSnapshot(
        "Fixture", null,
        listOf(seriesEntry()) + (1..12).map { episode(it) },
        listOf(MediaCategory("1", "series category 1", "series"))
    )

    private fun setPrivate(obj: Any, field: String, value: Any?) {
        obj.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(obj, value)
    }

    private fun callPrivate(obj: Any, method: String): Any? {
        val m = obj.javaClass.getDeclaredMethod(method)
        m.isAccessible = true
        return m.invoke(obj)
    }

    private fun scenario(style: String?, theme: String = "atlas", progress: Boolean,
                         test: (android.content.Context, UniverseScreen, ProviderUi) -> Unit) {
        val c = Robolectric.buildActivity(HomeActivity::class.java).create()
        val s = c.get().screen
        s.theme = theme
        val p = s.provider
        p.testMode = true
        val snap = snapshot()
        setPrivate(p, "snapshot", snap)
        val ctx = s.context
        ctx.getSharedPreferences("appearance", 0).edit().clear().commit()
        ctx.getSharedPreferences("media-state", 0).edit().clear().commit()
        ctx.getSharedPreferences("playback-progress-v1", 0).edit().clear().commit()
        if (style != null) SeriesPageStyles.set(ctx, style)
        setPrivate(p, "selected", seriesEntry())
        setPrivate(p, "episodeList", (1..12).map { episode(it) })
        if (progress) {
            val store = runCatching { callPrivate(p, "progressStore") }.getOrNull() as PlaybackProgressStore
            store.save(episode(3), 75000L, 2700000L)
        }
        try {
            test(ctx, s, p)
        } finally {
            c.destroy()
        }
    }

    private fun allTexts(s: UniverseScreen): List<TextView> {
        val out = mutableListOf<TextView>()
        fun walk(v: View) {
            if (v is TextView) out += v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(s)
        return out
    }

    // ---- preference -------------------------------------------------------
    @Test fun defaultIsCurrentLayoutAndPersists() {
        scenario(null, progress = false) { ctx, _, _ ->
            assertEquals("default", SeriesPageStyles.current(ctx))
            SeriesPageStyles.set(ctx, "gold")
            assertEquals("gold", SeriesPageStyles.current(ctx))
            SeriesPageStyles.set(ctx, "bogus")
            assertEquals("default", SeriesPageStyles.current(ctx))
        }
    }

    @Test fun cycleWalksAllStyles() {
        scenario(null, progress = false) { ctx, _, _ ->
            val seen = (1..5).map { SeriesPageStyles.cycle(ctx) }
            assertEquals(listOf("cinematic", "tiles", "siderail", "gold", "default"), seen)
        }
    }

    // ---- rendering per style ----------------------------------------------
    @Test fun eachStyleRendersEpisodesAndChips() {
        for (style in listOf("cinematic", "tiles", "siderail", "gold")) {
            scenario(style, progress = false) { _, s, p ->
                callPrivate(p, "renderEpisodes")
                val eps = (0..9).mapNotNull { s.findViewWithTag<View>("series-ep-$it") }
                assertTrue("$style episodes", eps.size >= 8)
                assertTrue("$style season chip", s.findViewWithTag<View>("series-season-0") != null)
                assertNotNull("$style autoplay", s.findViewWithTag<View>("series-autoplay"))
                val title = allTexts(s).firstOrNull { it.text.toString().contains("الفرنساوي") }
                assertNotNull("$style title", title)
                assertTrue("$style arabic text", allTexts(s).any { it.text.toString().contains("الموسم") || it.text.toString().contains("الحلقة") })
            }
        }
    }

    @Test fun resumeShownOnlyWhenProgressExists() {
        scenario("cinematic", progress = true) { _, s, p ->
            callPrivate(p, "renderEpisodes")
            val resume = s.findViewWithTag<View>("series-resume")
            assertNotNull("resume visible", resume)
            assertEquals("series-resume", s.findFocus()?.tag)
        }
        scenario("cinematic", progress = false) { _, s, p ->
            callPrivate(p, "renderEpisodes")
            assertNull("resume hidden", s.findViewWithTag<View>("series-resume"))
            assertEquals("series-ep-0", s.findFocus()?.tag)
        }
    }

    @Test fun goldResumeHiddenWhenNoProgress() {
        scenario("gold", progress = false) { _, s, p ->
            callPrivate(p, "renderEpisodes")
            assertNull(s.findViewWithTag<View>("series-resume"))
            assertNull(allTexts(s).firstOrNull { it.text.toString().contains("تابع من حيث وقفت") })
        }
    }

    @Test fun titlesEllipsizeAndDigitsAreArabicIndic() {
        for (style in listOf("cinematic", "tiles", "siderail", "gold")) {
            scenario(style, progress = false) { _, s, p ->
                callPrivate(p, "renderEpisodes")
                val detail = allTexts(s).filter { it.maxLines in 1..3 && it.text.toString().isNotBlank() }
                assertTrue("$style ellipsize", detail.all {
                    it.ellipsize == android.text.TextUtils.TruncateAt.END
                })
                assertTrue("$style arabic-indic digits", allTexts(s).any { text ->
                    text.text.any { it in '٠'..'٩' }
                })
            }
        }
    }

    @Test fun settingsExposeStyleRowInEveryThemeFamily() {
        scenario(null, theme = "royal", progress = false) { _, s, _ ->
            s.openThemes()
            val row = allTexts(s).firstOrNull { it.text.toString().contains("نمط صفحة المسلسلات") }
            assertNotNull("royal settings row", row)
            assertTrue(row!!.text.toString().contains("الحالي"))
        }
        scenario(null, theme = "atlas", progress = false) { _, s, _ ->
            s.openThemes()
            assertNotNull("atlas settings row", s.findViewWithTag<View>("atlas-series-page-style"))
        }
    }
}
