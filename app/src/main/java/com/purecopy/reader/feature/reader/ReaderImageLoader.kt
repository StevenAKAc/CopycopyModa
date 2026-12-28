package com.purecopy.reader.feature.reader

import android.content.Context
import com.purecopy.reader.core.cache.ReaderSessionCache
import com.purecopy.reader.core.network.NetworkClientManager
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PageImageState {
    data object Loading : PageImageState
    data class Ready(val file: File) : PageImageState
    data class Failed(val message: String) : PageImageState
}

/**
 * 在线阅读漫画页图片加载器（v1.6.7）：
 *
 * - 远程页图片统一写入 [ReaderSessionCache] 的页面文件目录，滚动回看/重进直接命中本地文件，不重复下载；
 * - **可见页优先**：当前屏幕正在显示且未加载的页永远插到待加载队列最前；后台补齐其它页时最多只占 1 路并发，
 *   可见页可使用剩余并发立即下载，因此整章未下完前翻到哪页优先加载哪页；
 * - 章节被缓存池淘汰 / 切换作品 / 缓存清理后，旧任务自动失效，不会写脏新作品缓存；
 * - 单页失败自动重试 1 次，仍失败才标记 Failed 供界面提示。
 */
@Singleton
class ReaderImageLoader @Inject constructor(
    @ApplicationContext context: Context,
    private val cache: ReaderSessionCache,
    private val clientManager: NetworkClientManager,
) {
    private class Task(
        val key: String,
        val pathWord: String,
        val chapterId: String,
        val pageKey: String,
        val url: String,
        var high: Boolean,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val pending = LinkedHashMap<String, Task>()
    private val running = HashMap<String, Task>()
    private var normalRunning = 0

    private val _states = MutableStateFlow<Map<String, PageImageState>>(emptyMap())
    val states: StateFlow<Map<String, PageImageState>> = _states.asStateFlow()

    fun observe(key: String): Flow<PageImageState?> =
        states.map { it[key] }.distinctUntilChanged()

    fun state(key: String): PageImageState? = _states.value[key]

    /**
     * 请求加载页图片；[high] = true 表示当前可见页（立即插队）。
     * 已缓存则直接进入 Ready；重复请求合并为同一任务，并在可见时提升优先级。
     */
    fun request(
        pathWord: String,
        chapterId: String,
        pageKey: String,
        url: String,
        high: Boolean,
    ) {
        val key = mangaKey(pathWord, chapterId, pageKey)
        val cached = cache.cachedPageFile(ContentType.MANGA, pathWord, chapterId, pageKey)
        if (cached != null) {
            val ready = PageImageState.Ready(cached)
            if (_states.value[key] != ready) updateState(key, ready)
            return
        }
        if (!cache.isChapterActive(ContentType.MANGA, pathWord, chapterId)) return
        synchronized(lock) {
            val active = running[key]
            if (active != null) {
                if (high) active.high = true
                return
            }
            val queued = pending[key]
            if (queued != null) {
                if (high) queued.high = true
            } else {
                pending[key] = Task(key, pathWord, chapterId, pageKey, url, high)
            }
            if (_states.value[key] !is PageImageState.Ready) {
                _states.update { it + (key to PageImageState.Loading) }
            }
            scheduleLocked()
        }
    }

    /** 完全重新进入 App 时清空全部待加载任务与状态（缓存文件已由 ReaderSessionCache 清理）。 */
    fun resetAll() {
        synchronized(lock) {
            pending.clear()
        }
        _states.value = emptyMap()
    }

    /** 切换作品 / 清理时丢弃某类型的待加载任务与状态，避免旧作品页继续写当前缓存。 */
    fun clearForType(type: ContentType) {
        val prefix = "${type.name}|"
        synchronized(lock) {
            pending.entries.removeAll { it.value.key.startsWith(prefix) }
        }
        _states.update { map -> map.filterKeys { !it.startsWith(prefix) } }
    }

    private fun scheduleLocked() {
        while (running.size < MAX_CONCURRENT) {
            val highTask = pending.values.firstOrNull { it.high }
            val normalTask = if (highTask == null && normalRunning < MAX_NORMAL) {
                pending.values.firstOrNull { !it.high }
            } else {
                null
            }
            val next = highTask ?: normalTask ?: break
            pending.remove(next.key)
            running[next.key] = next
            if (!next.high) normalRunning++
            scope.launch { runTask(next) }
        }
    }

    private suspend fun runTask(task: Task) {
        try {
            var lastError: Throwable? = null
            var saved: File? = null
            for (attempt in 0 until MAX_ATTEMPTS) {
                if (!cache.isChapterActive(ContentType.MANGA, task.pathWord, task.chapterId)) return
                try {
                    val target = cache.pageFile(
                        ContentType.MANGA,
                        task.pathWord,
                        task.chapterId,
                        task.pageKey,
                    ) ?: return
                    val request = Request.Builder().url(task.url).get().build()
                    clientManager.contentClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        val bytes = response.body?.bytes() ?: throw IOException("Empty body")
                        val tmp = File(target.parentFile, target.name + ".part")
                        try {
                            tmp.writeBytes(bytes)
                            if (!tmp.renameTo(target)) target.writeBytes(bytes)
                        } finally {
                            if (tmp.exists()) runCatching { tmp.delete() }
                        }
                    }
                    saved = target
                    break
                } catch (err: Throwable) {
                    lastError = err
                    if (attempt + 1 < MAX_ATTEMPTS) delay(RETRY_DELAY_MS)
                }
            }
            val file = saved
            val active = cache.isChapterActive(ContentType.MANGA, task.pathWord, task.chapterId)
            if (file != null && file.exists() && file.length() > 0L && active) {
                updateState(task.key, PageImageState.Ready(file))
            } else if (active) {
                updateState(task.key, PageImageState.Failed(lastError?.message ?: "图片加载失败"))
            }
        } finally {
            synchronized(lock) {
                val removed = running.remove(task.key)
                if (removed != null && !removed.high) normalRunning = (normalRunning - 1).coerceAtLeast(0)
                scheduleLocked()
            }
        }
    }

    private fun updateState(key: String, state: PageImageState) {
        _states.update { it + (key to state) }
    }

    companion object {
        const val MAX_CONCURRENT = 3
        const val MAX_NORMAL = 1
        const val MAX_ATTEMPTS = 2
        const val RETRY_DELAY_MS = 300L

        fun mangaKey(pathWord: String, chapterId: String, pageKey: String): String =
            "MANGA|$pathWord|$chapterId|$pageKey"
    }
}
