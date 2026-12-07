package com.purecopy.reader.feature.detail

/**
 * 长按拖动选章的选择集计算（纯函数，便于测试）。
 *
 * 默认是「叠加」：起点到当前区间的章节并进已有选择；
 * 当整页都已选中、且从已选中的章节开始拖时，切换为「剔除」：
 * 拖过哪一段就取消哪一段，这样「全选」之后仍然可以反向取消。
 */
internal object DragSelection {

    fun next(
        base: Set<String>,
        range: Set<String>,
        subtract: Boolean,
    ): Set<String> = if (subtract) base - range else base + range
}
