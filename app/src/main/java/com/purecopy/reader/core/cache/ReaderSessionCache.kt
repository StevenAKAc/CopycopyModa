package com.purecopy.reader.core.cache

import android.content.Context
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.NovelChapterContent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 阅读器会话缓存池（v1.6.7）。
 *
 * 规则：
 * - 漫画 / 小说各自独立维护；单类只保留**当前作品**最近访问的 3 个章节（前/本/后滚动保留）；
 * - 章节内容（目录信息 / 正文）存内存；在线漫画页图片存 `cacheDir/reader_pages/...` 下的临时文件，
 *   章节被淘汰 / 切换作品 / 冷启动时连带删除，保证不无限堆积；
 * - 打开另一部**同类型**作品时清空该类型缓存；打开另一类型不影响本类型缓存；
 * - 完全退出 App / 冷启动进入时内存缓存自然清空，启动时再异步清理残留的页面图片目录；
 * - 纯内存 + 文件目录，便于单元测试（构造可注入临时目录）。
 */
@Singleton
class ReaderSessionCache internal constructor(private val cacheRoot: File?) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.cacheDir, "reader_pages"))

    private class Bucket<T : Any>(val type: ContentType, val cache: ReaderSessionCache) {
        var pathWord: String = ""
        val entries = object : LinkedHashMap<String, T>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, T>?): Boolean {
                val evict = size > MAX_CHAPTERS
                if (evict && eldest != null) {
                    cache.deleteChapterDir(type, pathWord, eldest.key)
                }
                return evict
            }
        }
    }

    private val lock = Any()
    private val manga = Bucket<MangaChapterContent>(ContentType.MANGA, this)
    private val novel = Bucket<NovelChapterContent>(ContentType.NOVEL, this)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 冷启动清理标记：在首次真正使用缓存前保证把上次进程残留清空，避免与立即进入阅读器竞态。 */
    private var coldCleanupPending: Boolean = cacheRoot != null

    /** 开始阅读某部作品；若与当前作品不同（同类型）则清空该类型缓存，返回是否发生了切换清理。 */
    fun beginWork(type: ContentType, pathWord: String): Boolean = synchronized(lock) {
        ensureColdCleanupLocked()
        val bucket = bucket(type)
        if (bucket.pathWord == pathWord) return false
        bucket.pathWord = pathWord
        bucket.entries.clear()
        deleteTypeDir(type)
        true
    }

    fun getManga(pathWord: String, chapterId: String): MangaChapterContent? = synchronized(lock) {
        ensureColdCleanupLocked()
        if (manga.pathWord != pathWord) return null
        manga.entries[chapterId]
    }

    fun putManga(pathWord: String, chapterId: String, content: MangaChapterContent) = synchronized(lock) {
        ensureColdCleanupLocked()
        if (manga.pathWord != pathWord) {
            manga.pathWord = pathWord
            manga.entries.clear()
            deleteTypeDir(ContentType.MANGA)
        }
        manga.entries[chapterId] = content
    }

    fun getNovel(pathWord: String, volumeId: String): NovelChapterContent? = synchronized(lock) {
        ensureColdCleanupLocked()
        if (novel.pathWord != pathWord) return null
        novel.entries[volumeId]
    }

    fun putNovel(pathWord: String, volumeId: String, content: NovelChapterContent) = synchronized(lock) {
        ensureColdCleanupLocked()
        if (novel.pathWord != pathWord) {
            novel.pathWord = pathWord
            novel.entries.clear()
            deleteTypeDir(ContentType.NOVEL)
        }
        novel.entries[volumeId] = content
    }

    fun isChapterActive(type: ContentType, pathWord: String, chapterId: String): Boolean = synchronized(lock) {
        val bucket = bucket(type)
        bucket.pathWord == pathWord && bucket.entries.containsKey(chapterId)
    }

    /**
     * 当前活动的页面图片存储路径；章节已被淘汰/不属于当前作品时返回 null。
     * 文件尚未下载时也可用于获得目标文件位置（目录按需创建）。
     */
    fun pageFile(type: ContentType, pathWord: String, chapterId: String, pageKey: String): File? = synchronized(lock) {
        ensureColdCleanupLocked()
        if (!isChapterActiveLocked(type, pathWord, chapterId)) return null
        val dir = chapterDir(type, pathWord, chapterId)?.apply { mkdirs() } ?: return null
        File(dir, safeSegment(pageKey))
    }

    fun cachedPageFile(type: ContentType, pathWord: String, chapterId: String, pageKey: String): File? =
        pageFile(type, pathWord, chapterId, pageKey)?.takeIf { it.exists() && it.length() > 0L }

    /** 启动时异步清空上次会话可能残留的页面图片（内存本身随进程重建为空）。 */
    fun clearOnColdStartAsync() {
        ioScope.launch {
            synchronized(lock) {
                ensureColdCleanupLocked()
            }
        }
    }

    /** 测试 / 需要立即释放时同步清空全部内存与页面文件。 */
    fun clearAll() {
        synchronized(lock) {
            coldCleanupPending = false
            clearLocked()
        }
    }

    private fun ensureColdCleanupLocked() {
        if (!coldCleanupPending) return
        coldCleanupPending = false
        clearLocked()
    }

    private fun clearLocked() {
        manga.entries.clear()
        novel.entries.clear()
        manga.pathWord = ""
        novel.pathWord = ""
        cacheRoot?.deleteRecursively()
    }

    private fun isChapterActiveLocked(type: ContentType, pathWord: String, chapterId: String): Boolean {
        val bucket = bucket(type)
        return bucket.pathWord == pathWord && bucket.entries.containsKey(chapterId)
    }

    private fun bucket(type: ContentType): Bucket<*> = if (type == ContentType.MANGA) manga else novel

    private fun typeDir(type: ContentType): File? =
        cacheRoot?.let { File(it, type.name.lowercase()) }

    private fun workDir(type: ContentType, pathWord: String): File? =
        typeDir(type)?.let { File(it, safeDirName(pathWord)) }

    private fun chapterDir(type: ContentType, pathWord: String, chapterId: String): File? =
        workDir(type, pathWord)?.let { File(it, safeDirName(chapterId)) }

    private fun deleteTypeDir(type: ContentType) {
        runCatching { typeDir(type)?.deleteRecursively() }
    }

    private fun deleteChapterDir(type: ContentType, pathWord: String, chapterId: String) {
        runCatching { chapterDir(type, pathWord, chapterId)?.deleteRecursively() }
    }

    private fun safeDirName(raw: String): String {
        val base = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(32).ifBlank { "x" }
        return "${Integer.toHexString(raw.hashCode())}_$base"
    }

    private fun safeSegment(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return cleaned.ifBlank { "x" }
    }

    companion object {
        const val MAX_CHAPTERS = 3
    }
}
