package com.purecopy.reader.core.text

import java.io.InputStream
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * 名称排序：按普通话拼音字母顺序（纯函数，便于单元测试）。
 *
 * 不能依赖平台 `java.text.Collator`：Android/JDK 的中文 collation 数据对部分汉字（含常见字与繁体）
 * 并没有完整拼音权重，会出现「大部分按拼音、个别字乱序」；这里改为内置一份完整的单字拼音表 +
 * 常用多音词/词组覆盖表（`resources/pinyin_data.gz`），按「逐字拼音音节」生成排序键：
 *  - 先把标题转成简体（繁体字复用简体读音，词表也能命中简体词组）；
 *  - 优先做最长词组匹配（解决重生 chong、长生 chang、音乐 yue、角色 jue 等多音字）；
 *  - 单字查表得到拼音（ü 统一写作 v），按音节拆分并用分隔符拼成 key，使「xi」排在「xiang」前；
 *  - 非汉字字符（英文/数字/符号）按小写原样作为独立片段参与比较；
 *  - 拼音完全相同时再用小写原文、原文做稳定兜底。
 *
 * 数据由 pypinyin 的单字表（44440 字）和与单字默认读音不同的词组表（3473 条）离线生成并 gzip 压缩，
 * JVM 单测与 Android 运行时读取同一份资源。
 */
object NameOrdering {

    private const val RESOURCE = "pinyin_data.gz"
    private const val SEPARATOR = '\u0001'

    private class PinyinData(
        val chars: Map<Int, String>,
        val phrases: Map<String, List<String>>,
        val maxPhraseLen: Int,
    )

    private val data: PinyinData by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { loadData() }

    /** 返回文本逐字的拼音音节（词组命中时一次展开多个音节）；非汉字字符保留小写原样。 */
    fun syllables(input: String): List<String> {
        if (input.isEmpty()) return emptyList()
        // 繁体先转简体：读音一致，且词组覆盖表主要是简体词，转后多音词（長生→长生）也能命中
        val text = ChineseConverter.toSimplified(input, enabled = true)
        val d = data
        val out = ArrayList<String>(text.length)
        var i = 0
        while (i < text.length) {
            val remaining = text.length - i
            var matched = false
            val maxLen = minOf(d.maxPhraseLen, remaining)
            if (maxLen >= 2) {
                for (len in maxLen downTo 2) {
                    val py = d.phrases[text.substring(i, i + len)]
                    if (py != null) {
                        out.addAll(py)
                        i += len
                        matched = true
                        break
                    }
                }
            }
            if (!matched) {
                val cp = text.codePointAt(i)
                val charCount = Character.charCount(cp)
                val single = text.substring(i, i + charCount)
                out.add(d.chars[cp] ?: single.lowercase(Locale.ROOT))
                i += charCount
            }
        }
        return out
    }

    /** 生成可直接字符串比较的拼音排序键（音节间用控制字符分隔，防止跨音节粘连影响顺序）。 */
    fun sortKey(input: String): String = syllables(input).joinToString(SEPARATOR.toString())

    fun comparator(): Comparator<String> = Comparator { a, b ->
        val primary = sortKey(a).compareTo(sortKey(b))
        if (primary != 0) {
            primary
        } else {
            val lower = a.lowercase(Locale.ROOT).compareTo(b.lowercase(Locale.ROOT))
            if (lower != 0) lower else a.compareTo(b)
        }
    }

    /** 批量按名称拼音排序：每条只生成一次排序键，避免比较器里重复转换。 */
    fun <T> sortBy(
        items: List<T>,
        selector: (T) -> String,
        ascending: Boolean,
        tieBreaker: (T, T) -> Int,
    ): List<T> {
        if (items.size <= 1) return items.toList()
        val keyed = items.map { item ->
            val title = selector(item)
            Triple(item, sortKey(title), title.lowercase(Locale.ROOT))
        }
        val cmp = Comparator<Triple<T, String, String>> { a, b ->
            val primary = a.second.compareTo(b.second)
            if (primary != 0) {
                primary
            } else {
                val lower = a.third.compareTo(b.third)
                if (lower != 0) lower else tieBreaker(a.first, b.first)
            }
        }
        return keyed.sortedWith(if (ascending) cmp else cmp.reversed()).map { it.first }
    }

    private fun loadData(): PinyinData {
        val loader = NameOrdering::class.java.classLoader
        val stream: InputStream? = loader?.getResourceAsStream(RESOURCE)
            ?: NameOrdering::class.java.getResourceAsStream("/$RESOURCE")
            ?: error("缺少拼音排序数据资源 $RESOURCE")
        return GZIPInputStream(stream).bufferedReader(Charsets.UTF_8).useLines { lines ->
            val chars = HashMap<Int, String>(65536)
            val phrases = HashMap<String, List<String>>(4096)
            var maxLen = 0
            lines.forEach { line ->
                if (line.startsWith("C ")) {
                    val sp = line.indexOf(' ', 2)
                    if (sp > 2) {
                        val cp = line.substring(2, sp).toIntOrNull(16)
                        if (cp != null) chars[cp] = line.substring(sp + 1)
                    }
                } else if (line.startsWith("P ")) {
                    val sp = line.indexOf(' ', 2)
                    if (sp > 2) {
                        val phrase = line.substring(2, sp)
                        val py = line.substring(sp + 1).split(',')
                        if (py.isNotEmpty() && py.all { it.isNotBlank() }) {
                            phrases[phrase] = py
                            if (phrase.length > maxLen) maxLen = phrase.length
                        }
                    }
                }
            }
            check(chars.isNotEmpty() && phrases.isNotEmpty()) { "拼音排序数据资源损坏" }
            PinyinData(chars, phrases, maxLen)
        }
    }
}
