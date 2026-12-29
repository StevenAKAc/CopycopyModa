package com.purecopy.reader

import com.purecopy.reader.core.ui.EinkModulePaging
import org.junit.Assert.assertEquals
import org.junit.Test

/** 墨水屏模块分页：只按整模块切页，放不下整块下移，超高模块独占一页。 */
class EinkModulePagingTest {

    @Test
    fun emptyModulesStillHaveOneEmptyPage() {
        val pages = EinkModulePaging.paginate(emptyList(), pageHeight = 500, spacing = 10)
        assertEquals(1, pages.size)
        assertEquals(0 until 0, pages.single())
    }

    @Test
    fun packsModulesGreedilyWithSpacing() {
        // 100+10+150+10+240 = 510 > 500，所以 240 的那块必须整块挪到第二页
        val pages = EinkModulePaging.paginate(listOf(100, 150, 240), pageHeight = 500, spacing = 10)
        assertEquals(listOf(0..1, 2..2), pages)
    }

    @Test
    fun exactFitStaysOnSamePage() {
        val pages = EinkModulePaging.paginate(listOf(100, 100, 100), pageHeight = 320, spacing = 10)
        assertEquals(listOf(0..2), pages)
    }

    @Test
    fun oversizedModuleGetsOwnPageWithoutAffectingNeighbours() {
        // 第 2 块单独高于整页：前面模块正常一页，它独占一页，后面的仍能继续排
        val pages = EinkModulePaging.paginate(listOf(100, 800, 100, 100), pageHeight = 500, spacing = 10)
        assertEquals(listOf(0..0, 1..1, 2..3), pages)
    }

    @Test
    fun everyModuleAppearsExactlyOnceAndPagesAreContiguous() {
        val heights = listOf(40, 120, 200, 60, 90, 310, 80, 150, 170)
        val pages = EinkModulePaging.paginate(heights, pageHeight = 420, spacing = 12)
        val flattened = pages.flatMap { it.toList() }
        assertEquals(heights.indices.toList(), flattened)
        pages.forEach { page ->
            if (page.count() > 1) {
                val used = page.sumOf { heights[it] } + 12 * (page.count() - 1)
                org.junit.Assert.assertTrue("page overflow: $page used=$used", used <= 420)
            }
        }
    }

    @Test
    fun dynamicModuleInsertionRepaginates() {
        val before = EinkModulePaging.paginate(listOf(100, 100, 100), pageHeight = 250, spacing = 10)
        val after = EinkModulePaging.paginate(listOf(100, 100, 100, 100), pageHeight = 250, spacing = 10)
        assertEquals(listOf(0..1, 2..2), before)
        assertEquals(listOf(0..1, 2..3), after)
    }

    @Test
    fun tinyTailPageCompressesSpacingAndMergesIntoPreviousPage() {
        // 严格分页：第 3 块（尾注小字）本来会单独占一页
        val strict = EinkModulePaging.plan(listOf(200, 200, 200), pageHeight = 600, spacing = 10)
        assertEquals(listOf(0..1, 2..2), strict.map { it.range })

        // 允许压缩间距后：3 块共 600px，间距压缩到 0 正好并入同一页
        val merged = EinkModulePaging.plan(
            heights = listOf(200, 200, 200),
            pageHeight = 600,
            spacing = 10,
            minSpacing = 0,
            compactTailMaxHeight = 250,
        )
        assertEquals(listOf(0..2), merged.map { it.range })
        assertEquals(0, merged.single().spacing)
    }

    @Test
    fun compactionUsesLargestReadableSpacingThatFits() {
        val plans = EinkModulePaging.plan(
            heights = listOf(180, 180, 180),
            pageHeight = 560,
            spacing = 20,
            minSpacing = 3,
            compactTailMaxHeight = 200,
        )
        assertEquals(listOf(0..2), plans.map { it.range })
        // 总内容 540，两条间隔可各分 (560-540)/2 = 10px
        assertEquals(10, plans.single().spacing)
    }

    @Test
    fun noMergeWhenEvenMinimumSpacingCannotFitTinyTail() {
        val plans = EinkModulePaging.plan(
            heights = listOf(200, 200, 150),
            pageHeight = 540,
            spacing = 10,
            minSpacing = 5,
            compactTailMaxHeight = 200,
        )
        assertEquals(listOf(0..1, 2..2), plans.map { it.range })
        assertEquals(10, plans[0].spacing)
    }

    @Test
    fun nonTinyTailIsNotSqueezedIntoPreviousPage() {
        val plans = EinkModulePaging.plan(
            heights = listOf(200, 200, 200),
            pageHeight = 600,
            spacing = 10,
            minSpacing = 0,
            compactTailMaxHeight = 150,
        )
        assertEquals(listOf(0..1, 2..2), plans.map { it.range })
    }

    @Test
    fun sectionPagesRepeatHeaderOnEveryPageAndKeepGroupsSeparate() {
        // 同一作品 3 个章节模块，分组头高 60、页高 300：每页都要为分组头留出空间
        val plans = EinkModulePaging.planWithSections(
            heights = listOf(100, 100, 100),
            sectionKeys = listOf("g1", "g1", "g1"),
            headerHeights = mapOf("g1" to 60),
            pageHeight = 300,
            spacing = 10,
        )
        assertEquals(listOf(0..1, 2..2), plans.map { it.range })
        assertEquals(listOf("g1", "g1"), plans.map { it.sectionKey })
        // 每页实际占用：60 头 + 10 + 100 + 10 + 100 = 280 <= 300
    }

    @Test
    fun expandedNonFirstWorkStaysInlineOnFirstPageAndOnlyRepeatsHeaderAfterPageBreak() {
        // A 折叠作品 70，B 展开后的「抽屉+首章节」整体 110，B 后续章节各 55（后缀页重复 B 头 70）
        val plans = EinkModulePaging.planWithSections(
            heights = listOf(70, 110, 55, 55),
            sectionKeys = listOf(null, null, "B", "B"),
            headerHeights = mapOf("B" to 70),
            pageHeight = 260,
            spacing = 10,
        )
        // 第一页：A(70) + 10 + B抽屉&首话(110) + 10 + B续章(55)=255，A 仍在第一位，B 头不强行置顶也不被挪走
        // 第二页：以 B 续章开头 → 页顶重复 B 头(70) + 10 + 55
        assertEquals(listOf(0..2, 3..3), plans.map { it.range })
        assertEquals(listOf(null, "B"), plans.map { it.sectionKey })
    }

    @Test
    fun expandingFirstWorkWithNoRoomMovesWholeHeaderAndFirstChapterTogether() {
        val plans = EinkModulePaging.planWithSections(
            heights = listOf(100, 130),
            sectionKeys = listOf(null, null),
            headerHeights = emptyMap(),
            pageHeight = 200,
            spacing = 10,
        )
        // 第二个模块是 B 的抽屉+首话整体：放不下就整体挪到第二页，但不再额外叠一层重复抽屉
        assertEquals(listOf(0..0, 1..1), plans.map { it.range })
        assertEquals(listOf(null, null), plans.map { it.sectionKey })
    }

    @Test
    fun ordinaryAndExpandedWorkModulesFlowInCurrentOrderWhenTheyFit() {
        val plans = EinkModulePaging.planWithSections(
            heights = listOf(50, 80, 80),
            sectionKeys = listOf(null, null, null),
            headerHeights = mapOf("B" to 40),
            pageHeight = 300,
            spacing = 10,
        )
        assertEquals(listOf(0..2), plans.map { it.range })
        assertEquals(listOf<String?>(null), plans.map { it.sectionKey })
    }
}
