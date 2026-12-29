package com.purecopy.reader.feature.profile

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.core.database.HistoryWithTime
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.time.TimeFormat
import com.purecopy.reader.core.ui.EinkPagedList
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.LocalEinkMode
import com.purecopy.reader.core.ui.components.EinkSelectMark
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.PillButton
import com.purecopy.reader.core.ui.components.PillFilterChip
import com.purecopy.reader.core.ui.components.SelectionBar
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class HistoryFilter(val label: String) {
    ALL("全部"),
    MANGA("漫画"),
    NOVEL("轻小说"),
}

/**
 * 阅读历史二级页。
 *
 * 时间指标（首次 / 上次 / 累计）来自 `reading_sessions` 的聚合，
 * 与「阅读统计」页共用同一份数据，不做第二套计数。
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    prefs: AppPreferencesRepository,
) : ViewModel() {

    private val filter = MutableStateFlow(HistoryFilter.ALL)
    private val query = MutableStateFlow("")
    private val selected = MutableStateFlow<Set<String>>(emptySet())

    private val allHistory: StateFlow<List<HistoryWithTime>> =
        libraryRepository.observeHistoryWithTime()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 历史里存的是入库时的原文，展示与搜索都按当前开关转换，旧记录也能跟着变 */
    val convertT2S: StateFlow<Boolean> = prefs.settings
        .map { it.convertTraditionalToSimplified }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val items: StateFlow<List<HistoryWithTime>> =
        combine(allHistory, filter, query, convertT2S) { list, f, q, t2s ->
            val display = if (t2s) {
                list.map { item ->
                    item.copy(
                        title = ChineseConverter.toSimplifiedTitle(item.title, true),
                        chapterName = ChineseConverter.toSimplifiedTitle(item.chapterName, true),
                    )
                }
            } else {
                list
            }
            val typeFiltered = when (f) {
                HistoryFilter.ALL -> display
                HistoryFilter.MANGA -> display.filter { it.contentType == ContentType.MANGA.name }
                HistoryFilter.NOVEL -> display.filter { it.contentType == ContentType.NOVEL.name }
            }
            val keyword = q.trim()
            if (keyword.isEmpty()) {
                typeFiltered
            } else {
                typeFiltered.filter {
                    it.title.contains(keyword, ignoreCase = true) ||
                        it.chapterName.contains(keyword, ignoreCase = true)
                }
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalCount: StateFlow<Int> = allHistory
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val currentFilter: StateFlow<HistoryFilter> = filter.asStateFlow()
    val currentQuery: StateFlow<String> = query.asStateFlow()
    val selectedKeys: StateFlow<Set<String>> = selected.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun setFilter(value: HistoryFilter) {
        filter.value = value
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun toggleSelection(key: String) {
        selected.value = selected.value.let { if (key in it) it - key else it + key }
    }

    fun selectAll(keys: Set<String>) {
        selected.value = if (selected.value.containsAll(keys)) emptySet() else keys
    }

    fun clearSelection() {
        selected.value = emptySet()
    }

    fun deleteItems(items: List<HistoryWithTime>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            items.forEach { item ->
                val type = runCatching { ContentType.valueOf(item.contentType) }.getOrNull() ?: return@forEach
                libraryRepository.deleteHistory(type, item.pathWord)
            }
            selected.value = emptySet()
            _message.value = "已删除 ${items.size} 条阅读记录"
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            libraryRepository.clearHistory()
            selected.value = emptySet()
            _message.value = "阅读历史已清空"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

fun historyKey(item: HistoryWithTime) = "${item.contentType}:${item.pathWord}"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val items by viewModel.items.collectAsState()
    val totalCount by viewModel.totalCount.collectAsState()
    val filter by viewModel.currentFilter.collectAsState()
    val query by viewModel.currentQuery.collectAsState()
    val selectedKeys by viewModel.selectedKeys.collectAsState()
    val convertT2S by viewModel.convertT2S.collectAsState()
    val message by viewModel.message.collectAsState()
    val snackbar = LocalAppSnackbar.current

    var showClearConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    val eink = LocalEinkMode.current

    val selecting = selectedKeys.isNotEmpty()
    val selectedItems = items.filter { historyKey(it) in selectedKeys }

    LaunchedEffect(items) {
        val alive = items.map { historyKey(it) }.toSet()
        if (selectedKeys.isNotEmpty() && selectedKeys.intersect(alive).isEmpty()) {
            viewModel.clearSelection()
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbar.show(it)
            viewModel.consumeMessage()
        }
    }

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
                    IconButton(onClick = { if (selecting) viewModel.clearSelection() else onBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(
                        if (selecting) "批量选择"
                        else "阅读历史（$totalCount）",
                    )
                },
                actions = {
                    if (!selecting) {
                        IconButton(onClick = { showSearch = !showSearch }) {
                            Icon(Icons.Rounded.Search, contentDescription = "搜索阅读历史")
                        }
                        if (totalCount > 0) {
                            IconButton(onClick = { showClearConfirm = true }) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空阅读历史")
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) {
                val allKeys = items.map { historyKey(it) }.toSet()
                val allSelected = allKeys.isNotEmpty() && selectedKeys.size >= allKeys.size
                SelectionBar(
                    title = "已选 ${selectedKeys.size} 条",
                    subtitle = if (eink) {
                        "共 $totalCount 条，可继续点选或翻页"
                    } else {
                        "共 $totalCount 条，可继续点选"
                    },
                    headerActions = {
                        PillButton(
                            text = if (allSelected) "全不选" else "全选",
                            icon = Icons.Rounded.Checklist,
                            compact = true,
                            onClick = {
                                if (allSelected) viewModel.clearSelection() else viewModel.selectAll(allKeys)
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                        PillButton(
                            text = "完成",
                            icon = Icons.Rounded.Check,
                            compact = true,
                            onClick = { viewModel.clearSelection() },
                        )
                    },
                    actions = {
                        PillButton(
                            text = "删除所选",
                            icon = Icons.Rounded.DeleteSweep,
                            danger = true,
                            enabled = selectedKeys.isNotEmpty(),
                            onClick = { showDeleteConfirm = true },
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
                    value = query,
                    onValueChange = viewModel::setQuery,
                    placeholder = { Text("搜索书名或章节名") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HistoryFilter.entries.forEach { option ->
                    PillFilterChip(
                        selected = filter == option,
                        onClick = { viewModel.setFilter(option) },
                        label = option.label,
                    )
                }
            }

            if (eink) {
                EinkPagedList(
                    items = items,
                    itemKey = { historyKey(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    estimateRowHeight = 76.dp,
                    resetKey = Triple(filter, query, totalCount),
                    emptyContent = {
                        if (totalCount == 0) {
                            EmptyStateView(
                                title = "还没有阅读记录",
                                subtitle = "打开任意作品读上几分钟，这里会自动记录进度与时长",
                            )
                        } else {
                            EmptyStateView(
                                title = "没有匹配的记录",
                                subtitle = "换个筛选条件或关键词试试",
                            )
                        }
                    },
                    itemDivider = { HistoryHairline(eink = true) },
                ) { item ->
                    HistoryRow(
                        item = item,
                        convertT2S = convertT2S,
                        selecting = selecting,
                        checked = historyKey(item) in selectedKeys,
                        onClick = {
                            if (selecting) {
                                viewModel.toggleSelection(historyKey(item))
                            } else {
                                val type = runCatching { ContentType.valueOf(item.contentType) }
                                    .getOrDefault(ContentType.MANGA)
                                onOpenDetail(type, item.pathWord)
                            }
                        },
                        onLongClick = { viewModel.toggleSelection(historyKey(item)) },
                        eink = true,
                    )
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    when {
                        totalCount == 0 -> EmptyStateView(
                            title = "还没有阅读记录",
                            subtitle = "打开任意作品读上几分钟，这里会自动记录进度与时长",
                        )
                        items.isEmpty() -> EmptyStateView(
                            title = "没有匹配的记录",
                            subtitle = "换个筛选条件或关键词试试",
                        )
                        else -> LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
                            items.forEachIndexed { index, entry ->
                                item(key = historyKey(entry)) {
                                    Column {
                                        if (index > 0) HistoryHairline(eink = false)
                                        HistoryRow(
                                            item = entry,
                                            convertT2S = convertT2S,
                                            selecting = selecting,
                                            checked = historyKey(entry) in selectedKeys,
                                            onClick = {
                                                if (selecting) {
                                                    viewModel.toggleSelection(historyKey(entry))
                                                } else {
                                                    val type = runCatching { ContentType.valueOf(entry.contentType) }
                                                        .getOrDefault(ContentType.MANGA)
                                                    onOpenDetail(type, entry.pathWord)
                                                }
                                            },
                                            onLongClick = { viewModel.toggleSelection(historyKey(entry)) },
                                            eink = false,
                                        )
                                    }
                                }
                            }
                            item { Spacer(Modifier.height(24.dp)) }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = { Icon(Icons.Rounded.History, contentDescription = null) },
            title = { Text("删除选中的 ${selectedItems.size} 条记录？") },
            text = { Text("只删除阅读历史，书架、已下载内容、阅读时长统计都不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteItems(selectedItems)
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            },
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            icon = { Icon(Icons.Rounded.History, contentDescription = null) },
            title = { Text("清空全部阅读历史？") },
            text = {
                Text(
                    "将删除 $totalCount 条阅读记录。书架收藏、已下载内容与阅读统计不受影响，" +
                        "但历史里的「读至第几话」会一并清掉。该操作无法撤销。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearHistory()
                }) {
                    Text("确认清空", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }
}

/** 极细横向分隔线：在灰阶下也能悄悄引导视线对应作品与右侧时间信息，不抢内容。 */
@Composable
private fun HistoryHairline(eink: Boolean) {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (eink) 0.42f else 0.5f),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    item: HistoryWithTime,
    convertT2S: Boolean,
    selecting: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    eink: Boolean = false,
) {
    val type = runCatching { ContentType.valueOf(item.contentType) }.getOrDefault(ContentType.MANGA)
    val title = ChineseConverter.toSimplifiedTitle(item.title, convertT2S)
    val chapterName = ChineseConverter.toSimplifiedTitle(item.chapterName, convertT2S)

    ListItem(
        leadingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) {
                    if (eink) {
                        EinkSelectMark(checked = checked, modifier = Modifier.padding(end = 6.dp))
                    } else {
                        Checkbox(checked = checked, onCheckedChange = { onClick() })
                    }
                }
                AsyncImage(
                    model = item.cover,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 44.dp, height = 60.dp)
                        .clip(RoundedCornerShape(6.dp)),
                )
            }
        },
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(
                    "${if (type == ContentType.MANGA) "漫画" else "轻小说"} · 读至 $chapterName",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "首次 ${TimeFormat.dateAuto(item.firstReadAt)}" +
                        " · 上次 ${TimeFormat.dateAuto(item.lastReadAt)}" +
                        " · 累计 ${TimeFormat.duration(item.totalReadMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        trailingContent = if (selecting && checked && !eink) {
            {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else null,
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}
