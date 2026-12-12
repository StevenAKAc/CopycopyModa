package com.purecopy.reader.core.time

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 把接口返回的时间字符串变成「人话」。
 *
 * 拷贝漫画的 `datetime_updated` 形如 `2026-11-30 12:34:56`，详情页直接截前 10 位
 * 只能显示日期，用户还得自己算多久以前，这里补一个相对时间。
 *
 * 同一份数据在不同通道（镜像节点 / 官方接口 / 网页兜底 / 旧备份）上的写法并不统一：
 * `2026-11-30`、`2026-11-30 12:34:56`、`2026-11-30T12:34:56+08:00`、`2026/11/30`、
 * `2026-11-3`（不补零）、`2026年11月30日`、`20261130`，甚至 10/13 位时间戳都出现过。
 * 统一先归一化成 `yyyy-MM-dd` 再解析与比较，解析不出来才算无效——
 * 否则一处格式差异就会让整行「最近更新」凭空消失，而且缓存住之后重进也不会好。
 */
internal object FriendlyTime {

    private val DATE_PARTS = Regex("""(\d{4})\D{1,3}(\d{1,2})\D{1,3}(\d{1,2})""")

    /** 归一化成 `yyyy-MM-dd`；认不出来返回空串。 */
    fun normalize(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        DATE_PARTS.find(text)?.let { m ->
            val (y, mo, d) = m.destructured
            return isoOrEmpty(y.toIntOrNull(), mo.toIntOrNull(), d.toIntOrNull())
        }
        if (text.all { it.isDigit() }) {
            when (text.length) {
                8 -> return isoOrEmpty(
                    text.substring(0, 4).toIntOrNull(),
                    text.substring(4, 6).toIntOrNull(),
                    text.substring(6, 8).toIntOrNull(),
                )
                // 时间戳只接受 2000–2100 年，避免把别的数字串当成日期
                10, 13 -> {
                    val millis = text.toLongOrNull()?.let { if (text.length == 10) it * 1000 else it }
                    val day = millis?.let {
                        runCatching { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }
                            .getOrNull()
                    }
                    if (day != null && day.year in 2000..2100) return day.toString()
                }
            }
        }
        return ""
    }

    private fun isoOrEmpty(year: Int?, month: Int?, day: Int?): String {
        if (year == null || month == null || day == null) return ""
        return runCatching { LocalDate.of(year, month, day).toString() }.getOrDefault("")
    }

    /** 只取（归一化后的）日期部分，解析不出来返回空串。 */
    fun date(iso: String): String = normalize(iso)

    /** 能不能当作一个日期用（`yyyy-MM-dd` 及常见变体）。 */
    fun isUsableDate(iso: String): Boolean = normalize(iso).isNotEmpty()

    /** 返回「今天 / 昨天 / N 天前」，一个月以上直接给日期；解析失败返回空串。 */
    fun relative(iso: String, today: LocalDate = LocalDate.now()): String {
        val parsed = runCatching { LocalDate.parse(normalize(iso)) }.getOrNull() ?: return ""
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
        val d = normalize(iso)
        if (d.isEmpty()) return ""
        val rel = relative(d, today)
        return if (rel.isBlank()) d else "$d（$rel）"
    }
}
