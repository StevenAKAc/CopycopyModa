package com.purecopy.reader.feature.download

import com.purecopy.reader.domain.model.ContentType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** EPUB 中的一「页」：漫画里是单张图，轻小说里是一个章节。 */
internal data class EpubDocument(
    val fileName: String,
    val title: String,
    /** 归属章节名，用于在目录里合并同一章的多页。 */
    val chapterTitle: String,
    /** 所属卷名（轻小说目录分层用），空表示不分卷。 */
    val volumeTitle: String = "",
)

/**
 * 目录生成（纯函数，便于单元测试）。
 *
 * 轻小说目录要求「卷 -> 章」两级；漫画目录只列到章，页数由阅读器按 spine 统计。
 */
internal object EpubTocBuilder {

    data class EpubToc(val nav: String, val ncx: String)

    /**
     * 目录层级：
     * - 轻小说：卷 -> 章 两级（能识别出卷名时嵌套，否则平铺章节）；
     * - 漫画：只列到章，页数交给阅读器按 spine 统计。
     */
    fun build(title: String, docs: List<EpubDocument>, type: ContentType): EpubToc {
        // 漫画：同一章的连续页合并成一条目录项
        val chapterGroups = mutableListOf<Pair<String, MutableList<EpubDocument>>>()
        docs.forEach { doc ->
            val last = chapterGroups.lastOrNull()
            if (last != null && last.first == doc.chapterTitle) last.second += doc
            else chapterGroups += doc.chapterTitle to mutableListOf(doc)
        }

        // 轻小说：先按卷聚合，卷内保留章节顺序
        val volumeGroups = LinkedHashMap<String, MutableList<EpubDocument>>()
        if (type == ContentType.NOVEL) {
            docs.forEach { doc ->
                volumeGroups.getOrPut(doc.volumeTitle.trim()) { mutableListOf() } += doc
            }
            // 每卷的插图只保留一条目录项，且统一显示为「插图」（不标号），避免刷屏
            volumeGroups.entries.forEach { entry ->
                entry.setValue(collapseIllustrations(entry.value).toMutableList())
            }
        }
        val hasVolumes = type == ContentType.NOVEL && volumeGroups.keys.any { it.isNotBlank() }
        // 没有卷信息时目录平铺，但插图仍要收敛（否则一本几十张插图会刷满目录）
        val flatNovelDocs = if (type == ContentType.NOVEL) collapseIllustrations(docs) else emptyList()

        val nav = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"zh-CN\">\n")
            append("<head><meta charset=\"utf-8\"/><title>目录</title></head>\n<body>\n")
            append("<nav epub:type=\"toc\" id=\"toc\"><h1>${escapeXml(title)}</h1>\n<ol>\n")
            if (hasVolumes) {
                volumeGroups.forEach { (volume, items) ->
                    val label = volume.ifBlank { "正文" }
                    append("<li><span>${escapeXml(label)}</span>\n<ol>\n")
                    items.forEach { doc ->
                        append("<li><a href=\"pages/${doc.fileName}\">${escapeXml(doc.title)}</a></li>\n")
                    }
                    append("</ol>\n</li>\n")
                }
            } else if (type == ContentType.NOVEL) {
                flatNovelDocs.forEach { doc ->
                    append("<li><a href=\"pages/${doc.fileName}\">${escapeXml(doc.title)}</a></li>\n")
                }
            } else {
                chapterGroups.forEach { (chapter, items) ->
                    append("<li><a href=\"pages/${items.first().fileName}\">${escapeXml(chapter)}</a></li>\n")
                }
            }
            append("</ol>\n</nav>\n</body>\n</html>\n")
        }

        val ncx = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n")
            append("<head><meta name=\"dtb:uid\" content=\"${bookId()}\"/>")
            append("<meta name=\"dtb:depth\" content=\"${if (hasVolumes) 2 else 1}\"/>")
            append("<meta name=\"dtb:totalPageCount\" content=\"0\"/><meta name=\"dtb:maxPageNumber\" content=\"0\"/></head>\n")
            append("<docTitle><text>${escapeXml(title)}</text></docTitle>\n<navMap>\n")
            var order = 0
            if (hasVolumes) {
                var volumeIdx = 0
                volumeGroups.forEach { (volume, items) ->
                    volumeIdx++
                    order++
                    append("<navPoint id=\"vol${volumeIdx}\" playOrder=\"${order}\">")
                    append("<navLabel><text>${escapeXml(volume.ifBlank { "正文" })}</text></navLabel>")
                    append("<content src=\"pages/${items.first().fileName}\"/>\n")
                    items.forEachIndexed { i, doc ->
                        order++
                        append("<navPoint id=\"vol${volumeIdx}_${i + 1}\" playOrder=\"${order}\">")
                        append("<navLabel><text>${escapeXml(doc.title)}</text></navLabel>")
                        append("<content src=\"pages/${doc.fileName}\"/></navPoint>\n")
                    }
                    append("</navPoint>\n")
                }
            } else if (type == ContentType.NOVEL) {
                flatNovelDocs.forEach { doc ->
                    order++
                    append("<navPoint id=\"nav${order}\" playOrder=\"${order}\">")
                    append("<navLabel><text>${escapeXml(doc.title)}</text></navLabel>")
                    append("<content src=\"pages/${doc.fileName}\"/></navPoint>\n")
                }
            } else {
                chapterGroups.forEach { (chapter, items) ->
                    order++
                    append("<navPoint id=\"nav${order}\" playOrder=\"${order}\">")
                    append("<navLabel><text>${escapeXml(chapter)}</text></navLabel>")
                    append("<content src=\"pages/${items.first().fileName}\"/></navPoint>\n")
                }
            }
            append("</navMap>\n</ncx>\n")
        }
        return EpubToc(nav, ncx)
    }


    /**
     * 每卷下只保留一条「插图」目录项（不标号），其余插图页仍在正文里，只是不进目录。
     */
    fun collapseIllustrations(docs: List<EpubDocument>): List<EpubDocument> {
        var kept = false
        return docs.mapNotNull { doc ->
            if (!isIllustrationTitle(doc.title)) {
                doc
            } else if (!kept) {
                kept = true
                doc.copy(title = "插图")
            } else {
                null
            }
        }
    }

    fun isIllustrationTitle(title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty()) return false
        return t.contains("插图") || t.contains("插圖") ||
            t.contains("插画") || t.contains("插畫") ||
            t.contains("illustration", ignoreCase = true) ||
            t.contains("彩页") || t.contains("彩頁")
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun bookId(): String = "urn:uuid:" + UUID.randomUUID().toString()
}
