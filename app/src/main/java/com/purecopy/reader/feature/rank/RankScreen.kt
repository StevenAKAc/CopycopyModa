package com.purecopy.reader.feature.rank

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.purecopy.reader.core.ui.components.ContentTypeSegmentedBar
import com.purecopy.reader.core.ui.components.PillFilterChip
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.components.LoadingBox
import com.purecopy.reader.core.ui.components.WorkGridCard
import com.purecopy.reader.domain.model.AudienceType
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.RankDateType
import com.purecopy.reader.domain.model.WorkSummary
import com.purecopy.reader.domain.source.ContentSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import com.purecopy.reader.core.AppEvents
import kotlinx.coroutines.flow.drop

data class RankUiState(
    val contentType: ContentType = ContentType.MANGA,
    val dateType: RankDateType = RankDateType.DAY,
    val audienceType: AudienceType = AudienceType.MALE,
    val items: List<WorkSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class RankViewModel @Inject constructor(
    private val source: ContentSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RankUiState())
    val uiState: StateFlow<RankUiState> = _uiState.asStateFlow()

    init {

        viewModelScope.launch {

            AppEvents.t2sVersion.drop(1).collect { reload() }

        }

    }


    init {
        load(reset = true)
    }

    fun selectType(type: ContentType) {
        if (_uiState.value.contentType == type) return
        _uiState.update { it.copy(contentType = type) }
        load(reset = true)
    }

    fun selectDate(dateType: RankDateType) {
        if (_uiState.value.dateType == dateType) return
        _uiState.update { it.copy(dateType = dateType) }
        load(reset = true)
    }

    fun selectAudience(audience: AudienceType) {
        if (_uiState.value.audienceType == audience) return
        _uiState.update { it.copy(audienceType = audience) }
        load(reset = true)
    }

    fun loadMore() {
        val s = _uiState.value
        if (s.isLoading || s.isLoadingMore || !s.hasMore) return
        load(reset = false)
    }

    fun retry() = load(reset = _uiState.value.items.isEmpty())

    /** 繁简等全局设置变化后重新取一次数据。 */
    fun reload() {
        load(reset = true)
    }

    private fun load(reset: Boolean) {
        val s = _uiState.value
        val offset = if (reset) 0 else s.items.size
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = reset, isLoadingMore = !reset, error = null) }
            runCatching {
                source.getRanks(
                    type = s.contentType,
                    dateType = s.dateType,
                    audienceType = s.audienceType,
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
                        error = err.localizedMessage ?: "排行榜加载失败",
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RankScreen(
    onOpenSearch: (ContentType) -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: RankViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val gridState = rememberLazyGridState()
    val einkMode = com.purecopy.reader.core.ui.LocalEinkMode.current
    var filtersExpanded by remember { mutableStateOf(false) }
    var einkPage by rememberSaveable(state.contentType, state.dateType) { mutableStateOf(0) }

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
                actions = {
                    IconButton(onClick = { onOpenSearch(state.contentType) }) {
                        Icon(Icons.Rounded.Search, contentDescription = "网络搜索")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (einkMode) {
                // 墨水屏：筛选整体向下展开，不做横向滑动
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { filtersExpanded = !filtersExpanded }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "筛选：${state.dateType.label}" +
                            if (state.contentType == ContentType.MANGA) " · ${state.audienceType.label}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(if (filtersExpanded) "收起" else "展开", style = MaterialTheme.typography.labelLarge)
                }
                if (filtersExpanded) {
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        RankDateType.entries.forEach { dt ->
                            PillFilterChip(
                                selected = state.dateType == dt,
                                onClick = { viewModel.selectDate(dt) },
                                label = dt.label,
                            )
                        }
                        if (state.contentType == ContentType.MANGA) {
                            AudienceType.entries.forEach { aud ->
                                FilterChip(
                                    selected = state.audienceType == aud,
                                    onClick = { viewModel.selectAudience(aud) },
                                    label = { Text(aud.label) },
                                )
                            }
                        }
                    }
                }
            } else LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(RankDateType.entries) { dt ->
                    FilterChip(
                        selected = state.dateType == dt,
                        onClick = { viewModel.selectDate(dt) },
                        label = { Text(dt.label) },
                    )
                }
                if (state.contentType == ContentType.MANGA) {
                    items(AudienceType.entries) { aud ->
                        PillFilterChip(
                            selected = state.audienceType == aud,
                            onClick = { viewModel.selectAudience(aud) },
                            label = aud.label,
                        )
                    }
                }
            }

            when {
                state.isLoading -> LoadingBox()
                state.error != null && state.items.isEmpty() -> {
                    ErrorRetryView(message = state.error!!, onRetry = viewModel::retry)
                }
                state.items.isEmpty() -> EmptyStateView("暂无榜单数据")
                einkMode -> {
                    // 墨水屏：按钮整页翻，翻到最后一页时补拉下一批
                    com.purecopy.reader.core.ui.EinkPagedGrid(
                        itemCount = state.items.size,
                        page = einkPage,
                        onPageChange = { page -> einkPage = page },
                        onLastPage = {
                            if (state.hasMore && !state.isLoadingMore) viewModel.loadMore()
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) { index ->
                        val work = state.items.getOrNull(index) ?: return@EinkPagedGrid
                        WorkGridCard(
                            work = work,
                            badgeText = "#${index + 1}",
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
                        itemsIndexed(state.items, key = { _, w -> "${w.contentType}_${w.pathWord}" }) { idx, work ->
                            WorkGridCard(
                                work = work,
                                badgeText = "#${idx + 1}",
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
