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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import com.purecopy.reader.core.database.ReadingHistoryEntity
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.ui.LocalAppSnackbar
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 阅读历史二级页。
 *
 * 从「我的」一级页折出来的原因：历史条目一多会把设置项挤到很下面，
 * 而清空又是个不可撤销操作，放在一级页太容易被误触。
 */
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    prefs: AppPreferencesRepository,
) : ViewModel() {

    val history: StateFlow<List<ReadingHistoryEntity>> = libraryRepository.observeHistory(null)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 历史里存的是入库时的原文，展示时按当前开关转换，旧记录也能跟着变 */
    val convertT2S: StateFlow<Boolean> = prefs.settings
        .map { it.convertTraditionalToSimplified }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun deleteItems(items: List<ReadingHistoryEntity>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            items.forEach { item ->
                val type = runCatching { ContentType.valueOf(item.contentType) }.getOrNull() ?: return@forEach
                libraryRepository.deleteHistory(type, item.pathWord)
            }
            _message.value = "已删除 ${items.size} 条阅读记录"
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            libraryRepository.clearHistory()
            _message.value = "阅读历史已清空"
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

private fun historyKey(item: ReadingHistoryEntity) = "${item.contentType}:${item.pathWord}"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val history by viewModel.history.collectAsState()
    val convertT2S by viewModel.convertT2S.collectAsState()
    val message by viewModel.message.collectAsState()
    val snackbar = LocalAppSnackbar.current

    var showClearConfirm by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val selecting = selectedKeys.isNotEmpty()
    val selectedItems = history.filter { historyKey(it) in selectedKeys }

    LaunchedEffect(history) {
        // 选中项被删掉/被新数据替换后自动退出选择态
        val alive = history.map { historyKey(it) }.toSet()
        if (selectedKeys.isNotEmpty() && selectedKeys.intersect(alive).isEmpty()) {
            selectedKeys = emptySet()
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
                navigationIcon = {
                    IconButton(
                        onClick = { if (selecting) selectedKeys = emptySet() else onBack() },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Text(if (selecting) "已选 ${selectedKeys.size} 条" else "阅读历史（${history.size}）")
                },
                actions = {
                    if (selecting) {
                        TextButton(
                            onClick = {
                                val all = history.map { historyKey(it) }.toSet()
                                selectedKeys = if (selectedKeys.size == all.size) emptySet() else all
                            },
                        ) { Text("全选") }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "删除所选")
                        }
                    } else if (history.isNotEmpty()) {
                        IconButton(onClick = { showClearConfirm = true }) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "清空阅读历史")
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (history.isEmpty()) {
                EmptyStateView(
                    title = "还没有阅读记录",
                    subtitle = "打开任意作品读上几页，这里会自动记录进度",
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(history, key = { historyKey(it) }) { item ->
                        val type = runCatching { ContentType.valueOf(item.contentType) }
                            .getOrDefault(ContentType.MANGA)
                        val checked = historyKey(item) in selectedKeys
                        val title = ChineseConverter.toSimplified(item.title, convertT2S)
                        val chapterName = ChineseConverter.toSimplified(item.chapterName, convertT2S)
                        ListItem(
                            leadingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (selecting) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = {
                                                selectedKeys = if (checked) selectedKeys - historyKey(item)
                                                else selectedKeys + historyKey(item)
                                            },
                                        )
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
                            headlineContent = {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            supportingContent = {
                                Text(
                                    "${if (type == ContentType.MANGA) "漫画" else "轻小说"} · 读至 $chapterName",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = if (selecting && checked) {
                                {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else null,
                            modifier = Modifier.combinedClickable(
                                onClick = {
                                    if (selecting) {
                                        selectedKeys = if (checked) selectedKeys - historyKey(item)
                                        else selectedKeys + historyKey(item)
                                    } else {
                                        onOpenDetail(type, item.pathWord)
                                    }
                                },
                                onLongClick = {
                                    selectedKeys = selectedKeys + historyKey(item)
                                },
                            ),
                        )
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = { Icon(Icons.Rounded.History, contentDescription = null) },
            title = { Text("删除选中的 ${selectedItems.size} 条记录？") },
            text = { Text("只删除阅读历史，书架收藏、已下载内容与阅读进度不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteItems(selectedItems)
                    selectedKeys = emptySet()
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
                    "将删除 ${history.size} 条阅读记录。书架收藏、已下载内容与阅读进度不受影响，" +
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
