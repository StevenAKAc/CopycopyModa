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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.ui.components.ContentTypeSegmentedBar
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
                source.search(s.contentType, s.query.trim(), offset = offset, limit = 20)
            }.onSuccess { paged ->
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
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val keyboard = LocalSoftwareKeyboardController.current
    val gridState = rememberLazyGridState()

    LaunchedEffect(initialType) {
        viewModel.initType(initialType)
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

            when {
                !state.hasSearched -> EmptyStateView("输入关键词搜索", "支持切换漫画与轻小说搜索")
                state.isLoading -> LoadingBox()
                state.error != null && state.items.isEmpty() -> {
                    ErrorRetryView(message = state.error!!, onRetry = viewModel::submitSearch)
                }
                state.items.isEmpty() -> EmptyStateView("没有找到相关作品", "试试换个关键词或繁体/简体写法")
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
