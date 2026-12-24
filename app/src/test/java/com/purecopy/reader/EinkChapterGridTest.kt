package com.purecopy.reader

import com.purecopy.reader.core.ui.EinkChapterGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EinkChapterGridTest {
    @Test fun columnsMatchAdaptiveGridWidth() {
        // 800dp - 左右各 16dp = 768dp；Adaptive(104dp, gap 8dp) 实际只能放 6 列
        assertEquals(6, EinkChapterGrid.columns(800f))
        // 813.33dp 宽屏可放 7 列
        assertEquals(7, EinkChapterGrid.columns(813.33f))
    }

    @Test fun previousBoundaryNoLongerOverflowsViewport() {
        // 旧公式会算出 7 行（实际需要 624dp，超过 622dp 被裁 2dp）；新公式留安全余量后放 6 行
        val rows = EinkChapterGrid.rows(viewportHeightDp = 622f, headerHeightDp = 200f, rowHeightDp = 48f)
        assertEquals(6, rows)
        assertTrue(EinkChapterGrid.requiredHeightDp(200f, 48f, rows) <= 622f)
    }

    @Test fun requiredHeightNeverExceedsViewportForAnySample() {
        val headers = listOf(120f, 240f, 360f, 480f)
        val rowHeights = listOf(44f, 50f, 56f, 64f)
        val viewports = listOf(480f, 600f, 622f, 700f, 900f, 1219f)
        for (h in headers) for (r in rowHeights) for (v in viewports) {
            // 视口至少放得下表头 + 一行时才应保证不裁切；连一行都放不下属于极端布局
            if (v - h - EinkChapterGrid.CONTENT_PADDING_DP < r + EinkChapterGrid.GAP_DP) continue
            val rows = EinkChapterGrid.rows(v, h, r)
            assertTrue(
                "overflow h=$h r=$r v=$v rows=$rows",
                EinkChapterGrid.requiredHeightDp(h, r, rows) <= v,
            )
        }
    }

    @Test fun pageSizeNeverZero() {
        assertTrue(EinkChapterGrid.pageSize(320f, 320f, 0f, 100f) >= 1)
        assertEquals(6 * 6, EinkChapterGrid.pageSize(800f, 622f, 200f, 48f))
    }
}
