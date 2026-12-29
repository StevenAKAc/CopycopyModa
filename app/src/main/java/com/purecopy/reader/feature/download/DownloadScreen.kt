package com.purecopy.reader.feature.download

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.core.ui.EinkModule
import com.purecopy.reader.core.ui.EinkModulePager
import com.purecopy.reader.core.ui.EinkPagerBar
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.ui.components.EinkSelectMark
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.PillButton
import com.purecopy.reader.core.ui.components.PillFilterChip
import com.purecopy.reader.core.ui.components.SelectionBar
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import javax.inject.Inject
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.flow.combine
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward

/**
 * Level-1 grouping of the download history (issue #1): one entry per work, with the
 * chapters nested underneath it instead of one flat list of hundreds of rows.
 */
@Immutable
data class DownloadWorkGroup(
    val key: String,
    val title: String,
    val contentLabel: String,
    val contentType: ContentType,
    val pathWord: String,
    val tasks: List<DownloadTaskEntity>,
    val completedCount: Int,
    val failedCount: Int,
    val sizeBytes: Long,
    val latestAt: Long,
    /** 占用空间是否已经算出来；没算完时列表先显示标题，别为了等磁盘遍历把整页卡空 */
    val sizeReady: Boolean = true,
)

enum class DownloadSort(val label: String, val naturalAscending: Boolean = false) {
    RECENT("最近更新"),
    NAME("名称", naturalAscending = true),
    SIZE("占用空间"),
    CHAPTERS("章节数"),
}

data class ExportDefaults(
    val useDefault: Boolean = false,
    val treeUri: String = "",
    val label: String = "",
) {
    val hasDefault: Boolean get() = treeUri.isNotBlank()
}

data class ExportUiState(
    val group: DownloadWorkGroup? = null,
    val isExporting: Boolean = false,
    val pendingFormat: ExportFormat? = null,
    /** 后台导出的进度（当前文件 / 总文件数）。 */
    val doneFiles: Int = 0,
    val totalFiles: Int = 0,
)

@HiltViewModel
class DownloadViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadManager: DownloadManager,
    private val exportManager: ExportManager,
    private val exportCenter: ExportCenter,
    private val prefs: AppPreferencesRepository,
) : ViewModel() {

    private val rawTasks: StateFlow<List<DownloadTaskEntity>> = downloadManager.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 首次 Room 发射是否已经到达。
     * 下载管理刚打开时 `groups` 还是初始空值，若直接用「空列表 = 暂无任务」，
     * 用户会先看到空态再突然刷出内容（实际数据没问题）。
     */
    val hasLoaded: StateFlow<Boolean> = rawTasks
        .map { true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Grouped once per Room emission instead of on every recomposition. */
    val groups: StateFlow<List<DownloadWorkGroup>> = rawTasks
        .map { tasks -> groupTasks(tasks) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * 每个作品占用的磁盘空间。
     *
     * 目录遍历很贵（一部作品几百话、每话几十张图），**绝不能放进分组里**：
     * 以前 `groupTasks` 直接调 `dirSize`，首帧要等整棵下载目录走完，
     * 这段时间列表是「暂无离线下载任务」——用户看到的就是「下载完看不到内容，
     * 等一会儿才冒出来」。现在分组只做内存计算立刻出，空间单独算、算完一个填一个。
     */
    private val groupSizes = MutableStateFlow<Map<String, Long>>(emptyMap())

    private val groupsWithSizes: StateFlow<List<DownloadWorkGroup>> =
        combine(groups, groupSizes) { list, sizes ->
            list.map { group ->
                val bytes = sizes[group.key]
                if (bytes == null) group else group.copy(sizeBytes = bytes, sizeReady = true)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 存在任务表里的标题是入队时转换过的旧文本，展示与搜索按当前开关重新转换 */
    private val convertT2S: StateFlow<Boolean> = prefs.settings
        .map { it.convertTraditionalToSimplified }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val displayGroups: StateFlow<List<DownloadWorkGroup>> =
        combine(groupsWithSizes, convertT2S) { list, t2s ->
            if (!t2s) {
                list
            } else {
                list.map { group ->
                    group.copy(
                        title = ChineseConverter.toSimplifiedTitle(group.title, true),
                        tasks = group.tasks.map { task ->
                            task.copy(
                                workTitle = ChineseConverter.toSimplifiedTitle(task.workTitle, true),
                                chapterName = ChineseConverter.toSimplifiedTitle(task.chapterName, true),
                            )
                        },
                    )
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 本地搜索 / 类型筛选 / 排序（只作用于已下载内容，与网络搜索完全分开）
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val _typeFilter = MutableStateFlow<ContentType?>(null)
    val typeFilter: StateFlow<ContentType?> = _typeFilter.asStateFlow()
    private val _sort = MutableStateFlow(DownloadSort.RECENT)
    val sort: StateFlow<DownloadSort> = _sort.asStateFlow()
    private val _ascending = MutableStateFlow(DownloadSort.RECENT.naturalAscending)
    val ascending: StateFlow<Boolean> = _ascending.asStateFlow()

    val visibleGroups: StateFlow<List<DownloadWorkGroup>> =
        combine(displayGroups, _query, _typeFilter, _sort, _ascending) { grouped, query, type, sort, asc ->
            // 分组与筛选都是纯内存操作，没必要再切 IO（切一次就多一帧空白）
            DownloadListQuery.filterAndSort(grouped, query, type, sort, asc)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun updateQuery(value: String) {
        _query.value = value
    }

    fun updateTypeFilter(type: ContentType?) {
        _typeFilter.value = type
    }

    fun updateSort(sort: DownloadSort) {
        _sort.value = sort
        // 切换排序规则时回到该规则的自然方向（如「名称」默认正序）
        _ascending.value = sort.naturalAscending
    }

    fun toggleAscending() {
        _ascending.value = !_ascending.value
    }

    private val _storageBytes = MutableStateFlow(0L)
    val storageBytes: StateFlow<Long> = _storageBytes.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _exportDefaults = MutableStateFlow(ExportDefaults())
    val exportDefaults: StateFlow<ExportDefaults> = _exportDefaults.asStateFlow()

    init {
        viewModelScope.launch { refreshExportDefaults() }
    }

    private suspend fun refreshExportDefaults() {
        val settings = prefs.current()
        val uri = settings.exportDefaultDirUri
        val label = if (uri.isBlank()) "" else resolveTreeLabel(Uri.parse(uri))
        _exportDefaults.value = ExportDefaults(settings.exportUseDefaultDir, uri, label)
    }

    private fun resolveTreeLabel(treeUri: Uri): String = runCatching {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull().orEmpty().ifBlank { "已选文件夹" }

    fun setExportDefaultDir(treeUri: Uri) {
        viewModelScope.launch {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            prefs.updateExportDefaultDir(useDefault = true, treeUri = treeUri.toString())
            refreshExportDefaults()
            _message.value = "已设为默认导出文件夹"
        }
    }

    fun setUseDefaultDir(use: Boolean) {
        val current = _exportDefaults.value
        if (use && !current.hasDefault) return
        viewModelScope.launch {
            prefs.updateExportDefaultDir(use, current.treeUri)
            refreshExportDefaults()
        }
    }

    fun clearDefaultDir() {
        viewModelScope.launch {
            val current = _exportDefaults.value
            if (current.hasDefault) {
                runCatching {
                    context.contentResolver.releasePersistableUriPermission(
                        Uri.parse(current.treeUri),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
            prefs.updateExportDefaultDir(useDefault = false, treeUri = "")
            refreshExportDefaults()
            _message.value = "已清除默认导出文件夹"
        }
    }

    private val _exportState = MutableStateFlow(ExportUiState())
    val exportState: StateFlow<ExportUiState> = _exportState.asStateFlow()

    init {
        // 占用空间跟着分组走：分组先出（纯内存），空间按签名增量刷新。
        // 签名只在任务集合/状态/完成时间变化时变化：每话下完立刻重算该作品占用并刷新总占用，
        // 而下载中的进度刷新（downloadedCount/updatedAt）不会触发整组重扫，也不会把已有数值清零。
        viewModelScope.launch {
            val signatures = mutableMapOf<String, String>()
            groups.collect { list ->
                val keys = list.map { it.key }.toSet()
                signatures.keys.retainAll(keys)
                var current = groupSizes.value.filterKeys { it in keys }
                var changed = current.size != groupSizes.value.size
                for (group in list) {
                    val signature = DownloadGroupState.sizeSignature(group.tasks)
                    if (signatures[group.key] == signature) continue
                    signatures[group.key] = signature
                    val bytes = runCatching {
                        withContext(Dispatchers.IO) {
                            group.tasks.sumOf { task ->
                                downloadManager.dirSize(task.localDir, DownloadGroupState.dirSizeStamp(task))
                            }
                        }
                    }.getOrDefault(0L)
                    current = current + (group.key to bytes)
                    changed = true
                }
                if (changed) groupSizes.value = current
            }
        }
        // 总占用直接由各作品求和，不再单独遍历一遍下载目录
        viewModelScope.launch {
            groupSizes.collect { sizes -> _storageBytes.value = sizes.values.sum() }
        }
    }

    private fun groupTasks(tasks: List<DownloadTaskEntity>): List<DownloadWorkGroup> {
        if (tasks.isEmpty()) return emptyList()
        return tasks.groupBy { "${it.sourceId}|${it.contentType}|${it.pathWord}" }
            .map { (key, list) ->
                val newest = list.maxByOrNull { it.updatedAt }
                val type = runCatching { ContentType.valueOf(newest?.contentType ?: list[0].contentType) }
                    .getOrDefault(ContentType.MANGA)
                DownloadWorkGroup(
                    key = key,
                    title = newest?.workTitle ?: list[0].workTitle,
                    contentLabel = if (type == ContentType.MANGA) "漫画" else "轻小说",
                    contentType = type,
                    pathWord = list[0].pathWord,
                    tasks = list.sortedBy { it.createdAt },
                    completedCount = list.count { it.status == "COMPLETED" },
                    // 暂停是用户主动的，不该算「网络中断」
                    failedCount = list.count { it.status == "FAILED" },
                    // 这里不能碰磁盘：占空间由 ViewModel 单独算好再填
                    sizeBytes = 0L,
                    sizeReady = false,
                    // 只用入队时间做排序戳：进度刷新会改 updatedAt，用它排序会让同时下载的作品反复换位
                    latestAt = DownloadGroupState.latestAt(list),
                )
            }
            .sortedByDescending { it.latestAt }
    }

    fun retry(task: DownloadTaskEntity) {
        viewModelScope.launch { downloadManager.retryTask(task) }
    }

    /** 批量操作：按 taskId 从当前分组里取实体。 */
    private fun tasksOf(ids: Set<String>) =
        groups.value.flatMap { it.tasks }.filter { it.taskId in ids }

    fun batchResume(ids: Set<String>) {
        val tasks = tasksOf(ids)
        if (tasks.isEmpty()) return
        viewModelScope.launch {
            runCatching { downloadManager.resumeTasks(tasks) }
            _message.value = "已重新排队 ${tasks.size} 话"
        }
    }

    fun batchPause(ids: Set<String>) {
        val tasks = tasksOf(ids)
        if (tasks.isEmpty()) return
        viewModelScope.launch {
            runCatching { downloadManager.pauseTasks(tasks) }
            _message.value = "已暂停 ${tasks.size} 话"
        }
    }

    fun batchCancel(ids: Set<String>) {
        val tasks = tasksOf(ids)
        if (tasks.isEmpty()) return
        viewModelScope.launch {
            runCatching { downloadManager.cancelTasks(tasks) }
            _message.value = "已取消 ${tasks.size} 话（已下载分片已清空）"
        }
    }

    fun batchDelete(ids: Set<String>) {
        val tasks = tasksOf(ids)
        if (tasks.isEmpty()) return
        viewModelScope.launch {
            runCatching { downloadManager.deleteTasks(tasks) }
            _message.value = "已删除 ${tasks.size} 话"
        }
    }

    fun retryAllFailed() {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            val count = runCatching { downloadManager.retryAllFailed() }.getOrDefault(0)
            _busy.value = false
            _message.value = if (count > 0) "已重新排队 $count 个失败任务" else "没有失败的下载任务"
        }
    }

    fun delete(task: DownloadTaskEntity) {
        viewModelScope.launch { downloadManager.cancelAndDelete(task) }
    }

    fun deleteGroup(group: DownloadWorkGroup) {
        viewModelScope.launch {
            downloadManager.deleteWork(group.tasks)
            _message.value = "已删除《${group.title}》的离线内容"
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            _busy.value = true
            runCatching { downloadManager.clearAllDownloads() }
            _storageBytes.value = 0L
            _busy.value = false
            _message.value = "离线内容已全部清除"
        }
    }

    fun startExport(group: DownloadWorkGroup, format: ExportFormat, chaptersPerFile: Int = 6) {
        if (_exportState.value.isExporting) return
        val cover = group.tasks.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
        // 导出放到应用级作用域执行：切走页面不会中断，这里只订阅进度
        val started = exportCenter.start(
            workTitle = group.title,
            type = group.contentType,
            tasks = group.tasks,
            format = format,
            chaptersPerFile = chaptersPerFile,
            workCover = cover,
        )
        if (!started) {
            _message.value = "已有导出任务正在进行"
            return
        }
        _exportState.update {
            it.copy(group = group, isExporting = true, pendingFormat = format, doneFiles = 0, totalFiles = 0)
        }
    }

    init {
        viewModelScope.launch {
            exportCenter.state.collect { st ->
                when (st) {
                    is ExportCenter.State.Running -> _exportState.update {
                        it.copy(isExporting = true, doneFiles = st.done, totalFiles = st.total)
                    }
                    // 完成/失败提示由根导航统一弹出，这里只收起打包进度
                    ExportCenter.State.Idle,
                    is ExportCenter.State.Done,
                    is ExportCenter.State.Failed -> _exportState.update { it.copy(isExporting = false) }
                }
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DownloadScreen(
    onBack: () -> Unit,
    onOpenReader: (ContentType, String, String, String, String) -> Unit,
    viewModel: DownloadViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val groups by viewModel.groups.collectAsState()
    val visibleGroups by viewModel.visibleGroups.collectAsState()
    val hasLoaded by viewModel.hasLoaded.collectAsState()
    val query by viewModel.query.collectAsState()
    val typeFilter by viewModel.typeFilter.collectAsState()
    val sort by viewModel.sort.collectAsState()
    val ascending by viewModel.ascending.collectAsState()
    val storageBytes by viewModel.storageBytes.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val message by viewModel.message.collectAsState()
    val exportState by viewModel.exportState.collectAsState()
    val exportDefaults by viewModel.exportDefaults.collectAsState()
    var pickingDefaultDir by remember { mutableStateOf(false) }

    // 全局横幅（根 Scaffold 持有），切页面不中断倒计时
    val snackbarHostState = LocalAppSnackbar.current
    val eink = LocalEinkMode.current
    // 有任务还在排队/下载中的作品默认展开：否则列表里只看得到一个折叠标题，
    // 很容易被当成「任务没进列表」（用户反馈的首次下载看不到）。
    // 但用户手动折叠后的活跃作品必须保持折叠，不能被进度刷新/其它作品完成反复重新展开。
    var expansion by remember { mutableStateOf(DownloadExpansionPolicy.State()) }
    val expandedKeys = expansion.expanded
    val activeGroupKeys = remember(groups) {
        groups.filter { g -> g.tasks.any { it.status == "QUEUED" || it.status == "DOWNLOADING" } }
            .map { it.key }
            .toSet()
    }
    LaunchedEffect(activeGroupKeys) {
        expansion = DownloadExpansionPolicy.onActiveChanged(activeGroupKeys, expansion)
    }
    fun toggleGroupExpanded(key: String) {
        expansion = DownloadExpansionPolicy.toggle(key, activeGroupKeys, expansion)
    }
    var showClearConfirm by remember { mutableStateOf(false) }
    var groupPendingDelete by remember { mutableStateOf<DownloadWorkGroup?>(null) }
    var exportTarget by remember { mutableStateOf<DownloadWorkGroup?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    // 批量选择：跨作品、跨章节都能选
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val allTaskIds = remember(groups) { groups.flatMap { it.tasks }.map { it.taskId }.toSet() }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.show(it)
            viewModel.consumeMessage()
        }
    }

    // SAF is used instead of a hard-coded folder: it needs no storage permission on
    // any supported Android version and lets the user decide where the export lands.
    val defaultDirLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (pickingDefaultDir && result.resultCode == Activity.RESULT_OK && uri != null) {
            pickingDefaultDir = false
            viewModel.setExportDefaultDir(uri)
        } else {
            pickingDefaultDir = false
        }
    }
    // 打包进度弹窗：点「后台导出」后只收起弹窗，导出继续；完成后的提示框由根导航统一弹出
    var exportDialogHidden by remember { mutableStateOf(false) }
    LaunchedEffect(exportState.isExporting) {
        if (exportState.isExporting) exportDialogHidden = false
    }

    val totalFailed = groups.sumOf { it.failedCount }

    Scaffold(
        bottomBar = {
            if (selectionMode) {
                val allSelected = allTaskIds.isNotEmpty() && selectedIds.size >= allTaskIds.size
                SelectionBar(
                    title = "已选 ${selectedIds.size} 话",
                    subtitle = if (selectedIds.isEmpty()) {
                        "点选作品或章节后可批量操作（共 ${allTaskIds.size} 话）"
                    } else {
                        "共 ${allTaskIds.size} 话，可继续点选或翻页"
                    },
                    headerActions = {
                        PillButton(
                            text = if (allSelected) "全不选" else "全选",
                            icon = Icons.Rounded.Checklist,
                            compact = true,
                            onClick = {
                                selectedIds = if (allSelected) emptySet() else allTaskIds
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        PillButton(
                            text = "完成",
                            icon = Icons.Rounded.Check,
                            compact = true,
                            onClick = {
                                selectionMode = false
                                selectedIds = emptySet()
                            },
                        )
                    },
                    actions = {
                        val hasSelection = selectedIds.isNotEmpty()
                        PillButton(
                            text = "下载",
                            icon = Icons.Rounded.Download,
                            primary = true,
                            enabled = hasSelection,
                            onClick = { viewModel.batchResume(selectedIds) },
                            modifier = Modifier.weight(1f),
                        )
                        PillButton(
                            text = "暂停",
                            icon = Icons.Rounded.Pause,
                            enabled = hasSelection,
                            onClick = { viewModel.batchPause(selectedIds) },
                            modifier = Modifier.weight(1f),
                        )
                        PillButton(
                            text = "取消",
                            icon = Icons.Rounded.Close,
                            enabled = hasSelection,
                            onClick = { viewModel.batchCancel(selectedIds) },
                            modifier = Modifier.weight(1f),
                        )
                        PillButton(
                            text = "删除",
                            icon = Icons.Rounded.Delete,
                            enabled = hasSelection,
                            danger = true,
                            onClick = { viewModel.batchDelete(selectedIds) },
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
            }
        },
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
                    Column {
                        Text("离线下载管理")
                        Text(
                            text = "已占用 ${formatBytes(storageBytes)} · ${groups.size} 部作品 · " +
                                "${groups.sumOf { it.completedCount }}/${groups.sumOf { it.tasks.size }} 话完成" +
                                groups.sumOf { g -> g.tasks.count { it.status == "QUEUED" || it.status == "DOWNLOADING" } }
                                    .let { if (it > 0) " · $it 话进行中" else "" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            selectionMode = !selectionMode
                            if (!selectionMode) selectedIds = emptySet()
                        },
                        enabled = groups.isNotEmpty(),
                    ) {
                        Icon(
                            if (selectionMode) Icons.Rounded.Close else Icons.Rounded.Checklist,
                            contentDescription = if (selectionMode) "退出选择" else "批量选择",
                        )
                    }
                    IconButton(
                        onClick = {
                            showSearch = !showSearch
                            if (!showSearch) viewModel.updateQuery("")
                        },
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "搜索已下载内容")
                    }
                    if (totalFailed > 0) {
                        IconButton(onClick = viewModel::retryAllFailed, enabled = !busy) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "重下全部失败任务")
                        }
                    }
                    if (groups.isNotEmpty()) {
                        IconButton(onClick = { showClearConfirm = true }, enabled = !busy) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空全部离线缓存")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (showSearch) {
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::updateQuery,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    placeholder = { Text("搜索已下载的作品或章节") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateQuery("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "清空")
                            }
                        }
                    },
                    singleLine = true,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillFilterChip(
                    selected = typeFilter == null,
                    onClick = { viewModel.updateTypeFilter(null) },
                    label = "全部",
                )
                PillFilterChip(
                    selected = typeFilter == ContentType.MANGA,
                    onClick = { viewModel.updateTypeFilter(ContentType.MANGA) },
                    label = "漫画",
                )
                PillFilterChip(
                    selected = typeFilter == ContentType.NOVEL,
                    onClick = { viewModel.updateTypeFilter(ContentType.NOVEL) },
                    label = "轻小说",
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = viewModel::toggleAscending) {
                    Icon(
                        imageVector = if (ascending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                        contentDescription = if (ascending) "正序，点击切换为逆序" else "逆序，点击切换为正序",
                    )
                }
                Box {
                    TextButton(onClick = { showSortMenu = true }) {
                        Icon(Icons.AutoMirrored.Rounded.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(sort.label, style = MaterialTheme.typography.labelLarge)
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        DownloadSort.entries.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        option.label + if (sort == option) {
                                            if (ascending) " · 正序" else " · 逆序"
                                        } else {
                                            ""
                                        },
                                    )
                                },
                                onClick = {
                                    viewModel.updateSort(option)
                                    showSortMenu = false
                                },
                            )
                        }
                    }
                }
            }

            if (exportState.isExporting) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "正在导出${exportState.group?.title?.let { "：$it" }.orEmpty()}" +
                            if (exportState.totalFiles > 0) {
                                "（${exportState.doneFiles}/${exportState.totalFiles} 个文件）"
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (exportState.totalFiles > 0) {
                                exportState.doneFiles.toFloat() / exportState.totalFiles
                            } else 0f
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (eink) {
                val hasVisible = groups.isNotEmpty() && visibleGroups.isNotEmpty()
                if (!hasVisible) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            groups.isEmpty() && !hasLoaded -> CircularProgressIndicator()
                            groups.isEmpty() -> EmptyStateView(
                                title = "暂无离线下载任务",
                                subtitle = "在任意漫画或轻小说详情页点击右上角下载按钮即可批量缓存",
                            )
                            else -> EmptyStateView(
                                title = "没有匹配的已下载内容",
                                subtitle = if (query.isBlank()) "换个类型筛选试试" else "试试其它关键词",
                            )
                        }
                    }
                    EinkPagerBar(page = 0, pageCount = 1, onPageChange = {})
                } else {
                    val sectionHeaders = HashMap<String, @Composable () -> Unit>()
                    val modules: List<EinkModule> = buildList {
                        visibleGroups.forEach { group ->
                            val expanded = group.key in expandedKeys
                            val toggleGroup = { toggleGroupExpanded(group.key) }
                            val toggleGroupSelection = {
                                val ids = group.tasks.map { it.taskId }.toSet()
                                selectedIds = if (ids.isNotEmpty() && ids.all { it in selectedIds }) {
                                    selectedIds - ids
                                } else {
                                    selectedIds + ids
                                }
                            }
                            val header: @Composable () -> Unit = {
                                DownloadGroupHeader(
                                    group = group,
                                    expanded = expanded,
                                    selectionMode = selectionMode,
                                    selectedIds = selectedIds,
                                    onToggle = toggleGroup,
                                    onToggleGroup = toggleGroupSelection,
                                    onExport = { exportTarget = group },
                                    onDeleteGroup = { groupPendingDelete = group },
                                    eink = true,
                                    shape = RoundedCornerShape(10.dp),
                                    showBorder = true,
                                )
                            }
                            val taskCard: @Composable (DownloadTaskEntity) -> Unit = { task ->
                                EinkDownloadTaskModule(
                                    contentType = group.contentType,
                                    task = task,
                                    selectionMode = selectionMode,
                                    selected = task.taskId in selectedIds,
                                    onToggleSelect = {
                                        selectedIds = if (task.taskId in selectedIds) {
                                            selectedIds - task.taskId
                                        } else {
                                            selectedIds + task.taskId
                                        }
                                    },
                                    onRetry = { viewModel.retry(task) },
                                    onDelete = { viewModel.delete(task) },
                                    onOpenReader = {
                                        onOpenReader(group.contentType, task.pathWord, task.chapterId, group.title, task.cover)
                                    },
                                )
                            }
                            if (expanded) {
                                sectionHeaders[group.key] = header
                                val firstTask = group.tasks.firstOrNull()
                                if (firstTask == null) {
                                    add(EinkModule("dl_group_${group.key}") { header() })
                                } else {
                                    // 展开后的首页保留当前排序：作品抽屉 + 首章节作为一个整体接在前一个作品后面，
                                    // 不把本作品强行顶到页首、也不顶掉排在前面的作品；放不下时两者一起挪到下一页。
                                    // 后续章节带 sectionKey：翻到后续页时页顶才重复渲染作品抽屉（可随时折叠）。
                                    add(EinkModule("dl_group_${group.key}") {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            header()
                                            taskCard(firstTask)
                                        }
                                    })
                                    group.tasks.drop(1).forEach { task ->
                                        add(EinkModule("dl_task_${task.taskId}", sectionKey = group.key) {
                                            taskCard(task)
                                        })
                                    }
                                }
                            } else {
                                add(EinkModule("dl_group_${group.key}") { header() })
                            }
                        }
                    }
                    if (totalFailed > 0) {
                        DownloadFailedBanner(
                            totalFailed = totalFailed,
                            busy = busy,
                            onRetry = viewModel::retryAllFailed,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    EinkModulePager(
                        modules = modules,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentPadding = PaddingValues(16.dp),
                        spacing = 8.dp,
                        minSpacing = 4.dp,
                        sectionHeaders = sectionHeaders,
                        resetKey = Pair(query, typeFilter),
                    )
                }
            } else {
                if (groups.isEmpty() && !hasLoaded) {
                    // 第一次数据还没回来，先给加载态，别闪一下「暂无任务」
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (groups.isEmpty()) {
                    EmptyStateView(
                        title = "暂无离线下载任务",
                        subtitle = "在任意漫画或轻小说详情页点击右上角下载按钮即可批量缓存",
                    )
                } else if (visibleGroups.isEmpty()) {
                    EmptyStateView(
                        title = "没有匹配的已下载内容",
                        subtitle = if (query.isBlank()) "换个类型筛选试试" else "试试其它关键词",
                    )
                } else {
                    val groupBg = MaterialTheme.colorScheme.surfaceContainerLow
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (totalFailed > 0) {
                            item(key = "failed_banner") {
                                DownloadFailedBanner(totalFailed = totalFailed, busy = busy, onRetry = viewModel::retryAllFailed)
                            }
                            item(key = "failed_gap") { Spacer(Modifier.height(10.dp)) }
                        }

                        visibleGroups.forEachIndexed { groupIndex, group ->
                            if (groupIndex > 0) {
                                item(key = "group_gap_${group.key}") { Spacer(Modifier.height(10.dp)) }
                            }
                            val expanded = group.key in expandedKeys
                            // 作品抽屉吸顶：展开的章节上下滑动时，作品标题始终留在顶部，随手就能折叠
                            stickyHeader(key = "group_header_${group.key}") {
                                DownloadGroupHeader(
                                    group = group,
                                    expanded = expanded,
                                    selectionMode = selectionMode,
                                    selectedIds = selectedIds,
                                    onToggle = { toggleGroupExpanded(group.key) },
                                    onToggleGroup = {
                                        val ids = group.tasks.map { it.taskId }.toSet()
                                        selectedIds = if (ids.isNotEmpty() && ids.all { it in selectedIds }) {
                                            selectedIds - ids
                                        } else {
                                            selectedIds + ids
                                        }
                                    },
                                    onExport = { exportTarget = group },
                                    onDeleteGroup = { groupPendingDelete = group },
                                    eink = false,
                                    shape = if (expanded) {
                                        RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                                    } else {
                                        RoundedCornerShape(12.dp)
                                    },
                                    showBorder = false,
                                )
                            }
                            if (expanded) {
                                group.tasks.forEachIndexed { taskIndex, task ->
                                    val isLast = taskIndex == group.tasks.lastIndex
                                    item(key = "task_${group.key}_${task.taskId}") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(
                                                    color = groupBg,
                                                    shape = if (isLast) {
                                                        RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                                                    } else {
                                                        RectangleShape
                                                    },
                                                ),
                                        ) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            )
                                            DownloadChapterRow(
                                                task = task,
                                                contentType = group.contentType,
                                                selectionMode = selectionMode,
                                                selected = task.taskId in selectedIds,
                                                onToggleSelect = {
                                                    selectedIds = if (task.taskId in selectedIds) {
                                                        selectedIds - task.taskId
                                                    } else {
                                                        selectedIds + task.taskId
                                                    }
                                                },
                                                onRetry = { viewModel.retry(task) },
                                                onDelete = { viewModel.delete(task) },
                                                onOpenReader = {
                                                    onOpenReader(group.contentType, task.pathWord, task.chapterId, group.title, task.cover)
                                                },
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

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
            title = { Text("清空全部离线内容？") },
            text = {
                Text(
                    "此操作会删除所有作品的已下载章节文件与下载记录（共 " +
                        "${groups.sumOf { it.tasks.size }} 个章节，占用 ${formatBytes(storageBytes)}），" +
                        "删除后需要重新下载才能离线阅读。\n\n" +
                        "书架收藏、阅读进度与阅读历史不受影响。该操作无法撤销。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearAll()
                }) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }

    groupPendingDelete?.let { group ->
        AlertDialog(
            onDismissRequest = { groupPendingDelete = null },
            title = { Text("删除《${group.title}》的离线内容？") },
            text = {
                Text(
                    buildString {
                        append("将删除这部作品已下载的 ${group.tasks.size} 个章节")
                        if (group.sizeReady && group.sizeBytes > 0) append("（占用 ${formatBytes(group.sizeBytes)}）")
                        append("。在读书架与进度不受影响。")
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteGroup(group)
                    groupPendingDelete = null
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { groupPendingDelete = null }) { Text("取消") }
            },
        )
    }

    exportTarget?.let { group ->
        ExportFormatDialog(
            group = group,
            defaults = exportDefaults,
            onToggleDefault = viewModel::setUseDefaultDir,
            onClearDefault = viewModel::clearDefaultDir,
            onPickDefault = {
                pickingDefaultDir = true
                runCatching {
                    defaultDirLauncher.launch(
                        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                            addFlags(
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                            )
                        },
                    )
                }
            },
            onDismiss = { exportTarget = null },
            onConfirm = { format, chaptersPerFile ->
                exportTarget = null
                viewModel.startExport(group, format, chaptersPerFile)
            },
        )
    }

    if (exportState.isExporting && !exportDialogHidden) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("正在打包导出…") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "正在生成 ${exportState.pendingFormat?.label ?: "文件"}，章节较多时需要稍等",
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (exportState.totalFiles > 0) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = {
                                (exportState.doneFiles.toFloat() / exportState.totalFiles).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { exportDialogHidden = true }) { Text("后台导出") }
            },
        )
    }
}

@Composable
private fun DownloadFailedBanner(
    totalFailed: Int,
    busy: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$totalFailed 个章节因网络问题中断",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry, enabled = !busy) {
                Text("一键重下")
            }
        }
    }
}

@Composable
private fun DownloadGroupHeader(
    group: DownloadWorkGroup,
    expanded: Boolean,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onToggle: () -> Unit,
    onToggleGroup: () -> Unit,
    onExport: () -> Unit,
    onDeleteGroup: () -> Unit,
    eink: Boolean,
    shape: RoundedCornerShape,
    showBorder: Boolean,
) {
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (showBorder) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = if (selectionMode) onToggleGroup else onToggle)
                    .padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selectionMode) {
                    val ids = group.tasks.map { it.taskId }
                    if (eink) {
                        EinkSelectMark(
                            checked = ids.isNotEmpty() && ids.all { it in selectedIds },
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    } else {
                        Checkbox(
                            checked = ids.isNotEmpty() && ids.all { it in selectedIds },
                            onCheckedChange = { onToggleGroup() },
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = if (expanded) "收起" else "展开",
                        modifier = Modifier.rotate(if (expanded) 90f else 0f),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = buildString {
                            append(group.contentLabel)
                            append(" · ${group.completedCount}/${group.tasks.size} 话")
                            if (group.sizeReady && group.sizeBytes > 0) append(" · ${formatBytes(group.sizeBytes)}")
                            if (group.failedCount > 0) append(" · ${group.failedCount} 话失败")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (group.failedCount > 0) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onExport, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.FileDownload,
                        contentDescription = "导出这部作品",
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onDeleteGroup, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = "删除这部作品的离线内容",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            val progress = if (group.tasks.isEmpty()) 0f else group.completedCount.toFloat() / group.tasks.size
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (eink) 3.dp else 4.dp)
                    .padding(horizontal = 10.dp),
            )
            Spacer(Modifier.height(if (eink) 3.dp else 4.dp))
        }
    }
}

@Composable
private fun EinkDownloadTaskModule(
    contentType: ContentType,
    task: DownloadTaskEntity,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenReader: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        DownloadChapterRow(
            task = task,
            contentType = contentType,
            selectionMode = selectionMode,
            selected = selected,
            onToggleSelect = onToggleSelect,
            onRetry = onRetry,
            onDelete = onDelete,
            onOpenReader = onOpenReader,
            eink = true,
        )
    }
}

@Composable
private fun DownloadChapterRow(
    task: DownloadTaskEntity,
    contentType: ContentType,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpenReader: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    eink: Boolean = false,
) {
    val failed = task.status == "FAILED" || task.status == "PAUSED"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (selectionMode) Modifier.clickable(onClick = onToggleSelect) else Modifier)
            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            if (eink) {
                EinkSelectMark(
                    checked = selected,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            } else {
                Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = task.chapterName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                val statusText = when (task.status) {
                    "QUEUED" -> "排队中"
                    "DOWNLOADING" -> "下载中 ${task.downloadedCount}/${task.totalCount}"
                    "COMPLETED" -> "已离线就绪"
                    "FAILED" -> "失败：${task.errorMessage.ifBlank { "网络异常" }}"
                    "PAUSED" -> "已暂停"
                    else -> task.status
                }
                // 状态横向贴在章节名右侧，不再另起一行，压缩章节行高度
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp),
                )
            }
            if (task.status == "DOWNLOADING" && task.totalCount > 0) {
                val p = (task.downloadedCount.toFloat() / task.totalCount).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp, end = 8.dp)
                        .height(3.dp),
                )
            }
        }
        if (task.status == "COMPLETED") {
            IconButton(onClick = onOpenReader, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "离线阅读", modifier = Modifier.size(20.dp))
            }
        } else if (failed) {
            IconButton(onClick = onRetry, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "重试", modifier = Modifier.size(20.dp))
            }
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Rounded.Delete, contentDescription = "删除", modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun ExportFormatDialog(
    group: DownloadWorkGroup,
    defaults: ExportDefaults,
    onToggleDefault: (Boolean) -> Unit,
    onClearDefault: () -> Unit,
    onPickDefault: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (ExportFormat, Int) -> Unit,
) {
    val options = ExportFormat.entries.filter { it.supports(group.contentType) }
    var selected by remember(group.key) { mutableStateOf(ExportFormat.defaultFor(group.contentType)) }
    var chaptersText by remember(group.key) { mutableStateOf("6") }
    val isMangaExport = group.contentType == ContentType.MANGA
    val chaptersPerFile = chaptersText.toIntOrNull()?.coerceIn(1, 99) ?: 6
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出《${group.title}》") },
        text = {
            Column {
                Text(
                    text = buildString {
                        append("将把已下载的 ${group.completedCount} 个章节导出到本地。")
                        if (group.contentType == ContentType.MANGA) {
                            append("\n漫画按话每 ${chaptersPerFile} 话一个文件；下载的是卷则一卷一个文件。")
                        } else {
                            append("\n轻小说始终合并为单本，目录含卷与章节两级。")
                        }
                        append("\n下一步会要求选择保存文件夹。选择格式：")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                options.forEach { format ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = format }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == format, onClick = { selected = format })
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(format.label, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = format.description,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (isMangaExport) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = chaptersText,
                        onValueChange = { input ->
                            chaptersText = input.filter { it.isDigit() }.take(2)
                        },
                        label = { Text("每个文件合并话数") },
                        supportingText = { Text("默认 6，范围 1-99") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(8.dp))
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("导出到默认文件夹", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = if (defaults.hasDefault) defaults.label else "尚未设置，点击右侧选择",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = defaults.useDefault,
                        onCheckedChange = { on ->
                            if (on && !defaults.hasDefault) onPickDefault() else onToggleDefault(on)
                        },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onPickDefault) {
                        Text(if (defaults.hasDefault) "重新选择" else "选择默认文件夹")
                    }
                    if (defaults.hasDefault) {
                        TextButton(onClick = onClearDefault) { Text("清除") }
                    }
                }
                if (group.contentType == ContentType.MANGA) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "漫画为图片内容，因此不提供 TXT 格式；EPUB 里每张图独立成页，页码与实际页数一致。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected, chaptersPerFile) }) { Text("开始导出") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> "${bytes / 1024L}KB"
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2fGB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}
