package com.alaa.universe

import android.content.Context

/**
 * Live player bar style. The current bar stays the default and pixel-identical;
 * the floating pill is a separate, persisted option that never restarts playback.
 */
object PlayerBarStyle {
    const val CURRENT = "current"
    const val PILL = "pill"
    const val KEY = "player_bar_style"

    fun current(context: Context): String =
        context.getSharedPreferences("appearance", 0).getString(KEY, CURRENT)
            .takeIf { it == CURRENT || it == PILL } ?: CURRENT

    fun pill(context: Context) = current(context) == PILL

    fun set(context: Context, value: String) {
        context.getSharedPreferences("appearance", 0).edit()
            .putString(KEY, if (value == PILL) PILL else CURRENT).apply()
    }

    fun label(context: Context, arabic: Boolean): String {
        val title = if (arabic) "شريط المشغّل" else "Player bar style"
        val option = when (current(context)) {
            PILL -> if (arabic) "عائم" else "Floating pill"
            else -> if (arabic) "الحالي" else "Current"
        }
        return "$title: $option"
    }

    /** Shared picker used by both settings surfaces (all 6 themes). */
    fun showPicker(context: Context, arabic: Boolean, onSelected: () -> Unit = {}) {
        val labels = if (arabic) {
            arrayOf("الحالي (الافتراضي)", "عائم (Floating pill)")
        } else {
            arrayOf("Current (default)", "Floating pill")
        }
        val checked = if (pill(context)) 1 else 0
        PremiumDialogs.builder(context)
            .setTitle(if (arabic) "شريط المشغّل" else "Player bar style")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                set(context, if (which == 1) PILL else CURRENT)
                dialog.dismiss()
                onSelected()
            }
            .show()
    }

    private val arabicDigits = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

    fun arabicDigits(value: String): String = value.map { c ->
        if (c in '0'..'9') arabicDigits[c - '0'] else c
    }.joinToString("")

    /** Arabic-Indic 12-hour clock, e.g. ١٠:٠٦ م */
    fun arabicClock(epochMillis: Long = System.currentTimeMillis()): String {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = epochMillis
        val hour24 = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val minute = cal.get(java.util.Calendar.MINUTE)
        val hour12 = when (val h = hour24 % 12) { 0 -> 12 else -> h }
        val amPm = if (hour24 < 12) "ص" else "م"
        return arabicDigits("%02d:%02d".format(hour12, minute)) + " " + amPm
    }
}
