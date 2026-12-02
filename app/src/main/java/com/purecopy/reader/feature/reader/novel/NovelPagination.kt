package com.purecopy.reader.feature.reader.novel

import com.purecopy.reader.domain.model.NovelBlock
import kotlin.math.max

data class NovelPageSlice(
    val pageIndex: Int,
    val startCharOffset: Int,
    val blocks: List<NovelBlock>,
)

/**
 * Pure Kotlin deterministic light-novel paginator.
 * Computes exact page slices based on viewport width/height, font size, line height,
 * and paragraph spacing, keeping inline illustrations on dedicated visual pages
 * and preserving the reader's character offset when typography settings change.
 */
object NovelPaginator {

    fun paginate(
        blocks: List<NovelBlock>,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontSizeSp: Float,
        lineHeightMultiplier: Float,
        paragraphSpacingDp: Float,
        horizontalPaddingDp: Float,
    ): List<NovelPageSlice> {
        if (blocks.isEmpty()) return emptyList()

        val usableWidth = max(120f, viewportWidthDp - horizontalPaddingDp * 2f)
        val usableHeight = max(200f, viewportHeightDp - 72f) // reserve header + footer bar
        val charsPerLine = max(8, (usableWidth / (fontSizeSp * 1.02f)).toInt())
        val lineHeightDp = fontSizeSp * lineHeightMultiplier

        val pages = mutableListOf<NovelPageSlice>()
        var currentBlocks = mutableListOf<NovelBlock>()
        var currentHeight = 0f
        var currentStartOffset = 0

        fun flushPage() {
            if (currentBlocks.isNotEmpty()) {
                pages.add(
                    NovelPageSlice(
                        pageIndex = pages.size,
                        startCharOffset = currentStartOffset,
                        blocks = currentBlocks.toList(),
                    )
                )
                currentBlocks = mutableListOf()
                currentHeight = 0f
            }
        }

        for (block in blocks) {
            when (block) {
                is NovelBlock.Illustration -> {
                    flushPage()
                    pages.add(
                        NovelPageSlice(
                            pageIndex = pages.size,
                            startCharOffset = block.charOffset,
                            blocks = listOf(block),
                        )
                    )
                }

                is NovelBlock.Heading -> {
                    val headingHeight = lineHeightDp * 2.2f + paragraphSpacingDp
                    if (currentBlocks.isNotEmpty() && currentHeight + headingHeight > usableHeight) {
                        flushPage()
                    }
                    if (currentBlocks.isEmpty()) currentStartOffset = 0
                    currentBlocks.add(block)
                    currentHeight += headingHeight
                }

                is NovelBlock.Paragraph -> {
                    var remaining = block.text
                    var offsetCursor = block.charOffset
                    var isFirstChunk = true

                    while (remaining.isNotEmpty()) {
                        val effectiveText = if (isFirstChunk) "　　$remaining" else remaining
                        val linesNeeded = ((effectiveText.length + charsPerLine - 1) / charsPerLine).coerceAtLeast(1)
                        val chunkHeight = linesNeeded * lineHeightDp + paragraphSpacingDp

                        if (currentHeight + chunkHeight <= usableHeight) {
                            if (currentBlocks.isEmpty()) currentStartOffset = offsetCursor
                            currentBlocks.add(
                                NovelBlock.Paragraph(
                                    text = if (isFirstChunk) "　　$remaining" else remaining,
                                    charOffset = offsetCursor,
                                )
                            )
                            currentHeight += chunkHeight
                            remaining = ""
                        } else {
                            val remainingHeight = usableHeight - currentHeight
                            val fitLines = (remainingHeight / lineHeightDp).toInt()
                            if (fitLines <= 0) {
                                flushPage()
                                continue
                            }
                            val indentChars = if (isFirstChunk) 2 else 0
                            val takeRaw = (fitLines * charsPerLine - indentChars).coerceIn(1, remaining.length)
                            val slice = remaining.substring(0, takeRaw)
                            if (currentBlocks.isEmpty()) currentStartOffset = offsetCursor
                            currentBlocks.add(
                                NovelBlock.Paragraph(
                                    text = if (isFirstChunk) "　　$slice" else slice,
                                    charOffset = offsetCursor,
                                )
                            )
                            remaining = remaining.substring(takeRaw)
                            offsetCursor += takeRaw
                            isFirstChunk = false
                            flushPage()
                        }
                    }
                }
            }
        }
        flushPage()
        return pages
    }

    fun findPageIndexForOffset(pages: List<NovelPageSlice>, charOffset: Int): Int {
        if (pages.isEmpty()) return 0
        var best = 0
        for (i in pages.indices) {
            if (pages[i].startCharOffset <= charOffset) {
                best = i
            } else {
                break
            }
        }
        return best
    }
}
