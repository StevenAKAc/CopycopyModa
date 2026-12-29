package com.purecopy.reader

import com.purecopy.reader.core.text.NameOrdering
import org.junit.Assert.assertEquals
import org.junit.Test

/** 名称拼音排序：严格按音节字母顺序，覆盖繁体、常见多音词与多字词。 */
class NameOrderingTest {

    @Test
    fun syllablesUsePhraseOverridesForPolyphonicCharacters() {
        assertEquals(listOf("chong", "sheng"), NameOrdering.syllables("重生"))
        assertEquals(listOf("chang", "sheng"), NameOrdering.syllables("长生"))
        assertEquals(listOf("chang", "sheng"), NameOrdering.syllables("長生")) // 繁体先转简体再查词
        assertEquals(listOf("yin", "yue"), NameOrdering.syllables("音乐"))
        assertEquals(listOf("jue", "se"), NameOrdering.syllables("角色"))
        assertEquals(listOf("yin", "hang"), NameOrdering.syllables("银行"))
        assertEquals(listOf("xi", "tong"), NameOrdering.syllables("系统"))
        assertEquals(listOf("xiang", "jiao"), NameOrdering.syllables("香蕉"))
    }

    @Test
    fun sortedStrictlyByPinyinForSimplifiedTraditionalAndMixedTitles() {
        val titles = listOf(
            "敗北女角", "腦洞學生會", "魅魔小姐", "轉生", "重生", "長生",
            "關於我轉生變成史萊姆這檔事", "魔法少女", "戀愛", "青之驅魔師",
            "系統", "異世界", "阿狸", "測試", "蘋果", "香蕉",
        )
        val expected = listOf(
            "阿狸",        // a
            "敗北女角",    // bai
            "測試",        // ce
            "長生",        // chang（長生，不是 zhang）
            "重生",        // chong（重生，不是 zhong）
            "關於我轉生變成史萊姆這檔事", // guan
            "戀愛",        // lian
            "魅魔小姐",    // mei
            "魔法少女",    // mo
            "腦洞學生會",  // nao
            "蘋果",        // ping
            "青之驅魔師",  // qing
            "系統",        // xi（xi 音节排在 xiang 前）
            "香蕉",        // xiang
            "異世界",      // yi
            "轉生",        // zhuan
        )
        assertEquals(expected, titles.sortedWith(NameOrdering.comparator()))
        assertEquals(expected.reversed(), titles.sortedWith(NameOrdering.comparator().reversed()))
    }

    @Test
    fun samePinyinFallsBackStablyAndFullyComparable() {
        val titles = listOf("苹果", "平安", "苹果")
        val sorted = titles.sortedWith(NameOrdering.comparator())
        assertEquals(listOf("平安", "苹果", "苹果"), sorted)
        assertEquals(0, NameOrdering.comparator().compare("苹果", "苹果"))
    }
}
