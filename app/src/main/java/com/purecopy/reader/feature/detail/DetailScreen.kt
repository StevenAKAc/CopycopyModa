package com.purecopy.reader.feature.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.components.LoadingBox
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.source.ContentSource
import com.purecopy.reader.feature.download.DownloadManager
import dagger.hilt.android.lifecycle.HiltViewModel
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
import com.purecopy.reader.core.time.FriendlyTime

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
    val downloadMode: Boolean = false,
    val selectedForDownload: Set<String> = emptySet(),
    val downloadedIds: Set<String> = emptySet(),
    val error: String? = null,
    val message: String? = null,
)

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val source: ContentSource,
    private val libraryRepository: LibraryRepository,
    private val downloadManager: DownloadManager,
    private val detailCache: DetailCache,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private var initializedKey: String = ""

    fun load(type: ContentType, pathWord: String, force: Boolean = false) {
        val key = detailCache.keyOf(type, pathWord)
        if (!force && initializedKey == key && _uiState.value.detail != null) return
        initializedKey = key

        // 缓存命中：先用上次的内容把画面铺满，网络核对放到后台做
        val cached = detailCache.peek(key)
        if (cached != null) {
            val cachedGroup = cached.detail.groups.firstOrNull()?.pathWord ?: "default"
            val cachedChapters = cached.chaptersByGroup[cachedGroup].orEmpty()
            _uiState.update {
                it.copy(
                    isLoading = false,
                    detail = cached.detail,
                    selectedGroup = cachedGroup,
                    chapters = cachedChapters,
                    isLoadingChapters = cachedChapters.isEmpty(),
                    lastReadChapterId = cached.lastReadChapterId,
                    error = null,
                )
            }
        }

        viewModelScope.launch {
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

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = cached == null, error = null) }
            val history = libraryRepository.getHistoryItem(type, pathWord)
            val shelf = libraryRepository.getBookshelfItem(type, pathWord)
            val lastId = shelf?.lastReadChapterId?.ifBlank { null } ?: history?.chapterId
            val lastName = shelf?.lastReadChapterName?.ifBlank { null } ?: history?.chapterName

            runCatching { source.getWorkDetail(type, pathWord) }
                .onSuccess { detail ->
                    val firstGroup = detail.groups.firstOrNull()?.pathWord ?: "default"
                    // 静默核对：远端没有变化就沿用缓存目录，避免每次进详情都多打一次目录请求
                    // 网络偶发只回精简详情：用缓存里的已知字段补齐后再展示/落缓存
                    val resolvedDetail = detailCache.enrich(key, detail)
                    val changed = cached == null ||
                        cached.detail.lastChapterId != detail.lastChapterId ||
                        cached.detail.updatedAt != detail.updatedAt
                    // 缓存里记录的分卷可能已被远端删掉，落到不存在的分卷会直接报错
                    val keepGroup = _uiState.value.selectedGroup
                        .takeIf { g -> detail.groups.any { it.pathWord == g } }
                        ?: firstGroup
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            detail = resolvedDetail,
                            selectedGroup = keepGroup,
                            lastReadChapterId = lastId ?: cached?.lastReadChapterId,
                            lastReadChapterName = lastName,
                        )
                    }
                    if (changed || _uiState.value.chapters.isEmpty()) {
                        loadChapters(detail.contentType, detail.pathWord, keepGroup)
                    } else {
                        detailCache.updateDetail(key, resolvedDetail)
                    }
                }
                .onFailure { err ->
                    // 有缓存时失败不打断阅读：保留缓存画面，只在顶部提示
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = if (cached == null) err.localizedMessage ?: "加载作品详情失败" else null,
                            message = if (cached == null) it.message else "网络不可用，正在显示缓存内容",
                        )
                    }
                }
        }
    }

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
                    _uiState.update { it.copy(chapters = list, isLoadingChapters = false) }
                    // 目录回填缓存：下次进同一部作品切卷也不用等网络
                    val detail = _uiState.value.detail ?: return@onSuccess
                    val key = detailCache.keyOf(type, pathWord)
                    val cached = detailCache.peek(key)
                    if (cached != null) {
                        detailCache.updateChapters(key, group, list)
                    } else {
                        detailCache.put(type, detail, mapOf(group to list))
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingChapters = false,
                            message = err.localizedMessage ?: "加载目录失败",
                        )
                    }
                }
        }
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

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.show(it)
            viewModel.consumeMessage()
        }
    }

    val displayedChapters = remember(state.chapters, state.reverseOrder) {
        if (state.reverseOrder) state.chapters.reversed() else state.chapters
    }

    Scaffold(
        topBar = {
            TopAppBar(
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
                        TextButton(onClick = viewModel::selectAllForDownload) {
                            Text("全选")
                        }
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
            if (state.downloadMode && state.selectedForDownload.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    Button(
                        onClick = viewModel::startBatchDownload,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("下载所选 ${state.selectedForDownload.size} 个章节")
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
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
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
                        Column {
                            Row(modifier = Modifier.fillMaxWidth()) {
                                AsyncImage(
                                    model = detail.cover,
                                    contentDescription = detail.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .width(116.dp)
                                        .aspectRatio(0.72f)
                                        .clip(RoundedCornerShape(12.dp)),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = detail.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 3,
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
                                            style = MaterialTheme.typography.bodySmall,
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
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    // 接口偶尔不给作品级 updatedAt，退回章节里最新的一条，
                                    // 否则这一行会时有时无（用户反馈的「最近更新日期偶尔失效」）
                                    val updatedLabel = detail.updatedAt
                                        .ifBlank { state.chapters.maxOfOrNull { it.updatedAt }.orEmpty() }
                                        .let { FriendlyTime.updatedLabel(it) }
                                    if (updatedLabel.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "最近更新：$updatedLabel",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                FilledTonalButton(
                                    onClick = viewModel::toggleCollect,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = if (state.isCollected) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (state.isCollected) "已在书架" else "加入书架")
                                }

                                val resumeId = state.lastReadChapterId ?: state.chapters.firstOrNull()?.id
                                Button(
                                    onClick = {
                                        if (resumeId != null) {
                                            onOpenReader(detail.contentType, detail.pathWord, resumeId, detail.title, detail.cover)
                                        }
                                    },
                                    enabled = resumeId != null,
                                    modifier = Modifier.weight(1.3f),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = if (state.lastReadChapterName != null) "续读 ${state.lastReadChapterName}" else "开始阅读",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            if (detail.brief.isNotBlank()) {
                                Spacer(Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.Top) {
                                    // 简介放进 SelectionContainer：长按可拖选片段复制
                                    SelectionContainer(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = detail.brief,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = if (briefExpanded) Int.MAX_VALUE else 3,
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
                                Spacer(Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    // Issue #9: tapping a tag jumps straight into a
                                    // tag-filtered result list for the same content type.
                                    detail.themes.take(14).forEach { tag ->
                                        AssistChip(
                                            onClick = {
                                                if (tag.pathWord.isNotBlank()) {
                                                    onOpenTag(detail.contentType, tag.pathWord, tag.name)
                                                }
                                            },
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
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "点击标签可按该标签搜索同类作品",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            Spacer(Modifier.height(12.dp))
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
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                TextButton(onClick = viewModel::toggleOrder) {
                                    Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(if (state.reverseOrder) "倒序" else "正序")
                                }
                            }

                            if (detail.groups.size > 1) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(detail.groups, key = { it.pathWord }) { g ->
                                        FilterChip(
                                            selected = state.selectedGroup == g.pathWord,
                                            onClick = { viewModel.selectGroup(g.pathWord) },
                                            label = { Text(g.name) },
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                    }

                    if (state.isLoadingChapters) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                                LoadingBox()
                            }
                        }
                    } else {
                        items(displayedChapters, key = { it.id }) { chapter ->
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
                                onClick = {
                                    if (state.downloadMode) {
                                        viewModel.toggleChapterSelection(chapter.id)
                                    } else {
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
                                        style = MaterialTheme.typography.bodySmall,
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

/** 找出坐标落在哪个章节卡片上；返回 key（即章节 id），空白处/表头返回 null。 */
private fun chapterKeyAt(offset: Offset, state: LazyGridState): String? =
    state.layoutInfo.visibleItemsInfo.firstOrNull { item ->
        offset.y >= item.offset.y && offset.y <= item.offset.y + item.size.height &&
            offset.x >= item.offset.x && offset.x <= item.offset.x + item.size.width
    }?.key as? String
