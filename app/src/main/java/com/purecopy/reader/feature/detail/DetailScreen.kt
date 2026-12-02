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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapVert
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.ui.components.ErrorRetryView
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailUiState())
    val uiState: StateFlow<DetailUiState> = _uiState.asStateFlow()

    private var initializedKey: String = ""

    fun load(type: ContentType, pathWord: String, force: Boolean = false) {
        val key = "${type.name}:$pathWord"
        if (!force && initializedKey == key && _uiState.value.detail != null) return
        initializedKey = key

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
            _uiState.update { it.copy(isLoading = true, error = null) }
            val history = libraryRepository.getHistoryItem(type, pathWord)
            val shelf = libraryRepository.getBookshelfItem(type, pathWord)
            val lastId = shelf?.lastReadChapterId?.ifBlank { null } ?: history?.chapterId
            val lastName = shelf?.lastReadChapterName?.ifBlank { null } ?: history?.chapterName

            runCatching { source.getWorkDetail(type, pathWord) }
                .onSuccess { detail ->
                    val firstGroup = detail.groups.firstOrNull()?.pathWord ?: "default"
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            detail = detail,
                            selectedGroup = firstGroup,
                            lastReadChapterId = lastId,
                            lastReadChapterName = lastName,
                        )
                    }
                    loadChapters(detail.contentType, detail.pathWord, firstGroup)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = err.localizedMessage ?: "加载作品详情失败",
                        )
                    }
                }
        }
    }

    fun selectGroup(groupPathWord: String) {
        val detail = _uiState.value.detail ?: return
        if (_uiState.value.selectedGroup == groupPathWord) return
        _uiState.update { it.copy(selectedGroup = groupPathWord) }
        loadChapters(detail.contentType, detail.pathWord, groupPathWord)
    }

    private fun loadChapters(type: ContentType, pathWord: String, group: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingChapters = true) }
            runCatching { source.getChapters(type, pathWord, group) }
                .onSuccess { list ->
                    _uiState.update { it.copy(chapters = list, isLoadingChapters = false) }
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
        viewModelScope.launch {
            downloadManager.enqueueChapters(detail, targets)
            _uiState.update {
                it.copy(
                    downloadMode = false,
                    selectedForDownload = emptySet(),
                    message = "已添加 ${targets.size} 个章节到离线下载队列",
                )
            }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailScreen(
    contentType: ContentType,
    pathWord: String,
    onBack: () -> Unit,
    onOpenReader: (ContentType, String, String, String, String) -> Unit,
    viewModel: DetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var briefExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(contentType, pathWord) {
        viewModel.load(contentType, pathWord)
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    val displayedChapters = remember(state.chapters, state.reverseOrder) {
        if (state.reverseOrder) state.chapters.reversed() else state.chapters
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        text = if (state.downloadMode) "已选 ${state.selectedForDownload.size} 话" else state.detail?.title.orEmpty(),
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
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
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
                                    )
                                    if (detail.authors.isNotEmpty()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = "作者：${detail.authors.joinToString(" / ") { it.name }}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    val meta = listOf(detail.statusDisplay, detail.regionDisplay)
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
                                    if (detail.updatedAt.isNotBlank()) {
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = "更新：${detail.updatedAt.take(10)}",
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
                                Text(
                                    text = detail.brief,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = if (briefExpanded) Int.MAX_VALUE else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { briefExpanded = !briefExpanded },
                                )
                            }

                            if (detail.themes.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    detail.themes.take(10).forEach { tag ->
                                        AssistChip(onClick = {}, label = { Text(tag.name) })
                                    }
                                }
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
                            val isSelected = chapter.id in state.selectedForDownload
                            val isDownloaded = chapter.id in state.downloadedIds
                            val isLastRead = chapter.id == state.lastReadChapterId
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
    }
}
