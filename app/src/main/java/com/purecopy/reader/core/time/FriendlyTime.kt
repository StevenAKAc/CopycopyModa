package com.purecopy.reader.core.time

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 把接口返回的时间字符串变成「人话」。
 *
 * 拷贝漫画的 `datetime_updated` 形如 `2026-11-30 12:34:56`，详情页直接截前 10 位
 * 只能显示日期，用户还得自己算多久以前，这里补一个相对时间。
 */
internal object FriendlyTime {

    fun date(iso: String): String = iso.take(10)

    /** 返回「今天 / 昨天 / N 天前」，一个月以上直接给日期；解析失败返回空串。 */
    fun relative(iso: String, today: LocalDate = LocalDate.now()): String {
        val text = date(iso)
        if (text.length != 10) return ""
        val parsed = runCatching { LocalDate.parse(text) }.getOrNull() ?: return ""
        val days = ChronoUnit.DAYS.between(parsed, today)
        return when {
            days < 0L -> ""
            days == 0L -> "今天"
            days == 1L -> "昨天"
            days < 30L -> "${days} 天前"
            else -> ""
        }
    }

    /** 详情页展示用：「2026-11-30（3 天前）」，没有相对时间时只给日期。 */
    fun updatedLabel(iso: String, today: LocalDate = LocalDate.now()): String {
        val d = date(iso)
        if (d.length != 10) return ""
        val rel = relative(iso, today)
        return if (rel.isBlank()) d else "$d（$rel）"
    }
}
