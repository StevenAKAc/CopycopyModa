package com.purecopy.reader.domain.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class ContentType {
    MANGA,
    NOVEL,
}

@Serializable
enum class RankDateType(val apiValue: String, val label: String) {
    DAY("day", "日榜"),
    WEEK("week", "周榜"),
    MONTH("month", "月榜"),
    TOTAL("total", "总榜"),
}

@Serializable
enum class AudienceType(val apiValue: String, val label: String) {
    MALE("male", "男频"),
    FEMALE("female", "女频"),
}

@Serializable
data class TagItem(
    val name: String,
    val pathWord: String,
    val count: Int = 0,
)

@Immutable
@Serializable
data class WorkSummary(
    val sourceId: String = "copymanga",
    val contentType: ContentType,
    val pathWord: String,
    val uuid: String = "",
    val title: String,
    val cover: String,
    val brief: String = "",
    val authors: List<String> = emptyList(),
    val popular: Int = 0,
    val updatedAt: String = "",
    val lastChapterName: String? = null,
    val lastChapterId: String? = null,
    val statusDisplay: String = "",
)

@Serializable
data class HomeSection(
    val key: String = "",
    val title: String,
    val items: List<WorkSummary>,
)

@Serializable
data class HomeFeed(
    val banners: List<WorkSummary> = emptyList(),
    val sections: List<HomeSection> = emptyList(),
)

@Serializable
data class FilterOptions(
    val themes: List<TagItem> = emptyList(),
    val regions: List<TagItem> = listOf(
        TagItem("全部", ""),
        TagItem("已完结", "finish"),
        TagItem("韩漫", "korea"),
        TagItem("美漫", "west"),
    ),
    val orderings: List<TagItem> = listOf(
        TagItem("最热门", "-popular"),
        TagItem("最新更新", "-datetime_updated"),
        TagItem("热度升序", "popular"),
    ),
)

data class FilterParams(
    /**
     * Theme filter. The CopyManga v3 API supports a single theme per request, so only
     * the first entry is applied server side; multi-tag AND (issue #10) is resolved by
     * intersecting paged results in [com.purecopy.reader.feature.category.CategoryViewModel].
     */
    val themes: List<String> = emptyList(),
    val top: String = "",
    val ordering: String = "-popular",
)

@Serializable
data class PagedResult<T>(
    val items: List<T>,
    val total: Int,
    val offset: Int,
    val limit: Int,
) {
    val hasMore: Boolean get() = items.isNotEmpty() && offset + items.size < total
}

@Serializable
data class ChapterGroupMeta(
    val pathWord: String,
    val name: String,
    val count: Int = 0,
)

@Serializable
data class WorkDetail(
    val sourceId: String = "copymanga",
    val contentType: ContentType,
    val pathWord: String,
    val uuid: String = "",
    val title: String,
    val alias: String = "",
    val cover: String,
    val brief: String = "",
    val authors: List<TagItem> = emptyList(),
    val themes: List<TagItem> = emptyList(),
    val statusDisplay: String = "",
    val regionDisplay: String = "",
    val popular: Int = 0,
    val updatedAt: String = "",
    val lastChapterName: String? = null,
    val lastChapterId: String? = null,
    val groups: List<ChapterGroupMeta> = listOf(ChapterGroupMeta("default", "默认")),
    val isLocked: Boolean = false,
)

@Serializable
data class ChapterItem(
    val id: String,
    val name: String,
    val index: Int = 0,
    val size: Int = 0,
    val groupPathWord: String = "default",
    val prevId: String? = null,
    val nextId: String? = null,
    val updatedAt: String = "",
)

@Serializable
data class MangaPage(
    val index: Int,
    val imageUrl: String,
    val localPath: String? = null,
)

@Serializable
data class MangaChapterContent(
    val chapterId: String,
    val chapterName: String,
    val prevChapterId: String? = null,
    val nextChapterId: String? = null,
    val isLongStrip: Boolean = false,
    val pages: List<MangaPage> = emptyList(),
)

@Serializable
sealed interface NovelBlock {
    @Serializable
    data class Heading(val title: String, val sectionIndex: Int) : NovelBlock

    @Serializable
    data class Paragraph(val text: String, val charOffset: Int) : NovelBlock

    @Serializable
    data class Illustration(
        val imageUrl: String,
        val localPath: String? = null,
        val caption: String = "",
        val charOffset: Int = 0,
    ) : NovelBlock
}

@Serializable
data class NovelChapterContent(
    val volumeId: String,
    val volumeName: String,
    val prevVolumeId: String? = null,
    val nextVolumeId: String? = null,
    val blocks: List<NovelBlock> = emptyList(),
    val sectionTitles: List<Pair<String, Int>> = emptyList(),
    val isLocked: Boolean = false,
    val rawEncoding: String = "utf-8",
)

@Serializable
data class CopyUserProfile(
    val token: String,
    val userId: String = "",
    val username: String = "",
    val nickname: String = "",
    val avatar: String = "",
)
