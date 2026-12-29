package com.purecopy.reader.feature.bookshelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.database.BookshelfEntity
import com.purecopy.reader.core.database.BookshelfFolderEntity
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.ui.components.ContentTypeSegmentedBar
import com.purecopy.reader.core.ui.components.PillButton
import com.purecopy.reader.core.ui.components.PillFilterChip
import com.purecopy.reader.core.ui.components.SelectionBar
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.WorkGridCard
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward

/** Sort options of issue #7; [TIME] (reading history order) is the default. */
enum class BookshelfSort(val label: String, val naturalAscending: Boolean = false) {
    TIME("最近阅读"),
    ADDED("最近添加"),
    UPDATED("最近更新"),
    TITLE("书名", naturalAscending = true),
}

data class BookshelfFilter(
    val query: String = "",
    val sort: BookshelfSort = BookshelfSort.TIME,
    /** true = 正序（时间由旧到新 / 书名 A→Z），false = 逆序 */
    val ascending: Boolean = BookshelfSort.TIME.naturalAscending,
    val onlyUpdate: Boolean = false,
    /** null = all books, "" = shelf root (unfiled), otherwise a folder id. */
    val folderId: String? = null,
)

data class BookshelfUiState(
    val contentType: ContentType = ContentType.MANGA,
    val isCheckingUpdates: Boolean = false,
    val isSyncingRemote: Boolean = false,
    val message: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BookshelfViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val prefs: AppPreferencesRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(BookshelfUiState())
    val uiState: StateFlow<BookshelfUiState> = _uiState.asStateFlow()

    private val selectedType = MutableStateFlow(ContentType.MANGA)
    private val filter = MutableStateFlow(BookshelfFilter())

    val filterState: StateFlow<BookshelfFilter> = filter.asStateFlow()

    private val allItems: StateFlow<List<BookshelfEntity>> = selectedType
        .flatMapLatest { type -> libraryRepository.observeBookshelf(type) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val folders: StateFlow<List<BookshelfFolderEntity>> = selectedType
        .flatMapLatest { type -> libraryRepository.observeFolders(type) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 展示口径的繁简：书架里的标题/作者/章节名是入库时转换过的旧文本，
     * 旧词库或旧开关留下的繁体/错字不会自动更新；这里按当前开关与最新词库重新转换一次，
     * 与首页/详情等实时转换的页面保持一致（搜索、排序、卡片显示都用转换后的文本）。
     */
    private val convertT2S: StateFlow<Boolean> = prefs.settings
        .map { it.convertTraditionalToSimplified }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    /** Search + filter + sort are applied here, so a network refresh can never reorder. */
    val items: StateFlow<List<BookshelfEntity>> = combine(allItems, filter, convertT2S) { list, f, t2s ->
        applyFilter(list.map { it.displayText(t2s) }, f)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val isLoggedIn: StateFlow<Boolean> = prefs.settings
        .flatMapLatest { MutableStateFlow(it.isLoggedIn) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    init {
        viewModelScope.launch {
            val saved = prefs.current()
            val sort = BookshelfSort.entries.firstOrNull { it.name == saved.bookshelfSort } ?: BookshelfSort.TIME
            filter.update {
                it.copy(sort = sort, onlyUpdate = saved.bookshelfOnlyUpdate, ascending = saved.bookshelfSortAsc)
            }
        }
    }

    private fun applyFilter(list: List<BookshelfEntity>, f: BookshelfFilter): List<BookshelfEntity> {
        val keyword = f.query.trim()
        val filtered = list.filter { item ->
            val folderOk = when (f.folderId) {
                null -> true
                "" -> item.folderId.isBlank()
                else -> item.folderId == f.folderId
            }
            val updateOk = !f.onlyUpdate || item.hasUpdate
            val queryOk = keyword.isBlank() ||
                item.title.contains(keyword, ignoreCase = true) ||
                item.authors.contains(keyword, ignoreCase = true)
            folderOk && updateOk && queryOk
        }
        return BookshelfOrdering.sort(filtered, f.sort, f.ascending)
    }

    fun selectType(type: ContentType) {
        selectedType.value = type
        filter.update { it.copy(folderId = null) }
        _uiState.update { it.copy(contentType = type) }
    }

    fun updateQuery(q: String) = filter.update { it.copy(query = q) }

    fun setSort(sort: BookshelfSort) {
        // 切换排序规则时回到它的自然方向（书名默认正序，时间类默认逆序）
        filter.update { it.copy(sort = sort, ascending = sort.naturalAscending) }
        persistOrdering()
    }

    fun toggleAscending() {
        filter.update { it.copy(ascending = !it.ascending) }
        persistOrdering()
    }

    fun setAscending(ascending: Boolean) {
        if (filter.value.ascending == ascending) return
        filter.update { it.copy(ascending = ascending) }
        persistOrdering()
    }

    fun setOnlyUpdate(only: Boolean) {
        filter.update { it.copy(onlyUpdate = only) }
        persistOrdering()
    }

    private fun persistOrdering() {
        val f = filter.value
        viewModelScope.launch { prefs.updateBookshelfSort(f.sort.name, f.onlyUpdate, f.ascending) }
    }

    fun selectFolder(folderId: String?) = filter.update { it.copy(folderId = folderId) }

    fun createFolder(name: String, moveItems: List<BookshelfEntity> = emptyList()) {
        viewModelScope.launch {
            runCatching { libraryRepository.createFolder(_uiState.value.contentType, name) }
                .onSuccess { folder ->
                    if (moveItems.isNotEmpty()) libraryRepository.moveManyToFolder(moveItems, folder.id)
                    _uiState.update {
                        it.copy(
                            message = when {
                                moveItems.isEmpty() -> "已创建文件夹「${folder.name}」"
                                moveItems.size == 1 -> "已创建「${folder.name}」并移入"
                                else -> "已创建「${folder.name}」并移入 ${moveItems.size} 部作品"
                            },
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { cur ->
                        cur.copy(message = err.localizedMessage ?: "创建文件夹失败")
                    }
                }
        }
    }

    fun renameFolder(folder: BookshelfFolderEntity, name: String) {
        viewModelScope.launch {
            runCatching { libraryRepository.renameFolder(folder, name) }
                .onSuccess { _uiState.update { it.copy(message = "已重命名为「${name.trim()}」") } }
                .onFailure { err ->
                    _uiState.update { it.copy(message = err.localizedMessage ?: "重命名失败") }
                }
        }
    }

    fun deleteFolder(folder: BookshelfFolderEntity) {
        viewModelScope.launch {
            runCatching { libraryRepository.deleteFolder(folder) }
                .onSuccess {
                    if (filter.value.folderId == folder.id) filter.update { it.copy(folderId = null) }
                    _uiState.update { it.copy(message = "已删除文件夹，书籍已移回书架") }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(message = err.localizedMessage ?: "删除文件夹失败") }
                }
        }
    }

    /** 手动调整文件夹顺序：delta = -1 左移 / +1 右移。 */
    fun moveFolder(folder: BookshelfFolderEntity, delta: Int) {
        viewModelScope.launch {
            runCatching { libraryRepository.moveFolder(folder, delta) }
                .onFailure { err ->
                    _uiState.update { it.copy(message = err.localizedMessage ?: "调整顺序失败") }
                }
        }
    }

    fun moveToFolder(item: BookshelfEntity, folderId: String) {
        viewModelScope.launch {
            libraryRepository.moveToFolder(item, folderId)
            val name = folders.value.firstOrNull { it.id == folderId }?.name
            _uiState.update {
                it.copy(message = if (folderId.isBlank()) "已移出文件夹" else "已移入「${name ?: "文件夹"}」")
            }
        }
    }

    fun batchMoveToFolder(items: List<BookshelfEntity>, folderId: String) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            runCatching { libraryRepository.moveManyToFolder(items, folderId) }
                .onSuccess {
                    val name = folders.value.firstOrNull { it.id == folderId }?.name
                    _uiState.update {
                        it.copy(
                            message = when {
                                folderId.isBlank() -> "已将 ${items.size} 部作品移回书架根目录"
                                else -> "已将 ${items.size} 部作品移入「${name ?: "文件夹"}」"
                            },
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(message = err.localizedMessage ?: "批量移动失败") }
                }
        }
    }

    fun batchRemoveFromBookshelf(items: List<BookshelfEntity>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            runCatching { libraryRepository.removeManyFromBookshelf(items) }
                .onSuccess {
                    _uiState.update {
                        it.copy(message = "已将 ${items.size} 部作品移出书架")
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(message = err.localizedMessage ?: "批量移出书架失败") }
                }
        }
    }

    fun checkUpdates() {
        if (_uiState.value.isCheckingUpdates) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingUpdates = true, message = null) }
            val summary = libraryRepository.checkBookshelfUpdates(_uiState.value.contentType)
            _uiState.update {
                it.copy(
                    isCheckingUpdates = false,
                    message = "已检查 ${summary.checkedCount} 部作品，发现 ${summary.updatedCount} 部有更新" +
                        if (summary.failedCount > 0) "（${summary.failedCount} 部检查失败）" else "",
                )
            }
        }
    }

    fun syncRemoteCollections() {
        if (_uiState.value.isSyncingRemote) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingRemote = true, message = null) }
            runCatching { libraryRepository.syncRemoteCollections() }
                .onSuccess { count ->
                    _uiState.update {
                        it.copy(
                            isSyncingRemote = false,
                            message = if (count > 0) "已从拷贝账号导入 $count 部收藏" else "云端收藏已全部在本地书架中",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isSyncingRemote = false, message = err.localizedMessage ?: "同步官方收藏失败")
                    }
                }
        }
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BookshelfScreen(
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: BookshelfViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val shelfItems by viewModel.items.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val filter by viewModel.filterState.collectAsState()
    val isLoggedIn by viewModel.isLoggedIn.collectAsState()
    val einkMode = com.purecopy.reader.core.ui.LocalEinkMode.current
    // 墨水屏分页：筛选/类型变化时回到第一页
    var einkPage by rememberSaveable(filter, state.contentType) { mutableStateOf(0) }

    // 全局横幅（根 Scaffold 持有），切页面不中断倒计时
    val snackbarHostState = LocalAppSnackbar.current
    var showSearch by remember { mutableStateOf(false) }
    var showOverflow by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var folderDialog by remember { mutableStateOf<FolderDialogTarget?>(null) }
    var moveTarget by remember { mutableStateOf<BookshelfEntity?>(null) }

    // 批量操作：多选书架里的作品，统一移动文件夹或移出书架
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    var showBatchMoveSheet by remember { mutableStateOf(false) }
    var showBatchRemoveConfirm by remember { mutableStateOf(false) }
    fun shelfKey(item: BookshelfEntity): String = "${item.sourceId}|${item.contentType}|${item.pathWord}"
    fun toggleSelected(item: BookshelfEntity) {
        val key = shelfKey(item)
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }
    fun exitSelection() {
        selectionMode = false
        selectedKeys = emptySet()
        showBatchMoveSheet = false
        showBatchRemoveConfirm = false
    }
    val selectedItems = shelfItems.filter { shelfKey(it) in selectedKeys }
    LaunchedEffect(state.contentType) { exitSelection() }
    LaunchedEffect(shelfItems) {
        val visible = shelfItems.map { shelfKey(it) }.toSet()
        if (selectedKeys.any { it !in visible }) selectedKeys = selectedKeys.intersect(visible)
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.show(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = if (einkMode) {
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.White,
                        titleContentColor = Color.Black,
                        navigationIconContentColor = Color.Black,
                        actionIconContentColor = Color.Black,
                    )
                } else {
                    TopAppBarDefaults.topAppBarColors()
                },
                title = {
                    ContentTypeSegmentedBar(
                        selected = state.contentType,
                        onSelect = viewModel::selectType,
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (selectionMode) exitSelection() else selectionMode = true
                        },
                        enabled = shelfItems.isNotEmpty(),
                    ) {
                        Icon(
                            imageVector = if (selectionMode) Icons.Rounded.Close else Icons.Rounded.Checklist,
                            contentDescription = if (selectionMode) "退出批量选择" else "批量选择",
                        )
                    }
                    IconButton(onClick = {
                        showSearch = !showSearch
                        if (!showSearch) viewModel.updateQuery("")
                    }) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索书架")
                    }
                    IconButton(onClick = viewModel::toggleAscending) {
                        Icon(
                            imageVector = if (filter.ascending) {
                                Icons.Rounded.ArrowUpward
                            } else {
                                Icons.Rounded.ArrowDownward
                            },
                            contentDescription = if (filter.ascending) "正序，点击切换为逆序" else "逆序，点击切换为正序",
                        )
                    }
                    IconButton(onClick = { showSortSheet = true }) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = "排序与筛选")
                    }
                    IconButton(onClick = { showOverflow = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "更多")
                    }
                    DropdownMenu(expanded = showOverflow, onDismissRequest = { showOverflow = false }) {
                        DropdownMenuItem(
                            text = { Text(if (state.isCheckingUpdates) "正在检查更新…" else "检查更新") },
                            enabled = !state.isCheckingUpdates,
                            leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                            onClick = {
                                showOverflow = false
                                viewModel.checkUpdates()
                            },
                        )
                        if (isLoggedIn) {
                            DropdownMenuItem(
                                text = { Text("导入拷贝账号收藏") },
                                enabled = !state.isSyncingRemote,
                                leadingIcon = { Icon(Icons.Rounded.CloudDownload, contentDescription = null) },
                                onClick = {
                                    showOverflow = false
                                    viewModel.syncRemoteCollections()
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selectionMode) {
                val allKeys = shelfItems.map { shelfKey(it) }.toSet()
                val allSelected = allKeys.isNotEmpty() && selectedKeys.size >= allKeys.size
                val toggleAll = {
                    selectedKeys = if (allSelected) emptySet() else allKeys
                }
                SelectionBar(
                    title = "已选 ${selectedKeys.size} 部作品",
                    subtitle = if (selectedKeys.isEmpty()) {
                        "点选作品后可批量操作（共 ${shelfItems.size} 部）"
                    } else {
                        "共 ${shelfItems.size} 部，可继续点选或翻页"
                    },
                    headerActions = {
                        PillButton(
                            text = if (allSelected) "全不选" else "全选",
                            icon = Icons.Rounded.Checklist,
                            compact = true,
                            onClick = toggleAll,
                        )
                        Spacer(Modifier.width(6.dp))
                        PillButton(
                            text = "完成",
                            icon = Icons.Rounded.Check,
                            compact = true,
                            onClick = { exitSelection() },
                        )
                    },
                    actions = {
                        PillButton(
                            text = "移动到文件夹",
                            icon = Icons.Rounded.Folder,
                            primary = true,
                            enabled = selectedItems.isNotEmpty(),
                            onClick = { showBatchMoveSheet = true },
                            modifier = Modifier.weight(1f),
                        )
                        PillButton(
                            text = "取消收藏",
                            icon = Icons.Rounded.Close,
                            enabled = selectedItems.isNotEmpty(),
                            danger = true,
                            onClick = { showBatchRemoveConfirm = true },
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (showSearch) {
                OutlinedTextField(
                    value = filter.query,
                    onValueChange = viewModel::updateQuery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    singleLine = true,
                    placeholder = { Text("在书架中搜索书名或作者") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filter.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateQuery("") }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清空")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {}),
                )
            }

            FolderBar(
                folders = folders,
                selectedFolderId = filter.folderId,
                totalCount = shelfItems.size,
                eink = einkMode,
                onSelect = viewModel::selectFolder,
                onCreate = { folderDialog = FolderDialogTarget.Create() },
                onManage = { folderDialog = FolderDialogTarget.Manage(it) },
            )

            HorizontalSummary(filter.sort, filter.onlyUpdate)

            PullToRefreshBox(
                isRefreshing = state.isCheckingUpdates || state.isSyncingRemote,
                onRefresh = viewModel::checkUpdates,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (shelfItems.isEmpty()) {
                    val emptyTitle = when {
                        filter.query.isNotBlank() -> "没有匹配的书籍"
                        filter.onlyUpdate -> "没有需要追更的书籍"
                        filter.folderId != null -> "这个文件夹还是空的"
                        state.contentType == ContentType.MANGA -> "漫画书架还是空的"
                        else -> "轻小说书架还是空的"
                    }
                    val emptySubtitle = when {
                        filter.query.isNotBlank() -> "试试其他关键词，或清空搜索"
                        filter.onlyUpdate -> "关闭「仅显示有更新」查看全部"
                        filter.folderId != null -> "长按书籍即可移动到该文件夹"
                        isLoggedIn -> "点击右上角更多 → 导入拷贝收藏，或在作品详情页加入书架"
                        else -> "在作品详情页点击「加入书架」，无需登录即可本地追更"
                    }
                    EmptyStateView(title = emptyTitle, subtitle = emptySubtitle)
                } else if (einkMode) {
                    // 墨水屏：一屏 4×3，按钮整页翻，无惯性滚动
                    com.purecopy.reader.core.ui.EinkPagedGrid(
                        itemCount = shelfItems.size,
                        page = einkPage,
                        onPageChange = { einkPage = it },
                        modifier = Modifier.fillMaxSize(),
                    ) { i ->
                        val item = shelfItems[i]
                        val type = runCatching { ContentType.valueOf(item.contentType) }
                            .getOrDefault(ContentType.MANGA)
                        val progressCaption = when {
                            item.lastReadChapterName.isNotBlank() -> "读至 ${item.lastReadChapterName}"
                            item.remoteLatestChapterName.isNotBlank() -> "最新 ${item.remoteLatestChapterName}"
                            else -> ""
                        }
                        val itemKey = shelfKey(item)
                        WorkGridCard(
                            work = com.purecopy.reader.domain.model.WorkSummary(
                                sourceId = item.sourceId,
                                contentType = type,
                                pathWord = item.pathWord,
                                uuid = item.uuid,
                                title = item.title,
                                cover = item.cover,
                                authors = item.authors.split(" / ").filter { it.isNotBlank() },
                                lastChapterName = progressCaption.ifBlank { null },
                            ),
                            showUpdateDot = item.hasUpdate,
                            selected = itemKey in selectedKeys,
                            selectionMode = selectionMode,
                            onClick = {
                                if (selectionMode) toggleSelected(item) else onOpenDetail(type, item.pathWord)
                            },
                            onLongClick = {
                                if (selectionMode) toggleSelected(item) else moveTarget = item
                            },
                        )
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 94.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = shelfItems,
                            key = { "${it.sourceId}_${it.contentType}_${it.pathWord}" },
                        ) { item ->
                            val type = runCatching { ContentType.valueOf(item.contentType) }
                                .getOrDefault(ContentType.MANGA)
                            val progressCaption = when {
                                item.lastReadChapterName.isNotBlank() -> "读至 ${item.lastReadChapterName}"
                                item.remoteLatestChapterName.isNotBlank() -> "最新 ${item.remoteLatestChapterName}"
                                else -> ""
                            }
                            val itemKey = shelfKey(item)
                            WorkGridCard(
                                work = WorkSummary(
                                    sourceId = item.sourceId,
                                    contentType = type,
                                    pathWord = item.pathWord,
                                    uuid = item.uuid,
                                    title = item.title,
                                    cover = item.cover,
                                    authors = item.authors.split(" / ").filter { it.isNotBlank() },
                                    lastChapterName = progressCaption.ifBlank { null },
                                ),
                                showUpdateDot = item.hasUpdate,
                                selected = itemKey in selectedKeys,
                                selectionMode = selectionMode,
                                onClick = {
                                    if (selectionMode) toggleSelected(item) else onOpenDetail(type, item.pathWord)
                                },
                                onLongClick = {
                                    if (selectionMode) toggleSelected(item) else moveTarget = item
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSortSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (einkMode) Color.White else MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text("排序方式", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("顺序", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    PillFilterChip(
                        selected = filter.ascending,
                        onClick = { viewModel.setAscending(true) },
                        label = "正序",
                    )
                    Spacer(Modifier.width(8.dp))
                    PillFilterChip(
                        selected = !filter.ascending,
                        onClick = { viewModel.setAscending(false) },
                        label = "逆序",
                    )
                }
                Spacer(Modifier.height(4.dp))
                BookshelfSort.entries.forEach { sort ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = { viewModel.setSort(sort) },
                                onLongClick = null,
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = filter.sort == sort,
                            onClick = { viewModel.setSort(sort) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(sort.label, style = MaterialTheme.typography.bodyMedium)
                        if (sort == BookshelfSort.TIME) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "默认",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("仅显示有更新的书籍", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "打开后书架只保留右上角带「更」角标的作品",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = filter.onlyUpdate, onCheckedChange = viewModel::setOnlyUpdate)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "刷新检查更新只刷新追更状态，不会改变当前排序。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    moveTarget?.let { target ->
        ModalBottomSheet(
            onDismissRequest = { moveTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (einkMode) Color.White else MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    text = "移动《${target.title}》到文件夹",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                FolderRow(
                    label = "书架根目录",
                    selected = target.folderId.isBlank(),
                    onClick = {
                        viewModel.moveToFolder(target, "")
                        moveTarget = null
                    },
                )
                folders.forEach { folder ->
                    FolderRow(
                        label = folder.name,
                        selected = target.folderId == folder.id,
                        onClick = {
                            viewModel.moveToFolder(target, folder.id)
                            moveTarget = null
                        },
                    )
                }
                FolderRow(
                    label = "新建文件夹并移入…",
                    selected = false,
                    icon = { Icon(Icons.Rounded.CreateNewFolder, contentDescription = null) },
                    onClick = {
                        folderDialog = FolderDialogTarget.Create(listOf(target))
                        moveTarget = null
                    },
                )
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (showBatchMoveSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBatchMoveSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (einkMode) Color.White else MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    text = "将 ${selectedItems.size} 部作品移动到…",
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(6.dp))
                FolderRow(
                    label = "书架根目录",
                    selected = false,
                    onClick = {
                        viewModel.batchMoveToFolder(selectedItems, "")
                        exitSelection()
                    },
                )
                folders.forEach { folder ->
                    FolderRow(
                        label = folder.name,
                        selected = false,
                        onClick = {
                            viewModel.batchMoveToFolder(selectedItems, folder.id)
                            exitSelection()
                        },
                    )
                }
                FolderRow(
                    label = "新建文件夹并移入…",
                    selected = false,
                    icon = { Icon(Icons.Rounded.CreateNewFolder, contentDescription = null) },
                    onClick = {
                        folderDialog = FolderDialogTarget.Create(selectedItems)
                        showBatchMoveSheet = false
                    },
                )
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    if (showBatchRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchRemoveConfirm = false },
            title = { Text("将 ${selectedItems.size} 部作品移出书架？") },
            text = {
                Text("仅取消书架收藏；阅读历史、阅读进度与已下载的离线内容都会保留。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.batchRemoveFromBookshelf(selectedItems)
                        exitSelection()
                    },
                ) {
                    Text("移出书架", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchRemoveConfirm = false }) { Text("取消") }
            },
        )
    }

    when (val target = folderDialog) {
        is FolderDialogTarget.Create -> FolderNameDialog(
            title = "新建文件夹",
            initial = "",
            onDismiss = { folderDialog = null },
            onConfirm = {
                viewModel.createFolder(it, target.moveItems)
                if (target.moveItems.isNotEmpty() && selectionMode) exitSelection()
                folderDialog = null
            },
        )
        is FolderDialogTarget.Manage -> {
            val index = folders.indexOfFirst { it.id == target.folder.id }
            FolderManageDialog(
                folder = target.folder,
                canMoveLeft = index > 0,
                canMoveRight = index in 0 until folders.lastIndex,
                onMoveLeft = { viewModel.moveFolder(target.folder, -1) },
                onMoveRight = { viewModel.moveFolder(target.folder, +1) },
                onDismiss = { folderDialog = null },
                onRename = {
                    viewModel.renameFolder(target.folder, it)
                    folderDialog = null
                },
                onDelete = {
                    viewModel.deleteFolder(target.folder)
                    folderDialog = null
                },
            )
        }
        null -> Unit
    }
}

@Composable
private fun HorizontalSummary(sort: BookshelfSort, onlyUpdate: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Rounded.Sort,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (onlyUpdate) "${sort.label} · 仅看更新" else sort.label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderBar(
    folders: List<BookshelfFolderEntity>,
    selectedFolderId: String?,
    totalCount: Int,
    eink: Boolean,
    onSelect: (String?) -> Unit,
    onCreate: () -> Unit,
    onManage: (BookshelfFolderEntity) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "folder_all") {
            ShelfFilterChip(
                selected = selectedFolderId == null,
                onClick = { onSelect(null) },
                label = "全部 $totalCount",
                eink = eink,
            )
        }
        item(key = "folder_root") {
            ShelfFilterChip(
                selected = selectedFolderId == "",
                onClick = { onSelect("") },
                label = "未分组",
                eink = eink,
            )
        }
        items(folders, key = { it.id }) { folder ->
            val selected = selectedFolderId == folder.id
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (eink) {
                    if (selected) Color.Black else Color.White
                } else {
                    if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                },
                contentColor = if (eink) {
                    if (selected) Color.White else Color.Black
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                border = if (eink) {
                    BorderStroke(
                        if (selected) 2.dp else 1.dp,
                        if (selected) Color.Black else Color(0xFF555555),
                    )
                } else {
                    null
                },
                modifier = Modifier.combinedClickable(
                    onClick = { onSelect(folder.id) },
                    onLongClick = { onManage(folder) },
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (eink) {
                            if (selected) Color.White else Color.Black
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = folder.name,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (eink && selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        item(key = "folder_add") {
            // 非文件夹按钮统一跑道形：新建文件夹用带「新建」文字的胶囊按钮
            PillButton(
                text = "新建",
                icon = Icons.Rounded.Add,
                compact = true,
                onClick = onCreate,
            )
        }
    }
}

/** 书架筛选/排序通用芯片：墨水屏下选中黑底白字、未选中白底黑框，灰阶下也一眼可辨。 */
@Composable
private fun ShelfFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    eink: Boolean,
) {
    if (eink) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = {
                Text(
                    label,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color.White,
                labelColor = Color.Black,
                selectedContainerColor = Color.Black,
                selectedLabelColor = Color.White,
            ),
            border = BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) Color.Black else Color(0xFF555555),
            ),
        )
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            label = { Text(label) },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = null)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            icon()
        } else {
            Icon(
                Icons.Rounded.Folder,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun FolderNameDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(title) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("文件夹名称") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name) },
                enabled = name.trim().isNotEmpty(),
            ) { Text("确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
private fun FolderManageDialog(
    folder: BookshelfFolderEntity,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(folder.id) { mutableStateOf(folder.name) }
    var confirmDelete by remember(folder.id) { mutableStateOf(false) }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除文件夹「${folder.name}」？") },
            text = { Text("文件夹内的书籍不会被删除，会移回书架根目录。") },
            confirmButton = {
                TextButton(onClick = onDelete) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("取消") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理文件夹") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("名称") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "文件夹顺序",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onMoveLeft, enabled = canMoveLeft) { Text("← 左移") }
                    TextButton(onClick = onMoveRight, enabled = canMoveRight) { Text("右移 →") }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = { confirmDelete = true }) {
                    Text("删除此文件夹", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onRename(name) }, enabled = name.trim().isNotEmpty()) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private sealed interface FolderDialogTarget {
    data class Create(val moveItems: List<BookshelfEntity> = emptyList()) : FolderDialogTarget
    data class Manage(val folder: BookshelfFolderEntity) : FolderDialogTarget
}

/** 展示前按当前繁简开关重新转换入库时保存的旧文本，避免书架与首页/详情名称不一致。 */
private fun BookshelfEntity.displayText(convertT2S: Boolean): BookshelfEntity {
    if (!convertT2S) return this
    return copy(
        title = ChineseConverter.toSimplifiedTitle(title, true),
        authors = ChineseConverter.toSimplifiedTitle(authors, true),
        lastReadChapterName = ChineseConverter.toSimplifiedTitle(lastReadChapterName, true),
        remoteLatestChapterName = ChineseConverter.toSimplifiedTitle(remoteLatestChapterName, true),
    )
}
