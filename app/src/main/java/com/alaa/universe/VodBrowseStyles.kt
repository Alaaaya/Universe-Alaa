package com.alaa.universe

import android.content.Context
import java.util.regex.Pattern

/**
 * Movies & Series browse layout choice.
 *
 * The four layouts (cinematic, posterwall, tiles, gold) are separate, selectable
 * page styles living next to the existing themes — they never change a theme.
 * "default" keeps the current browse layout exactly as it was before these styles existed.
 * One setting applies to both Movies and Series.
 */
object VodBrowseStyles {
    const val KEY = "vod_browse_style"
    const val DEFAULT = "default"

    val VALUES = listOf(DEFAULT, "cinematic", "posterwall", "tiles", "gold")

    fun labels(): List<String> = listOf(
        "الحالي (الافتراضي)",
        "سينمائي",
        "جدار بوسترات",
        "بلاطات",
        "ذهبي"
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

    /** Latin tokens (8K, 4K, English titles) isolated so bidi order stays correct. */
    fun lri(s: String): String = "\u2066" + s + "\u2069"

    /** Arabic-Indic digits (٠١٢٣) for Arabic text: 2026 -> ٢٠٢٦. */
    fun arDigits(v: Any?): String = when (v) {
        null -> ""
        is Number -> arDigits(v.toString())
        else -> v.toString().map { c ->
            if (c.isDigit()) ('٠' + (c - '0')) else c
        }.joinToString("")
    }

    /** Counts like "٨٤٢ فيلم" with Arabic-Indic digits. */
    fun arCount(n: Int, noun: String): String = arDigits(n) + " " + noun

    private val QUALITY_PREFIX = Pattern.compile(
        "(?i)^(8K|4K|2160p|1080p|720p|HD|UHD|FHD)\\s*[-–—]\\s*"
    )
    private val QUALITY_TAG = Pattern.compile("(?i)\\b(8K|4K|2160p|1080p|720p|HD|UHD)\\b")

    /** "8K - Thanksgiving (2023)" -> ("Thanksgiving (2023)", "8K"). */
    fun stripQuality(title: String): Pair<String, String?> {
        val m = QUALITY_PREFIX.matcher(title.trim())
        if (m.find()) {
            val badge = normalizeBadge(m.group(1) ?: "")
            val rest = title.substring(m.end()).trim().ifBlank { title.trim() }
            return rest to badge
        }
        // Even without a dash, a leading tag like "8K Thanksgiving" is stripped.
        val head = title.trim().split(Regex("\\s+"), limit = 2)
        val token = head.getOrNull(0) ?: ""
        val normalized = normalizeBadge(token)
        if (normalized != null && head.size == 2) {
            return head[1].trim() to normalized
        }
        return title.trim() to null
    }

    fun normalizeBadge(raw: String): String? {
        val t = raw.trim().uppercase()
        return when {
            t.startsWith("8K") -> "8K"
            t.startsWith("4K") || t == "2160P" || t == "UHD" -> "4K"
            t.startsWith("1080") || t.startsWith("720") || t == "HD" || t == "FHD" -> "HD"
            else -> null
        }
    }

    /** Badge for a browse card: quality for movies, episode count fallback for series. */
    fun badgeFor(entry: MediaEntry, episodeCount: Int = 0): String? {
        val (title, prefixBadge) = stripQuality(entry.name)
        if (prefixBadge != null) return prefixBadge
        // Look for a tag inside the title.
        val m = QUALITY_TAG.matcher(entry.name)
        if (m.find()) normalizeBadge(m.group(1) ?: "")?.let { return it }
        if (entry.kind == "series" && episodeCount > 0) {
            return arDigits(episodeCount) + " حلقات"
        }
        if (entry.kind == "series" && entry.episodeNumber != null) {
            return arDigits(entry.episodeNumber!!) + " حلقات"
        }
        return null
    }

    /** Display title with quality prefix stripped (no leaked "8K - "). */
    fun displayTitle(entry: MediaEntry): String = stripQuality(entry.name).first

    fun isStyled(value: String): Boolean = value != DEFAULT && value in VALUES
}
