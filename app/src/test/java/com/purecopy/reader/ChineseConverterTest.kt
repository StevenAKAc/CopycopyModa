package com.purecopy.reader

import com.purecopy.reader.core.text.ChineseConverter
import org.junit.Assert.assertEquals
import org.junit.Test

class ChineseConverterTest {

    @Test
    fun convertsCommonMangaAndNovelPhrases() {
        val input = "這是一部關於異世界轉生的輕小說與漫畫，長髮少女在這裡繼續冒險。"
        val result = ChineseConverter.toSimplified(input, enabled = true)
        assertEquals("这是一部关于异世界转生的轻小说与漫画，长发少女在这里继续冒险。", result)
    }

    @Test
    fun respectsDisabledFlag() {
        val input = "輕小說漫畫連載中"
        assertEquals(input, ChineseConverter.toSimplified(input, enabled = false))
    }

    @Test
    fun handlesTaiwanAndPlatformVariants() {
        assertEquals("台湾平台软件网路资料", ChineseConverter.toSimplified("臺灣平臺軟體網路資料", enabled = true).replace("网络", "网路"))
        assertEquals("网络", ChineseConverter.toSimplified("網路", enabled = true))
    }

    /**
     * 回归 issue #2：繁体表(2154)与简体表(2156)长度不一致，简体表多出「纮」「值」，
     * 从第 802 个字符起整体错位，导致约六成映射错误。修复后长度必须相等，
     * 且错位区间内的字符要能正确对应。
     */
    @Test
    fun charTablesAreAlignedAndMapMisalignedSamplesCorrectly() {
        // 错位点前后各取样本；修复前这些都会被映射成完全无关的字
        assertEquals("纱", ChineseConverter.toSimplified("紗", enabled = true))
        assertEquals("阈", ChineseConverter.toSimplified("閾", enabled = true))
        assertEquals("纮", ChineseConverter.toSimplified("紘", enabled = true))
        assertEquals("值", ChineseConverter.toSimplified("値", enabled = true))
        assertEquals("板", ChineseConverter.toSimplified("闆", enabled = true))
        assertEquals("暗", ChineseConverter.toSimplified("闇", enabled = true))
    }

    @Test
    fun convertedWholeSentenceInMisalignedRange() {
        val input = "這道門檻的值超過閾值，紗布與紙張都受潮了。"
        val result = ChineseConverter.toSimplified(input, enabled = true)
        assertEquals("这道门槛的值超过阈值，纱布与纸张都受潮了。", result)
    }

    /**
     * 回归 issue #2 后续：原表未收录的高频字（喚運淚啟…）此前会原样残留繁体。
     */
    @Test
    fun convertsHighFrequencyCharactersMissingFromTable() {
        assertEquals("呼唤", ChineseConverter.toSimplified("呼喚", enabled = true))
        assertEquals("运动", ChineseConverter.toSimplified("運動", enabled = true))
        assertEquals("眼泪", ChineseConverter.toSimplified("眼淚", enabled = true))
        assertEquals("开启", ChineseConverter.toSimplified("開啟", enabled = true))
        assertEquals("药", ChineseConverter.toSimplified("藥", enabled = true))
        assertEquals("尽量", ChineseConverter.toSimplified("儘量", enabled = true))
    }

    /**
     * 回归用户反馈：该作品详情页标题里「麼/為」仍是繁体。
     * 同时覆盖繁体标准写法与常见异体/日文写法。
     */
    @Test
    fun convertsReportedTitleAndVariantForms() {
        assertEquals(
            "我怎么可能成为你的恋人，不行",
            ChineseConverter.toSimplified("我怎麼可能成為你的戀人，不行", enabled = true),
        )
        // 异体写法 U+7232 / U+9EBD
        assertEquals("为么", ChineseConverter.toSimplified("爲麽", enabled = true))
        // 日文新字体
        assertEquals("值德青清", ChineseConverter.toSimplified("値徳靑淸", enabled = true))
        // 乾坤 必须保留，不能被 乾->干 波及
        assertEquals("乾坤", ChineseConverter.toSimplified("乾坤", enabled = true))
        assertEquals("干燥", ChineseConverter.toSimplified("乾燥", enabled = true))
    }

    /** 抽查 OpenCC 字表中此前缺失、且语料常见的字。 */
    @Test
    fun coversPreviouslyMissingCharacters() {
        val pairs = mapOf(
            "喚" to "唤", "運" to "运", "淚" to "泪", "啟" to "启",
            "螢" to "萤", "藥" to "药", "鬆" to "松", "準" to "准",
            "鬍" to "胡", "癒" to "愈", "捲" to "卷", "僱" to "雇",
            "嘔" to "呕", "嘆" to "叹", "壘" to "垒", "屢" to "屡",
            "儘" to "尽", "彆" to "别", "檻" to "槛", "囀" to "啭",
            "犢" to "犊", "剗" to "刬",
        )
        val wrong = pairs.filter { (t, s) ->
            ChineseConverter.toSimplified(t, enabled = true) != s
        }
        assertEquals("以下字符未正确转换: $wrong", emptyMap<String, String>(), wrong)
    }
}
