package com.purecopy.reader.core.text

import java.text.Collator
import java.util.Locale

/**
 * 名称排序（纯函数，便于单元测试）。
 *
 * 中文不能按 Unicode 码点排：码点顺序是「白测苹香中阿」这类无意义顺序，用户看到的就是
 * 「汉字没有按拼音排」。这里使用系统 ICU/Java 的 `zh_CN` Collator，按普通话拼音字母顺序比较；
 * `PRIMARY` 强度忽略大小写与声调（同音字再按小写字典序与原文稳定兜底）。
 *
 * 简繁转换发生在展示取数层，标题最终可能是简体或繁体；Collator 对两边都按拼音处理，
 * 不依赖是否已经转过简体。
 */
internal object NameOrdering {

    fun comparator(): Comparator<String> {
        val collator = Collator.getInstance(Locale.CHINA)
        collator.strength = Collator.PRIMARY
        return Comparator { a, b ->
            val primary = collator.compare(a, b)
            if (primary != 0) {
                primary
            } else {
                val lower = a.lowercase(Locale.ROOT).compareTo(b.lowercase(Locale.ROOT))
                if (lower != 0) lower else a.compareTo(b)
            }
        }
    }
}
