package com.purecopy.reader.core.time

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 把接口返回的时间字符串变成「人话」。
 *
 * 拷贝漫画的 `datetime_updated` 形如 `2026-11-30 12:34:56`，详情页直接截前 10 位
 * 只能显示日期，用户还得自己算多久以前，这里补一个相对时间。
 *
 * 同一份数据在不同通道上的写法并不统一（镜像节点给 `2026-11-30`，网页兜底给
 * `2026/11/30`，个别字段带 ISO 的 `T`），所以统一「截日期 + 斜杠转横线」再解析，
 * 解析不出来才算无效，避免因为格式差异把整行「最近更新」吞掉。
 */
internal object FriendlyTime {

    /** 只取日期部分；不做有效性校验（无效字符串会在 [updatedLabel] 里被挡掉）。 */
    fun date(iso: String): String = iso.trim().take(10).replace('/', '-')

    /** 能不能当作一个日期用（`yyyy-MM-dd` 及常见变体）。 */
    fun isUsableDate(iso: String): Boolean = parse(iso) != null

    private fun parse(iso: String): LocalDate? {
        val text = date(iso)
        if (text.length != 10) return null
        return runCatching { LocalDate.parse(text) }.getOrNull()
    }

    /** 返回「今天 / 昨天 / N 天前」，一个月以上直接给日期；解析失败返回空串。 */
    fun relative(iso: String, today: LocalDate = LocalDate.now()): String {
        val parsed = parse(iso) ?: return ""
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
        if (parse(iso) == null) return ""
        val d = date(iso)
        val rel = relative(iso, today)
        return if (rel.isBlank()) d else "$d（$rel）"
    }
}
