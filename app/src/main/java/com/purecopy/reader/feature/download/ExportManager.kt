package com.purecopy.reader.feature.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import okhttp3.Request
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Issue #11: export already-downloaded content back out to the user's own storage,
 * in a format they pick. TXT only makes sense for text (light novels).
 */
enum class ExportFormat(
    val label: String,
    val description: String,
    val mime: String,
    val extension: String,
) {
    ZIP("ZIP 压缩包", "保留原始图片与目录结构，适合备份或自行处理", "application/zip", "zip"),
    TXT("TXT 纯文本", "仅轻小说可用，全部章节合并为单个 txt", "text/plain", "txt"),
    EPUB("EPUB 电子书", "标准电子书格式，可在多看 / Apple Books / KOReader 等阅读器打开", "application/epub+zip", "epub"),
    ;

    fun supports(type: ContentType): Boolean = this != TXT || type == ContentType.NOVEL

    companion object {
        /** 导出弹窗的默认选项：漫画与轻小说都默认选中 EPUB（有则选，不可用再退回第一个可用项）。 */
        fun defaultFor(type: ContentType): ExportFormat =
            EPUB.takeIf { it.supports(type) } ?: entries.first { it.supports(type) }
    }
}

/** 一个待导出的文件：内容都写进 [file]，由调用方决定最终落盘位置。 */
data class ExportOutput(
    val fileName: String,
    val file: File,
    val chapterCount: Int,
)

/**
 * 章节/卷命名解析。
 *
 * 拷贝漫画的章节名混用多种写法（第001话 / 第1話 / 单行本 第3卷 / 1卷 第2话 …），
 * 导出时既要按话分卷，又要保证文件名里的编号可排序，所以这里统一提取数字。
 */
internal object ChapterNaming {
    private val VOLUME = Regex("""第?\s*(\d{1,3})\s*[卷冊册]""")
    private val CHAPTER = Regex("""第?\s*(\d{1,5})\s*[话話回]""")

    fun volumeOf(name: String): Int? =
        VOLUME.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()

    /** 卷名里同时带「第N话」时（如「第1卷 第3话」），要以卷为准。 */
    fun isVolume(name: String): Boolean = volumeOf(name) != null

    fun chapterOf(name: String): Int? =
        CHAPTER.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull()
}

/** 导出分组方案（纯逻辑，便于单元测试）。 */
internal data class ExportPlan(
    val fileName: String,
    val sectionTitle: String,
    val tasks: List<DownloadTaskEntity>,
    val volumeNumber: Int? = null,
)

internal object ExportPlanner {

    /** 漫画按话导出时，每 N 话合成一个文件（避免单个文件过大难以校验）。 */
    const val CHAPTERS_PER_FILE = 6

    fun plan(
        title: String,
        type: ContentType,
        tasks: List<DownloadTaskEntity>,
        chaptersPerFile: Int = CHAPTERS_PER_FILE,
    ): List<ExportPlan> =
        when (type) {
            ContentType.NOVEL -> listOf(
                ExportPlan(
                    fileName = DownloadPaths.safeName(title, "未命名作品"),
                    sectionTitle = title,
                    tasks = tasks,
                ),
            )
            ContentType.MANGA -> planManga(title, tasks, chaptersPerFile.coerceAtLeast(1))
        }

    private fun planManga(
        title: String,
        tasks: List<DownloadTaskEntity>,
        chaptersPerFile: Int,
    ): List<ExportPlan> {
        val safeTitle = DownloadPaths.safeName(title, "未命名作品")
        val volumes = tasks.filter { ChapterNaming.isVolume(it.chapterName) }
        val chapters = tasks - volumes.toSet()

        val plans = mutableListOf<ExportPlan>()

        // 卷：一个卷一个文件，卷号最多两位、不补零
        volumes.groupBy { ChapterNaming.volumeOf(it.chapterName) ?: it.chapterName }
            .toSortedMap(compareBy { it.toString().toIntOrNull() ?: Int.MAX_VALUE })
            .forEach { (key, group) ->
                val number = (key as? Int)
                val label = if (number != null) "第${number}卷" else DownloadPaths.safeName(key.toString(), "未分卷")
                plans += ExportPlan(
                    fileName = "$safeTitle $label",
                    sectionTitle = label,
                    tasks = group.sortedBy { it.createdAt },
                    volumeNumber = number,
                )
            }

        // 话：按编号排序后每 6 话一个文件
        val ordered = chapters.sortedWith(
            compareBy<DownloadTaskEntity> { ChapterNaming.chapterOf(it.chapterName) ?: Int.MAX_VALUE }
                .thenBy { it.createdAt },
        )
        ordered.chunked(chaptersPerFile).forEachIndexed { index, chunk ->
            val numbers = chunk.mapNotNull { ChapterNaming.chapterOf(it.chapterName) }
            val label = when {
                // 只要组内有编号，就用编号区间命名（特典/番外无编号时不参与命名）
                numbers.isNotEmpty() -> chapterRangeLabel(numbers)
                chunk.size == 1 -> DownloadPaths.safeName(chunk.first().chapterName, "第${index + 1}话")
                else -> "${DownloadPaths.safeName(chunk.first().chapterName, "")}-${DownloadPaths.safeName(chunk.last().chapterName, "")}"
            }
            plans += ExportPlan(
                fileName = "$safeTitle $label",
                sectionTitle = label,
                tasks = chunk,
            )
        }
        return plans
    }

    /**
     * 话号统一补零到三位（第002话-第007话）；超过三位时按实际位数补零，
     * 既不截断也不会出现「第1000话」被压成三位的情况。
     */
    fun chapterRangeLabel(numbers: List<Int>): String {
        if (numbers.isEmpty()) return "第000话"
        val width = maxOf(3, numbers.maxOf { it.toString().length })
        fun fmt(n: Int) = n.toString().padStart(width, '0')
        return if (numbers.size == 1) {
            "第${fmt(numbers.first())}话"
        } else {
            "第${fmt(numbers.first())}话-第${fmt(numbers.last())}话"
        }
    }
}

/**
 * 小说导出文本的简繁处理（纯函数，便于单测）：
 * 下载落盘保存原文，导出时再按开关决定输出简体还是繁体，避免「下载时的开关」把导出锁死。
 */
internal object NovelExportText {
    fun prepare(content: NovelChapterContent, convertT2S: Boolean): NovelChapterContent {
        if (!convertT2S) return content
        return content.copy(
            volumeName = ChineseConverter.toSimplified(content.volumeName, true),
            blocks = content.blocks.map { block ->
                when (block) {
                    is NovelBlock.Heading -> block.copy(title = ChineseConverter.toSimplified(block.title, true))
                    is NovelBlock.Paragraph -> block.copy(text = ChineseConverter.toSimplified(block.text, true))
                    is NovelBlock.Illustration -> block.copy(caption = ChineseConverter.toSimplified(block.caption, true))
                }
            },
            sectionTitles = content.sectionTitles.map { (title, idx) ->
                ChineseConverter.toSimplified(title, true) to idx
            },
        )
    }
}

@Singleton
class ExportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val networkClientManager: NetworkClientManager,
    private val prefs: AppPreferencesRepository,
    private val tempStore: ExportTempStore,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * 按作品与格式生成一个或多个待保存文件。
     *
     * 漫画：按话每 6 话一个文件；下载的是卷则一卷一个文件；话卷混合则各自遵守各自规则。
     * 轻小说：始终合并为单本（体积小，便于整本阅读）。
     */
    suspend fun exportAll(
        workTitle: String,
        type: ContentType,
        tasks: List<DownloadTaskEntity>,
        format: ExportFormat,
        chaptersPerFile: Int = ExportPlanner.CHAPTERS_PER_FILE,
        workCover: String = "",
        onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> },
    ): List<ExportOutput> = withContext(Dispatchers.IO) {
        val completed = tasks
            .filter { it.status == "COMPLETED" && it.localDir.isNotBlank() && File(it.localDir).isDirectory }
            .sortedBy { it.createdAt }
        require(completed.isNotEmpty()) { "没有可导出的已下载章节" }
        require(format.supports(type)) { "该格式不支持当前内容类型" }

        // 临时目录统一登记：成功时由 ExportCenter 在保存/取消后整目录释放，失败则立即整目录删除；
        // 进程被杀来不及释放的，由应用启动时的清扫按前缀兜底。
        val outDir = tempStore.newExportDir()
        try {
            val plans = ExportPlanner.plan(workTitle, type, completed, chaptersPerFile)
            // 小说导出的简繁跟随「轻小说正文自动繁转简」开关（写入时实时读取，不在下载时锁死）
            val convertNovelT2S = prefs.current().novelConvertT2S

            val outputs = plans.mapIndexed { index, plan ->
                onProgress(index, plans.size, plan.fileName)
                val outFile = File(outDir, "${plan.fileName}.${format.extension}")
                when (format) {
                    ExportFormat.ZIP -> writeZip(outFile, plan)
                    ExportFormat.TXT -> writeTxt(outFile, plan, convertNovelT2S)
                    ExportFormat.EPUB -> writeEpub(outFile, plan, workTitle, type, workCover, convertNovelT2S)
                }
                ExportOutput(
                    fileName = "${plan.fileName}.${format.extension}",
                    file = outFile,
                    chapterCount = plan.tasks.size,
                )
            }
            if (outputs.isEmpty()) error("没有可导出的内容")
            onProgress(outputs.size, plans.size, "")
            outputs
        } catch (err: Throwable) {
            // 包括中途出错与协程取消：本会话的临时目录与半成品一律整目录清理
            tempStore.discardDir(outDir)
            throw err
        }
    }

    /** 兼容旧调用：只清孤儿临时目录，不碰仍在导出/待保存的活跃目录。 */
    fun clearCache() {
        runCatching { tempStore.sweepOrphans() }
    }

    // ---------------------------------------------------------------- ZIP

    private fun writeZip(outFile: File, plan: ExportPlan) {
        outFile.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zip ->
            val manifest = StringBuilder()
            manifest.appendLine("作品：${plan.sectionTitle}")
            manifest.appendLine("章节数：${plan.tasks.size}")
            manifest.appendLine("导出时间：${nowReadable()}")
            manifest.appendLine()
            plan.tasks.forEachIndexed { i, task -> manifest.appendLine("${i + 1}. ${task.chapterName}") }
            zip.putNextEntry(ZipEntry("目录.txt"))
            zip.write(manifest.toString().toByteArray())
            zip.closeEntry()

            val usedNames = mutableSetOf<String>()
            plan.tasks.forEach { task ->
                val dir = File(task.localDir)
                // 同名章节（或清洗后同名）会撞 ZIP entry 直接抛异常，这里补序号
                val base = DownloadPaths.safeName(task.chapterName, task.chapterId)
                var chapterName = base
                var suffix = 2
                while (!usedNames.add(chapterName)) {
                    chapterName = "${base}_$suffix"
                    suffix++
                }
                dir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = file.relativeTo(dir).invariantSeparatorsPath
                    zip.putNextEntry(ZipEntry("$chapterName/$rel"))
                    file.inputStream().use { input -> input.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    // ---------------------------------------------------------------- TXT

    private fun writeTxt(outFile: File, plan: ExportPlan, convertNovelT2S: Boolean = false) {
        outFile.parentFile?.mkdirs()
        outFile.bufferedWriter().use { writer ->
            writer.write(plan.sectionTitle)
            writer.write("\n")
            writer.write("导出时间：${nowReadable()}\n")
            writer.write("=".repeat(32))
            writer.write("\n\n")
            plan.tasks.forEach { task ->
                val raw = readNovel(task) ?: return@forEach
                val content = NovelExportText.prepare(raw, convertNovelT2S)
                writer.write(content.volumeName.ifBlank { task.chapterName })
                writer.write("\n\n")
                content.blocks.forEach { block ->
                    when (block) {
                        is NovelBlock.Heading -> {
                            writer.write(block.title)
                            writer.write("\n\n")
                        }
                        is NovelBlock.Paragraph -> {
                            writer.write(block.text)
                            writer.write("\n\n")
                        }
                        is NovelBlock.Illustration -> {
                            writer.write("[插图]")
                            writer.write("\n\n")
                        }
                    }
                }
                writer.write("\n\n")
                writer.write("-".repeat(24))
                writer.write("\n\n")
            }
        }
    }

    // ---------------------------------------------------------------- EPUB

    /**
     * 漫画每张图单独一页（spine 里一件事），阅读器的「总页数/当前页数」才与图片数一致；
     * 早前把所有图片塞进同一页，阅读器只会显示「1/1」。
     */
    private fun writeEpub(
        outFile: File,
        plan: ExportPlan,
        rawTitle: String,
        type: ContentType,
        workCover: String,
        convertNovelT2S: Boolean = false,
    ) {
        val stage = tempStore.newStageDir()
        try {
            val oebps = File(stage, "OEBPS").apply { mkdirs() }
            val imagesDir = File(oebps, "images").apply { mkdirs() }
            val pagesDir = File(oebps, "pages").apply { mkdirs() }

            // 默认用应用内的作品封面，阅读器书架上能直接看到
            val coverName = fetchCover(workCover, imagesDir)

            val documents = mutableListOf<EpubDocument>()
            val imageItems = mutableListOf<String>()
            var pageSeq = 0
            var imageSeq = 0

            when (type) {
                ContentType.MANGA -> {
                    plan.tasks.forEach { task ->
                        val dir = File(task.localDir)
                        val content = readManga(dir) ?: return@forEach
                        var firstPage: String? = null
                        content.pages.forEachIndexed { pageIdx, page ->
                            val source = page.localPath?.let(::File)
                                ?: File(dir, "page_${page.index}.img").takeIf { it.exists() }
                            if (source == null || !source.exists()) return@forEachIndexed
                            imageSeq++
                            val imageName = "image_${imageSeq}.jpg"
                            val size = convertToJpegSized(source, File(imagesDir, imageName))
                                ?: return@forEachIndexed
                            imageItems += imageName
                            pageSeq++
                            val pageName = "page_${pageSeq.toString().padStart(5, '0')}.xhtml"
                            val title = "${task.chapterName} · 第${pageIdx + 1}页"
                            File(pagesDir, pageName).writeText(
                                pageXhtml(title, imageName, size.first, size.second),
                                Charsets.UTF_8,
                            )
                            documents += EpubDocument(pageName, title, task.chapterName)
                            if (firstPage == null) firstPage = pageName
                        }
                    }
                }
                ContentType.NOVEL -> {
                    plan.tasks.forEach { task ->
                        val dir = File(task.localDir)
                        val raw = readNovel(task) ?: return@forEach
                        val content = NovelExportText.prepare(raw, convertNovelT2S)
                        val volume = content.volumeName.ifBlank { task.chapterName }
                        val sections = NovelSectionSplitter.split(content.blocks, volume)
                        sections.forEach { section ->
                            val body = StringBuilder()
                            var illustrationIdx = 0
                            section.blocks.forEach { block ->
                                when (block) {
                                    is NovelBlock.Paragraph -> body.append("<p>${escapeXml(block.text)}</p>\n")
                                    is NovelBlock.Heading -> body.append("<h2>${escapeXml(block.title)}</h2>\n")
                                    is NovelBlock.Illustration -> {
                                        illustrationIdx++
                                        val source = block.localPath?.let(::File)
                                            ?: File(dir, "images/ill_$illustrationIdx.img")
                                        if (source.exists()) {
                                            imageSeq++
                                            val imageName = "image_${imageSeq}.jpg"
                                            if (convertToJpeg(source, File(imagesDir, imageName))) {
                                                imageItems += imageName
                                                body.append(
                                                    "<div class=\"page\"><img src=\"../images/$imageName\" alt=\"插图\"/></div>\n",
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (body.isBlank()) return@forEach
                            pageSeq++
                            val pageName = "chapter_${pageSeq.toString().padStart(4, '0')}.xhtml"
                            File(pagesDir, pageName).writeText(
                                chapterXhtml(section.title, body.toString()),
                                Charsets.UTF_8,
                            )
                            documents += EpubDocument(
                                fileName = pageName,
                                title = section.title,
                                chapterTitle = section.title,
                                volumeTitle = volume,
                            )
                        }
                    }
                }
            }

            if (documents.isEmpty()) error("没有可导出的内容")

            File(oebps, "style.css").writeText(
                """
                body { margin: 0 6%; line-height: 1.6; font-family: serif; }
                h1 { font-size: 1.2em; margin: 0.8em 0; text-align: center; }
                h2 { font-size: 1.05em; margin: 0.7em 0; }
                p { text-indent: 2em; margin: 0.55em 0; }
                div.page { margin: 0; padding: 0; text-align: center; }
                div.page img { max-width: 100%; height: auto; display: block; margin: 0 auto; }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            if (type == ContentType.MANGA) {
                // 一图一页：撑满视口并 contain，避免阅读器把高图拆成两页
                File(oebps, "comic.css").writeText(
                    """
                    @page { margin: 0; padding: 0; }
                    html, body { margin: 0; padding: 0; width: 100%; height: 100%; overflow: hidden; }
                    body.page-body { margin: 0; padding: 0; }
                    img.page-image { display: block; width: 100%; height: 100%; object-fit: contain; }
                    """.trimIndent(),
                    Charsets.UTF_8,
                )
            }
            val bookTitle = plan.fileName
            val toc = EpubTocBuilder.build(bookTitle, documents, type)
            File(oebps, "nav.xhtml").writeText(toc.nav, Charsets.UTF_8)
            File(oebps, "toc.ncx").writeText(toc.ncx, Charsets.UTF_8)
            File(oebps, "content.opf").writeText(
                buildOpf(
                    bookTitle = bookTitle,
                    rawTitle = rawTitle,
                    docs = documents,
                    images = imageItems,
                    fixedLayout = type == ContentType.MANGA,
                    coverName = coverName,
                ),
                Charsets.UTF_8,
            )
            File(stage, "META-INF").apply { mkdirs() }
            File(stage, "META-INF/container.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
                """.trimIndent(),
                Charsets.UTF_8,
            )

            outFile.parentFile?.mkdirs()
            // mimetype MUST be the first entry and MUST be stored uncompressed.
            ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zip ->
                val mimetype = "application/epub+zip".toByteArray()
                val entry = ZipEntry("mimetype").apply {
                    method = ZipEntry.STORED
                    size = mimetype.size.toLong()
                    crc = CRC32().apply { update(mimetype) }.value
                }
                zip.putNextEntry(entry)
                zip.write(mimetype)
                zip.closeEntry()

                stage.walkTopDown().filter { it.isFile && it.name != "mimetype" }
                    .sortedBy { it.relativeTo(stage).invariantSeparatorsPath }
                    .forEach { file ->
                        zip.putNextEntry(ZipEntry(file.relativeTo(stage).invariantSeparatorsPath))
                        file.inputStream().use { input -> input.copyTo(zip) }
                        zip.closeEntry()
                    }
            }
        } finally {
            // 无论成功、失败还是取消都整目录清理暂存；进程被杀时由启动清扫兜底
            tempStore.discardDir(stage)
        }
    }

    /**
     * 漫画单页：整页自适应（固定版式）。
     *
     * 流式排版下 `width:100%;height:auto` 会让高图溢出视口，阅读器重新分页后
     * 「总页数/当前页数」就和图片数对不上（Readest 实测如此）。
     * 这里改成撑满视口 + object-fit contain，并写上 viewport，保证一张图正好一页。
     */
    private fun pageXhtml(title: String, imageName: String, width: Int, height: Int): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"zh-CN\">\n<head>\n")
        append("<meta charset=\"utf-8\"/>\n")
        append("<meta name=\"viewport\" content=\"width=$width, height=$height\"/>\n")
        append("<title>${escapeXml(title)}</title>\n")
        append("<link rel=\"stylesheet\" type=\"text/css\" href=\"../comic.css\"/>\n")
        append("</head>\n<body class=\"page-body\">\n")
        append("<img class=\"page-image\" src=\"../images/$imageName\" alt=\"${escapeXml(title)}\"/>\n")
        append("</body>\n</html>\n")
    }

    private fun chapterXhtml(title: String, body: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"zh-CN\">\n<head>\n")
        append("<meta charset=\"utf-8\"/>\n")
        append("<title>${escapeXml(title)}</title>\n")
        append("<link rel=\"stylesheet\" type=\"text/css\" href=\"../style.css\"/>\n")
        append("</head>\n<body>\n")
        append("<h1>${escapeXml(title)}</h1>\n")
        append(body)
        append("</body>\n</html>\n")
    }

    private fun buildOpf(
        bookTitle: String,
        rawTitle: String,
        docs: List<EpubDocument>,
        images: List<String>,
        fixedLayout: Boolean,
        coverName: String?,
    ): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">\n")
        append("<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
        append("<dc:identifier id=\"bookid\">${bookId()}</dc:identifier>\n")
        append("<dc:title>${escapeXml(bookTitle)}</dc:title>\n")
        append("<dc:language>zh-CN</dc:language>\n")
        append("<dc:creator>${escapeXml(rawTitle)}</dc:creator>\n")
        append("<meta property=\"dcterms:modified\">${nowIso()}</meta>\n")
        if (coverName != null) {
            // EPUB2 兼容写法，部分老阅读器只认这个
            append("<meta name=\"cover\" content=\"cover-image\"/>\n")
        }
        if (fixedLayout) {
            // 固定版式：一张图 = 一页，阅读器不再重新分页
            append("<meta property=\"rendition:layout\">pre-paginated</meta>\n")
            append("<meta property=\"rendition:spread\">none</meta>\n")
        }
        append("</metadata>\n<manifest>\n")
        append("<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
        append("<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
        append("<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>\n")
        if (coverName != null) {
            append("<item id=\"cover-image\" href=\"images/$coverName\" media-type=\"image/jpeg\" properties=\"cover-image\"/>\n")
        }
        if (fixedLayout) {
            append("<item id=\"comiccss\" href=\"comic.css\" media-type=\"text/css\"/>\n")
        }
        docs.forEachIndexed { i, doc ->
            append("<item id=\"doc${i + 1}\" href=\"pages/${doc.fileName}\" media-type=\"application/xhtml+xml\"/>\n")
        }
        images.forEachIndexed { i, name ->
            append("<item id=\"img${i + 1}\" href=\"images/$name\" media-type=\"image/jpeg\"/>\n")
        }
        append("</manifest>\n<spine toc=\"ncx\">\n")
        docs.forEachIndexed { i, _ ->
            // 固定版式：spine 每项也显式声明，兼容只认 itemref 属性的阅读器
            if (fixedLayout) {
                append("<itemref idref=\"doc${i + 1}\" properties=\"rendition:layout-pre-paginated\"/>\n")
            } else {
                append("<itemref idref=\"doc${i + 1}\"/>\n")
            }
        }
        append("</spine>\n</package>\n")
    }

    private fun readManga(dir: File): MangaChapterContent? = runCatching {
        // 漫画的元数据落盘名是 meta.json（content.json 是轻小说的）
        val file = File(dir, "meta.json")
        if (!file.exists()) return@runCatching null
        json.decodeFromString<MangaChapterContent>(file.readText(Charsets.UTF_8))
    }.getOrNull()

    private fun readNovel(task: DownloadTaskEntity): NovelChapterContent? = runCatching {
        val file = File(task.localDir, "content.json")
        if (!file.exists()) return@runCatching null
        json.decodeFromString<NovelChapterContent>(file.readText(Charsets.UTF_8))
    }.getOrNull()

    /** 阅读器对 WebP/AVIF 支持不一，统一转成 JPEG 保证兼容性。 */
    /**
     * 下载作品封面并转成 JPEG。
     *
     * 拷贝漫画的封面可能是 webp/avif，直接塞进 EPUB 会让部分阅读器不认，
     * 所以统一重编码为 JPEG，失败就退回「不设封面」。
     */
    private fun fetchCover(url: String, imagesDir: File): String? {
        if (url.isBlank()) return null
        return runCatching {
            val request = Request.Builder()
                .url(url)
                .header("Referer", "com.copymanga.app-3.1.1")
                .build()
            val bytes = networkClientManager.imageClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                response.body?.bytes() ?: return@runCatching null
            }
            if (bytes.isEmpty()) return@runCatching null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val name = "cover.jpg"
            val target = File(imagesDir, name)
            val ok = target.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, COVER_QUALITY, out)
            }
            bitmap.recycle()
            if (ok) name else null
        }.getOrNull()
    }

    private fun convertToJpeg(source: File, target: File): Boolean =
        convertToJpegSized(source, target) != null

    /** @return (宽, 高) 或 null（失败） */
    private fun convertToJpegSized(source: File, target: File): Pair<Int, Int>? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        var sample = 1
        while (
            sample < 8 &&
            (bounds.outWidth / (sample * 2) >= TARGET_WIDTH || bounds.outHeight / (sample * 2) >= TARGET_HEIGHT)
        ) {
            sample *= 2
        }
        val bitmap: Bitmap = BitmapFactory.decodeFile(
            source.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return@runCatching null
        target.parentFile?.mkdirs()
        val ok = target.outputStream().use { out: OutputStream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
        val size = bitmap.width to bitmap.height
        bitmap.recycle()
        if (ok) size else null
    }.getOrNull()

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun bookId(): String = "urn:uuid:${UUID.randomUUID()}"

    private fun nowIso(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())

    private fun nowReadable(): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())

    private companion object {
        const val TARGET_WIDTH = 1400
        const val TARGET_HEIGHT = 6000
        const val JPEG_QUALITY = 82
        const val COVER_QUALITY = 88
    }
}
