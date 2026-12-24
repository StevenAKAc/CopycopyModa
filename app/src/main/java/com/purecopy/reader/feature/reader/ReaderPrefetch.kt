package com.purecopy.reader.feature.reader

import android.content.Context
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import java.io.File

/**
 * 阅读器静默预取策略。
 *
 * 目标：翻到本话/本卷最后几页时，后台把下一话正文与开头几页图片准备好，
 * 到边界翻页时直接命中内存/磁盘缓存，而不是黑屏等网络。
 *
 * 阈值按阅读速度区分：
 * - 漫画一页通常几秒，翻得快，提前 5 页（约 15–30 秒）开始预取，才有时间完成网络取数与图片预热；
 * - 小说一页停留更久（几十秒），提前 4 页（约 1–3 分钟）已足够，同时避免刚翻几页就浪费流量。
 * 短章节（总页数 ≤ 阈值）一打开就会触发预取，不会出现「永远达不到阈值」。
 */
object ReaderPrefetchPolicy {
    const val MANGA_AHEAD_PAGES = 5
    const val NOVEL_AHEAD_PAGES = 4
    const val MANGA_PRELOAD_IMAGES = 4
    const val NOVEL_PRELOAD_IMAGES = 3
    /** 当前章节向后预热的图片页数（提升连续翻页的首帧速度）。 */
    const val CURRENT_PAGE_PRELOAD_AHEAD = 4

    fun shouldPrefetchManga(currentPage: Int, totalPages: Int): Boolean =
        withinTail(currentPage, totalPages, MANGA_AHEAD_PAGES)

    fun shouldPrefetchNovel(currentPage: Int, totalPages: Int): Boolean =
        withinTail(currentPage, totalPages, NOVEL_AHEAD_PAGES)

    private fun withinTail(currentPage: Int, totalPages: Int, ahead: Int): Boolean {
        if (totalPages <= 0) return false
        val safe = currentPage.coerceIn(0, totalPages - 1)
        return totalPages - 1 - safe <= ahead
    }
}

/** 预热漫画下一话前几页：网络图进 Coil 磁盘缓存，本地图提前解码。静默失败不影响阅读。 */
fun preloadMangaImages(
    context: Context,
    chapter: MangaChapterContent,
    maxPages: Int = ReaderPrefetchPolicy.MANGA_PRELOAD_IMAGES,
) {
    val loader = runCatching { SingletonImageLoader.get(context) }.getOrNull() ?: return
    chapter.pages.take(maxPages).forEach { page ->
        val model: Any = page.localPath?.takeIf { it.isNotBlank() }?.let { File(it) } ?: page.imageUrl
        runCatching {
            loader.enqueue(ImageRequest.Builder(context).data(model).build())
        }
    }
}

/** 预热小说下一卷的前几张插图（纯文字卷无额外工作）。 */
fun preloadNovelImages(
    context: Context,
    volume: NovelChapterContent,
    maxImages: Int = ReaderPrefetchPolicy.NOVEL_PRELOAD_IMAGES,
) {
    val loader = runCatching { SingletonImageLoader.get(context) }.getOrNull() ?: return
    volume.blocks.filterIsInstance<NovelBlock.Illustration>().take(maxImages).forEach { block ->
        val model: Any = block.localPath?.takeIf { it.isNotBlank() }?.let { File(it) } ?: block.imageUrl
        runCatching {
            loader.enqueue(ImageRequest.Builder(context).data(model).build())
        }
    }
}
