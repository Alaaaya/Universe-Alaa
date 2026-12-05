package com.alaa.universe

import android.content.Context

/**
 * Series detail / episodes page layout choice.
 *
 * The four layouts (cinematic, tiles, siderail, gold) are separate, selectable
 * page styles living next to the existing themes — they never change a theme.
 * "default" keeps the current layout exactly as it was before these styles existed.
 */
object SeriesPageStyles {
    const val KEY = "series_page_style"
    const val DEFAULT = "default"

    val VALUES = listOf(DEFAULT, "cinematic", "tiles", "siderail", "gold")

    fun labels(): List<String> = listOf(
        "الحالي (الافتراضي)",
        "سينمائي",
        "بلاطات",
        "شريط جانبي",
        "ذهبي فاخر"
    )

    fun label(value: String): String {
        val i = VALUES.indexOf(value)
        return if (i >= 0) labels()[i] else labels()[0]
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    fun current(context: Context): String {
        val saved = prefs(context).getString(KEY, DEFAULT) ?: DEFAULT
        return if (saved in VALUES) saved else DEFAULT
    }

    fun set(context: Context, value: String) {
        prefs(context).edit().putString(KEY, if (value in VALUES) value else DEFAULT).apply()
    }

    fun cycle(context: Context): String {
        val next = VALUES[(VALUES.indexOf(current(context)) + 1) % VALUES.size]
        set(context, next)
        return next
    }

    /** Latin tokens (4K, EP, English titles) isolated so bidi order stays correct. */
    fun lri(s: String): String = "\u2066" + s + "\u2069"

    /** Arabic-Indic digits (٠١٢٣) for Arabic text: 2026 -> ٢٠٢٦. */
    fun arDigits(v: Any?): String = when (v) {
        null -> ""
        is Number -> arDigits(v.toString())
        else -> v.toString().map { ('٠' + (it - '0')).takeIf { c -> it.isDigit() } ?: it }.joinToString("")
    }

    /** "الموسم ١" / "الحلقة ٣" with Arabic-Indic digits. */
    fun arWord(word: String, n: Int): String = word + " " + arDigits(n)
}
