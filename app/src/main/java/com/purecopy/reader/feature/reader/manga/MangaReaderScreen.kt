package com.purecopy.reader.feature.reader.manga

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import com.purecopy.reader.core.ui.LocalEinkMode
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.purecopy.reader.core.ui.components.PillFilterChip
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.SubcomposeAsyncImage
import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.cache.ReaderSessionCache
import com.purecopy.reader.core.time.ReadingTimeTracker
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import com.purecopy.reader.core.datastore.MangaReadMode
import com.purecopy.reader.core.update.SilentUpdateScheduler
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.ReaderLoadingView
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.MangaPage
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.purecopy.reader.feature.reader.PageImageState
import com.purecopy.reader.feature.reader.ReaderImageLoader
import com.purecopy.reader.feature.reader.ReaderInteractionGate
import com.purecopy.reader.feature.reader.ReaderPrefetchPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxHeight

sealed interface WebtoonRow {
    val rowKey: String

    data class ChapterBanner(
        val chapterId: String,
        val chapterName: String,
        val pageCount: Int,
    ) : WebtoonRow {
        override val rowKey: String = "banner_$chapterId"
    }

    data class PageItem(
        val chapterId: String,
        val chapterName: String,
        val chapterTotalPages: Int,
        val page: MangaPage,
    ) : WebtoonRow {
        override val rowKey: String = "page_${chapterId}_${page.index}"
    }
}

data class MangaReaderUiState(
    val isLoading: Boolean = true,
    val isAppendingNext: Boolean = false,
    val appendError: String? = null,
    val catalog: List<ChapterItem> = emptyList(),
    val loadedChapters: List<MangaChapterContent> = emptyList(),
    val activeChapterId: String = "",
    val currentPage: Int = 0,
    val error: String? = null,
    val jumpNonce: Int = 0,
) {
    val activeChapter: MangaChapterContent?
        get() = loadedChapters.firstOrNull { it.chapterId == activeChapterId } ?: loadedChapters.firstOrNull()

    val lastLoadedChapter: MangaChapterContent?
        get() = loadedChapters.lastOrNull()

    fun resolvePrevId(chapter: MangaChapterContent?): String? {
        if (chapter == null) return null
        if (!chapter.prevChapterId.isNullOrBlank()) return chapter.prevChapterId
        val idx = catalog.indexOfFirst { it.id == chapter.chapterId }
        return if (idx > 0) catalog[idx - 1].id else null
    }

    fun resolveNextId(chapter: MangaChapterContent?): String? {
        if (chapter == null) return null
        if (!chapter.nextChapterId.isNullOrBlank()) return chapter.nextChapterId
        val idx = catalog.indexOfFirst { it.id == chapter.chapterId }
        return if (idx >= 0 && idx + 1 < catalog.size) catalog[idx + 1].id else null
    }

    val hasPrev: Boolean get() = resolvePrevId(activeChapter) != null
    val hasNext: Boolean get() = resolveNextId(activeChapter) != null
    val hasNextAfterTail: Boolean get() = resolveNextId(lastLoadedChapter) != null
}

@HiltViewModel
class MangaReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: ContentSource,
    private val libraryRepository: LibraryRepository,
    private val prefs: AppPreferencesRepository,
    private val detailCache: DetailCache,
    private val readingTimeTracker: ReadingTimeTracker,
    private val silentUpdateScheduler: SilentUpdateScheduler,
    private val readerSessionCache: ReaderSessionCache,
    val imageLoader: ReaderImageLoader,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MangaReaderUiState())
    val uiState: StateFlow<MangaReaderUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = prefs.settings
        .map { s ->
            // 墨水屏：竖滑条漫是滚动 + 长图，没法按页刷新，默认改成左右整页翻
            if (s.einkMode && s.mangaReadMode == MangaReadMode.WEBTOON) {
                s.copy(mangaReadMode = MangaReadMode.RIGHT_TO_LEFT)
            } else {
                s
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private var pathWord: String = ""
    private var workTitle: String = ""
    private var workCover: String = ""

    private var openJob: Job? = null
    private var openGeneration: Int = 0
    private var catalogJob: Job? = null
    private var catalogJobFor: String? = null
    private var catalogOwnerPath: String = ""

    // 静默预取下一话：翻到本话末段时后台把下一话正文取好，并预热前几页图片
    private var prefetchTargetId: String? = null
    private var prefetchJob: Job? = null
    private var prefetchedChapter: MangaChapterContent? = null
    private var prefetchFailedId: String? = null

    fun openChapter(pathWord: String, chapterId: String, title: String, cover: String) {
        this.pathWord = pathWord
        this.workTitle = title
        this.workCover = cover
        // 同类型（漫画）换另一部作品时清空章节/页面缓存池；同作品内跳话只滚动保留最近 3 话
        if (readerSessionCache.beginWork(ContentType.MANGA, pathWord)) {
            imageLoader.clearForType(ContentType.MANGA)
        }
        openJob?.cancel()

        // 1) 预取命中：直接上屏，不经过加载态（话末翻下一话几乎零等待）
        val instant = prefetchedChapter?.takeIf { it.chapterId == chapterId }
        if (instant != null) {
            prefetchedChapter = null
            if (prefetchTargetId == chapterId) prefetchTargetId = null
            prefetchJob?.cancel()
            prefetchJob = null
            prefetchFailedId = null
            val gen = ++openGeneration
            applyOpenedChapter(instant, initialCatalogFor(pathWord, chapterId), resumePage = 0, gen = gen)
            return
        }

        val gen = ++openGeneration
        openJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    isAppendingNext = false,
                    appendError = null,
                    error = null,
                )
            }

            // 先用详情页缓存里的目录（如有）；正文加载永远不等目录网络
            val cachedCatalog = initialCatalogFor(pathWord, chapterId)
            val hasCatalog = cachedCatalog.any { it.id == chapterId }
            val baseCatalog = if (hasCatalog) cachedCatalog else emptyList()

            val historyDeferred = async {
                runCatching { libraryRepository.getHistoryItem(ContentType.MANGA, pathWord) }.getOrNull()
            }

            // 如果下一话正在预取且就是这次目标，等它结束再取缓存，避免重复请求同一话
            if (prefetchTargetId == chapterId && prefetchJob?.isActive == true) {
                runCatching { prefetchJob?.join() }
            }
            val chapterResult = runCatching {
                libraryRepository.loadMangaChapterOfflineFirst(pathWord, chapterId)
            }
            val history = historyDeferred.await()
            if (gen != openGeneration) return@launch
            val resumePage = if (history?.chapterId == chapterId) history.position else 0

            chapterResult
                .onSuccess { rawChapter ->
                    val enriched = enrichNeighbors(rawChapter, baseCatalog)
                    val safePage = resumePage.coerceIn(0, (enriched.pages.size - 1).coerceAtLeast(0))
                    _uiState.update { cur ->
                        cur.copy(
                            isLoading = false,
                            catalog = baseCatalog,
                            loadedChapters = listOf(enriched),
                            activeChapterId = enriched.chapterId,
                            currentPage = safePage,
                            error = null,
                            jumpNonce = cur.jumpNonce + 1,
                        )
                    }
                    persistProgress(enriched, safePage)
                    scheduleChapterPages(enriched)
                    if (prefetchTargetId == chapterId) {
                        prefetchTargetId = null
                        prefetchedChapter = null
                        prefetchJob = null
                    }
                    prefetchFailedId = null
                    maybePrefetchNext(enriched, safePage)
                    if (!hasCatalog) ensureCatalogAsync(gen, chapterId)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            catalog = baseCatalog,
                            error = err.localizedMessage ?: "加载漫画章节失败",
                        )
                    }
                    if (!hasCatalog) ensureCatalogAsync(gen, chapterId)
                }
        }
    }

    private fun cachedCatalogFor(pathWord: String, chapterId: String): List<ChapterItem> {
        val entry = runCatching {
            detailCache.peek(detailCache.keyOf(ContentType.MANGA, pathWord))
        }.getOrNull() ?: return emptyList()
        return entry.chaptersByGroup.values.firstOrNull { list -> list.any { it.id == chapterId } }.orEmpty()
    }

    private fun initialCatalogFor(pathWord: String, chapterId: String): List<ChapterItem> {
        val cached = cachedCatalogFor(pathWord, chapterId)
        if (cached.isNotEmpty()) return cached
        val current = _uiState.value.catalog
        return if (catalogOwnerPath == pathWord && current.any { it.id == chapterId }) current else emptyList()
    }

    private fun applyOpenedChapter(
        chapter: MangaChapterContent,
        catalog: List<ChapterItem>,
        resumePage: Int,
        gen: Int,
    ) {
        val hasCatalog = catalog.any { it.id == chapter.chapterId }
        val baseCatalog = if (hasCatalog) catalog else emptyList()
        val enriched = enrichNeighbors(chapter, baseCatalog)
        val safePage = resumePage.coerceIn(0, (enriched.pages.size - 1).coerceAtLeast(0))
        _uiState.update { cur ->
            cur.copy(
                isLoading = false,
                isAppendingNext = false,
                appendError = null,
                catalog = baseCatalog,
                loadedChapters = listOf(enriched),
                activeChapterId = enriched.chapterId,
                currentPage = safePage,
                error = null,
                jumpNonce = cur.jumpNonce + 1,
            )
        }
        persistProgress(enriched, safePage)
        scheduleChapterPages(enriched)
        prefetchFailedId = null
        maybePrefetchNext(enriched, safePage)
        if (!hasCatalog) ensureCatalogAsync(gen, enriched.chapterId)
    }

    private fun ensureCatalogAsync(gen: Int, chapterId: String) {
        if (catalogJob?.isActive == true && catalogJobFor == chapterId) return
        catalogJob?.cancel()
        catalogJobFor = chapterId
        val work = pathWord
        catalogJob = viewModelScope.launch {
            val catalog = runCatching { loadFullCatalog(work, chapterId) }.getOrDefault(emptyList())
            if (catalog.isEmpty() || work != pathWord) return@launch
            catalogOwnerPath = work
            _uiState.update { cur ->
                if (gen != openGeneration) {
                    cur.copy(catalog = catalog)
                } else {
                    val enriched = cur.loadedChapters.map { enrichNeighbors(it, catalog) }
                    cur.copy(catalog = catalog, loadedChapters = enriched)
                }
            }
            if (gen == openGeneration) maybePrefetchNext()
        }
    }

    private suspend fun loadFullCatalog(pathWord: String, targetChapterId: String): List<ChapterItem> {
        val cached = cachedCatalogFor(pathWord, targetChapterId)
        if (cached.any { it.id == targetChapterId }) return cached
        // 完全离线时不要依赖网络目录：用已下载章节组装目录，保证已下载内容可连续翻阅
        val offline = runCatching {
            libraryRepository.getOfflineChapterCatalog(ContentType.MANGA, pathWord)
        }.getOrDefault(emptyList())
        if (offline.any { it.id == targetChapterId }) return offline
        val defaultChapters = runCatching { source.getChapters(ContentType.MANGA, pathWord, "default") }
            .getOrDefault(emptyList())
        if (defaultChapters.any { it.id == targetChapterId }) return defaultChapters
        val detail = runCatching { source.getWorkDetail(ContentType.MANGA, pathWord) }.getOrNull()
        val otherGroups = detail?.groups?.map { it.pathWord }?.filter { it != "default" }.orEmpty()
        for (g in otherGroups) {
            val list = runCatching { source.getChapters(ContentType.MANGA, pathWord, g) }.getOrDefault(emptyList())
            if (list.any { it.id == targetChapterId }) return list
        }
        return defaultChapters
    }

    private fun enrichNeighbors(
        chapter: MangaChapterContent,
        catalog: List<ChapterItem>,
    ): MangaChapterContent {
        val idx = catalog.indexOfFirst { it.id == chapter.chapterId }
        if (idx < 0) return chapter
        val matched = catalog[idx]
        val prevId = chapter.prevChapterId?.takeIf { it.isNotBlank() } ?: catalog.getOrNull(idx - 1)?.id
        val nextId = chapter.nextChapterId?.takeIf { it.isNotBlank() } ?: catalog.getOrNull(idx + 1)?.id
        val niceName = if (chapter.chapterName.isBlank() || chapter.chapterName == chapter.chapterId) {
            matched.name
        } else {
            chapter.chapterName
        }
        return chapter.copy(
            chapterName = niceName,
            prevChapterId = prevId,
            nextChapterId = nextId,
        )
    }

    /**
     * Seamlessly appends the next chapter to the bottom of the continuous webtoon stream.
     */
    fun loadNextChapterSeamless() {
        val cur = _uiState.value
        if (cur.isLoading || cur.isAppendingNext) return
        val nextId = cur.resolveNextId(cur.lastLoadedChapter) ?: return
        if (cur.loadedChapters.any { it.chapterId == nextId }) return

        // 已预取：直接拼到条漫底部
        val instant = prefetchedChapter?.takeIf { it.chapterId == nextId }
        if (instant != null) {
            prefetchedChapter = null
            if (prefetchTargetId == nextId) prefetchTargetId = null
            prefetchJob?.cancel()
            prefetchJob = null
            prefetchFailedId = null
            appendChapterIfAbsent(instant)
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isAppendingNext = true, appendError = null) }
            if (prefetchTargetId == nextId && prefetchJob?.isActive == true) {
                runCatching { prefetchJob?.join() }
            }
            runCatching { libraryRepository.loadMangaChapterOfflineFirst(pathWord, nextId) }
                .onSuccess { rawNext ->
                    if (prefetchTargetId == nextId) {
                        prefetchTargetId = null
                        prefetchedChapter = null
                        prefetchJob = null
                    }
                    appendChapterIfAbsent(rawNext)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isAppendingNext = false,
                            appendError = err.localizedMessage ?: "无缝加载下一话失败",
                        )
                    }
                }
        }
    }

    private fun appendChapterIfAbsent(rawNext: MangaChapterContent) {
        val enriched = enrichNeighbors(rawNext, _uiState.value.catalog)
        _uiState.update { s ->
            if (s.loadedChapters.any { it.chapterId == enriched.chapterId }) {
                s.copy(isAppendingNext = false)
            } else {
                s.copy(
                    isAppendingNext = false,
                    appendError = null,
                    loadedChapters = s.loadedChapters + enriched,
                )
            }
        }
        scheduleChapterPages(enriched)
    }

    fun onVisiblePositionChanged(chapterId: String, page: Int) {
        val chapter = _uiState.value.loadedChapters.firstOrNull { it.chapterId == chapterId } ?: return
        val safe = page.coerceIn(0, (chapter.pages.size - 1).coerceAtLeast(0))
        maybePrefetchNext(chapter, safe)
        val prevState = _uiState.value
        if (prevState.activeChapterId == chapterId && prevState.currentPage == safe) return
        _uiState.update {
            it.copy(
                activeChapterId = chapterId,
                currentPage = safe,
            )
        }
        persistProgress(chapter, safe)
    }

    /** 只用于条漫/预取判定：不改当前进度，避免把「屏幕最底端页」误写成阅读进度。 */
    fun onReadingProgressHint(chapterId: String, page: Int) {
        val chapter = _uiState.value.loadedChapters.firstOrNull { it.chapterId == chapterId } ?: return
        maybePrefetchNext(chapter, page)
    }

    /**
     * 当前屏幕正在显示的页优先加载：把可见页以高优先级插入加载队列（若章节已被 LRU 淘汰，则用内存里的
     * 章节内容重新激活，占用缓存池名额），其它未加载页继续由后台单路补齐。
     */
    fun onVisiblePages(chapterId: String, pageIndices: List<Int>) {
        if (pathWord.isBlank() || pageIndices.isEmpty()) return
        val chapter = _uiState.value.loadedChapters.firstOrNull { it.chapterId == chapterId } ?: return
        readerSessionCache.putManga(pathWord, chapterId, chapter)
        pageIndices.forEach { idx ->
            val page = chapter.pages.firstOrNull { it.index == idx }
                ?: chapter.pages.getOrNull(idx)
                ?: return@forEach
            if (page.localPath.isNullOrBlank()) {
                imageLoader.request(
                    pathWord = pathWord,
                    chapterId = chapterId,
                    pageKey = page.index.toString(),
                    url = page.imageUrl,
                    high = true,
                )
            }
        }
    }

    /** 章节进入阅读器/预取后：把远程页全部登记到后台低优先级队列（可见页随后会插队）。 */
    private fun scheduleChapterPages(chapter: MangaChapterContent) {
        if (pathWord.isBlank() || chapter.pages.isEmpty()) return
        readerSessionCache.putManga(pathWord, chapter.chapterId, chapter)
        chapter.pages.forEach { page ->
            if (page.localPath.isNullOrBlank()) {
                imageLoader.request(
                    pathWord = pathWord,
                    chapterId = chapter.chapterId,
                    pageKey = page.index.toString(),
                    url = page.imageUrl,
                    high = false,
                )
            }
        }
    }

    private fun maybePrefetchNext() {
        val cur = _uiState.value
        val chapter = cur.activeChapter ?: return
        maybePrefetchNext(chapter, cur.currentPage)
    }

    private fun maybePrefetchNext(chapter: MangaChapterContent, page: Int) {
        val cur = _uiState.value
        if (chapter.chapterId != cur.activeChapterId) return
        val total = chapter.pages.size
        if (!ReaderPrefetchPolicy.shouldPrefetchManga(page, total)) return
        val nextId = cur.resolveNextId(chapter) ?: return
        if (nextId == chapter.chapterId || nextId.isBlank()) return
        if (prefetchTargetId == nextId) {
            if (prefetchJob?.isActive == true || prefetchedChapter?.chapterId == nextId) return
            if (prefetchFailedId == nextId) return
        }
        prefetchJob?.cancel()
        prefetchTargetId = nextId
        prefetchedChapter = null
        prefetchFailedId = null
        val work = pathWord
        prefetchJob = viewModelScope.launch {
            val loaded = runCatching {
                libraryRepository.loadMangaChapterOfflineFirst(work, nextId)
            }.getOrNull()
            if (prefetchTargetId != nextId) return@launch
            if (loaded != null && loaded.pages.isNotEmpty()) {
                prefetchedChapter = loaded
                scheduleChapterPages(loaded)
            } else {
                prefetchFailedId = nextId
            }
        }
    }

    fun goPrevChapter() {
        val cur = _uiState.value
        val prevId = cur.resolvePrevId(cur.activeChapter)
        if (prevId != null) {
            openChapter(pathWord, prevId, workTitle, workCover)
            return
        }
        resolveBoundaryChapterAsync(prev = true)
    }

    fun goNextChapter() {
        val cur = _uiState.value
        val nextId = cur.resolveNextId(cur.activeChapter)
        if (nextId != null) {
            openChapter(pathWord, nextId, workTitle, workCover)
            return
        }
        resolveBoundaryChapterAsync(prev = false)
    }

    /**
     * 目录还没到时的兜底：末页点下一话先补拉一次目录再继续，不会静默失败。
     */
    private fun resolveBoundaryChapterAsync(prev: Boolean) {
        val active = _uiState.value.activeChapter ?: return
        // 目录已加载仍没有相邻话 = 确实到头，不再反复补拉
        if (_uiState.value.catalog.isNotEmpty()) return
        val work = pathWord
        viewModelScope.launch {
            val catalog = runCatching { loadFullCatalog(work, active.chapterId) }.getOrDefault(emptyList())
            if (catalog.isEmpty() || work != pathWord) return@launch
            catalogOwnerPath = work
            _uiState.update { cur ->
                val enriched = cur.loadedChapters.map { enrichNeighbors(it, catalog) }
                cur.copy(catalog = catalog, loadedChapters = enriched)
            }
            val target = _uiState.value.activeChapter?.let {
                if (prev) _uiState.value.resolvePrevId(it) else _uiState.value.resolveNextId(it)
            } ?: return@launch
            openChapter(work, target, workTitle, workCover)
        }
    }

    fun jumpToChapter(chapterId: String) {
        openChapter(pathWord, chapterId, workTitle, workCover)
    }

    fun updateSettings(
        mode: MangaReadMode = settings.value.mangaReadMode,
        volumeKeyTurn: Boolean = settings.value.mangaVolumeKeyTurn,
        keepScreenOn: Boolean = settings.value.mangaKeepScreenOn,
        showStatusBar: Boolean = settings.value.mangaShowStatusBar,
        doublePage: Boolean = settings.value.mangaDoublePage,
    ) {
        viewModelScope.launch {
            prefs.updateMangaReader(mode, volumeKeyTurn, keepScreenOn, showStatusBar, doublePage)
        }
    }

    // 记录最后一次写入的内容，退出阅读器时补一次，避免"读到一半直接返回"丢进度
    private var lastChapter: MangaChapterContent? = null
    private var lastPage: Int = 0
    private var sessionStartedAt: Long = 0L

    /** 进入阅读器时开始计时：用于详情缓存池的「阅读时长权重」。 */
    fun markSessionStart() {
        if (sessionStartedAt == 0L) sessionStartedAt = SystemClock.elapsedRealtime()
        // 阅读期间的后台静默追更（漫画 + 轻小说，错峰执行）
        silentUpdateScheduler.startSession()
    }

    /** 退出阅读时调用：把当前进度立即落库，并把阅读时长记进缓存池。 */
    fun flushProgress() {
        silentUpdateScheduler.stopSession()
        val startedAt = sessionStartedAt
        if (startedAt > 0L) {
            sessionStartedAt = 0L
            if (pathWord.isNotBlank()) {
                readingTimeTracker.record(
                    type = ContentType.MANGA,
                    pathWord = pathWord,
                    title = workTitle,
                    cover = workCover,
                    millis = SystemClock.elapsedRealtime() - startedAt,
                )
            }
        }
        val chapter = lastChapter ?: return
        if (pathWord.isNotBlank()) {
            detailCache.updateLastReadChapter(
                detailCache.keyOf(ContentType.MANGA, pathWord),
                chapter.chapterId,
            )
        }
        libraryRepository.recordReadProgressAsync(
            type = ContentType.MANGA,
            pathWord = pathWord,
            title = workTitle,
            cover = workCover,
            chapterId = chapter.chapterId,
            chapterName = chapter.chapterName,
            position = lastPage,
        )
    }

    private fun persistProgress(chapter: MangaChapterContent, page: Int) {
        lastChapter = chapter
        lastPage = page
        viewModelScope.launch {
            libraryRepository.recordReadProgress(
                type = ContentType.MANGA,
                pathWord = pathWord,
                title = workTitle,
                cover = workCover,
                chapterId = chapter.chapterId,
                chapterName = chapter.chapterName,
                position = page,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaReaderScreen(
    pathWord: String,
    chapterId: String,
    workTitle: String,
    workCover: String,
    onBack: () -> Unit,
    viewModel: MangaReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    // 墨水屏：漫画未能铺满屏幕时的留白用纯白，不再用黑边（仅墨水屏生效）
    val einkReader = LocalEinkMode.current
    // 全屏阅读：进入就隐藏状态栏，从顶部下滑可临时唤出（普通包与墨水屏一致）
    val readerView = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        val window = (readerView.context as? android.app.Activity)?.window
        val controller = window?.let {
            androidx.core.view.WindowCompat.getInsetsController(it, readerView)
        }
        controller?.let {
            it.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
        onDispose {
            controller?.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
    }

    val scope = rememberCoroutineScope()

    var showControls by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showCatalogSheet by remember { mutableStateOf(false) }

    // 面板关闭后的同一拍点击不得穿透去翻页（尤其在墨水屏/全屏阅读里）
    val interactionGate = remember { ReaderInteractionGate() }
    val overlayOpen = showSettingsSheet || showCatalogSheet
    val hadOverlay = remember { mutableStateOf(false) }
    LaunchedEffect(overlayOpen) {
        if (overlayOpen) {
            hadOverlay.value = true
            interactionGate.setOverlayOpen(true)
        } else {
            interactionGate.setOverlayOpen(false, suppressAfterClose = hadOverlay.value)
            hadOverlay.value = false
        }
    }

    LaunchedEffect(pathWord, chapterId) {
        viewModel.openChapter(pathWord, chapterId, workTitle, workCover)
    }

    DisposableEffect(settings.mangaKeepScreenOn) {
        val activity = context as? ComponentActivity
        if (settings.mangaKeepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val activeChapter = state.activeChapter
    val activePageCount = activeChapter?.pages?.size ?: 0

    // Flatten loaded chapters into continuous rows for seamless webtoon mode
    val webtoonRows = remember(state.loadedChapters) {
        buildList<WebtoonRow> {
            state.loadedChapters.forEachIndexed { chapterIndex, chap ->
                if (chapterIndex > 0) {
                    add(WebtoonRow.ChapterBanner(chap.chapterId, chap.chapterName, chap.pages.size))
                }
                chap.pages.forEach { page ->
                    add(WebtoonRow.PageItem(chap.chapterId, chap.chapterName, chap.pages.size, page))
                }
            }
        }
    }

    // 双页：只在宽屏 + 左右翻页模式生效，条漫仍保持单页连续滚动
    val isWideScreen = LocalConfiguration.current.screenWidthDp >= 600
    val doublePage = settings.mangaDoublePage && isWideScreen &&
        settings.mangaReadMode != MangaReadMode.WEBTOON
    val pagerPageCount = if (doublePage) {
        ((activePageCount + 1) / 2).coerceAtLeast(1)
    } else {
        activePageCount.coerceAtLeast(1)
    }

    // 换话时重建 pager：预取命中时没有加载态过渡，避免旧页索引在新目录里闪一下
    val pagerState = key(state.activeChapterId) {
        rememberPagerState(
            initialPage = if (doublePage) state.currentPage.coerceAtLeast(0) / 2 else state.currentPage.coerceAtLeast(0),
            pageCount = { pagerPageCount },
        )
    }
    val listState = rememberLazyListState()

    // 开关双页后 pager 的索引含义变了（1 项 = 2 页），重新对齐到当前页
    LaunchedEffect(doublePage) {
        if (settings.mangaReadMode == MangaReadMode.WEBTOON) return@LaunchedEffect
        val target = state.currentPage.coerceAtLeast(0)
        pagerState.scrollToPage(if (doublePage) target / 2 else target)
    }

    // Scroll to initial/jumped chapter page when explicitly switching chapters
    LaunchedEffect(state.jumpNonce) {
        if (activeChapter != null && activeChapter.pages.isNotEmpty()) {
            val targetPage = state.currentPage.coerceIn(0, activeChapter.pages.lastIndex)
            if (settings.mangaReadMode == MangaReadMode.WEBTOON) {
                val targetRow = webtoonRows.indexOfFirst {
                    it is WebtoonRow.PageItem && it.chapterId == activeChapter.chapterId && it.page.index == targetPage
                }.coerceAtLeast(0)
                listState.scrollToItem(targetRow)
            } else {
                pagerState.scrollToPage(if (doublePage) targetPage / 2 else targetPage)
            }
        }
    }

    // Track active chapter/page & auto-append next chapter seamlessly in WEBTOON mode
    LaunchedEffect(listState, settings.mangaReadMode, webtoonRows) {
        if (settings.mangaReadMode != MangaReadMode.WEBTOON || webtoonRows.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val firstIdx = listState.firstVisibleItemIndex
            val lastIdx = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            firstIdx to lastIdx
        }
            .distinctUntilChanged()
            .collect { (firstIdx, lastIdx) ->
                val row = webtoonRows.getOrNull(firstIdx)
                if (row is WebtoonRow.PageItem) {
                    viewModel.onVisiblePositionChanged(row.chapterId, row.page.index)
                }
                val bottomRow = webtoonRows.getOrNull(lastIdx)
                if (bottomRow is WebtoonRow.PageItem) {
                    viewModel.onReadingProgressHint(bottomRow.chapterId, bottomRow.page.index)
                }
                // 可见页优先加载：屏幕内正在显示且尚未加载的页插队到最前，其余页后台补齐
                (firstIdx..lastIdx)
                    .mapNotNull { webtoonRows.getOrNull(it) }
                    .filterIsInstance<WebtoonRow.PageItem>()
                    .groupBy { it.chapterId }
                    .forEach { (chapterId, visible) ->
                        viewModel.onVisiblePages(chapterId, visible.map { it.page.index })
                    }
                if (lastIdx >= webtoonRows.lastIndex - 2) {
                    viewModel.loadNextChapterSeamless()
                }
            }
    }

    // Track pager page in L2R / R2L mode
    LaunchedEffect(pagerState, settings.mangaReadMode, state.activeChapterId, activePageCount, doublePage) {
        if (settings.mangaReadMode == MangaReadMode.WEBTOON) return@LaunchedEffect
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect { idx ->
                val chapId = state.activeChapterId
                if (chapId.isNotBlank()) {
                    val visible = if (doublePage) {
                        listOf(idx * 2, idx * 2 + 1).filter { it in 0 until activePageCount }
                    } else {
                        listOf(idx)
                    }
                    viewModel.onVisiblePositionChanged(chapId, if (doublePage) idx * 2 else idx)
                    viewModel.onVisiblePages(chapId, visible)
                }
            }
    }

    fun stepPage(delta: Int) {
        if (activeChapter == null || activePageCount == 0) return
        if (settings.mangaReadMode == MangaReadMode.WEBTOON) {
            val targetRow = (listState.firstVisibleItemIndex + delta).coerceIn(0, (webtoonRows.size - 1).coerceAtLeast(0))
            scope.launch { listState.animateScrollToItem(targetRow) }
            return
        }
        if (doublePage) {
            val nextIdx = pagerState.currentPage + delta
            when {
                nextIdx < 0 -> viewModel.goPrevChapter()
                nextIdx >= pagerPageCount -> viewModel.goNextChapter()
                else -> scope.launch { pagerState.animateScrollToPage(nextIdx, animationSpec = tween(120)) }
            }
            return
        }
        // 用 pagerState 的真实位置，而不是要经过 ViewModel 再回来的 state.currentPage：
        // 后者在连续点击时是旧值，会重复请求同一页，看起来像「点了没反应 / 慢半拍」
        val next = pagerState.currentPage + delta
        when {
            next < 0 -> viewModel.goPrevChapter()
            next >= activePageCount -> viewModel.goNextChapter()
            else -> scope.launch { pagerState.animateScrollToPage(next, animationSpec = tween(120)) }
        }
    }

    // Compose 只在获得焦点的节点派发按键事件，这里主动取焦，音量键才会生效
    val keyFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        runCatching { keyFocusRequester.requestFocus() }
    }

    // 退出阅读（返回 / 手势退出 / 页面销毁）时立即把进度写库
    DisposableEffect(Unit) {
        viewModel.markSessionStart()
        onDispose { viewModel.flushProgress() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (einkReader) Color.White else Color.Black)
            .focusRequester(keyFocusRequester)
            .focusable()
            .onKeyEvent { event ->
                if (!interactionGate.allowContentTap()) {
                    false
                } else if (settings.mangaVolumeKeyTurn && event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.VolumeUp -> {
                            stepPage(-1)
                            true
                        }
                        Key.VolumeDown -> {
                            stepPage(1)
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            },
    ) {
        when {
            state.isLoading -> ReaderLoadingView(
                title = workTitle,
                subtitle = "正在载入章节…",
                // 普通模式保持纯黑（OLED 黑边更纯）；只有墨水屏才改白边
                background = if (einkReader) Color.White else Color.Black,
                contentColor = if (einkReader) Color.Black else Color.White,
                animate = !einkReader,
            )
            state.error != null && activeChapter == null -> {
                ErrorRetryView(
                    message = state.error!!,
                    onRetry = { viewModel.openChapter(pathWord, chapterId, workTitle, workCover) },
                )
            }
            activeChapter != null -> {
                if (settings.mangaReadMode == MangaReadMode.WEBTOON) {
                    // issue #6：条漫模式支持双指缩放，放大后可用单指拖动查看局部
                    val stripZoom = remember { MangaZoomState() }
                    var stripViewport by remember { mutableStateOf(IntSize.Zero) }
                    // 只在“是否放大”翻转时重组列表，缩放过程本身走 draw 阶段
                    val stripZoomed by remember { derivedStateOf { stripZoom.isZoomed() } }
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = !stripZoomed,
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { stripViewport = it }
                            .webtoonZoomGestures(
                                state = stripZoom,
                                content = { Offset(stripViewport.width.toFloat(), stripViewport.height.toFloat()) },
                                viewport = { stripViewport },
                            )
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        if (interactionGate.allowContentTap()) {
                                            showControls = !showControls
                                        }
                                    },
                                    onDoubleTap = { tap ->
                                        if (interactionGate.allowContentTap()) {
                                            stripZoom.doubleTap(
                                                focal = tap,
                                                viewport = stripViewport,
                                                content = Offset(
                                                    stripViewport.width.toFloat(),
                                                    stripViewport.height.toFloat(),
                                                ),
                                            )
                                        }
                                    },
                                )
                            }
                            .graphicsLayer {
                                scaleX = stripZoom.scale
                                scaleY = stripZoom.scale
                                translationX = stripZoom.offset.x
                                translationY = stripZoom.offset.y
                            },
                    ) {
                        items(webtoonRows, key = { it.rowKey }) { row ->
                            when (row) {
                                is WebtoonRow.ChapterBanner -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(Color(0xFF16181D))
                                            .padding(horizontal = 16.dp, vertical = 22.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "——  下一话：${row.chapterName}（共 ${row.pageCount} 页）  ——",
                                            color = Color.White.copy(alpha = 0.85f),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                }
                                is WebtoonRow.PageItem -> {
                                    MangaPageImage(
                                        page = row.page,
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxWidth(),
                                        pathWord = pathWord,
                                        chapterId = row.chapterId,
                                        loader = viewModel.imageLoader,
                                    )
                                }
                            }
                        }

                        // Seamless bottom loading / end indicator
                        item(key = "seamless_tail") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 28.dp, horizontal = 20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                when {
                                    state.isAppendingNext -> {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            CircularProgressIndicator(
                                                color = Color.White,
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp,
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Text("正在无缝加载下一话...", color = Color.White.copy(alpha = 0.85f))
                                        }
                                    }
                                    state.appendError != null -> {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(state.appendError!!, color = Color.White.copy(alpha = 0.7f))
                                            Spacer(Modifier.height(8.dp))
                                            OutlinedButton(onClick = viewModel::loadNextChapterSeamless) {
                                                Text("重试加载下一话", color = Color.White)
                                            }
                                        }
                                    }
                                    state.hasNextAfterTail -> {
                                        OutlinedButton(onClick = viewModel::loadNextChapterSeamless) {
                                            Text("继续下滑或点击无缝加载下一话", color = Color.White)
                                        }
                                    }
                                    else -> {
                                        Text("已经看到最新一话了", color = Color.White.copy(alpha = 0.6f))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val isRtl = settings.mangaReadMode == MangaReadMode.RIGHT_TO_LEFT
                    // 点击区域统一挂在「整屏」这一层：
                    // 双页时屏幕正中是两页的接缝，如果按单页 30% 判定，
                    // 点正中会命中某页的边缘变成翻页，菜单反而关不掉（用户反馈的核心问题）
                    val tapZones = Modifier.readerTapZones(
                        onLeft = {
                            if (interactionGate.allowContentTap()) stepPage(if (isRtl) 1 else -1)
                        },
                        onCenter = {
                            if (interactionGate.allowContentTap()) {
                                if (showSettingsSheet) showSettingsSheet = false
                                else if (showCatalogSheet) showCatalogSheet = false
                                else showControls = !showControls
                            }
                        },
                        onRight = {
                            if (interactionGate.allowContentTap()) stepPage(if (isRtl) -1 else 1)
                        },
                    )
                    HorizontalPager(
                        state = pagerState,
                        reverseLayout = isRtl,
                        // 墨水屏：手指滑动会拖出一片残影，翻页只走点击/按钮
                        userScrollEnabled = !LocalEinkMode.current,
                        // 邻页提前组合/加载图片，翻页首帧不用等解码
                        beyondViewportPageCount = 1,
                        modifier = Modifier.fillMaxSize(),
                    ) { pageIndex ->
                        if (doublePage) {
                            val firstIndex = pageIndex * 2
                            val pair = listOfNotNull(
                                activeChapter.pages.getOrNull(firstIndex),
                                activeChapter.pages.getOrNull(firstIndex + 1),
                            )
                            // 日漫右到左：页码小的那一页应在右侧
                            val ordered = if (isRtl) pair.reversed() else pair
                            Row(modifier = Modifier.fillMaxSize().then(tapZones)) {
                                ordered.forEach { p ->
                                    ZoomableMangaPage(
                                        page = p,
                                        modifier = Modifier.weight(1f).fillMaxHeight(),
                                        pathWord = pathWord,
                                        chapterId = activeChapter.chapterId,
                                        loader = viewModel.imageLoader,
                                    )
                                }
                            }
                        } else {
                            val page = activeChapter.pages.getOrNull(pageIndex)
                            if (page != null) {
                                Box(modifier = Modifier.fillMaxSize().then(tapZones)) {
                                    ZoomableMangaPage(
                                        page = page,
                                        pathWord = pathWord,
                                        chapterId = activeChapter.chapterId,
                                        loader = viewModel.imageLoader,
                                    )
                                }
                            }
                        }
                    }
                }

                if (settings.mangaShowStatusBar && !showControls) {
                    ReaderStatusPill(
                        chapterName = activeChapter.chapterName,
                        pageText = if (doublePage) {
                            val from = state.currentPage.coerceIn(0, (activePageCount - 1).coerceAtLeast(0)) + 1
                            val to = (state.currentPage + 2).coerceAtMost(activePageCount)
                            "${from}-${to}/$activePageCount"
                        } else {
                            "${(state.currentPage + 1).coerceAtMost(activePageCount)}/$activePageCount"
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Top HUD overlay
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.80f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = workTitle,
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = activeChapter?.chapterName.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.catalog.isNotEmpty()) {
                    IconButton(onClick = { showCatalogSheet = true }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.FormatListBulleted,
                            contentDescription = "章节目录",
                            tint = Color.White,
                        )
                    }
                }
                IconButton(onClick = { showSettingsSheet = true }) {
                    Icon(Icons.Rounded.Settings, contentDescription = "阅读设置", tint = Color.White)
                }
            }
        }

        // Bottom HUD overlay
        AnimatedVisibility(
            visible = showControls && activeChapter != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.84f))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                if (activePageCount > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${state.currentPage + 1}",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Slider(
                            value = state.currentPage.toFloat().coerceIn(0f, (activePageCount - 1).toFloat()),
                            onValueChange = { v ->
                                val target = v.toInt().coerceIn(0, activePageCount - 1)
                                viewModel.onVisiblePositionChanged(activeChapter!!.chapterId, target)
                                scope.launch {
                                    if (settings.mangaReadMode == MangaReadMode.WEBTOON) {
                                        val rowIdx = webtoonRows.indexOfFirst {
                                            it is WebtoonRow.PageItem && it.chapterId == activeChapter.chapterId && it.page.index == target
                                        }
                                        if (rowIdx >= 0) listState.scrollToItem(rowIdx)
                                    } else {
                                        pagerState.scrollToPage(if (doublePage) target / 2 else target)
                                    }
                                }
                            },
                            valueRange = 0f..(activePageCount - 1).toFloat(),
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 10.dp),
                        )
                        Text(
                            text = "$activePageCount",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = viewModel::goPrevChapter,
                        enabled = state.hasPrev,
                    ) {
                        Icon(
                            Icons.Rounded.ChevronLeft,
                            contentDescription = null,
                            tint = if (state.hasPrev) Color.White else Color.Gray,
                        )
                        Text("上一话", color = if (state.hasPrev) Color.White else Color.Gray)
                    }
                    TextButton(onClick = { showSettingsSheet = true }) {
                        Text(settings.mangaReadMode.label, color = Color.White)
                    }
                    TextButton(
                        onClick = viewModel::goNextChapter,
                        enabled = state.hasNext,
                    ) {
                        Text("下一话", color = if (state.hasNext) Color.White else Color.Gray)
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = if (state.hasNext) Color.White else Color.Gray,
                        )
                    }
                }
            }
        }
    }

    if (showCatalogSheet) {
        // 墨水屏：目录按页翻，不滚动
        val einkCatalog = LocalEinkMode.current
        var catalogPage by remember { mutableIntStateOf(0) }
        val perPage = 10
        val catalogPages = ((state.catalog.size + perPage - 1) / perPage).coerceAtLeast(1)
        val safeCatalogPage = catalogPage.coerceIn(0, catalogPages - 1)
        val visibleCatalog = if (einkCatalog) {
            state.catalog.drop(safeCatalogPage * perPage).take(perPage)
        } else {
            state.catalog
        }
        ModalBottomSheet(onDismissRequest = { showCatalogSheet = false }) {
            // 弹窗是独立窗口，Activity 的音量键拦截到这里收不到，只能在弹窗内自己接
            val keyRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { keyRequester.requestFocus() } }
            Box(
                Modifier
                    .size(1.dp)
                    .focusRequester(keyRequester)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                            false
                        } else when (event.key) {
                            androidx.compose.ui.input.key.Key.VolumeDown -> {
                                if (safeCatalogPage < catalogPages - 1) catalogPage = safeCatalogPage + 1
                                true
                            }
                            androidx.compose.ui.input.key.Key.VolumeUp -> {
                                if (safeCatalogPage > 0) catalogPage = safeCatalogPage - 1
                                true
                            }
                            else -> false
                        }
                    },
            )
            Text(
                text = "章节目录（${state.catalog.size}）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(420.dp),
                userScrollEnabled = !einkCatalog,
            ) {
                items(visibleCatalog, key = { it.id }) { chap ->
                    val current = chap.id == state.activeChapterId
                    ListItem(
                        headlineContent = {
                            Text(
                                text = chap.name,
                                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        trailingContent = if (current) {
                            { Text("当前", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
                        } else null,
                        modifier = Modifier.clickable {
                            showCatalogSheet = false
                            showControls = false
                            viewModel.jumpToChapter(chap.id)
                        },
                    )
                    HorizontalDivider()
                }
            }
            if (einkCatalog) {
                com.purecopy.reader.core.ui.EinkPagerBar(
                    page = safeCatalogPage,
                    pageCount = catalogPages,
                    onPageChange = { catalogPage = it },
                )
            }
        }
    }

    if (showSettingsSheet) {
        ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 横屏时面板会顶到屏幕外，允许滚动，保证「完成」与最后一项都能点到
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("漫画阅读设置", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MangaReadMode.entries.forEach { mode ->
                        PillFilterChip(
                            selected = settings.mangaReadMode == mode,
                            onClick = {
                                viewModel.updateSettings(mode = mode)
                                // 选完翻页模式就该收起面板，这属于「提交型」选择
                                showSettingsSheet = false
                            },
                            label = mode.label,
                        )
                    }
                }
                SettingSwitchRow(
                    label = "音量键翻页",
                    checked = settings.mangaVolumeKeyTurn,
                    onCheckedChange = { viewModel.updateSettings(volumeKeyTurn = it) },
                )
                SettingSwitchRow(
                    label = "阅读时保持屏幕常亮",
                    checked = settings.mangaKeepScreenOn,
                    onCheckedChange = { viewModel.updateSettings(keepScreenOn = it) },
                )
                SettingSwitchRow(
                    label = "双页显示（宽屏左右翻页时生效）",
                    checked = settings.mangaDoublePage,
                    onCheckedChange = { viewModel.updateSettings(doublePage = it) },
                )
                SettingSwitchRow(
                    label = "显示底部状态角标",
                    checked = settings.mangaShowStatusBar,
                    onCheckedChange = { viewModel.updateSettings(showStatusBar = it) },
                )
                // 面板在横屏下会比较高，留一个明确的关闭入口，
                // 免得用户点屏幕正中却落在面板内部、以为「点了没反应」
                TextButton(
                    onClick = { showSettingsSheet = false },
                    modifier = Modifier.align(Alignment.End),
                ) { Text("完成") }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun ZoomableMangaPage(
    page: MangaPage,
    pathWord: String,
    chapterId: String,
    loader: ReaderImageLoader,
    modifier: Modifier = Modifier,
) {
    val zoom = remember(page.index) { MangaZoomState() }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var intrinsicSize by remember(page.index) { mutableStateOf<IntSize?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewport = it }
            // 只在「双指」或「已放大」时消费手势：
            // 原本用 detectTransformGestures 会无条件吞掉横向拖动，导致 Pager 收不到滑动，
            // 表现为「左右滑动不能翻页」。
            .pointerInput(page.index, viewport, intrinsicSize) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var multiTouch = false
                    var consumedAny = false
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } >= 2) multiTouch = true
                        if (multiTouch || zoom.isZoomed()) {
                            val zoomChange = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            if (zoomChange != 1f || pan != Offset.Zero) {
                                zoom.applyGesture(
                                    centroid = centroid,
                                    pan = pan,
                                    zoomChange = zoomChange,
                                    viewport = viewport,
                                    content = fitContentSize(intrinsicSize, viewport),
                                )
                                consumedAny = true
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    // consumedAny 仅用于语义完整：真正的点击判定在容器的 readerTapZones 里
                    if (consumedAny) Unit
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        MangaPageImage(
            page = page,
            contentScale = ContentScale.Fit,
            onImageSize = { intrinsicSize = it },
            pathWord = pathWord,
            chapterId = chapterId,
            loader = loader,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
        )
    }
}

@Composable
private fun MangaPageImage(
    page: MangaPage,
    contentScale: ContentScale,
    pathWord: String,
    chapterId: String,
    loader: ReaderImageLoader,
    modifier: Modifier = Modifier,
    onImageSize: ((IntSize) -> Unit)? = null,
) {
    val eink = LocalEinkMode.current
    // 墨水屏留白已改纯白，占位/失败文字与转圈也要反过来用纯黑，否则白底上看不见
    val placeholderColor = if (eink) Color.Black else Color.White.copy(alpha = 0.7f)
    val key = remember(pathWord, chapterId, page.index) {
        ReaderImageLoader.mangaKey(pathWord, chapterId, page.index.toString())
    }
    val state by remember(key) { loader.observe(key) }.collectAsState(initial = loader.state(key))
    val localFile = remember(page.localPath) {
        page.localPath?.takeIf { it.isNotBlank() }?.let(::File)
    }
    val readyFile = (state as? PageImageState.Ready)?.file?.takeIf { it.exists() && it.length() > 0L }
    val model: Any? = localFile ?: readyFile

    if (model == null) {
        if (state is PageImageState.Failed) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("第 ${page.index + 1} 页加载失败", color = placeholderColor)
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = placeholderColor)
                    Spacer(Modifier.height(8.dp))
                    Text("${page.index + 1}", color = placeholderColor)
                }
            }
        }
        return
    }

    SubcomposeAsyncImage(
        model = model,
        contentDescription = "第 ${page.index + 1} 页",
        contentScale = contentScale,
        modifier = modifier,
        onSuccess = { success ->
            val image = success.result.image
            onImageSize?.invoke(IntSize(image.width, image.height))
        },
        loading = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = placeholderColor)
                    Spacer(Modifier.height(8.dp))
                    Text("${page.index + 1}", color = placeholderColor)
                }
            }
        },
        error = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("第 ${page.index + 1} 页加载失败", color = placeholderColor)
            }
        },
    )
}

@Composable
private fun ReaderStatusPill(
    chapterName: String,
    pageText: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var batteryPct by remember { mutableIntStateOf(100) }
    LaunchedEffect(Unit) {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level >= 0 && scale > 0) batteryPct = (level * 100) / scale
    }
    val timeStr = remember(pageText) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    }
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.58f), shape = MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = chapterName,
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(text = pageText, color = Color.White, style = MaterialTheme.typography.labelSmall)
        Text(text = timeStr, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
        Text(text = "$batteryPct%", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SettingSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/**
 * 阅读器共用的缩放/平移状态（issue #6）。
 *
 * 约定：缩放以视口中心为原点（Compose graphicsLayer 默认 transformOrigin = 中心），
 * 因此 [offset] 是相对中心点的平移量；捏合时按双指中心做锚点补偿，内容不会往中间跳。
 */
@Stable
private class MangaZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    fun isZoomed(): Boolean = scale > 1.001f

    /**
     * @param centroid 双指中心（视口坐标）
     * @param content 内容在 1x 下的实际显示尺寸，用于计算合理的平移边界
     */
    fun applyGesture(
        centroid: Offset,
        pan: Offset,
        zoomChange: Float,
        viewport: IntSize,
        content: Offset,
    ) {
        if (viewport.width <= 0 || viewport.height <= 0) return
        val next = (scale * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (next <= 1f) {
            reset()
            return
        }
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        val k = next / scale
        val anchored = if (zoomChange == 1f) {
            offset
        } else {
            (centroid - center) * (1f - k) + offset * k
        }
        scale = next
        offset = clamp(anchored + pan, next, viewport, content)
    }

    fun panBy(pan: Offset, viewport: IntSize, content: Offset) {
        if (!isZoomed()) return
        offset = clamp(offset + pan, scale, viewport, content)
    }

    /** 双击缩放：以点击位置为锚点放大，再次双击复位。 */
    fun doubleTap(focal: Offset, viewport: IntSize, content: Offset) {
        if (isZoomed()) {
            reset()
            return
        }
        val next = 2.4f
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        scale = next
        offset = clamp((focal - center) * (1f - next), next, viewport, content)
    }

    private fun clamp(t: Offset, s: Float, viewport: IntSize, content: Offset): Offset {
        val vw = viewport.width.toFloat()
        val vh = viewport.height.toFloat()
        // 放大后内容超出视口的部分才是可平移范围；未超出时居中不动
        val maxX = ((content.x * s - vw) / 2f).coerceAtLeast(0f)
        val maxY = ((content.y * s - vh) / 2f).coerceAtLeast(0f)
        return Offset(t.x.coerceIn(-maxX, maxX), t.y.coerceIn(-maxY, maxY))
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 5f
    }
}

/**
 * 条漫竖滑模式的捏合手势。
 *
 * 在 [PointerEventPass.Initial] 阶段拦截：优先级高于 LazyColumn 自身的滚动，
 * 双指时消费事件做缩放；只有放大状态下的单指拖动才转为平移（未放大时让列表正常滚动）。
 * 没有位移时不会消费事件，所以单击/双击仍能被 detectTapGestures 识别。
 */
private fun Modifier.webtoonZoomGestures(
    state: MangaZoomState,
    content: () -> Offset,
    viewport: () -> IntSize,
): Modifier = pointerInput(state) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var pinching = false
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            when {
                pressed >= 2 -> {
                    pinching = true
                    val zoomChange = event.calculateZoom()
                    val pan = event.calculatePan()
                    val centroid = event.calculateCentroid(useCurrent = false)
                    if (zoomChange != 1f || pan != Offset.Zero) {
                        state.applyGesture(centroid, pan, zoomChange, viewport(), content())
                        event.changes.forEach { it.consume() }
                    }
                }
                // 双指抬起一指后继续拖动，或已放大时用单指平移
                pressed == 1 && (pinching || state.isZoomed()) -> {
                    val pan = event.calculatePan()
                    if (pan != Offset.Zero) {
                        state.panBy(pan, viewport(), content())
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        } while (event.changes.any { it.pressed })
    }
}

/** 以 ContentScale.Fit 方式显示时，图片在视口内的实际尺寸。 */
private fun fitContentSize(intrinsic: IntSize?, viewport: IntSize): Offset {
    val vw = viewport.width.toFloat()
    val vh = viewport.height.toFloat()
    if (intrinsic == null || intrinsic.width <= 0 || intrinsic.height <= 0 || vw <= 0f || vh <= 0f) {
        return Offset(vw, vh)
    }
    val factor = minOf(vw / intrinsic.width, vh / intrinsic.height)
    return Offset(intrinsic.width * factor, intrinsic.height * factor)
}

/**
 * 阅读页的「左 / 中 / 右」点击区域，按**整屏宽度**划分。
 *
 * 之前是挂在每一页上的，双页时屏幕正中正好落在两页接缝处，
 * 会被判成某一页的边缘 → 点中间变成翻页，菜单关不掉。
 * 现在挂在整屏容器上，正中一定是「开关菜单」。
 *
 * 手指抬起即判定，不等双击超时（原实现带 onDoubleTap，单击要等 ~300ms 才生效，
 * 叠加翻页动画就是用户感知到的「0.5 秒延迟」）。
 */
private fun Modifier.readerTapZones(
    onLeft: () -> Unit,
    onCenter: () -> Unit,
    onRight: () -> Unit,
    leftRatio: Float = 0.30f,
    rightRatio: Float = 0.70f,
): Modifier = pointerInput(leftRatio, rightRatio) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var moved = false
        var multiTouch = false
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } > 1) multiTouch = true
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change != null && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                moved = true
            }
        } while (event.changes.any { it.pressed })
        if (moved || multiTouch) return@awaitEachGesture
        val w = size.width.toFloat().coerceAtLeast(1f)
        val ratio = down.position.x / w
        when {
            ratio < leftRatio -> onLeft()
            ratio > rightRatio -> onRight()
            else -> onCenter()
        }
    }
}
