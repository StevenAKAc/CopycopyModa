package com.purecopy.reader.feature.category

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import com.purecopy.reader.core.AppEvents
import kotlinx.coroutines.flow.drop

data class CategoryUiState(
    val contentType: ContentType = ContentType.MANGA,
    val options: FilterOptions = FilterOptions(),
    /** Issue #10: multiple themes are combined with AND (intersection). */
    val selectedThemes: Set<String> = emptySet(),
    val selectedTop: String = "",
    val selectedOrdering: String = "-popular",
    val items: List<WorkSummary> = emptyList(),
    val isLoading: Boolean = true,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: String? = null,
    /** How many works per tag have been scanned for the multi-tag intersection. */
    val scannedDepth: Int = 0,
)

@HiltViewModel
class CategoryViewModel @Inject constructor(
    private val source: ContentSource,
) : ViewModel() {

    private val _uiState = MutableStateFlow(CategoryUiState())
    val uiState: StateFlow<CategoryUiState> = _uiState.asStateFlow()
    private val optionsCache = mutableMapOf<ContentType, FilterOptions>()

    /**
     * Multi-tag AND (issue #10) is composed locally, because the v3 API only accepts one
     * theme per request. Each selected theme is paged on its own; the visible list is the
     * intersection of everything scanned so far, ordered by the first selected theme.
     */
    private val tagItems = mutableMapOf<String, List<WorkSummary>>()
    private val tagSeen = mutableMapOf<String, MutableSet<String>>()
    private val tagOffset = mutableMapOf<String, Int>()
    private val tagHasMore = mutableMapOf<String, Boolean>()

    init {

        viewModelScope.launch {

            AppEvents.t2sVersion.drop(1).collect { reload() }

        }

    }


    init {
        selectType(ContentType.MANGA)
    }

    fun selectType(type: ContentType) {
        _uiState.update {
            it.copy(
                contentType = type,
                selectedThemes = emptySet(),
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

    /**
     * Tapping "全部" (empty pathWord) clears the selection; tapping any other tag
     * toggles it in/out of the AND set.
     */
    fun toggleTheme(pathWord: String) {
        val current = _uiState.value.selectedThemes
        val next = when {
            pathWord.isBlank() -> emptySet()
            pathWord in current -> current - pathWord
            else -> current + pathWord
        }
        if (next == current) return
        _uiState.update { it.copy(selectedThemes = next) }
        loadPage(reset = true)
    }

    fun clearThemes() {
        if (_uiState.value.selectedThemes.isEmpty()) return
        _uiState.update { it.copy(selectedThemes = emptySet()) }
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

    /** 繁简等全局设置变化后重新取一次数据。 */
    fun reload() {
        loadPage(reset = true)
    }

    private fun loadPage(reset: Boolean) {
        val snapshot = _uiState.value
        val themes = snapshot.selectedThemes.toList()
        if (themes.size > 1) {
            loadIntersection(snapshot, themes, reset)
            return
        }

        val offset = if (reset) 0 else snapshot.items.size
        viewModelScope.launch {
            _uiState.update {
                it.copy(isLoading = reset, isLoadingMore = !reset, error = null)
            }
            runCatching {
                source.filterWorks(
                    type = snapshot.contentType,
                    filter = FilterParams(
                        themes = themes,
                        top = snapshot.selectedTop,
                        ordering = snapshot.selectedOrdering,
                    ),
                    offset = offset,
                    limit = PAGE_SIZE,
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

    private fun loadIntersection(
        snapshot: CategoryUiState,
        themes: List<String>,
        reset: Boolean,
    ) {
        if (reset) {
            tagItems.clear()
            tagSeen.clear()
            tagOffset.clear()
            tagHasMore.clear()
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = reset,
                    isLoadingMore = !reset,
                    error = null,
                    scannedDepth = if (reset) 0 else it.scannedDepth,
                )
            }

            var result: List<WorkSummary> = if (reset) emptyList() else snapshot.items
            var rounds = 0
            runCatching {
                while (rounds < MAX_SCAN_ROUNDS) {
                    rounds++
                    var fetchedAnything = false
                    for (tag in themes) {
                        if (tagHasMore[tag] == false) continue
                        val offset = tagOffset[tag] ?: 0
                        val paged = source.filterWorks(
                            type = snapshot.contentType,
                            filter = FilterParams(
                                themes = listOf(tag),
                                top = snapshot.selectedTop,
                                ordering = snapshot.selectedOrdering,
                            ),
                            offset = offset,
                            limit = PAGE_SIZE,
                        )
                        val seen = tagSeen.getOrPut(tag) { mutableSetOf() }
                        val fresh = paged.items.filter { seen.add(it.pathWord) }
                        tagItems[tag] = (tagItems[tag] ?: emptyList()) + fresh
                        tagOffset[tag] = offset + paged.items.size
                        tagHasMore[tag] = paged.hasMore
                        fetchedAnything = true
                    }
                    if (!fetchedAnything) break

                    val intersection = intersect(themes)
                    val known = result.mapTo(mutableSetOf()) { it.pathWord }
                    val additions = intersection.filter { known.add(it.pathWord) }
                    if (additions.isNotEmpty()) {
                        result = result + additions
                        break
                    }
                    if (tagHasMore.values.none { it }) break
                }
                result to (tagHasMore.values.any { it } to (tagOffset.values.minOrNull() ?: 0))
            }.onSuccess { (merged, extra) ->
                val (more, depth) = extra
                _uiState.update {
                    it.copy(
                        items = merged,
                        hasMore = more,
                        scannedDepth = depth,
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
                        error = err.localizedMessage ?: "加载标签交集失败",
                    )
                }
            }
        }
    }

    /** Order follows the first selected tag, which keeps the list stable across rounds. */
    private fun intersect(themes: List<String>): List<WorkSummary> {
        val primary = tagItems[themes.first()] ?: return emptyList()
        if (themes.size == 1) return primary
        val others = themes.drop(1).map { tag ->
            (tagItems[tag] ?: emptyList()).mapTo(mutableSetOf()) { it.pathWord }
        }
        return primary.filter { work -> others.all { work.pathWord in it } }
    }

    private companion object {
        const val PAGE_SIZE = 21
        /** Safety bound: at most this many page-rounds per user scroll. */
        const val MAX_SCAN_ROUNDS = 6
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CategoryScreen(
    onOpenSearch: (ContentType) -> Unit,
    onOpenDetail: (ContentType, String) -> Unit,
    viewModel: CategoryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val gridState = rememberLazyGridState()
    val einkMode = com.purecopy.reader.core.ui.LocalEinkMode.current
    // 墨水屏：筛选不做横向滑动，点一下整体向下展开（类似番剧软件的筛选面板）
    var filtersExpanded by remember { mutableStateOf(false) }
    var einkPage by rememberSaveable(state.contentType, state.selectedThemes, state.selectedTop) {
        mutableStateOf(0)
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
                val summary = buildList {
                    if (state.selectedThemes.isNotEmpty()) add("题材 ${state.selectedThemes.size}")
                    if (state.selectedTop.isNotBlank()) add("地区 " + state.options.regions.firstOrNull { it.pathWord == state.selectedTop }?.name.orEmpty())
                    add("排序 " + (state.options.orderings.firstOrNull { it.pathWord == state.selectedOrdering }?.name ?: "默认"))
                }.joinToString(" · ")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { filtersExpanded = !filtersExpanded }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("筛选：$summary", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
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
                        state.options.themes.forEach { tag ->
                            val isAll = tag.pathWord.isBlank()
                            FilterChip(
                                selected = if (isAll) state.selectedThemes.isEmpty() else tag.pathWord in state.selectedThemes,
                                onClick = { viewModel.toggleTheme(tag.pathWord) },
                                label = { Text(tag.name) },
                            )
                        }
                        state.options.regions.forEach { tag ->
                            FilterChip(
                                selected = state.selectedTop == tag.pathWord,
                                onClick = { viewModel.selectTop(tag.pathWord) },
                                label = { Text(tag.name) },
                            )
                        }
                        state.options.orderings.forEach { tag ->
                            FilterChip(
                                selected = state.selectedOrdering == tag.pathWord,
                                onClick = { viewModel.selectOrdering(tag.pathWord) },
                                label = { Text(tag.name) },
                            )
                        }
                    }
                }
            } else if (state.options.themes.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.options.themes, key = { "theme_${it.pathWord}_${it.name}" }) { tag ->
                        val isAll = tag.pathWord.isBlank()
                        FilterChip(
                            selected = if (isAll) state.selectedThemes.isEmpty() else tag.pathWord in state.selectedThemes,
                            onClick = { viewModel.toggleTheme(tag.pathWord) },
                            label = { Text(tag.name) },
                        )
                    }
                }
                if (state.selectedThemes.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (state.selectedThemes.size > 1) {
                                "已选 ${state.selectedThemes.size} 个标签 · 交集（同时满足），逐页合并中"
                            } else {
                                "已选 1 个标签"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = viewModel::clearThemes) { Text("清除") }
                    }
                }
            }

            if (!einkMode) LazyRow(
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
                state.items.isEmpty() && !state.isLoadingMore -> {
                    if (state.selectedThemes.size > 1) {
                        EmptyStateView(
                            title = "没有同时满足所选标签的作品",
                            subtitle = "已扫描各标签的热门作品，可以去掉一个标签再试",
                        )
                    } else {
                        EmptyStateView("该分类下暂无作品")
                    }
                }
                einkMode -> {
                    // 墨水屏：按钮整页翻；翻到最后一页时补拉下一批（交集扫描同理）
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
                        } else if (state.hasMore && state.selectedThemes.size > 1) {
                            // Intersection pages are merged locally, so expose an explicit
                            // "scan deeper" action instead of relying on scroll alone.
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = "已扫描每个标签前 ${state.scannedDepth} 部作品，" +
                                            "交集按所选标签的排名顺序合并",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    TextButton(onClick = viewModel::loadMore) {
                                        Text("继续扫描更多交集")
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
