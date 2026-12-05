package com.alaa.universe

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h1080dp-land-television-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class VodBrowseStylesTest {

    private fun movie(i: Int) = MediaEntry(
        id = "m$i", name = "8K - Thanksgiving ($i)", categoryId = "1", kind = "movie",
        releaseYear = 2026, icon = ""
    )

    private fun series(i: Int) = MediaEntry(
        id = "s$i", name = "4K-AR - الفرنساوي ($i)", categoryId = "1", kind = "series",
        releaseYear = 2026, episodeNumber = i, icon = ""
    )

    private fun snapshot() = ProviderSnapshot(
        "Fixture", null,
        (1..12).map { movie(it) } + (1..12).map { series(it) },
        listOf(MediaCategory("1", "8K MOVIES", "movie"), MediaCategory("1", "مسلسلات عربية فاي", "series"))
    )

    private fun setPrivate(obj: Any, field: String, value: Any?) {
        obj.javaClass.getDeclaredField(field).apply { isAccessible = true }.set(obj, value)
    }

    private fun scenario(style: String?, theme: String = "atlas", kind: String = "movie",
                         test: (android.content.Context, UniverseScreen, ProviderUi) -> Unit) {
        val c = Robolectric.buildActivity(HomeActivity::class.java).create()
        val s = c.get().screen
        s.theme = theme
        val p = s.provider
        p.testMode = true
        setPrivate(p, "snapshot", snapshot())
        val ctx = s.context
        ctx.getSharedPreferences("appearance", 0).edit().clear().commit()
        ctx.getSharedPreferences("media-state", 0).edit().clear().commit()
        if (style != null) VodBrowseStyles.set(ctx, style)
        // force mode/kind selection through private fields to simulate browse entry
        setPrivate(p, "mode", kind)
        setPrivate(p, "category", "")
        setPrivate(p, "offset", 0)
        setPrivate(p, "catOffset", 0)
        try { test(ctx, s, p) } finally { c.destroy() }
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

    @Test fun defaultIsCurrentAndPersists() {
        scenario(null) { ctx, _, _ ->
            assertEquals("default", VodBrowseStyles.current(ctx))
            VodBrowseStyles.set(ctx, "gold")
            assertEquals("gold", VodBrowseStyles.current(ctx))
            VodBrowseStyles.set(ctx, "bogus")
            assertEquals("default", VodBrowseStyles.current(ctx))
        }
    }

    @Test fun cycleWalksAllStyles() {
        scenario(null) { ctx, _, _ ->
            val seen = (1..5).map { VodBrowseStyles.cycle(ctx) }
            assertEquals(listOf("cinematic", "posterwall", "tiles", "gold", "default"), seen)
        }
    }

    @Test fun titlePrefixStripping() {
        val (title, badge) = VodBrowseStyles.stripQuality("8K - Thanksgiving (2023)")
        assertEquals("Thanksgiving (2023)", title)
        assertEquals("8K", badge)
        val (t2, b2) = VodBrowseStyles.stripQuality("4K - Test")
        assertEquals("Test", t2); assertEquals("4K", b2)
        val e = MediaEntry("x", "8K - Thanksgiving", "1", "movie")
        assertEquals("Thanksgiving", VodBrowseStyles.displayTitle(e))
        assertEquals("8K", VodBrowseStyles.badgeFor(e))
    }

    @Test fun eachStyleRendersCardsForMoviesAndSeries() {
        for (style in listOf("cinematic", "posterwall", "tiles", "gold")) {
            scenario(style, kind = "movie") { _, s, p ->
                // browse via public entry: set mode and call browse
                try {
                    val m = p.javaClass.getDeclaredMethod("browse", String::class.java, Boolean::class.javaPrimitiveType)
                    m.isAccessible = true; m.invoke(p, "movie", false)
                } catch (e: Exception) { p.browse("movie") }
                val cards = (0..9).mapNotNull { s.findViewWithTag<View>("vod-card-m${it+1}") }
                assertTrue("$style movie cards", cards.size >= 8)
                assertTrue("$style no leaked prefix", allTexts(s).none { it.text.toString().contains("8K - ") })
                assertTrue("$style arabic-indic count", allTexts(s).any { it.text.any { c -> c in '٠'..'٩' } })
            }
            scenario(style, kind = "series") { _, s, p ->
                val m = p.javaClass.getDeclaredMethod("browse", String::class.java, Boolean::class.javaPrimitiveType)
                m.isAccessible = true; m.invoke(p, "series", false)
                val cards = (0..9).mapNotNull { s.findViewWithTag<View>("vod-card-s${it+1}") }
                assertTrue("$style series cards", cards.size >= 8)
            }
        }
    }

    @Test fun titlesEllipsizeAndRtl() {
        scenario("posterwall", kind = "movie") { _, s, p ->
            val m = p.javaClass.getDeclaredMethod("browse", String::class.java, Boolean::class.javaPrimitiveType)
            m.isAccessible = true; m.invoke(p, "movie", false)
            val titles = allTexts(s).filter { it.tag?.toString()?.startsWith("vod-title-") == true }
            assertTrue(titles.isNotEmpty())
            titles.forEach { assertTrue(it.ellipsize == android.text.TextUtils.TruncateAt.END) }
            val mixed = allTexts(s).any { it.text.toString().contains("الكل") || it.text.toString().contains("فيلم") }
            assertTrue(mixed)
        }
    }

    @Test fun focusIsRestoredAfterReBrowse() {
        scenario("posterwall", kind = "movie") { _, s, p ->
            val m = p.javaClass.getDeclaredMethod("browse", String::class.java, Boolean::class.javaPrimitiveType)
            m.isAccessible = true; m.invoke(p, "movie", false)
            val getField = { name: String ->
                val f = p.javaClass.getDeclaredField(name); f.isAccessible = true; f.get(p) as Int?
            }
            // simulate focus card index 3 then rebrowse
            val f = p.javaClass.getDeclaredField("nextCardFocus"); f.isAccessible = true; f.set(p, 3)
            m.invoke(p, "movie", false)
            assertEquals("vod-card-m4", s.findFocus()?.tag)
        }
    }

    @Test fun settingsExposeRowInEveryThemeFamily() {
        for (theme in listOf("red", "royal", "harak", Atlas.ID, "graphite", "aurora")) {
            scenario(null, theme = theme) { _, s, _ ->
                s.openThemes()
                val row = allTexts(s).firstOrNull { it.text.toString().contains("نمط الأفلام والمسلسلات") }
                assertNotNull("$theme settings row", row)
            }
        }
    }
}
