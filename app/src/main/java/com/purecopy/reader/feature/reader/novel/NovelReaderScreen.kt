package com.purecopy.reader.feature.reader.novel

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.purecopy.reader.core.ui.LocalEinkMode
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.purecopy.reader.core.ui.components.PillFilterChip
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.purecopy.reader.core.cache.DetailCache
import com.purecopy.reader.core.cache.ReaderSessionCache
import com.purecopy.reader.core.time.ReadingTimeTracker
import com.purecopy.reader.core.datastore.AppPreferencesRepository
import com.purecopy.reader.core.datastore.AppSettings
import com.purecopy.reader.core.datastore.NovelPageMode
import com.purecopy.reader.core.datastore.NovelThemePreset
import com.purecopy.reader.core.update.SilentUpdateScheduler
import com.purecopy.reader.core.text.ChineseConverter
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.ErrorRetryView
import com.purecopy.reader.core.ui.ReaderLoadingView
import com.purecopy.reader.data.repository.LibraryRepository
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.NovelBlock
import com.purecopy.reader.domain.model.NovelChapterContent
import com.purecopy.reader.feature.reader.ReaderInteractionGate
import com.purecopy.reader.feature.reader.ReaderPrefetchPolicy
import com.purecopy.reader.feature.reader.preloadNovelImages
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import kotlin.math.abs
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable

data class NovelReaderUiState(
    val isLoading: Boolean = true,
    val content: NovelChapterContent? = null,
    val charOffset: Int = 0,
    val error: String? = null,
)

@HiltViewModel
class NovelReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val libraryRepository: LibraryRepository,
    private val prefs: AppPreferencesRepository,
    private val detailCache: DetailCache,
    private val readingTimeTracker: ReadingTimeTracker,
    private val silentUpdateScheduler: SilentUpdateScheduler,
    private val readerSessionCache: ReaderSessionCache,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NovelReaderUiState())
    val uiState: StateFlow<NovelReaderUiState> = _uiState.asStateFlow()

    val settings: StateFlow<AppSettings> = prefs.settings
        .map { s ->
            // 墨水屏：上下滚动会让整屏反复刷新，改用覆盖翻页（整页换）
            if (!s.einkMode) return@map s
            // 墨水屏：默认纯白纸张（第一个配色），翻页改覆盖翻页
            s.copy(
                novelPageMode = if (s.novelPageMode == NovelPageMode.SCROLL) {
                    NovelPageMode.COVER
                } else {
                    s.novelPageMode
                },
                novelTheme = NovelThemePreset.PAPER,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    private var pathWord: String = ""
    private var workTitle: String = ""
    private var workCover: String = ""

    private var openJob: Job? = null
    private var openGeneration: Int = 0

    // 静默预取下一卷：到本卷末段时后台取好下一卷正文，翻到卷末可即时上屏
    private var prefetchTargetId: String? = null
    private var prefetchJob: Job? = null
    private var prefetchedVolume: NovelChapterContent? = null
    private var prefetchFailedId: String? = null

    fun openVolume(pathWord: String, volumeId: String, title: String, cover: String) {
        this.pathWord = pathWord
        this.workTitle = title
        this.workCover = cover
        // 同类型（轻小说）换另一部作品时清空章节缓存池；同作品内前后翻卷滚动保留最近 3 卷
        readerSessionCache.beginWork(ContentType.NOVEL, pathWord)
        openJob?.cancel()

        // 预取命中：直接上屏，不再经过整屏空白加载态
        val instant = prefetchedVolume?.takeIf { it.volumeId == volumeId }
        if (instant != null) {
            prefetchedVolume = null
            if (prefetchTargetId == volumeId) prefetchTargetId = null
            prefetchJob?.cancel()
            prefetchJob = null
            prefetchFailedId = null
            openGeneration++
            _uiState.update {
                it.copy(
                    isLoading = false,
                    content = instant,
                    charOffset = 0,
                    error = null,
                )
            }
            prefetchFailedId = null
            persistProgress(instant, 0)
            return
        }

        val gen = ++openGeneration
        openJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            val historyDeferred = async {
                runCatching { libraryRepository.getHistoryItem(ContentType.NOVEL, pathWord) }.getOrNull()
            }
            // 若这一卷正在后台预取，等它结束后直接读内存缓存，避免重复下载与解析
            if (prefetchTargetId == volumeId && prefetchJob?.isActive == true) {
                runCatching { prefetchJob?.join() }
            }
            val volumeResult = runCatching {
                libraryRepository.loadNovelVolumeOfflineFirst(pathWord, volumeId)
            }
            val history = historyDeferred.await()
            if (gen != openGeneration) return@launch
            val resumeOffset = if (history?.chapterId == volumeId) history.position else 0

            volumeResult
                .onSuccess { vol ->
                    if (prefetchTargetId == volumeId) {
                        prefetchTargetId = null
                        prefetchedVolume = null
                        prefetchJob = null
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            content = vol,
                            charOffset = resumeOffset,
                            error = null,
                        )
                    }
                    prefetchFailedId = null
                    persistProgress(vol, resumeOffset)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            error = err.localizedMessage ?: "加载轻小说章节失败",
                        )
                    }
                }
        }
    }

    /**
     * 由阅读器按当前页位调用：翻到本卷倒数第 4 页起静默预取下一卷（阈值见 ReaderPrefetchPolicy）。
     */
    fun maybePrefetchNext(currentPage: Int, totalPages: Int) {
        val cur = _uiState.value.content ?: return
        if (!ReaderPrefetchPolicy.shouldPrefetchNovel(currentPage, totalPages)) return
        val nextId = cur.nextVolumeId?.takeIf { it.isNotBlank() } ?: return
        if (nextId == cur.volumeId) return
        if (prefetchTargetId == nextId) {
            if (prefetchJob?.isActive == true || prefetchedVolume?.volumeId == nextId) return
            if (prefetchFailedId == nextId) return
        }
        prefetchJob?.cancel()
        prefetchTargetId = nextId
        prefetchedVolume = null
        prefetchFailedId = null
        val work = pathWord
        prefetchJob = viewModelScope.launch {
            val loaded = runCatching {
                libraryRepository.loadNovelVolumeOfflineFirst(work, nextId)
            }.getOrNull()
            if (prefetchTargetId != nextId) return@launch
            if (loaded != null && !loaded.isLocked && loaded.blocks.isNotEmpty()) {
                prefetchedVolume = loaded
                preloadNovelImages(context, loaded)
            } else {
                prefetchFailedId = nextId
            }
        }
    }

    fun onCharOffsetChanged(offset: Int) {
        val vol = _uiState.value.content ?: return
        val safe = offset.coerceAtLeast(0)
        if (_uiState.value.charOffset == safe) return
        _uiState.update { it.copy(charOffset = safe) }
        persistProgress(vol, safe)
    }

    fun goPrevVolume() {
        val prev = _uiState.value.content?.prevVolumeId ?: return
        openVolume(pathWord, prev, workTitle, workCover)
    }

    fun goNextVolume() {
        val next = _uiState.value.content?.nextVolumeId ?: return
        openVolume(pathWord, next, workTitle, workCover)
    }

    fun updateNovelSettings(
        pageMode: NovelPageMode = settings.value.novelPageMode,
        theme: NovelThemePreset = settings.value.novelTheme,
        fontSizeSp: Float = settings.value.novelFontSizeSp,
        lineHeight: Float = settings.value.novelLineHeightMultiplier,
        paragraphSpacingDp: Float = settings.value.novelParagraphSpacingDp,
        horizontalPaddingDp: Float = settings.value.novelHorizontalPaddingDp,
        useSerifFont: Boolean = settings.value.novelUseSerifFont,
        fontWeight: Int = settings.value.novelFontWeight,
        convertT2S: Boolean = settings.value.novelConvertT2S,
        customFontPath: String = settings.value.novelCustomFontPath,
        volumeKeyTurn: Boolean = settings.value.novelVolumeKeyTurn,
    ) {
        viewModelScope.launch {
            prefs.updateNovelReader(
                pageMode = pageMode,
                theme = theme,
                fontSizeSp = fontSizeSp,
                lineHeight = lineHeight,
                paragraphSpacingDp = paragraphSpacingDp,
                horizontalPaddingDp = horizontalPaddingDp,
                useSerifFont = useSerifFont,
                fontWeight = fontWeight,
                convertT2S = convertT2S,
                customFontPath = customFontPath,
                volumeKeyTurn = volumeKeyTurn,
            )
        }
    }

    private var lastVolume: NovelChapterContent? = null
    private var lastOffset: Int = 0
    private var sessionStartedAt: Long = 0L

    /** 进入阅读器时开始计时：用于详情缓存池的「阅读时长权重」。 */
    fun markSessionStart() {
        if (sessionStartedAt == 0L) sessionStartedAt = SystemClock.elapsedRealtime()
        // 阅读期间的后台静默追更（漫画 + 轻小说，错峰执行）
        silentUpdateScheduler.startSession()
    }

    /** 退出阅读时调用：把当前进度立即落库，并把阅读时长记进缓存池。 */
    fun flushProgress() {
        silentUpdateScheduler.stopSession()
        val startedAt = sessionStartedAt
        if (startedAt > 0L) {
            sessionStartedAt = 0L
            if (pathWord.isNotBlank()) {
                readingTimeTracker.record(
                    type = ContentType.NOVEL,
                    pathWord = pathWord,
                    title = workTitle,
                    cover = workCover,
                    millis = SystemClock.elapsedRealtime() - startedAt,
                )
            }
        }
        val vol = lastVolume ?: return
        if (pathWord.isNotBlank()) {
            detailCache.updateLastReadChapter(
                detailCache.keyOf(ContentType.NOVEL, pathWord),
                vol.volumeId,
            )
        }
        libraryRepository.recordReadProgressAsync(
            type = ContentType.NOVEL,
            pathWord = pathWord,
            title = workTitle,
            cover = workCover,
            chapterId = vol.volumeId,
            chapterName = vol.volumeName,
            position = lastOffset,
        )
    }

    private fun persistProgress(vol: NovelChapterContent, offset: Int) {
        lastVolume = vol
        lastOffset = offset
        viewModelScope.launch {
            libraryRepository.recordReadProgress(
                type = ContentType.NOVEL,
                pathWord = pathWord,
                title = workTitle,
                cover = workCover,
                chapterId = vol.volumeId,
                chapterName = vol.volumeName,
                position = offset,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NovelReaderScreen(
    pathWord: String,
    volumeId: String,
    workTitle: String,
    workCover: String,
    onBack: () -> Unit,
    viewModel: NovelReaderViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    // 全屏阅读：进入就隐藏状态栏，从顶部下滑可临时唤出（普通包与墨水屏一致）
    val readerView = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        val window = (readerView.context as? android.app.Activity)?.window
        val controller = window?.let {
            androidx.core.view.WindowCompat.getInsetsController(it, readerView)
        }
        controller?.let {
            it.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
        onDispose {
            controller?.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
    }

    val scope = rememberCoroutineScope()

    var showControls by remember { mutableStateOf(false) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var showTocSheet by remember { mutableStateOf(false) }
    var zoomedIllustration by remember { mutableStateOf<Any?>(null) }

    // 关闭排版/目录面板时，这一下点击只用于退出面板，不能穿透去点正文（例如打开插图预览）
    val interactionGate = remember { ReaderInteractionGate() }
    val overlayOpen = showTypographySheet || showTocSheet
    val hadOverlay = remember { mutableStateOf(false) }
    LaunchedEffect(overlayOpen) {
        if (overlayOpen) {
            hadOverlay.value = true
            interactionGate.setOverlayOpen(true)
        } else {
            interactionGate.setOverlayOpen(false, suppressAfterClose = hadOverlay.value)
            hadOverlay.value = false
        }
    }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val outFile = File(context.filesDir, "custom_novel_font.ttf")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                viewModel.updateNovelSettings(customFontPath = outFile.absolutePath)
            }
        }
    }

    LaunchedEffect(pathWord, volumeId) {
        viewModel.openVolume(pathWord, volumeId, workTitle, workCover)
    }

    // 退出阅读（返回 / 手势退出 / 页面销毁）时补写进度：此前这条路径没被调用，进度会丢最后一次
    DisposableEffect(Unit) {
        viewModel.markSessionStart()
        onDispose { viewModel.flushProgress() }
    }

    // 墨水屏：强制纯白底 + 纯黑字（预设里的 #1F2329 偏灰，灰度屏上发虚）
    val einkReader = LocalEinkMode.current
    val bgColor = if (einkReader) Color.White else Color(settings.novelTheme.backgroundHex)
    val textColor = if (einkReader) Color.Black else Color(settings.novelTheme.textHex)
    // 字重直接用命名家族构造 Typeface（见 NovelFonts），Compose 的 FontWeight 在 CJK 回退字体上不生效
    val fontFamily = remember(settings.novelUseSerifFont, settings.novelCustomFontPath, settings.novelFontWeight) {
        NovelFonts.family(
            weight = settings.novelFontWeight,
            useSerif = settings.novelUseSerifFont,
            customFontPath = settings.novelCustomFontPath,
        )
    }
    // 章节小标题始终比正文粗：FontFamily(Typeface) 不会响应 Compose 的 fontWeight，需单独构造粗档
    val headingFontFamily = remember(settings.novelUseSerifFont, settings.novelCustomFontPath, settings.novelFontWeight) {
        NovelFonts.family(
            weight = maxOf(NovelFonts.normalize(settings.novelFontWeight), 800),
            useSerif = settings.novelUseSerifFont,
            customFontPath = settings.novelCustomFontPath,
        )
    }

    val rawContent = state.content
    val displayedBlocks = remember(rawContent, settings.novelConvertT2S) {
        val blocks = rawContent?.blocks ?: emptyList()
        if (!settings.novelConvertT2S) blocks
        else blocks.map { b ->
            when (b) {
                is NovelBlock.Heading -> b.copy(title = ChineseConverter.toSimplified(b.title, true))
                is NovelBlock.Paragraph -> b.copy(text = ChineseConverter.toSimplified(b.text, true))
                is NovelBlock.Illustration -> b.copy(caption = ChineseConverter.toSimplified(b.caption, true))
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        val vpWidthDp = maxWidth.value
        val vpHeightDp = maxHeight.value

        val pages = remember(
            displayedBlocks,
            vpWidthDp,
            vpHeightDp,
            settings.novelFontSizeSp,
            settings.novelLineHeightMultiplier,
            settings.novelParagraphSpacingDp,
            settings.novelHorizontalPaddingDp,
        ) {
            NovelPaginator.paginate(
                blocks = displayedBlocks,
                viewportWidthDp = vpWidthDp,
                viewportHeightDp = vpHeightDp,
                fontSizeSp = settings.novelFontSizeSp,
                lineHeightMultiplier = settings.novelLineHeightMultiplier,
                paragraphSpacingDp = settings.novelParagraphSpacingDp,
                horizontalPaddingDp = settings.novelHorizontalPaddingDp,
            )
        }

        // 换卷时重建 pager，避免预取直上时沿用上一卷的页码
        val pagerState = key(rawContent?.volumeId) {
            rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
        }
        val scrollState = rememberLazyListState()
        var currentPageIdx by remember { mutableIntStateOf(0) }

        LaunchedEffect(pages, rawContent?.volumeId) {
            if (pages.isNotEmpty() && settings.novelPageMode != NovelPageMode.SCROLL) {
                val target = NovelPaginator.findPageIndexForOffset(pages, state.charOffset)
                pagerState.scrollToPage(target)
                currentPageIdx = target
                viewModel.maybePrefetchNext(target, pages.size)
            }
        }

        LaunchedEffect(pagerState, pages) {
            if (settings.novelPageMode == NovelPageMode.SCROLL) return@LaunchedEffect
            snapshotFlow { pagerState.currentPage }
                .distinctUntilChanged()
                .collect { pageIdx ->
                    currentPageIdx = pageIdx
                    viewModel.maybePrefetchNext(pageIdx, pages.size)
                    pages.getOrNull(pageIdx)?.let { viewModel.onCharOffsetChanged(it.startCharOffset) }
                }
        }

        fun stepPage(delta: Int) {
            if (settings.novelPageMode == NovelPageMode.SCROLL) {
                val target = (scrollState.firstVisibleItemIndex + delta * 3)
                    .coerceIn(0, (displayedBlocks.size - 1).coerceAtLeast(0))
                scope.launch { scrollState.animateScrollToItem(target) }
                return
            }
            val next = pagerState.currentPage + delta
            when {
                next < 0 -> viewModel.goPrevVolume()
                next >= pages.size -> viewModel.goNextVolume()
                else -> scope.launch { pagerState.animateScrollToPage(next, animationSpec = tween(120)) }
            }
        }

        // Compose 只在获得焦点的节点派发按键事件，这里主动取焦，音量键才会生效
        val keyFocusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) {
            runCatching { keyFocusRequester.requestFocus() }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(keyFocusRequester)
                .focusable()
                .onKeyEvent { event ->
                    if (!interactionGate.allowContentTap()) {
                        false
                    } else if (settings.novelVolumeKeyTurn && event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.VolumeUp -> {
                                stepPage(-1)
                                true
                            }
                            Key.VolumeDown -> {
                                stepPage(1)
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                },
        ) {
            when {
                state.isLoading -> ReaderLoadingView(
                    title = workTitle,
                    subtitle = "正在载入正文…",
                    background = bgColor,
                    contentColor = textColor,
                    animate = !einkReader,
                )
                state.error != null && rawContent == null -> {
                    ErrorRetryView(
                        message = state.error!!,
                        onRetry = { viewModel.openVolume(pathWord, volumeId, workTitle, workCover) },
                    )
                }
                rawContent != null && rawContent.isLocked -> {
                    EmptyStateView(
                        title = "该卷暂被拷贝服务端锁定",
                        subtitle = "请尝试登录拷贝漫画账号、切换大陆/海外线路或开启网络工具箱中的 WebView 兜底解析",
                    )
                }
                rawContent != null && displayedBlocks.isEmpty() -> {
                    EmptyStateView("该卷暂无可显示的正文内容")
                }
                rawContent != null -> {
                    if (settings.novelPageMode == NovelPageMode.SCROLL) {
                        LaunchedEffect(scrollState, pages, rawContent.volumeId, displayedBlocks.size) {
                            snapshotFlow {
                                scrollState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            }
                                .distinctUntilChanged()
                                .collect { lastIdx ->
                                    val blockIdx = lastIdx.coerceIn(0, displayedBlocks.size)
                                    val offset = if (blockIdx >= displayedBlocks.size) {
                                        Int.MAX_VALUE
                                    } else {
                                        blockStartOffset(displayedBlocks, blockIdx)
                                    }
                                    val pageIdx = if (pages.isEmpty()) 0
                                    else NovelPaginator.findPageIndexForOffset(pages, offset)
                                    if (pages.isNotEmpty()) {
                                        viewModel.maybePrefetchNext(pageIdx, pages.size)
                                    }
                                }
                        }
                        LazyColumn(
                            state = scrollState,
                            contentPadding = PaddingValues(
                                start = settings.novelHorizontalPaddingDp.dp,
                                end = settings.novelHorizontalPaddingDp.dp,
                                top = 48.dp,
                                bottom = 64.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(settings.novelParagraphSpacingDp.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectTapGestures(onTap = {
                                        if (interactionGate.allowContentTap()) {
                                            showControls = !showControls
                                        }
                                    })
                                },
                        ) {
                            items(displayedBlocks) { block ->
                                NovelBlockView(
                                    block = block,
                                    textColor = textColor,
                                    fontFamily = fontFamily,
                                    headingFontFamily = headingFontFamily,
                                    fontSizeSp = settings.novelFontSizeSp,
                                    lineHeightMultiplier = settings.novelLineHeightMultiplier,
                                    onZoomImage = { model -> if (interactionGate.allowContentTap()) zoomedIllustration = model },
                                )
                            }
                            item(key = "vol_footer") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 24.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = viewModel::goPrevVolume,
                                        enabled = rawContent.prevVolumeId != null,
                                        modifier = Modifier.weight(1f),
                                    ) { Text("上一卷") }
                                    Button(
                                        onClick = viewModel::goNextVolume,
                                        enabled = rawContent.nextVolumeId != null,
                                        modifier = Modifier.weight(1f),
                                    ) { Text("下一卷") }
                                }
                            }
                        }
                    } else {
                        HorizontalPager(
                            state = pagerState,
                            // 墨水屏：翻页只走点击/按钮，不要滑动
                            userScrollEnabled = !LocalEinkMode.current,
                            modifier = Modifier.fillMaxSize(),
                        ) { pageIndex ->
                            val slice = pages.getOrNull(pageIndex)
                            val pageOffset = (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                            val coverMod = if (settings.novelPageMode == NovelPageMode.COVER) {
                                Modifier.graphicsLayer {
                                    alpha = 1f - (abs(pageOffset) * 0.25f).coerceIn(0f, 0.35f)
                                    shadowElevation = if (pageOffset < 0f) 16f else 0f
                                }
                            } else {
                                Modifier
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(coverMod)
                                    .background(bgColor)
                                    .statusBarsPadding()
                                    .navigationBarsPadding()
                                    .pointerInput(pageIndex) {
                                        detectTapGestures(
                                            onTap = { tap ->
                                                if (interactionGate.allowContentTap()) {
                                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                                    val r = tap.x / w
                                                    when {
                                                        r < 0.30f -> stepPage(-1)
                                                        r > 0.70f -> stepPage(1)
                                                        else -> showControls = !showControls
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    .padding(
                                        horizontal = settings.novelHorizontalPaddingDp.dp,
                                        vertical = 12.dp,
                                    ),
                            ) {
                                Text(
                                    text = ChineseConverter.toSimplified(rawContent.volumeName, settings.convertTraditionalToSimplified),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = textColor.copy(alpha = 0.55f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(10.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(settings.novelParagraphSpacingDp.dp),
                                ) {
                                    slice?.blocks?.forEach { block ->
                                        NovelBlockView(
                                            block = block,
                                            textColor = textColor,
                                            fontFamily = fontFamily,
                                            headingFontFamily = headingFontFamily,
                                            fontSizeSp = settings.novelFontSizeSp,
                                            lineHeightMultiplier = settings.novelLineHeightMultiplier,
                                            onZoomImage = { model -> if (interactionGate.allowContentTap()) zoomedIllustration = model },
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = workTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = textColor.copy(alpha = 0.5f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${pageIndex + 1} / ${pages.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = textColor.copy(alpha = 0.6f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Top HUD
            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(workTitle, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            ChineseConverter.toSimplified(rawContent?.volumeName.orEmpty(), settings.convertTraditionalToSimplified),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!rawContent?.sectionTitles.isNullOrEmpty()) {
                        IconButton(onClick = { showTocSheet = true }) {
                            Icon(Icons.AutoMirrored.Rounded.FormatListBulleted, contentDescription = "卷内目录")
                        }
                    }
                    IconButton(onClick = { showTypographySheet = true }) {
                        Icon(Icons.Rounded.Settings, contentDescription = "排版设置")
                    }
                }
            }

            // Bottom HUD
            AnimatedVisibility(
                visible = showControls && rawContent != null,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    if (settings.novelPageMode != NovelPageMode.SCROLL && pages.size > 1) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${currentPageIdx + 1}", style = MaterialTheme.typography.labelMedium)
                            Slider(
                                value = currentPageIdx.toFloat(),
                                onValueChange = { v ->
                                    val target = v.toInt().coerceIn(0, pages.lastIndex)
                                    currentPageIdx = target
                                    scope.launch { pagerState.scrollToPage(target) }
                                },
                                valueRange = 0f..pages.lastIndex.toFloat(),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp),
                            )
                            Text("${pages.size}", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = viewModel::goPrevVolume, enabled = rawContent?.prevVolumeId != null) {
                            Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                            Text("上一卷")
                        }
                        TextButton(onClick = { showTypographySheet = true }) {
                            Text("排版 / 主题")
                        }
                        TextButton(onClick = viewModel::goNextVolume, enabled = rawContent?.nextVolumeId != null) {
                            Text("下一卷")
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                        }
                    }
                }
            }
        }
    }

    if (showTocSheet && rawContent != null) {
        // 墨水屏：小节目录按页翻，不滚动
        val einkToc = LocalEinkMode.current
        var tocPage by remember { mutableIntStateOf(0) }
        val tocPerPage = 10
        val tocItems = rawContent.sectionTitles
        val tocPages = ((tocItems.size + tocPerPage - 1) / tocPerPage).coerceAtLeast(1)
        val safeTocPage = tocPage.coerceIn(0, tocPages - 1)
        val visibleToc = if (einkToc) tocItems.drop(safeTocPage * tocPerPage).take(tocPerPage) else tocItems
        ModalBottomSheet(onDismissRequest = { showTocSheet = false }) {
            // 弹窗是独立窗口，Activity 的音量键拦截到这里收不到，只能在弹窗内自己接
            val keyRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { keyRequester.requestFocus() } }
            Box(
                Modifier
                    .size(1.dp)
                    .focusRequester(keyRequester)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) {
                            false
                        } else when (event.key) {
                            androidx.compose.ui.input.key.Key.VolumeDown -> {
                                if (safeTocPage < tocPages - 1) tocPage = safeTocPage + 1
                                true
                            }
                            androidx.compose.ui.input.key.Key.VolumeUp -> {
                                if (safeTocPage > 0) tocPage = safeTocPage - 1
                                true
                            }
                            else -> false
                        }
                    },
            )
            Text(
                text = "卷内小节目录",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().height(360.dp),
                userScrollEnabled = !einkToc,
            ) {
                items(visibleToc) { (secTitle, blockIdx) ->
                    ListItem(
                        headlineContent = { Text(ChineseConverter.toSimplified(secTitle, settings.novelConvertT2S)) },
                        modifier = Modifier.clickable {
                            showTocSheet = false
                            val targetBlock = displayedBlocks.getOrNull(blockIdx)
                            val offset = when (targetBlock) {
                                is NovelBlock.Paragraph -> targetBlock.charOffset
                                is NovelBlock.Illustration -> targetBlock.charOffset
                                else -> displayedBlocks.drop(blockIdx)
                                    .firstNotNullOfOrNull { (it as? NovelBlock.Paragraph)?.charOffset } ?: 0
                            }
                            viewModel.onCharOffsetChanged(offset)
                        },
                    )
                    HorizontalDivider()
                }
            }
            if (einkToc) {
                com.purecopy.reader.core.ui.EinkPagerBar(
                    page = safeTocPage,
                    pageCount = tocPages,
                    onPageChange = { tocPage = it },
                )
            }
        }
    }

    if (showTypographySheet) {
        ModalBottomSheet(onDismissRequest = { showTypographySheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 排版项很多，横屏时允许滚动，避免底部按钮被挤出屏幕
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("轻小说排版设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { showTypographySheet = false }) { Text("完成") }
                }

                // Theme presets
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(NovelThemePreset.entries) { preset ->
                        val selected = settings.novelTheme == preset
                        Surface(
                            onClick = { viewModel.updateNovelSettings(theme = preset) },
                            shape = CircleShape,
                            color = Color(preset.backgroundHex),
                            border = BorderStroke(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.4f),
                            ),
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("Aa", color = Color(preset.textHex), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }

                // Page mode
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NovelPageMode.entries.forEach { mode ->
                        PillFilterChip(
                            selected = settings.novelPageMode == mode,
                            onClick = {
                                viewModel.updateNovelSettings(pageMode = mode)
                                // 翻页模式是「提交型」选择，选完就收起面板
                                showTypographySheet = false
                            },
                            label = mode.label,
                        )
                    }
                }

                // Font size
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("字号 ${settings.novelFontSizeSp.toInt()}sp", modifier = Modifier.width(84.dp))
                    Slider(
                        value = settings.novelFontSizeSp,
                        onValueChange = { viewModel.updateNovelSettings(fontSizeSp = it) },
                        valueRange = 13f..30f,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Font weight
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("字重", modifier = Modifier.width(84.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val currentWeight = NovelFonts.normalize(settings.novelFontWeight)
                        NovelFonts.options.forEach { opt ->
                            PillFilterChip(
                                selected = currentWeight == opt.weight,
                                onClick = { viewModel.updateNovelSettings(fontWeight = opt.weight) },
                                label = opt.label,
                                labelContent = {
                                    Text(
                                        opt.label,
                                        fontFamily = NovelFonts.family(opt.weight, settings.novelUseSerifFont, settings.novelCustomFontPath),
                                    )
                                },
                            )
                        }
                    }
                }

                // Line height
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("行距 ${String.format("%.2f", settings.novelLineHeightMultiplier)}", modifier = Modifier.width(84.dp))
                    Slider(
                        value = settings.novelLineHeightMultiplier,
                        onValueChange = { viewModel.updateNovelSettings(lineHeight = it) },
                        valueRange = 1.25f..2.3f,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Horizontal margin
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("边距 ${settings.novelHorizontalPaddingDp.toInt()}dp", modifier = Modifier.width(84.dp))
                    Slider(
                        value = settings.novelHorizontalPaddingDp,
                        onValueChange = { viewModel.updateNovelSettings(horizontalPaddingDp = it) },
                        valueRange = 8f..36f,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Font & T2S
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillFilterChip(
                        selected = !settings.novelUseSerifFont && settings.novelCustomFontPath.isBlank(),
                        onClick = { viewModel.updateNovelSettings(useSerifFont = false, customFontPath = "") },
                        label = "默认黑体",
                    )
                    PillFilterChip(
                        selected = settings.novelUseSerifFont && settings.novelCustomFontPath.isBlank(),
                        onClick = { viewModel.updateNovelSettings(useSerifFont = true, customFontPath = "") },
                        label = "典雅宋体",
                    )
                    OutlinedButton(onClick = { fontPicker.launch(arrayOf("font/*", "application/octet-stream", "*/*")) }) {
                        Icon(Icons.Rounded.FontDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导入 TTF")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("正文实时繁转简")
                    Switch(
                        checked = settings.novelConvertT2S,
                        onCheckedChange = { viewModel.updateNovelSettings(convertT2S = it) },
                    )
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (zoomedIllustration != null) {
        ZoomableIllustrationDialog(
            model = zoomedIllustration!!,
            onDismiss = { zoomedIllustration = null },
        )
    }
}

/** 滚动模式下用「最后一个可见块」的字符偏移换算到分页位置，用于预取阈值判断。 */
private fun blockStartOffset(blocks: List<NovelBlock>, index: Int): Int {
    val block = blocks.getOrNull(index) ?: return Int.MAX_VALUE
    return when (block) {
        is NovelBlock.Paragraph -> block.charOffset
        is NovelBlock.Illustration -> block.charOffset
        is NovelBlock.Heading -> blocks.drop(index + 1).firstNotNullOfOrNull { next ->
            when (next) {
                is NovelBlock.Paragraph -> next.charOffset
                is NovelBlock.Illustration -> next.charOffset
                else -> null
            }
        } ?: Int.MAX_VALUE
    }
}

@Composable
private fun NovelBlockView(
    block: NovelBlock,
    textColor: Color,
    fontFamily: FontFamily,
    headingFontFamily: FontFamily,
    fontSizeSp: Float,
    lineHeightMultiplier: Float,
    onZoomImage: (Any) -> Unit,
) {
    when (block) {
        is NovelBlock.Heading -> {
            Text(
                text = block.title,
                color = textColor,
                fontFamily = headingFontFamily,
                fontSize = (fontSizeSp + 3f).sp,
                lineHeight = ((fontSizeSp + 3f) * 1.4f).sp,
                modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
            )
        }
        is NovelBlock.Paragraph -> {
            Text(
                text = block.text,
                color = textColor,
                fontFamily = fontFamily,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
            )
        }
        is NovelBlock.Illustration -> {
            val model: Any = remember(block.localPath, block.imageUrl) {
                block.localPath?.let { File(it) } ?: block.imageUrl
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AsyncImage(
                    model = model,
                    contentDescription = block.caption.ifBlank { "轻小说插图" },
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onZoomImage(model) },
                )
                if (block.caption.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${block.caption}（点击放大插图）",
                        color = textColor.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun ZoomableIllustrationDialog(
    model: Any,
    onDismiss: () -> Unit,
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 5f)
                        scale = next
                        offset = if (next > 1f) Offset(offset.x + pan.x, offset.y + pan.y) else Offset.Zero
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.5f
                            }
                        },
                    )
                },
        ) {
            AsyncImage(
                model = model,
                contentDescription = "插图全屏预览",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(12.dp),
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = Color.White)
            }
        }
    }
}
