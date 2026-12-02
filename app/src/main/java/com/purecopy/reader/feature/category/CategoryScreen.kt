package com.purecopy.reader.feature.category

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.purecopy.reader.domain.model.FilterOptions
import com.purecopy.reader.domain.model.FilterParams
import com.purecopy.reader.domain.model.WorkSummary
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class CategoryUiState(
    val contentType: ContentType = ContentType.MANGA,
    val options: FilterOptions = FilterOptions(),
    val selectedTheme: String = "",
    val selectedTop: String = "",
    val selectedOrdering: String = "-popular",
    val items: List<WorkSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class CategoryViewModel @Inject constructor(
    private val source: ContentSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CategoryUiState())
    val uiState: StateFlow<CategoryUiState> = _uiState.asStateFlow()
    private val optionsCache = mutableMapOf<ContentType, FilterOptions>()

    init {
        selectType(ContentType.MANGA)
    }

    fun selectType(type: ContentType) {
        _uiState.update {
            it.copy(
                contentType = type,
                selectedTheme = "",
                selectedTop = "",
                selectedOrdering = "-popular",
                items = emptyList(),
                isLoading = true,
                error = null,
            )
        }
        viewModelScope.launch {
            val opts = optionsCache[type] ?: runCatching { source.getFilterOptions(type) }
                .onSuccess { optionsCache[type] = it }
                .getOrDefault(FilterOptions())
            _uiState.update { it.copy(options = opts) }
            loadPage(reset = true)
        }
    }

    fun selectTheme(pathWord: String) {
        if (_uiState.value.selectedTheme == pathWord) return
        _uiState.update { it.copy(selectedTheme = pathWord) }
        loadPage(reset = true)
    }

    fun selectTop(pathWord: String) {
        if (_uiState.value.selectedTop == pathWord) return
        _uiState.update { it.copy(selectedTop = pathWord) }
        loadPage(reset = true)
    }

    fun selectOrdering(ordering: String) {
        if (_uiState.value.selectedOrdering == ordering) return
        _uiState.update { it.copy(selectedOrdering = ordering) }
        loadPage(reset = true)
    }

    fun loadMore() {
        val s = _uiState.value
        if (s.isLoading || s.isLoadingMore || !s.hasMore) return
        loadPage(reset = false)
    }

    fun retry() = loadPage(reset = _uiState.value.items.isEmpty())

    private fun loadPage(reset: Boolean) {
        val s = _uiState.value
        val offset = if (reset) 0 else s.items.size
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = reset,
                    isLoadingMore = !reset,
                    error = null,
                )
            }
            runCatching {
                source.filterWorks(
                    type = s.contentType,
                    filter = FilterParams(
                        theme = s.selectedTheme,
                        top = s.selectedTop,
                        ordering = s.selectedOrdering,
                    ),
                    offset = offset,
                    limit = 21,
                )
            }.onSuccess { paged ->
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
                        error = err.localizedMessage ?: "加载分类列表失败",
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryScreen(
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: CategoryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val gridState = rememberLazyGridState()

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
            if (state.options.themes.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.options.themes, key = { "theme_${it.pathWord}_${it.name}" }) { tag ->
                        FilterChip(
                            selected = state.selectedTheme == tag.pathWord,
                            onClick = { viewModel.selectTheme(tag.pathWord) },
                            label = { Text(tag.name) },
                        )
                    }
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.options.regions.size > 1) {
                    items(state.options.regions, key = { "top_${it.pathWord}" }) { tag ->
                        FilterChip(
                            selected = state.selectedTop == tag.pathWord,
                            onClick = { viewModel.selectTop(tag.pathWord) },
                            label = { Text(tag.name) },
                        )
                    }
                }
                items(state.options.orderings, key = { "ord_${it.pathWord}" }) { tag ->
                    FilterChip(
                        selected = state.selectedOrdering == tag.pathWord,
                        onClick = { viewModel.selectOrdering(tag.pathWord) },
                        label = { Text(tag.name) },
                    )
                }
            }

            when {
                state.isLoading -> LoadingBox()
                state.error != null && state.items.isEmpty() -> {
                    ErrorRetryView(message = state.error!!, onRetry = viewModel::retry)
                }
                state.items.isEmpty() -> EmptyStateView("该分类下暂无作品")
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
