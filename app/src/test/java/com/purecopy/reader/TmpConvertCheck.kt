package com.purecopy.reader

import com.purecopy.reader.core.text.ChineseConverter
import org.junit.Test

class TmpConvertCheck {
    @Test
    fun printSamples() {
        listOf("給我你的種子吧！", "當代忍者", "我怎麼可能成為你的戀人", "給當說國學").forEach {
            println("$it -> " + ChineseConverter.toSimplified(it, true))
        }
    }
}
