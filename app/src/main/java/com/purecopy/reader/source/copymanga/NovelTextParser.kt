package com.purecopy.reader.source.copymanga

import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import java.nio.charset.Charset

data class RawNovelEntry(
    val name: String,
    val contentType: Int, // 1 = text, 2 = image
    val contentUrl: String? = null,
    val startLines: Int = -1,
    val endLines: Int = -1,
)

object NovelTextParser {

    private val numericRefRegex = Regex("""&#(?:([0-9]+)|[xX]([0-9a-fA-F]+));""")

    fun decodeBytes(bytes: ByteArray, encodingName: String): String {
        val normalized = encodingName.trim().lowercase().replace("-", "").replace("_", "")
        val charset = when (normalized) {
            "", "utf8" -> Charsets.UTF_8
            "gbk", "gb2312", "cp936" -> runCatching { Charset.forName("GB18030") }
                .getOrElse { Charset.forName("GBK") }
            "gb18030" -> Charset.forName("GB18030")
            else -> runCatching { Charset.forName(encodingName.trim()) }.getOrDefault(Charsets.UTF_8)
        }
        val decoded = String(bytes, charset)
        return if (decoded.isNotEmpty() && decoded[0] == '\uFEFF') {
            decoded.substring(1)
        } else {
            decoded
        }
    }

    fun decodeNumericReferences(text: String): String {
        if (!text.contains("&#")) return text
        return numericRefRegex.replace(text) { m ->
            val dec = m.groupValues[1]
            val hex = m.groupValues[2]
            val codePoint = if (dec.isNotEmpty()) {
                dec.toIntOrNull(10)
            } else {
                hex.toIntOrNull(16)
            }
            if (codePoint == null ||
                codePoint < 0x20 ||
                (codePoint in 0x7F..0x9F) ||
                (codePoint in 0xD800..0xDFFF) ||
                codePoint == 0x2028 ||
                codePoint == 0x2029 ||
                codePoint > 0x10FFFF
            ) {
                m.value
            } else {
                String(Character.toChars(codePoint))
            }
        }
    }

    fun buildVolumeContent(
        volumeId: String,
        volumeName: String,
        prevVolumeId: String?,
        nextVolumeId: String?,
        rawText: String,
        entries: List<RawNovelEntry>,
        encoding: String,
    ): NovelChapterContent {
        val lines = rawText.split(Regex("""\r\n|\n|\r"""))
        val blocks = mutableListOf<NovelBlock>()
        val sectionTitles = mutableListOf<Pair<String, Int>>()
        var charCursor = 0

        if (entries.isEmpty()) {
            lines.forEach { rawLine ->
                val clean = decodeNumericReferences(rawLine).trim()
                if (clean.isNotEmpty()) {
                    blocks.add(NovelBlock.Paragraph(clean, charCursor))
                    charCursor += clean.length + 1
                }
            }
        } else {
            entries.forEachIndexed { idx, entry ->
                val title = entry.name.trim()
                if (title.isNotEmpty()) {
                    sectionTitles.add(title to blocks.size)
                    blocks.add(NovelBlock.Heading(title, idx))
                }
                when (entry.contentType) {
                    1 -> {
                        val start = entry.startLines.coerceAtLeast(0)
                        val end = entry.endLines.coerceAtMost(lines.size)
                        if (start < end) {
                            for (lineIndex in start until end) {
                                val clean = decodeNumericReferences(lines[lineIndex]).trim()
                                if (clean.isNotEmpty()) {
                                    blocks.add(NovelBlock.Paragraph(clean, charCursor))
                                    charCursor += clean.length + 1
                                }
                            }
                        }
                    }
                    2 -> {
                        val imgUrl = entry.contentUrl?.trim().orEmpty()
                        if (imgUrl.isNotEmpty()) {
                            blocks.add(
                                NovelBlock.Illustration(
                                    imageUrl = imgUrl,
                                    caption = title,
                                    charOffset = charCursor,
                                )
                            )
                            charCursor += 1
                        }
                    }
                }
            }
        }

        return NovelChapterContent(
            volumeId = volumeId,
            volumeName = volumeName,
            prevVolumeId = prevVolumeId,
            nextVolumeId = nextVolumeId,
            blocks = blocks,
            sectionTitles = sectionTitles,
            isLocked = false,
            rawEncoding = encoding,
        )
    }
}
