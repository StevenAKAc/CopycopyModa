package com.purecopy.reader.core.time

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 时间展示统一格式：历史列表、阅读统计、导出表头都走这里，
 * 避免同一个「2 小时 13 分」在两处写成不同样子。
 */
object TimeFormat {

    /** 106 分钟 → `1 小时 46 分`；不足 1 分钟 → `< 1 分钟` */
    fun duration(millis: Long): String {
        if (millis <= 0L) return "0 分钟"
        val minutes = millis / 60_000L
        if (minutes < 1L) return "< 1 分钟"
        val hours = minutes / 60L
        val rest = minutes % 60L
        return when {
            hours <= 0L -> "$rest 分钟"
            rest == 0L -> "$hours 小时"
            else -> "$hours 小时 $rest 分钟"
        }
    }

    /** 紧凑版：`2h13m` / `46m`，用于卡片角标这类空间紧张的位置 */
    fun durationCompact(millis: Long): String {
        if (millis <= 0L) return "0m"
        val minutes = millis / 60_000L
        if (minutes < 60L) return "${minutes}m"
        val hours = minutes / 60L
        val rest = minutes % 60L
        return if (rest == 0L) "${hours}h" else "${hours}h${rest}m"
    }

    /** 毫秒 → 小时（保留一位小数），统计页「累计 12.4 小时」用 */
    fun hoursOneDecimal(millis: Long): String =
        String.format(Locale.US, "%.1f", millis / 3_600_000.0)

    fun dateShort(epochMillis: Long?): String {
        if (epochMillis == null || epochMillis <= 0L) return "—"
        return SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(epochMillis))
    }

    /** 同年省年份（MM-dd），跨年补年份（yyyy-MM-dd）——历史列表跨年度阅读时不会误解 */
    fun dateAuto(epochMillis: Long?, now: Long = System.currentTimeMillis()): String {
        if (epochMillis == null || epochMillis <= 0L) return "—"
        val pattern = if (yearOf(epochMillis) == yearOf(now)) "MM-dd" else "yyyy-MM-dd"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(epochMillis))
    }

    fun dateFull(epochMillis: Long?): String {
        if (epochMillis == null || epochMillis <= 0L) return "—"
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(epochMillis))
    }

    /** 自然日键（与 SQLite date(...,'localtime') 一致），热力图分桶用 */
    fun dayKey(epochMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(epochMillis))

    /** 当日 0 点的时间戳 */
    fun startOfDay(epochMillis: Long): Long {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = epochMillis
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** 指定年份的 1 月 1 日 0 点（本地时区），跨年度统计的分界点 */
    fun yearStart(year: Int): Long {
        val cal = java.util.Calendar.getInstance()
        cal.clear()
        cal.set(year, java.util.Calendar.JANUARY, 1, 0, 0, 0)
        return cal.timeInMillis
    }

    fun yearOf(epochMillis: Long): Int {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = epochMillis
        return cal.get(java.util.Calendar.YEAR)
    }

    fun yearStartOf(epochMillis: Long): Long = yearStart(yearOf(epochMillis))

    fun nextYearStart(year: Int): Long = yearStart(year + 1)

    /** 顺延 / 回溯若干天（保持 0 点），热力图左侧标签用 */
    fun plusDays(epochMillis: Long, days: Int): Long =
        epochMillis + days * 86_400_000L

    fun roundToMinute(millis: Long): Long = (millis / 60_000.0).roundToLong() * 60_000L
}
