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

    /**
     * 用户反馈：「咒术回战」在一级界面仍是繁体/日文字形。
     * 繁体标准写法、日文新字体写法都要能落到同一个结果。
     */
    @Test
    fun convertsJudutsuKaisenInBothWritings() {
        assertEquals("咒术回战", ChineseConverter.toSimplified("呪術廻戦", enabled = true))
        assertEquals("咒术回战", ChineseConverter.toSimplified("咒術迴戰", enabled = true))
        assertEquals("鬼灭之刃", ChineseConverter.toSimplified("鬼滅之刃", enabled = true))
    }

    /** 第二批日文新字体抽样：JT 写法必须全部落到简体。 */
    @Test
    fun coversExpandedJapaneseShinjitai() {
        val pairs = mapOf(
            "売" to "卖", "読" to "读", "変" to "变", "悪" to "恶",
            "圧" to "压", "応" to "应", "仮" to "假", "価" to "价",
            "絵" to "绘", "拡" to "扩", "楽" to "乐", "気" to "气",
            "帰" to "归", "戯" to "戏", "犠" to "牺", "拠" to "据",
            "挙" to "举", "郷" to "乡", "暁" to "晓", "駆" to "驱",
            "恵" to "惠", "掲" to "揭", "継" to "继", "芸" to "艺",
            "撃" to "击", "倹" to "俭", "剣" to "剑", "険" to "险",
            "圏" to "圈", "顕" to "显", "厳" to "严", "効" to "效",
            "鉱" to "矿", "済" to "济", "斎" to "斋", "剤" to "剂",
            "雑" to "杂", "桟" to "栈", "賛" to "赞", "歯" to "齿",
            "児" to "儿", "実" to "实", "舎" to "舍", "釈" to "释",
            "収" to "收", "従" to "从", "獣" to "兽", "縦" to "纵",
            "粛" to "肃", "処" to "处", "諸" to "诸", "奨" to "奖",
            "証" to "证", "乗" to "乘", "剰" to "剩", "壌" to "壤",
            "譲" to "让", "醸" to "酿", "図" to "图", "粋" to "粹",
            "酔" to "醉", "穂" to "穗", "髄" to "髓", "瀬" to "濑",
            "摂" to "摄", "専" to "专", "繊" to "纤", "銭" to "钱",
            "荘" to "庄", "捜" to "搜", "挿" to "插", "巣" to "巢",
            "騒" to "骚", "増" to "增", "蔵" to "藏", "贈" to "赠",
            "臓" to "脏", "続" to "续", "対" to "对", "帯" to "带",
            "滝" to "泷", "択" to "择", "沢" to "泽", "単" to "单",
            "団" to "团", "遅" to "迟", "鋳" to "铸", "庁" to "厅",
            "徴" to "征", "聴" to "听", "腸" to "肠", "長" to "长",
            "張" to "张", "脹" to "胀", "陳" to "陈", "鎮" to "镇",
            "逓" to "递", "転" to "转", "伝" to "传", "闘" to "斗",
            "縄" to "绳", "悩" to "恼", "脳" to "脑", "覇" to "霸",
            "廃" to "废", "発" to "发", "髪" to "发", "抜" to "拔",
            "飯" to "饭", "浜" to "滨", "賓" to "宾", "頻" to "频",
        )
        val wrong = pairs.filter { (t, s) ->
            ChineseConverter.toSimplified(t, enabled = true) != s
        }
        assertEquals("以下日文新字体未正确转换: $wrong", emptyMap<String, String>(), wrong)
    }

    /** 多音字钉住：不能因为单字替换把常用词改错（避免机翻感）。 */
    @Test
    fun keepsAmbiguousWordsIntact() {
        assertEquals("乾隆", ChineseConverter.toSimplified("乾隆", enabled = true))
        assertEquals("慰藉", ChineseConverter.toSimplified("慰藉", enabled = true))
        assertEquals("狼藉", ChineseConverter.toSimplified("狼藉", enabled = true))
        assertEquals("借口", ChineseConverter.toSimplified("藉口", enabled = true))
        assertEquals("只身", ChineseConverter.toSimplified("隻身", enabled = true))
        assertEquals("著名", ChineseConverter.toSimplified("著名", enabled = true))
        assertEquals("着急", ChineseConverter.toSimplified("著急", enabled = true))
    }
}
