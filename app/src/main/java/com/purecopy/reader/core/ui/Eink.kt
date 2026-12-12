package com.purecopy.reader.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 墨水屏模式。
 *
 * 由设置页（或在墨水屏专用包里默认打开）控制，只影响呈现方式，不改数据与逻辑：
 * 无动画 / 无涟漪 / 无横幅轮播 / 一级界面按钮整页翻页 / 黑白灰高对比 / 封面去色。
 */
val LocalEinkMode = compositionLocalOf { false }

/** 把彩色图压成灰度：墨水屏上彩色会变成脏灰，不如直接给黑白。 */
val EinkGrayscale: ColorFilter by lazy {
    ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
}

/**
 * 整页翻页的网格（墨水屏用）。
 *
 * 不用 LazyGrid：墨水屏上惯性滚动是灾难，这里按「一页 = columns × rows」切片，
 * 用「上一页 / 下一页」按钮翻页，页与页之间不滚动、不做动画。
 */
@Composable
fun EinkPagedGrid(
    itemCount: Int,
    page: Int,
    onPageChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** 一行几部：墨水屏按第一版的 4 列来，卡片够大、看着不挤 */
    columns: Int = 4,
    /** 卡片封面宽高比；传 null 表示用 [fixedItemHeight] 的按钮式条目 */
    itemAspectRatio: Float? = 0.73f,
    textHeight: Dp = 54.dp,
    fixedItemHeight: Dp = 48.dp,
    header: (@Composable () -> Unit)? = null,
    onLastPage: (() -> Unit)? = null,
    itemContent: @Composable (index: Int) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val gap = 8.dp
        val horizontalPadding = 12.dp
        val usableW = (maxWidth - horizontalPadding * 2).coerceAtLeast(120.dp)
        val itemW = ((usableW - gap * (columns - 1)) / columns).coerceAtLeast(1.dp)
        // 行高按「封面比例 + 文字块」算死：行高了会被裁、行矮了会压扁，都不能靠 weight 猜
        val itemH = if (itemAspectRatio != null) itemW / itemAspectRatio + textHeight else fixedItemHeight
        val headerH = if (header != null) 32.dp else 0.dp
        val pagerH = 56.dp
        val availableH = (maxHeight - headerH - pagerH).coerceAtLeast(itemH)
        // 行数固定 3 行（第一版的排布）；行高按可用高度摊开，正好铺到翻页条
        val rows = 3
        val rowH = ((availableH - gap * (rows - 1)) / rows).coerceAtLeast(1.dp)
        val pageSize = (columns * rows).coerceAtLeast(1)
        val pageCount = ((itemCount + pageSize - 1) / pageSize).coerceAtLeast(1)
        val safePage = page.coerceIn(0, pageCount - 1)
        val from = safePage * pageSize
        val to = (from + pageSize).coerceAtMost(itemCount)

        Column(Modifier.fillMaxSize()) {
            header?.invoke()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = horizontalPadding),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                for (row in 0 until rows) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(rowH),
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        for (col in 0 until columns) {
                            val index = from + row * columns + col
                            if (index < to) {
                                Box(Modifier.weight(1f).fillMaxHeight()) { itemContent(index) }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            EinkPagerBar(
                page = safePage,
                pageCount = pageCount,
                onPageChange = { next ->
                    onPageChange(next)
                    if (next >= pageCount - 1) onLastPage?.invoke()
                },
            )
        }
    }
}

@Composable
fun EinkPagerBar(
    page: Int,
    pageCount: Int,
    onPageChange: (page: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = { if (page > 0) onPageChange(page - 1) },
            enabled = page > 0,
        ) { Text("上一页") }
        Text(
            text = "${page + 1} / $pageCount",
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        OutlinedButton(
            onClick = { if (page < pageCount - 1) onPageChange(page + 1) },
            enabled = page < pageCount - 1,
        ) { Text("下一页") }
    }
}
