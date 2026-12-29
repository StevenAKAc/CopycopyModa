package com.purecopy.reader.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.AppEvents
import com.purecopy.reader.core.ui.components.ContentTypeSegmentedBar
import com.purecopy.reader.core.ui.components.PillFilterChip
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.components.LoadingBox
import com.purecopy.reader.core.ui.components.WorkGridCard
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkSummary
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import com.purecopy.reader.domain.model.PagedResult

data class SearchUiState(
    val contentType: ContentType = ContentType.MANGA,
    val query: String = "",
    val hasSearched: Boolean = false,
    val items: List<WorkSummary> = emptyList(),
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    /** 精准：只保留「标题或作者与关键词完全一致」的结果；模糊：书源原样返回 */
    val exactMatch: Boolean = false,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val source: ContentSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    /** 正在进行的搜索：新搜索会取消上一次，避免旧结果回来覆盖新结果。 */
    private var searchJob: Job? = null

    /** 首页结果缓存：重复搜同一个词时先出结果，再决定是否需要回源。 */
    private val firstPageCache = mutableMapOf<String, PagedResult<WorkSummary>>()

    init {
        viewModelScope.launch {
            AppEvents.t2sVersion.drop(1).collect {
                // 结果标题是按旧开关/旧词库转换过的：清缓存并按当前开关重搜
                firstPageCache.clear()
                if (_uiState.value.hasSearched && _uiState.value.query.isNotBlank()) submitSearch()
            }
        }
    }

    fun initType(type: ContentType) {
        if (!_uiState.value.hasSearched && _uiState.value.query.isEmpty()) {
            _uiState.update { it.copy(contentType = type) }
        }
    }

    fun updateQuery(q: String) {
        _uiState.update { it.copy(query = q) }
    }

    fun selectType(type: ContentType) {
        if (_uiState.value.contentType == type) return
        _uiState.update { it.copy(contentType = type) }
        if (_uiState.value.query.isNotBlank()) submitSearch()
    }

    /** 从详情页作者名跳进来时，直接把关键词填好并搜索 */
    fun seedQuery(q: String) {
        val keyword = q.trim()
        if (keyword.isEmpty()) return
        if (_uiState.value.query == keyword && _uiState.value.hasSearched) return
        _uiState.update { it.copy(query = keyword) }
        submitSearch()
    }

    fun setExactMatch(enabled: Boolean) {
        if (_uiState.value.exactMatch == enabled) return
        _uiState.update { it.copy(exactMatch = enabled, items = emptyList(), hasMore = false) }
        if (_uiState.value.hasSearched && _uiState.value.query.isNotBlank()) submitSearch()
    }

    private fun normalizeForSearch(raw: String): String =
        raw.lowercase().replace(" ", "").replace("　", "").trim()

    private fun matchesExact(item: WorkSummary, keyword: String): Boolean {
        val needle = normalizeForSearch(keyword)
        if (needle.isEmpty()) return true
        if (normalizeForSearch(item.title) == needle) return true
        return item.authors.any { normalizeForSearch(it) == needle }
    }

    fun submitSearch() {
        val q = _uiState.value.query.trim()
        if (q.isEmpty()) return
        load(reset = true)
    }

    fun loadMore() {
        val s = _uiState.value
        if (s.isLoading || s.isLoadingMore || !s.hasMore) return
        load(reset = false)
    }

    private fun load(reset: Boolean) {
        val s = _uiState.value
        val offset = if (reset) 0 else s.items.size
        val cacheKey = "${s.contentType.name}:${s.query.trim()}"
        if (reset) {
            searchJob?.cancel()
            firstPageCache[cacheKey]?.let { cached ->
                _uiState.update {
                    it.copy(items = cached.items, hasMore = cached.hasMore, hasSearched = true)
                }
            }
        }
        searchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    hasSearched = true,
                    isLoading = reset,
                    isLoadingMore = !reset,
                    error = null,
                )
            }
            runCatching {
                // 精准模式多要一些，尽可能在一页里凑出全等匹配
                source.search(
                    s.contentType,
                    s.query.trim(),
                    offset = offset,
                    limit = if (s.exactMatch) 40 else 20,
                )
            }.onSuccess { pagedRaw ->
                val paged = if (s.exactMatch) {
                    pagedRaw.copy(items = pagedRaw.items.filter { matchesExact(it, s.query) })
                } else {
                    pagedRaw
                }
                if (reset) {
                    if (firstPageCache.size >= 20) firstPageCache.clear()
                    firstPageCache[cacheKey] = paged
                }
                _uiState.update { cur ->
                    val merged = if (reset) paged.items else (cur.items + paged.items).distinctBy { it.pathWord }
                    cur.copy(
                        items = merged,
                        hasMore = paged.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        error = null,
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        error = err.localizedMessage ?: "搜索失败",
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    initialType: ContentType,
    onBack: () -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    initialKeyword: String = "",
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val einkMode = com.purecopy.reader.core.ui.LocalEinkMode.current
    // 绑在「搜索条件」上而不是结果列表上：补拉下一页后列表换了实例，页码不能跟着归零
    var einkPage by rememberSaveable(state.query, state.contentType, state.exactMatch) { mutableStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val gridState = rememberLazyGridState()

    LaunchedEffect(initialType, initialKeyword) {
        viewModel.initType(initialType)
        if (initialKeyword.isNotBlank()) viewModel.seedQuery(initialKeyword)
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && lastVisible >= total - 6
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) viewModel.loadMore()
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
                    ContentTypeSegmentedBar(
                        selected = state.contentType,
                        onSelect = viewModel::selectType,
                    )
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = viewModel::updateQuery,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = {
                        Text(if (state.contentType == ContentType.MANGA) "搜索漫画名或作者..." else "搜索轻小说书名...")
                    },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.updateQuery("") }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "清空")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        keyboard?.hide()
                        viewModel.submitSearch()
                    }),
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        keyboard?.hide()
                        viewModel.submitSearch()
                    },
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "开始搜索")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PillFilterChip(
                    selected = state.exactMatch,
                    onClick = { viewModel.setExactMatch(!state.exactMatch) },
                    label = "精准匹配",
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (state.exactMatch) {
                        "仅保留标题或作者与关键词完全一致的作品"
                    } else {
                        "书源模糊匹配（推荐）"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            when {
                !state.hasSearched -> EmptyStateView("输入关键词搜索", "支持切换漫画与轻小说搜索")
                state.isLoading -> LoadingBox()
                state.error != null && state.items.isEmpty() -> {
                    ErrorRetryView(message = state.error!!, onRetry = viewModel::submitSearch)
                }
                state.items.isEmpty() -> EmptyStateView("没有找到相关作品", "试试换个关键词或繁体/简体写法")
                einkMode -> {
                    // 墨水屏：搜索结果整页翻，翻到最后一页再补拉
                    com.purecopy.reader.core.ui.EinkPagedGrid(
                        itemCount = state.items.size,
                        page = einkPage,
                        onPageChange = { einkPage = it },
                        onLastPage = {
                            if (state.hasMore && !state.isLoadingMore) viewModel.loadMore()
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) { index ->
                        val work = state.items.getOrNull(index) ?: return@EinkPagedGrid
                        WorkGridCard(
                            work = work,
                            onClick = { onOpenDetail(work.contentType, work.pathWord) },
                        )
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 94.dp),
                        state = gridState,
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.items, key = { "${it.contentType}_${it.pathWord}" }) { work ->
                            WorkGridCard(
                                work = work,
                                onClick = { onOpenDetail(work.contentType, work.pathWord) },
                            )
                        }
                        if (state.isLoadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    CircularProgressIndicator()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
