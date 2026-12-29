package com.purecopy.reader.feature.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import android.content.Context
import android.os.SystemClock
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.network.NetworkStatus
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.EinkChapterGrid
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.ui.components.LoadingBox
import com.purecopy.reader.core.ui.components.PillButton
import com.purecopy.reader.core.ui.components.PillFilterChip
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.source.ContentSource
import com.purecopy.reader.feature.download.DownloadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.delay
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * 「盲点」防误触窗口：内容真正落到屏幕上之后的这段时间里，不接受「进阅读器」的点击。
 *
 * 秒开的页面（缓存命中）用户是看着按钮去点的，窗口要短；等过网络的页面，用户很可能在
 * 加载期间就补点了一下，窗口要长一些才挡得住。
 */
private const val INSTANT_ARM_MS = 300L
private const val LATE_ARM_MS = 600L
/** 内容出现得比首帧晚这么多，就算「等过网络」。 */
private const val LATE_CONTENT_MS = 250L

data class DetailUiState(
    val isLoading: Boolean = true,
    val detail: WorkDetail? = null,
    val selectedGroup: String = "default",
    val chapters: List<ChapterItem> = emptyList(),
    val isLoadingChapters: Boolean = false,
    val reverseOrder: Boolean = false,
    val isCollected: Boolean = false,
    val lastReadChapterId: String? = null,
    val lastReadChapterName: String? = null,
    /** 本地进度（历史 / 书架）是否已读入内存；false 时不允许退回第一话 */
    val resumeReady: Boolean = false,
    val downloadMode: Boolean = false,
    val selectedForDownload: Set<String> = emptySet(),
    val downloadedIds: Set<String> = emptySet(),
    val error: String? = null,
    val message: String? = null,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: ContentSource,
    private val libraryRepository: LibraryRepository,
    private val downloadManager: DownloadManager,
    private val detailCache: DetailCache,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private var initializedKey: String = ""
    private var currentType: ContentType? = null
    private var currentPath: String = ""

    fun load(type: ContentType, pathWord: String, force: Boolean = false) {
        val key = detailCache.keyOf(type, pathWord)
        if (!force && initializedKey == key && _uiState.value.detail != null) return
        initializedKey = key
        currentType = type
        currentPath = pathWord

        // 缓存命中：先用上次的内容把画面铺满，网络核对放到后台做
        val cached = detailCache.peek(key)
        val cachedGroup = cached?.detail?.groups?.firstOrNull()?.pathWord ?: "default"
        if (cached != null) {
            val cachedChapters = cached.chaptersByGroup[cachedGroup].orEmpty()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    detail = cached.detail,
                    selectedGroup = cachedGroup,
                    chapters = cachedChapters,
                    isLoadingChapters = cachedChapters.isEmpty(),
                    lastReadChapterId = cached.lastReadChapterId,
                    // 缓存里的续读章节只是临时值，等下面读完本地库再定论
                    resumeReady = false,
                    error = null,
                )
            }
        } else {
            _uiState.update { it.copy(resumeReady = false) }
        }

        observeLibrary(type, pathWord)

        // ⓪ 离线优先：缓存缺失或缓存目录为空时，立即用已完成的下载任务拼出可读详情与章节；
        //    网络回来后再覆盖为完整详情，完全离线也能从书架/历史/详情直接进入已下载章节。
        viewModelScope.launch {
            val offlineNow = !NetworkStatus.isOnline(context)
            val needFallback = cached == null || cached.chaptersByGroup[cachedGroup].orEmpty().isEmpty()
            if (needFallback) {
                applyOfflineFallback(if (offlineNow) "当前离线，已显示已下载章节" else null)
            }
        }

        // ① 本地进度：一次本地库查询，毫秒级返回。
        //    必须和网络详情分开，否则「进度」要等详情请求回来才落进 UI，
        //    期间按钮退化成「开始阅读 · 第一话」，点了就从头读、还会覆盖真实进度。
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = cached == null, error = null) }
            val resume = runCatching { readResume(type, pathWord) }
            _uiState.update {
                val known = resume.getOrNull()
                it.copy(
                    // 本地库读成功就完全以它为准（清过历史时不该再把缓存里的旧值当续读）
                    lastReadChapterId = if (resume.isSuccess) {
                        known?.chapterId
                    } else {
                        cached?.lastReadChapterId ?: it.lastReadChapterId
                    },
                    lastReadChapterName = if (resume.isSuccess) {
                        known?.chapterName?.ifBlank { null }
                    } else {
                        it.lastReadChapterName
                    },
                    // 读失败也要置位：否则按钮会一直禁用到下次进入
                    resumeReady = true,
                )
            }
        }

        // ② 网络详情：静默核对，不阻塞首屏，也不再改写上面的续读字段。
        //    缓存里的「最近更新」是空的就绕过书源 5 分钟缓存重打一次，
        //    否则退出再进来拿到的还是同一份精简响应（用户反馈的「重进也不刷新」）。
        val forceRefresh = cached != null && !LatestUpdate.isUsable(cached.detail.updatedAt)
        viewModelScope.launch {
            runCatching { source.getWorkDetail(type, pathWord, forceRefresh) }
                .onSuccess { detail ->
                    val firstGroup = detail.groups.firstOrNull()?.pathWord ?: "default"
                    // 静默核对：远端没有变化就沿用缓存目录，避免每次进详情都多打一次目录请求
                    // 网络偶发只回精简详情：用缓存里的已知字段补齐后再展示/落缓存
                    val resolvedDetail = detailCache.enrich(key, detail)
                    // 用补齐后的值比较：精简响应不该被当成「远端有变化」而重拉目录
                    val changed = cached == null ||
                        cached.detail.lastChapterId != resolvedDetail.lastChapterId ||
                        cached.detail.updatedAt != resolvedDetail.updatedAt
                    // 缓存里记录的分卷可能已被远端删掉，落到不存在的分卷会直接报错
                    val keepGroup = _uiState.value.selectedGroup
                        .takeIf { g -> detail.groups.any { it.pathWord == g } }
                        ?: firstGroup
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            detail = resolvedDetail,
                            selectedGroup = keepGroup,
                        )
                    }
                    // 核对成功就写回：以前只在「远端无变化」分支写缓存，
                    // 精简响应留下的空字段（状态 / 更新时间）会一直跟着缓存，重进还是空
                    detailCache.refreshDetail(
                        type = detail.contentType,
                        detail = resolvedDetail,
                        fallbackChapters = cached?.chaptersByGroup.orEmpty(),
                    )
                    if (changed || _uiState.value.chapters.isEmpty()) {
                        loadChapters(detail.contentType, detail.pathWord, keepGroup)
                    }
                    // 目录已经在缓存里（不触发 loadChapters）时，也要把目录时间并进详情
                    mergeChapterDates()
                }
                .onFailure { err ->
                    // 有缓存/已下载内容时失败不打断阅读：保留画面，只做顶部提示
                    val needsFallback = cached == null ||
                        _uiState.value.detail == null ||
                        _uiState.value.chapters.isEmpty()
                    val filled = if (needsFallback) {
                        applyOfflineFallback("网络不可用，已显示已下载章节")
                    } else {
                        false
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = if (it.detail == null) {
                                err.localizedMessage ?: "加载作品详情失败"
                            } else {
                                null
                            },
                            message = when {
                                it.detail == null -> it.message
                                it.message != null -> it.message
                                filled -> "网络不可用，已显示已下载章节"
                                else -> "网络不可用，正在显示缓存内容"
                            },
                        )
                    }
                }
        }
    }

    /** 把本地已下载章节补进详情/章节列表；返回是否实际填充了内容。 */
    private suspend fun applyOfflineFallback(message: String?): Boolean {
        val type = currentType ?: return false
        val path = currentPath.takeIf { it.isNotBlank() } ?: return false
        val tasks = runCatching { downloadManager.getTasksForWork(type, path) }.getOrDefault(emptyList())
        val offline = OfflineDetail.build(type, path, tasks) ?: return false
        var applied = false
        _uiState.update { cur ->
            val needDetail = cur.detail == null
            val needChapters = cur.chapters.isEmpty()
            if (!needDetail && !needChapters) {
                cur
            } else {
                applied = true
                cur.copy(
                    isLoading = false,
                    detail = cur.detail ?: offline.detail,
                    chapters = if (needChapters) offline.chapters else cur.chapters,
                    isLoadingChapters = false,
                    error = null,
                    message = message ?: cur.message,
                )
            }
        }
        return applied
    }

    /** 收藏状态与下载进度：与详情请求无关，单独订阅，进页面就开始跟。 */
    private var libraryKey: String = ""
    private var libraryJob: Job? = null

    private fun observeLibrary(type: ContentType, pathWord: String) {
        val key = "${type.name}:$pathWord"
        if (libraryKey == key && libraryJob?.isActive == true) return
        libraryKey = key
        libraryJob?.cancel()
        libraryJob = viewModelScope.launch {
            launch {
                libraryRepository.observeIsCollected(type, pathWord).collect { collected ->
                    _uiState.update { it.copy(isCollected = collected) }
                }
            }
            launch {
                downloadManager.observeForWork(type, pathWord).collect { tasks: List<DownloadTaskEntity> ->
                    val done = tasks.filter { it.status == "COMPLETED" }.map { it.chapterId }.toSet()
                    _uiState.update { it.copy(downloadedIds = done) }
                }
            }
        }
    }

    /**
     * 上次读到哪：阅读历史是唯一写入口（阅读器退出时落库），书架上的进度跟它同源，
     * 只作为历史被单独删掉时的兜底。
     */
    private suspend fun readResume(type: ContentType, pathWord: String): Resume? {
        val history = libraryRepository.getHistoryItem(type, pathWord)
        val shelf = libraryRepository.getBookshelfItem(type, pathWord)
        val id = history?.chapterId?.ifBlank { null } ?: shelf?.lastReadChapterId?.ifBlank { null }
        val name = if (history?.chapterId?.ifBlank { null } != null) {
            history.chapterName
        } else {
            shelf?.lastReadChapterName
        }
        return id?.let { Resume(it, name.orEmpty()) }
    }

    private data class Resume(val chapterId: String, val chapterName: String)

    fun selectGroup(groupPathWord: String) {
        val detail = _uiState.value.detail ?: return
        if (_uiState.value.selectedGroup == groupPathWord) return
        _uiState.update { it.copy(selectedGroup = groupPathWord) }
        val cached = detailCache.peek(detailCache.keyOf(detail.contentType, detail.pathWord))
        val cachedChapters = cached?.chaptersByGroup?.get(groupPathWord)
        if (cachedChapters != null) {
            _uiState.update { it.copy(chapters = cachedChapters, isLoadingChapters = false) }
            return
        }
        loadChapters(detail.contentType, detail.pathWord, groupPathWord)
    }

    private fun loadChapters(type: ContentType, pathWord: String, group: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingChapters = true) }
            runCatching { source.getChapters(type, pathWord, group) }
                .onSuccess { list ->
                    // 目录里每一话都带时间，作品级时间缺失时正好用它兜底
                    val patched = patchUpdatedAt(list)
                    _uiState.update {
                        it.copy(
                            detail = patched ?: it.detail,
                            chapters = list,
                            isLoadingChapters = false,
                        )
                    }
                    // 目录回填缓存：下次进同一部作品切卷也不用等网络
                    val key = detailCache.keyOf(type, pathWord)
                    val cached = detailCache.peek(key)
                    if (cached != null) {
                        detailCache.updateChapters(key, group, list)
                        if (patched != null) detailCache.updateDetail(key, patched)
                    } else {
                        // 正常路径下 refreshDetail 已经建好条目，这里只是兜底
                        val detail = patched ?: _uiState.value.detail
                        if (detail != null) detailCache.put(type, detail, mapOf(group to list))
                    }
                }
                .onFailure { err ->
                    val filled = if (_uiState.value.chapters.isEmpty()) {
                        applyOfflineFallback("网络不可用，已显示已下载章节")
                    } else {
                        false
                    }
                    _uiState.update {
                        it.copy(
                            isLoadingChapters = false,
                            message = if (filled) it.message else err.localizedMessage ?: "加载目录失败",
                        )
                    }
                }
        }
    }

    /**
     * 用当前目录里的话数时间把「最近更新」补上，并写回缓存。
     * 目录在缓存里命中时不会走 loadChapters，这一步负责让日期照样能落地。
     */
    private fun mergeChapterDates() {
        val chapters = _uiState.value.chapters
        if (chapters.isEmpty()) return
        val patched = patchUpdatedAt(chapters) ?: return
        _uiState.update { it.copy(detail = patched) }
        detailCache.updateDetail(detailCache.keyOf(patched.contentType, patched.pathWord), patched)
    }

    /**
     * 把「最近更新」日期并进 detail：能取到就返回改过的副本，取不到返回 null。
     * 回填后写缓存，「作品级时间缺失」这件事才不会每次进详情都重来一遍。
     */
    private fun patchUpdatedAt(chapters: List<ChapterItem>): WorkDetail? {
        val detail = _uiState.value.detail ?: return null
        val picked = LatestUpdate.pick(detail.updatedAt, chapters.map { it.updatedAt })
        return if (picked.isNotBlank() && picked != detail.updatedAt) detail.copy(updatedAt = picked) else null
    }

    fun toggleOrder() {
        _uiState.update { it.copy(reverseOrder = !it.reverseOrder) }
    }

    fun toggleCollect() {
        val detail = _uiState.value.detail ?: return
        viewModelScope.launch {
            val added = libraryRepository.toggleBookshelf(detail)
            _uiState.update {
                it.copy(message = if (added) "已加入本地书架" else "已从书架移除")
            }
        }
    }

    fun toggleDownloadMode() {
        _uiState.update {
            it.copy(
                downloadMode = !it.downloadMode,
                selectedForDownload = emptySet(),
            )
        }
    }

    fun toggleChapterSelection(chapterId: String) {
        _uiState.update { cur ->
            val next = if (chapterId in cur.selectedForDownload) {
                cur.selectedForDownload - chapterId
            } else {
                cur.selectedForDownload + chapterId
            }
            cur.copy(selectedForDownload = next)
        }
    }

    /**
     * 长按拖动批量选择（双向）：[base] 是手势开始前已选中的集合，
     * [range] 是锚点到当前手指位置的区间。往回拖时区间收缩，超出部分自然取消选中。
     */
    fun applyDragSelection(base: Set<String>, range: Set<String>, subtract: Boolean = false) {
        val next = DragSelection.next(base, range, subtract)
        _uiState.update {
            if (it.downloadMode && it.selectedForDownload == next) it
            else it.copy(downloadMode = true, selectedForDownload = next)
        }
    }

    fun selectAllForDownload() {
        _uiState.update { cur ->
            val all = cur.chapters.map { it.id }.toSet()
            val next = if (cur.selectedForDownload.size == all.size) emptySet() else all
            cur.copy(selectedForDownload = next)
        }
    }

    fun startBatchDownload() {
        val detail = _uiState.value.detail ?: return
        val selected = _uiState.value.selectedForDownload
        if (selected.isEmpty()) return
        val targets = _uiState.value.chapters.filter { it.id in selected }
        // 交给进程级作用域：退出详情页也不会把入队打断
        downloadManager.enqueueChaptersAsync(detail, targets)
        _uiState.update {
            it.copy(
                downloadMode = false,
                selectedForDownload = emptySet(),
                message = "已添加 ${targets.size} 个章节到离线下载队列",
            )
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(
    contentType: ContentType,
    pathWord: String,
    onBack: () -> Unit,
    onOpenReader: (ContentType, String, String, String, String) -> Unit,
    onOpenTag: (ContentType, String, String) -> Unit,
    onSearchAuthor: (ContentType, String) -> Unit,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    // 全局横幅：挂在根 Scaffold 上，切页面不打断倒计时
    val snackbarHostState = LocalAppSnackbar.current
    val clipboard = LocalClipboardManager.current
    var showAuthorPicker by remember { mutableStateOf(false) }
    var briefExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(contentType, pathWord) {
        viewModel.load(contentType, pathWord)
    }

    // 「盲点」防误触：按钮 / 章节从「真正画到屏幕上」的那一刻起计时，见文件顶部的常量说明。
    //
    // 旧实现把防误触挂在导航时刻（PureCopyRoot 的 400ms），起点是「点作品那一下」。
    // 但详情要等网络与首帧：实测冷缓存时按钮 1.9s~4.8s 后才出现，等用户看见页面时
    // 那道 400ms 早已过期——「以为没反应又点一下」正好落在刚出现的「续读」上，
    // 于是详情像是被跳过，直接进了阅读页。改成从这里计时，才和用户看到的东西对齐。
    val composedAt = remember(contentType, pathWord) { SystemClock.elapsedRealtime() }
    var contentPlacedAt by remember(contentType, pathWord) { mutableLongStateOf(0L) }

    fun enterReaderArmed(): Boolean {
        val placed = contentPlacedAt
        if (placed == 0L) return false
        val window = if (placed - composedAt >= LATE_CONTENT_MS) LATE_ARM_MS else INSTANT_ARM_MS
        return SystemClock.elapsedRealtime() - placed >= window
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.show(it)
            viewModel.consumeMessage()
        }
    }

    val displayedChapters = remember(state.chapters, state.reverseOrder) {
        if (state.reverseOrder) state.chapters.reversed() else state.chapters
    }

    // 墨水屏：章节不滚动，按「可用区域能放下多少就放多少」整页翻。
    // 页大小由下面的 BoxWithConstraints 实测剩余高度后回填，这里先给个占位值。
    val eink = LocalEinkMode.current
    // 从阅读器返回详情时保留上次翻到的章节页，不再被重置回第 1 页
    var chapterPage by rememberSaveable(displayedChapters) { mutableStateOf(0) }
    var einkPageSize by remember { mutableIntStateOf(12) }
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    // 章节按钮的实测高度：字号/系统字体缩放会让它比估算值高，按实测算行数才不会裁掉最后一行
    var chapterRowPx by remember { mutableFloatStateOf(0f) }
    val einkPageCount = ((displayedChapters.size + einkPageSize - 1) / einkPageSize).coerceAtLeast(1)
    val safeChapterPage = chapterPage.coerceIn(0, einkPageCount - 1)

    Scaffold(
        topBar = {
            TopAppBar(
                colors = if (eink) {
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.White,
                        titleContentColor = Color.Black,
                        navigationIconContentColor = Color.Black,
                        actionIconContentColor = Color.Black,
                    )
                } else {
                    TopAppBarDefaults.topAppBarColors()
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = if (state.downloadMode) {
                            "已选 ${state.selectedForDownload.size} 话（长按拖动可连续选择）"
                        } else {
                            state.detail?.title.orEmpty()
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (state.downloadMode) {
                        PillButton(
                            text = "全选",
                            icon = Icons.Rounded.Checklist,
                            compact = true,
                            onClick = viewModel::selectAllForDownload,
                        )
                        Spacer(Modifier.width(4.dp))
                        IconButton(onClick = viewModel::toggleDownloadMode) {
                            Icon(Icons.Rounded.Close, contentDescription = "取消")
                        }
                    } else if (state.detail != null) {
                        IconButton(onClick = viewModel::toggleDownloadMode) {
                            Icon(Icons.Rounded.Download, contentDescription = "批量离线下载")
                        }
                    }
                },
            )
        },
        bottomBar = {
            // 底栏高度全程固定：墨水屏章节页大小按「底部栏以外的可见区域」计算，
            // 勾选章节时按钮只改变自身可用状态/文字，不再增减底栏高度，从而不会让章节网格重排或被遮挡。
            if (state.detail != null) {
                if (eink) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (state.downloadMode) {
                                PillButton(
                                    text = if (state.selectedForDownload.isEmpty()) "下载所选"
                                    else "下载(${state.selectedForDownload.size})",
                                    icon = Icons.Rounded.Download,
                                    primary = true,
                                    enabled = state.selectedForDownload.isNotEmpty(),
                                    compact = true,
                                    height = 40.dp,
                                    onClick = viewModel::startBatchDownload,
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                com.purecopy.reader.core.ui.EinkPagerBar(
                                    page = safeChapterPage,
                                    pageCount = einkPageCount,
                                    onPageChange = { chapterPage = it },
                                )
                            }
                        }
                    }
                } else if (state.downloadMode) {
                    // 普通版：进入批量选择即固定占位，勾选/取消勾选不改变底栏高度，避免列表在勾选时抖动；
                    // 底栏在 Scaffold 中占位，内容区通过 innerPadding 自动避开，不会被按钮遮挡。
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Button(
                                onClick = viewModel::startBatchDownload,
                                enabled = state.selectedForDownload.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (state.selectedForDownload.isEmpty()) "请选择要下载的章节"
                                    else "下载所选 ${state.selectedForDownload.size} 个章节",
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        when {
            state.isLoading -> LoadingBox(Modifier.padding(innerPadding))
            state.error != null && state.detail == null -> {
                ErrorRetryView(
                    message = state.error!!,
                    onRetry = { viewModel.load(contentType, pathWord, force = true) },
                    modifier = Modifier.padding(innerPadding),
                )
            }
            state.detail != null -> {
                val detail = state.detail!!
                val gridState = rememberLazyGridState()
                val density = LocalDensity.current
                var dragPointer by remember { mutableStateOf<Offset?>(null) }
                var dragAnchorId by remember { mutableStateOf<String?>(null) }
                var dragBase by remember { mutableStateOf<Set<String>>(emptySet()) }
                var dragSubtract by remember { mutableStateOf(false) }
                var lastHitId by remember { mutableStateOf<String?>(null) }
                val context = LocalContext.current
                var budget by remember { mutableStateOf(ScrollBudgetResolver.resolve(context)) }
                val chapterIds = remember(displayedChapters) { displayedChapters.map { it.id } }

                // 区间选择：锚点 -> 当前；往回拖时区间收缩，之前多选的会自动取消
                fun selectRangeTo(hitId: String) {
                    if (hitId == lastHitId) return
                    lastHitId = hitId
                    val anchor = dragAnchorId
                    if (anchor == null) {
                        dragAnchorId = hitId
                        viewModel.applyDragSelection(dragBase, setOf(hitId), dragSubtract)
                        return
                    }
                    val from = chapterIds.indexOf(anchor)
                    val to = chapterIds.indexOf(hitId)
                    if (from < 0 || to < 0) {
                        viewModel.applyDragSelection(dragBase, setOf(hitId), dragSubtract)
                        return
                    }
                    val lo = minOf(from, to)
                    val hi = maxOf(from, to)
                    viewModel.applyDragSelection(dragBase, chapterIds.subList(lo, hi + 1).toSet(), dragSubtract)
                }
                val edgePx = with(LocalDensity.current) { 96.dp.toPx() }
                // 长按后拖动即可连续勾选章节（类似相册多选），到达上下边缘时自动滚动
                LaunchedEffect(dragPointer != null) {
                    var edgeSince = 0L
                    while (dragPointer != null) {
                        val pointer = dragPointer ?: break
                        val viewportHeight = gridState.layoutInfo.viewportSize.height
                        val atTop = pointer.y < edgePx
                        val atBottom = pointer.y > viewportHeight - edgePx
                        if (atTop || atBottom) {
                            // 在边缘停留越久滚得越快，直到上限（快速翻阅长目录用）
                            val now = System.currentTimeMillis()
                            if (edgeSince == 0L) edgeSince = now
                            val heldSeconds = (now - edgeSince) / 1000f
                            val step = DragScrollSpeed.step(heldSeconds, budget.maxFactor)
                            gridState.scrollBy(if (atTop) -step else step)
                            chapterKeyAt(pointer, gridState)?.let { selectRangeTo(it) }
                            delay(budget.frameMillis)
                        } else {
                            edgeSince = 0L
                            delay(budget.frameMillis * 2)
                        }
                    }
                }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                // 一页放多少话：列数按卡片最小宽度算，行数按「屏幕高度 − 头部高度」算，
                // 这样章节按钮正好铺满整块区域，不留下半屏空白
                val headerDp = headerHeightPx / density.density
                // 列数按去掉左右 contentPadding 后的可用宽度算；行数按精确占位
                // header + 32 + rows*(row + gap) 再留 10dp 安全余量，避免底行被裁
                val columns = EinkChapterGrid.columns(maxWidth.value)
                val rowDp = if (chapterRowPx > 0f) chapterRowPx / density.density else 56f
                val rows = EinkChapterGrid.rows(maxHeight.value, headerDp, rowDp)
                val pageSize = (columns * rows).coerceAtLeast(1)
                LaunchedEffect(pageSize, eink) {
                    if (eink && pageSize != einkPageSize) einkPageSize = pageSize
                }
                val pageCount = ((displayedChapters.size + pageSize - 1) / pageSize).coerceAtLeast(1)
                val curPage = chapterPage.coerceIn(0, pageCount - 1)
                val visibleChapters = if (eink) {
                    displayedChapters.drop(curPage * pageSize).take(pageSize)
                } else {
                    displayedChapters
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    userScrollEnabled = !eink,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(displayedChapters) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { position ->
                                    dragPointer = position
                                    dragAnchorId = null
                                    lastHitId = null
                                    // 全部已选中时，从已选中的章节开始拖改为「往回剔除」，
                                    // 否则 base 已包含全部，拖动看起来毫无反应
                                    val hit = chapterKeyAt(position, gridState)
                                    val allSelected = chapterIds.isNotEmpty() &&
                                        chapterIds.all { it in state.selectedForDownload }
                                    dragSubtract = allSelected && hit != null &&
                                        hit in state.selectedForDownload
                                    dragBase = state.selectedForDownload
                                    budget = ScrollBudgetResolver.resolve(context)
                                    hit?.let { selectRangeTo(it) }
                                },
                                onDrag = { change, _ ->
                                    dragPointer = change.position
                                    chapterKeyAt(change.position, gridState)?.let { selectRangeTo(it) }
                                    change.consume()
                                },
                                onDragEnd = {
                                    dragPointer = null
                                    dragAnchorId = null
                                    lastHitId = null
                                    dragSubtract = false
                                },
                                onDragCancel = {
                                    dragPointer = null
                                    dragAnchorId = null
                                    lastHitId = null
                                    dragSubtract = false
                                },
                            )
                        },
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(
                            modifier = Modifier.onGloballyPositioned {
                                // 首次布局完成 = 内容真正出现在屏幕上，防误触从这一刻开始计时
                                if (contentPlacedAt == 0L) contentPlacedAt = SystemClock.elapsedRealtime()
                                // 头部实际高度：章节区要靠它算一页能放几行
                                headerHeightPx = it.size.height.toFloat()
                            },
                        ) {
                            val resumeId = ResumeTarget.resolve(
                                ready = state.resumeReady,
                                resumeChapterId = state.lastReadChapterId,
                                chapters = state.chapters,
                            )
                            Row(modifier = Modifier.fillMaxWidth()) {
                                AsyncImage(
                                    model = detail.cover,
                                    contentDescription = detail.title,
                                    contentScale = ContentScale.Crop,
                                    // 墨水屏：封面转灰度
                                    colorFilter = if (eink) com.purecopy.reader.core.ui.EinkGrayscale else null,
                                    modifier = Modifier
                                        .width(if (eink) 92.dp else 116.dp)
                                        .aspectRatio(0.72f)
                                        .clip(RoundedCornerShape(12.dp)),
                                )
                                Spacer(Modifier.width(if (eink) 10.dp else 14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = detail.title,
                                        // 墨水屏：字号整体放大一档，远看也清楚
                                        style = if (eink) MaterialTheme.typography.titleLarge
                                        else MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = if (eink) 2 else 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.pointerInput(detail.title) {
                                            detectTapGestures(
                                                onLongPress = {
                                                    clipboard.setText(AnnotatedString(detail.title))
                                                    snackbarHostState.show("已复制标题")
                                                },
                                            )
                                        },
                                    )
                                    if (detail.authors.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        // 整块作者区可点：单作者直接搜，多作者弹选择框
                                        Text(
                                            text = "作者：${detail.authors.joinToString(" / ") { it.name }}",
                                            style = if (eink) MaterialTheme.typography.bodyMedium
                                            else MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.clickable {
                                                if (detail.authors.size == 1) {
                                                    onSearchAuthor(detail.contentType, detail.authors.first().name)
                                                } else {
                                                    showAuthorPicker = true
                                                }
                                            },
                                        )
                                    }
                                    // 作品类型只有「漫画 / 轻小说」两种，跟连载状态并到同一行
                                    val typeLabel = if (detail.contentType == ContentType.MANGA) "漫画" else "轻小说"
                                    val meta = listOf(typeLabel, detail.statusDisplay, detail.regionDisplay)
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · ")
                                    if (meta.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = meta,
                                            style = if (eink) MaterialTheme.typography.bodyMedium
                                            else MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    // 接口偶尔不给作品级 updatedAt，退回章节里最新的一条，
                                    // 否则这一行会时有时无（用户反馈的「最近更新日期偶尔失效」）
                                    val updatedLabel = LatestUpdate.label(detail.updatedAt, state.chapters)
                                    if (updatedLabel.isNotBlank()) {
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            text = "最近更新：$updatedLabel",
                                            style = if (eink) MaterialTheme.typography.bodySmall
                                            else MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    // 墨水屏屏幕紧凑：操作按钮直接并进封面右侧信息列，不再向下多占一整行
                                    if (eink) {
                                        Spacer(Modifier.height(6.dp))
                                        DetailActionButtons(
                                            eink = true,
                                            isCollected = state.isCollected,
                                            onToggleCollect = viewModel::toggleCollect,
                                            resumeId = resumeId,
                                            resumeReady = state.resumeReady,
                                            lastReadChapterName = state.lastReadChapterName,
                                            onResume = {
                                                if (enterReaderArmed() && resumeId != null) {
                                                    onOpenReader(detail.contentType, detail.pathWord, resumeId, detail.title, detail.cover)
                                                }
                                            },
                                        )
                                    }
                                }
                            }

                            if (!eink) {
                                Spacer(Modifier.height(14.dp))
                                DetailActionButtons(
                                    eink = false,
                                    isCollected = state.isCollected,
                                    onToggleCollect = viewModel::toggleCollect,
                                    resumeId = resumeId,
                                    resumeReady = state.resumeReady,
                                    lastReadChapterName = state.lastReadChapterName,
                                    onResume = {
                                        if (enterReaderArmed() && resumeId != null) {
                                            onOpenReader(detail.contentType, detail.pathWord, resumeId, detail.title, detail.cover)
                                        }
                                    },
                                )
                            }

                            if (detail.brief.isNotBlank()) {
                                Spacer(Modifier.height(if (eink) 8.dp else 12.dp))
                                Row(verticalAlignment = Alignment.Top) {
                                    // 简介放进 SelectionContainer：长按可拖选片段复制
                                    SelectionContainer(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = detail.brief,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = if (briefExpanded) Int.MAX_VALUE else if (eink) 2 else 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(detail.brief))
                                            snackbarHostState.show("已复制简介")
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.ContentCopy,
                                            contentDescription = "复制简介",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = if (briefExpanded) "收起简介" else "展开全部简介",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clickable { briefExpanded = !briefExpanded }
                                        .padding(top = 2.dp),
                                )
                            }

                            if (detail.themes.isNotEmpty()) {
                                Spacer(Modifier.height(if (eink) 8.dp else 10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(if (eink) 4.dp else 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    // Issue #9: tapping a tag jumps straight into a
                                    // tag-filtered result list for the same content type.
                                    val shownTags = if (eink) detail.themes.take(18) else detail.themes.take(14)
                                    shownTags.forEach { tag ->
                                        val tagClick = {
                                            if (tag.pathWord.isNotBlank()) {
                                                onOpenTag(detail.contentType, tag.pathWord, tag.name)
                                            }
                                        }
                                        if (eink) {
                                            // 墨水屏紧凑标签：小内边距 + 单行，节省纵向空间给章节网格
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.surface,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                modifier = Modifier.clickable(onClick = tagClick),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Tag,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(12.dp),
                                                    )
                                                    Spacer(Modifier.width(3.dp))
                                                    Text(
                                                        text = tag.name,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        } else {
                                            AssistChip(
                                                onClick = tagClick,
                                                label = { Text(tag.name) },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Tag,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                }
                                if (!eink) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "点击标签可按该标签搜索同类作品",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            Spacer(Modifier.height(if (eink) 8.dp else 12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = if (detail.contentType == ContentType.MANGA) {
                                        "章节目录（${state.chapters.size}）"
                                    } else {
                                        "分卷目录（${state.chapters.size}）"
                                    },
                                    style = if (eink) MaterialTheme.typography.titleMedium
                                    else MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                TextButton(onClick = viewModel::toggleOrder) {
                                    Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (state.reverseOrder) "倒序" else "正序")
                                }
                            }

                            if (detail.groups.size > 1) {
                                if (eink) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        detail.groups.forEach { g ->
                                            PillFilterChip(
                                                selected = state.selectedGroup == g.pathWord,
                                                onClick = { viewModel.selectGroup(g.pathWord) },
                                                label = g.name,
                                            )
                                        }
                                    }
                                } else {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(detail.groups, key = { it.pathWord }) { g ->
                                            PillFilterChip(
                                                selected = state.selectedGroup == g.pathWord,
                                                onClick = { viewModel.selectGroup(g.pathWord) },
                                                label = g.name,
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(if (eink) 4.dp else 6.dp))
                        }
                    }

                    if (state.isLoadingChapters) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                                LoadingBox()
                            }
                        }
                    } else {
                        items(visibleChapters, key = { it.id }) { chapter ->
                            // 每个卡片只订阅自己的那几个布尔值，拖动批量选择时
                            // 不会因为整份 uiState 变化而让所有可见项一起重组
                            val isSelected by remember(chapter.id) {
                                derivedStateOf { chapter.id in state.selectedForDownload }
                            }
                            val isDownloaded by remember(chapter.id) {
                                derivedStateOf { chapter.id in state.downloadedIds }
                            }
                            val isLastRead by remember(chapter.id) {
                                derivedStateOf { chapter.id == state.lastReadChapterId }
                            }
                            OutlinedCard(
                                modifier = Modifier.onGloballyPositioned {
                                    if (chapterRowPx == 0f && it.size.height > 0) {
                                        chapterRowPx = it.size.height.toFloat()
                                    }
                                },
                                onClick = {
                                    if (state.downloadMode) {
                                        viewModel.toggleChapterSelection(chapter.id)
                                    } else if (enterReaderArmed()) {
                                        // 同上：盲点落在章节上也等于「跳过详情直接进阅读」，一并挡住
                                        onOpenReader(detail.contentType, detail.pathWord, chapter.id, detail.title, detail.cover)
                                    }
                                },
                                border = when {
                                    isSelected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                                    isLastRead -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary)
                                    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = chapter.name,
                                        style = if (eink) MaterialTheme.typography.bodyMedium
                                        else MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                        color = if (isLastRead) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = if (isLastRead) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                    if (isDownloaded) {
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "已离线",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
        if (showAuthorPicker) {
        val detail = state.detail
        AlertDialog(
            onDismissRequest = { showAuthorPicker = false },
            title = { Text("选择要搜索的作者") },
            text = {
                Column {
                    detail?.authors?.forEach { author ->
                        Text(
                            text = author.name,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showAuthorPicker = false
                                    onSearchAuthor(detail.contentType, author.name)
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAuthorPicker = false }) { Text("取消") }
            },
        )
        }
    }
}


@Composable
private fun DetailActionButtons(
    eink: Boolean,
    isCollected: Boolean,
    onToggleCollect: () -> Unit,
    resumeId: String?,
    resumeReady: Boolean,
    lastReadChapterName: String?,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (eink) 8.dp else 10.dp),
    ) {
        FilledTonalButton(
            onClick = onToggleCollect,
            contentPadding = if (eink) PaddingValues(horizontal = 8.dp, vertical = 4.dp) else ButtonDefaults.ContentPadding,
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = if (isCollected) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                contentDescription = null,
                modifier = Modifier.size(if (eink) 16.dp else 18.dp),
            )
            Spacer(Modifier.width(if (eink) 4.dp else 6.dp))
            Text(if (isCollected) "已在书架" else "加入书架", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Button(
            onClick = onResume,
            enabled = resumeId != null,
            contentPadding = if (eink) PaddingValues(horizontal = 8.dp, vertical = 4.dp) else ButtonDefaults.ContentPadding,
            modifier = Modifier.weight(1.3f),
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(if (eink) 16.dp else 18.dp))
            Spacer(Modifier.width(4.dp))
            Text(
                text = when {
                    // 进度还没从本地库读回来：按钮先禁用，避免误点成「从头开始」
                    !resumeReady -> "读取进度…"
                    lastReadChapterName != null -> "续读 $lastReadChapterName"
                    else -> "开始阅读"
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 找出坐标落在哪个章节卡片上；返回 key（即章节 id），空白处/表头返回 null。 */
private fun chapterKeyAt(offset: Offset, state: LazyGridState): String? =
    state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
        offset.y >= item.offset.y && offset.y <= item.offset.y + item.size.height &&
            offset.x >= item.offset.x && offset.x <= item.offset.x + item.size.width
    }?.key as? String
