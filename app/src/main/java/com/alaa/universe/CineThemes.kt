package com.alaa.universe

import android.graphics.Color
import android.graphics.drawable.GradientDrawable

/**
 * Fourteen from-scratch cine themes (plus the six legacy appearances = 20 selectable
 * styles). Each cine theme is a whole layout system, not a recolor: top-bar hero
 * rows, filter-chip grid, icon rail, bottom dock, category tile wall, landscape
 * shelf stack, giant preview panel, poster mosaic, EPG guide rows, centered hero,
 * full list, bottom poster strip, poster wall, and a split-screen layout.
 *
 * The provider, browse index, bounded paging and playback stacks are shared, so
 * opening a channel keeps the same speed no matter which theme is active.
 */
object CineThemes {
    enum class Layout {
        HERO_ROWS, CHIP_GRID, SIDE_RAIL, BOTTOM_DOCK, TILE_WALL, SHELF_STACK,
        PANEL_SPLIT, MOSAIC, GUIDE, CENTER_HERO, FULL_LIST, BOTTOM_STRIP,
        POSTER_WALL, SPLIT_SCREEN
    }

    data class Def(
        val id: String,
        val layout: Layout,
        val name: String,
        val accent: Int,
        val bg: Int,
        val panel: Int,
        val tile: Int,
        val fg: Int,
        val muted: Int,
        val line: Int,
        val radius: Float
    )

    private fun c(v: Long) = v.toInt()
    val ALL: List<Def> = listOf(
        Def("flix", Layout.HERO_ROWS, "Flix · فليكس", c(0xffe50914), c(0xff141414), c(0xff1f1f1f), c(0xff2a2a2a), Color.WHITE, c(0xffb3b3b3), c(0xff3a3a3a), 8f),
        Def("strem", Layout.CHIP_GRID, "Stremio · ستريميو", c(0xff4c9aff), c(0xff0b1220), c(0xff16233d), c(0xff1d2f4d), c(0xffeaf2ff), c(0xff9db4d0), c(0xff2b4066), 12f),
        Def("hot", Layout.SIDE_RAIL, "Hot · هوت", c(0xffbb4dff), c(0xff160826), c(0xff241040), c(0xff311550), c(0xfff6efff), c(0xffe0c9ff), c(0xff4a2b78), 20f),
        Def("ibo", Layout.BOTTOM_DOCK, "IBO · آي بي أو", c(0xff00e676), c(0xff06231f), c(0xff0b352f), c(0xff11443c), c(0xe8fff5), c(0xff9fe8cc), c(0xff1c5a4d), 14f),
        Def("smart", Layout.TILE_WALL, "Smart · سمارت", c(0xffff9800), c(0xff101820), c(0xff1c2836), c(0xff26354a), c(0xfff5f8ff), c(0xffaebdD2), c(0xff34455c), 16f),
        Def("wave", Layout.SHELF_STACK, "Wave · وايف", c(0xff29b6f6), c(0xff04121e), c(0xff0a2438), c(0xff0f3049), c(0xe8f6ff), c(0xff9fc9e8), c(0xff19405f), 18f),
        Def("panel", Layout.PANEL_SPLIT, "Panel · بانل", c(0xff7c6cff), c(0xff0c0a1a), c(0xff181432), c(0xff211b45), c(0xf2efff), c(0xffc0b5f0), c(0xff322862), 18f),
        Def("mosaic", Layout.MOSAIC, "Mosaic · فسيفساء", c(0xffff6b6b), c(0xff1a0f14), c(0xff2a1620), c(0xff381d2b), c(0xfffff0f0), c(0xffe8b8c0), c(0xff4d2a3a), 10f),
        Def("guide", Layout.GUIDE, "Guide · الدليل", c(0xff40c4ff), c(0xff071322), c(0xff0d2136), c(0xff12293f), Color.WHITE, c(0xffb3d9ff), c(0xff2b4a66), 10f),
        Def("nova", Layout.CENTER_HERO, "Nova · نوفا", c(0xff00e5cc), c(0xff041a17), c(0xff072c26), c(0xff0a3a33), c(0xe6fffa), c(0xff9fe8dd), c(0xff155048), 22f),
        Def("listx", Layout.FULL_LIST, "List · قائمة", c(0xff82b1ff), c(0xff0a101d), c(0xff141d30), c(0xff1a2742), c(0xf0f4ff), c(0xffa9bde0), c(0xff27355a), 10f),
        Def("strip", Layout.BOTTOM_STRIP, "Strip · شريط", c(0xffff5ca8), c(0xff1c0a16), c(0xff2f1225), c(0xff3d1830), c(0xfffff0f7), c(0xffedb8d2), c(0xff52203f), 16f),
        Def("wall", Layout.POSTER_WALL, "Wall · جدار", c(0xffc6ff00), c(0xff101206), c(0xff1e240d), c(0xff2a3312), c(0xfffaffe0), c(0xd8eda8), c(0xff42531c), 12f),
        Def("split", Layout.SPLIT_SCREEN, "Split · مقسوم", c(0xffe040fb), c(0xff150a1c), c(0xff241129), c(0xff30173a), c(0xfff8e6ff), c(0xffdcbde9), c(0xff472653), 18f)
    )

    fun def(theme: String): Def? = ALL.firstOrNull { it.id == theme }
    fun isCine(theme: String): Boolean = def(theme) != null
    fun accent(theme: String): Int = def(theme)?.accent ?: 0xff518df4.toInt()
    fun byAccent(accent: Int): Def? = ALL.firstOrNull { it.accent == accent }
    fun names(): List<String> = ALL.map { it.name }

    fun card(d: Def, filled: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (filled) d.accent else d.panel)
        cornerRadius = d.radius
        setStroke(2, if (filled) d.accent else d.line)
    }
    fun chip(d: Def, selected: Boolean, focused: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (focused || selected) d.accent else d.tile)
        cornerRadius = 999f
        setStroke(2, if (focused || selected) d.accent else d.line)
    }
    fun pill(d: Def): GradientDrawable = GradientDrawable().apply {
        setColor(d.panel); cornerRadius = 30f; setStroke(2, d.accent)
    }
}
