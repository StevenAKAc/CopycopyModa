package com.purecopy.reader.feature.download

import com.purecopy.reader.domain.model.NovelBlock

/** 轻小说的一节：一个标题块开头的正文段，用于 EPUB 目录做「卷 -> 章」。 */
internal data class NovelSection(val title: String, val blocks: List<NovelBlock>)

/**
 * 把整卷正文按标题块切成章节（纯函数，便于单元测试）。
 *
 * 下载单元本身就是「一卷」，卷内章节只体现在正文的 Heading 块里，
 * 所以目录必须按 Heading 拆分，否则目录只会出现「卷 -> 卷」这种无效层级。
 */
internal object NovelSectionSplitter {

    fun split(blocks: List<NovelBlock>, volume: String): List<NovelSection> {
        val sections = mutableListOf<NovelSection>()
        var title = "卷首"
        var current = mutableListOf<NovelBlock>()

        fun flush() {
            if (current.any { it !is NovelBlock.Heading }) {
                sections += NovelSection(title, current.toList())
            }
            current = mutableListOf()
        }

        blocks.forEach { block ->
            if (block is NovelBlock.Heading) {
                flush()
                title = stripVolumePrefix(block.title, volume)
            } else {
                current += block
            }
        }
        flush()
        return sections
    }

    /** 「第一卷 ～第一败～xxx」-> 「～第一败～xxx」；不是卷名开头则原样返回。 */
    fun stripVolumePrefix(title: String, volume: String): String {
        if (volume.isBlank()) return title
        if (!title.startsWith(volume)) return title
        return title.removePrefix(volume)
            .removePrefix(" ")
            .removePrefix("·")
            .trim()
            .ifBlank { title }
    }
}
