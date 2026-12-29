package com.purecopy.reader.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor

/**
 * 一个不可再拆的整页模块：墨水屏整页翻页只会在模块之间分页，绝不把模块切一半。
 *
 * [sectionKey] 非空时表示该模块属于某个可折叠分组（例如下载管理里的同一部作品）：
 * 每一页只要出现该分组的模块，就会在该页顶部重复渲染 [EinkModulePager] 传入的分组标题，
 * 翻到第几页都能直接折叠回分组列表；不同分组不会混在同一页。
 */
data class EinkModule(
    val key: String,
    val sectionKey: String? = null,
    val content: @Composable () -> Unit,
)

/** 一页的排版计划：[range] 对应的模块索引；[spacing] 可为压缩尾部留白后的模块间距。 */
data class EinkPagePlan(
    val range: IntRange,
    val spacing: Int,
    val sectionKey: String? = null,
)

/**
 * 模块分页的纯计算部分（可在 JVM 单测中验证）。
 *
 * 按顺序把模块放进当前页：放得下就留，放不下就整块挪到下一页（不在模块内部切割）；
 * 单个模块高于整页时独占一页，避免拖累前后模块造成连锁错位。
 */
object EinkModulePaging {
    /** 严格按原始间距分页（不压缩尾部），保持早期调用方与单测口径不变。 */
    fun paginate(heights: List<Int>, pageHeight: Int, spacing: Int): List<IntRange> =
        plan(heights, pageHeight, spacing).map { it.range }

    /**
     * 普通模块分页，并支持「末页只剩一两行小字」时的压缩合并：
     * 若最后一页整体高度不超过 [compactTailMaxHeight]，尝试把模块间距从 [spacing]
     * 均匀压缩到不小于 [minSpacing] 后并入前一页，避免小字单独占一页。
     */
    fun plan(
        heights: List<Int>,
        pageHeight: Int,
        spacing: Int,
        minSpacing: Int = spacing,
        compactTailMaxHeight: Int = 0,
    ): List<EinkPagePlan> {
        val base = basePlan(
            heights = heights,
            sections = List(heights.size) { null },
            headerHeights = emptyMap(),
            pageHeight = pageHeight,
            spacing = spacing,
        )
        return compactTail(
            pages = base,
            heights = heights,
            pageHeight = pageHeight,
            spacing = spacing,
            minSpacing = minSpacing.coerceIn(0, spacing.coerceAtLeast(0)),
            compactTailMaxHeight = compactTailMaxHeight,
        )
    }

    /**
     * 带分组头的连续流式分页：
     * - [sectionKeys] 中非空的模块属于对应分组的「延续章节」（分组头 + 首章节由调用方合成普通模块排在最前）；
     * - 模块严格按当前顺序贪心装页：分组开始时**不强制另起一页**，前面的普通模块/作品保持原位，
     *   展开分组的头与首章节可以接在它们后面；只有某页从分组延续章节开头时，才在页顶重复
     *   [headerHeights] 的分组头（含与首个模块的间距），实现「翻到第二页才真正置顶作品名」；
     * - 尾部小字可按 [compactTailMaxHeight] 压缩间距并入前一页。
     */
    fun planWithSections(
        heights: List<Int>,
        sectionKeys: List<String?>,
        headerHeights: Map<String, Int>,
        pageHeight: Int,
        spacing: Int,
        minSpacing: Int = spacing,
        compactTailMaxHeight: Int = 0,
    ): List<EinkPagePlan> {
        val base = basePlan(
            heights = heights,
            sections = sectionKeys,
            headerHeights = headerHeights,
            pageHeight = pageHeight,
            spacing = spacing,
        )
        return compactTail(
            pages = base,
            heights = heights,
            pageHeight = pageHeight,
            spacing = spacing,
            minSpacing = minSpacing.coerceIn(0, spacing.coerceAtLeast(0)),
            compactTailMaxHeight = compactTailMaxHeight,
        )
    }

    private fun basePlan(
        heights: List<Int>,
        sections: List<String?>,
        headerHeights: Map<String, Int>,
        pageHeight: Int,
        spacing: Int,
    ): List<EinkPagePlan> {
        if (heights.isEmpty()) return listOf(EinkPagePlan(0 until 0, spacing.coerceAtLeast(0), null))
        val limit = pageHeight.coerceAtLeast(1)
        val gap = spacing.coerceAtLeast(0)
        val pages = ArrayList<EinkPagePlan>()
        var start = -1
        var end = -1
        var leadSection: String? = null
        var used = 0

        fun flush() {
            if (start >= 0 && end > start) {
                pages += EinkPagePlan(start until end, gap, leadSection)
            }
            start = -1
            end = -1
            leadSection = null
            used = 0
        }

        fun startPage(index: Int, height: Int, section: String?) {
            start = index
            end = index + 1
            if (section != null) {
                val headerH = (headerHeights[section] ?: 0).coerceAtLeast(0)
                leadSection = section
                used = headerH + (if (headerH > 0) gap else 0) + height
            } else {
                leadSection = null
                used = height
            }
        }

        for (i in heights.indices) {
            val h = heights[i].coerceAtLeast(0)
            if (start >= 0) {
                val next = used + gap + h
                if (next <= limit) {
                    end = i + 1
                    used = next
                    continue
                }
                flush()
            }
            // 新页：若该页从分组延续章节开始，页顶预留重复分组头；否则按当前顺序直接接续
            startPage(i, h, sections.getOrNull(i))
        }
        flush()
        return if (pages.isEmpty()) listOf(EinkPagePlan(0 until 0, gap, null)) else pages
    }

    /** 仅最后一页足够小时尝试压缩前一页的模块间距并合并，两组分组页不参与。 */
    private fun compactTail(
        pages: List<EinkPagePlan>,
        heights: List<Int>,
        pageHeight: Int,
        spacing: Int,
        minSpacing: Int,
        compactTailMaxHeight: Int,
    ): List<EinkPagePlan> {
        if (compactTailMaxHeight <= 0 || pages.size < 2) return pages
        val last = pages.last()
        val prev = pages[pages.size - 2]
        if (last.sectionKey != null || prev.sectionKey != null) return pages
        val lastCount = last.range.count()
        val prevCount = prev.range.count()
        if (lastCount <= 0 || prevCount <= 0) return pages

        val lastSum = last.range.sumOf { heights.getOrElse(it) { 0 }.coerceAtLeast(0) }
        val prevSum = prev.range.sumOf { heights.getOrElse(it) { 0 }.coerceAtLeast(0) }
        val tailNormalHeight = lastSum + spacing.coerceAtLeast(0) * (lastCount - 1)
        if (tailNormalHeight > compactTailMaxHeight) return pages

        val totalCount = prevCount + lastCount
        val totalHeight = prevSum + lastSum
        val gaps = totalCount - 1
        if (gaps <= 0) return pages
        val maxGap = Math.floorDiv(pageHeight - totalHeight, gaps)
        if (maxGap < minSpacing) return pages
        val targetGap = maxGap.coerceIn(minSpacing, spacing.coerceAtLeast(0))
        val merged = EinkPagePlan(
            range = prev.range.first..last.range.last,
            spacing = targetGap,
            sectionKey = null,
        )
        return pages.dropLast(2) + merged
    }
}

/**
 * 墨水屏通用整页模块翻页容器。
 *
 * - 屏幕尺寸变化、字体缩放、模块可见内容变化（如网络测速结果逐条追加）都会按实测高度重新分页；
 * - 模块整块显示/整块翻页，不被页面边界切割；允许页面底部留白；
 * - 末尾只剩几行注释小字时自动压缩模块间距并入上一页，避免小字孤零零独占一页；
 * - 支持分组页头（[sectionHeaders] + 模块的 sectionKey），每页顶部都会重复分组头，方便随时折叠；
 * - 底部自带 [EinkPagerBar]（上一页 / 下一页 / 页码跳转，并注册音量键翻页）；
 * - 页码状态用 rememberSaveable 保存，进入二级页再返回时回到原来的页数。
 */
@Composable
fun EinkModulePager(
    modules: List<EinkModule>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    spacing: Dp = 12.dp,
    minSpacing: Dp = 3.dp,
    compactTailMaxHeight: Dp = 140.dp,
    sectionHeaders: Map<String, @Composable () -> Unit> = emptyMap(),
    resetKey: Any? = null,
) {
    var page by rememberSaveable(resetKey) { mutableStateOf(0) }
    var pageCount by remember { mutableStateOf(1) }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val spacingPx = with(density) { spacing.roundToPx() }
    val minSpacingPx = with(density) { minSpacing.roundToPx() }.coerceIn(0, spacingPx)
    val compactMaxPx = with(density) { compactTailMaxHeight.roundToPx() }
    val padLeft = with(density) { contentPadding.calculateLeftPadding(layoutDirection).roundToPx() }
    val padRight = with(density) { contentPadding.calculateRightPadding(layoutDirection).roundToPx() }
    val padTop = with(density) { contentPadding.calculateTopPadding().roundToPx() }
    val padBottom = with(density) { contentPadding.calculateBottomPadding().roundToPx() }

    Column(modifier.fillMaxSize()) {
        SubcomposeLayout(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) { constraints ->
            val innerW = (constraints.maxWidth - padLeft - padRight).coerceAtLeast(0)
            val innerH = (constraints.maxHeight - padTop - padBottom).coerceAtLeast(1)
            val measured: List<List<Placeable>> = if (innerW <= 0) {
                emptyList()
            } else {
                modules.mapIndexed { index, module ->
                    // 槽位按位置而不是按作品 key 复用：排序/折叠导致模块顺序变化时，
                    // SubcomposeLayout 按 key 移动旧槽位会把内容顺序弄乱；按位置复用并更新内容即可保持顺序正确。
                    subcompose("eink_module_$index") { module.content() }.map { measurable ->
                        measurable.measure(
                            Constraints(
                                minWidth = innerW,
                                maxWidth = innerW,
                                minHeight = 0,
                                maxHeight = Constraints.Infinity,
                            )
                        )
                    }
                }
            }
            val headerMeasured: Map<String, List<Placeable>> = if (innerW <= 0) {
                emptyMap()
            } else {
                modules.mapNotNull { it.sectionKey }
                    .distinct()
                    .filter { it in sectionHeaders }
                    .mapIndexed { headerIndex, key ->
                        key to subcompose("eink_section_header_$headerIndex") {
                            sectionHeaders.getValue(key)()
                        }.map { measurable ->
                            measurable.measure(
                                Constraints(
                                    minWidth = innerW,
                                    maxWidth = innerW,
                                    minHeight = 0,
                                    maxHeight = Constraints.Infinity,
                                )
                            )
                        }
                    }
                    .toMap()
            }
            val headerHeights = headerMeasured.mapValues { (_, list) -> list.sumOf { it.height } }
            val sections = modules.map { it.sectionKey }
            val heights = measured.map { list -> list.sumOf { it.height } }
            val compactLimit = minOf(compactMaxPx, (innerH * 0.22f).toInt()).coerceAtLeast(0)
            val pages = EinkModulePaging.planWithSections(
                heights = heights,
                sectionKeys = sections,
                headerHeights = headerHeights,
                pageHeight = innerH,
                spacing = spacingPx,
                minSpacing = minSpacingPx,
                compactTailMaxHeight = compactLimit,
            )
            val count = pages.size.coerceAtLeast(1)
            val safe = page.coerceIn(0, count - 1)
            if (page != safe) page = safe
            if (pageCount != count) pageCount = count
            val plan = pages.getOrElse(safe) { EinkPagePlan(0 until 0, spacingPx, null) }
            layout(constraints.maxWidth, constraints.maxHeight) {
                var y = padTop
                if (plan.sectionKey != null) {
                    val headerPlaceables = headerMeasured[plan.sectionKey].orEmpty()
                    for (p in headerPlaceables) {
                        p.placeRelative(padLeft, y)
                        y += p.height
                    }
                    if ((headerHeights[plan.sectionKey] ?: 0) > 0) y += plan.spacing
                }
                val itemCount = plan.range.count()
                for ((offset, index) in plan.range.withIndex()) {
                    val placeables = measured.getOrNull(index).orEmpty()
                    for (p in placeables) {
                        p.placeRelative(padLeft, y)
                        y += p.height
                    }
                    if (offset < itemCount - 1) y += plan.spacing
                }
            }
        }
        EinkPagerBar(
            page = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
            pageCount = pageCount.coerceAtLeast(1),
            onPageChange = { page = it },
        )
    }
}

/**
 * 均匀列表的整页翻页容器（阅读历史等长列表）。
 *
 * 只组合当前页条目（不会把几百个条目全部测量和加载封面），每页条数按实测行高与可用高度自动计算；
 * 顶部固定控件（搜索框 / 筛选）高度变化、系统字体变化或行数变化都会实时重算分页；
 * 页码同样用 rememberSaveable 保存，返回本页时停在上次翻到的位置。
 */
@Composable
fun <T> EinkPagedList(
    items: List<T>,
    itemKey: (T) -> Any,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    itemSpacing: Dp = 0.dp,
    estimateRowHeight: Dp = 76.dp,
    resetKey: Any? = null,
    emptyContent: @Composable () -> Unit = {},
    itemDivider: (@Composable () -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    var page by rememberSaveable(resetKey) { mutableStateOf(0) }
    var pageCount by remember { mutableStateOf(1) }
    // 行高也必须随页码一起保存：否则返回本页时先用估算行高切片，恢复真实行高后当前页内容会整体偏移
    var rowHeightPx by rememberSaveable(resetKey) { mutableStateOf(0) }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val gapPx = with(density) { itemSpacing.roundToPx() }
    val estimatePx = with(density) { estimateRowHeight.roundToPx() }
    val padTop = with(density) { contentPadding.calculateTopPadding().roundToPx() }
    val padBottom = with(density) { contentPadding.calculateBottomPadding().roundToPx() }
    val padLeft = with(density) { contentPadding.calculateLeftPadding(layoutDirection).roundToPx() }
    val padRight = with(density) { contentPadding.calculateRightPadding(layoutDirection).roundToPx() }

    Column(modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            if (items.isEmpty()) {
                emptyContent()
                SideEffect { if (pageCount != 1) pageCount = 1 }
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val usable = (constraints.maxHeight - padTop - padBottom).coerceAtLeast(1)
                    val rowH = (if (rowHeightPx > 0) rowHeightPx else estimatePx).coerceAtLeast(1)
                    val perPage = floor((usable + gapPx).toFloat() / (rowH + gapPx).toFloat())
                        .toInt()
                        .coerceAtLeast(1)
                    val count = ((items.size + perPage - 1) / perPage).coerceAtLeast(1)
                    val safe = page.coerceIn(0, count - 1)
                    SideEffect { if (pageCount != count) pageCount = count }
                    LaunchedEffect(safe, count) { if (page != safe) page = safe }
                    val slice = items.drop(safe * perPage).take(perPage)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = with(density) { padLeft.toDp() },
                                end = with(density) { padRight.toDp() },
                                top = with(density) { padTop.toDp() },
                                bottom = with(density) { padBottom.toDp() },
                            ),
                        verticalArrangement = Arrangement.spacedBy(itemSpacing),
                    ) {
                        slice.forEachIndexed { index, item ->
                            androidx.compose.runtime.key(itemKey(item)) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onGloballyPositioned { coords ->
                                            val h = coords.size.height
                                            if (h > 0 && rowHeightPx == 0) rowHeightPx = h
                                        },
                                ) {
                                    itemContent(item)
                                    if (itemDivider != null && index < slice.lastIndex) {
                                        itemDivider()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        EinkPagerBar(
            page = page.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
            pageCount = pageCount.coerceAtLeast(1),
            onPageChange = { page = it },
        )
    }
}
