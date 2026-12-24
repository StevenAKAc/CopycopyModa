package com.purecopy.reader.core.ui

/**
 * 墨水屏详情页章节网格的纯计算部分。
 *
 * 必须和 LazyVerticalGrid(GridCells.Adaptive(minSize = 104.dp), contentPadding = 16.dp,
 * verticalArrangement = spacedBy(8.dp)) 的真实占位一致，否则整页会多算一行导致最底行被裁。
 *
 * 精确占位：top/bottom padding 32 + header + rows*(row + gap)
 * （header 与第一行之间的间距 + 行与行之间的间距，合计正好 rows 个 gap）。
 */
object EinkChapterGrid {
    const val CONTENT_PADDING_DP = 32f
    const val GAP_DP = 8f
    const val SAFE_DP = 10f
    const val MIN_CELL_DP = 104f
    const val MAX_ROWS = 10

    fun columns(viewportWidthDp: Float): Int {
        // Adaptive 的列数按去掉左右 contentPadding 后的可用宽度计算
        val gridWidth = (viewportWidthDp - CONTENT_PADDING_DP).coerceAtLeast(1f)
        return ((gridWidth + GAP_DP) / (MIN_CELL_DP + GAP_DP)).toInt().coerceAtLeast(2)
    }

    fun rows(viewportHeightDp: Float, headerHeightDp: Float, rowHeightDp: Float): Int {
        val usable = viewportHeightDp - headerHeightDp - CONTENT_PADDING_DP - SAFE_DP
        return (usable / (rowHeightDp + GAP_DP)).toInt().coerceIn(1, MAX_ROWS)
    }

    fun requiredHeightDp(headerHeightDp: Float, rowHeightDp: Float, rows: Int): Float =
        headerHeightDp + CONTENT_PADDING_DP + rows * (rowHeightDp + GAP_DP)

    fun pageSize(viewportWidthDp: Float, viewportHeightDp: Float, headerHeightDp: Float, rowHeightDp: Float): Int =
        (columns(viewportWidthDp) * rows(viewportHeightDp, headerHeightDp, rowHeightDp)).coerceAtLeast(1)
}
