package com.purecopy.reader.domain.source

import com.purecopy.reader.domain.model.AudienceType
import com.purecopy.reader.domain.model.ChapterItem
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.CopyUserProfile
import com.purecopy.reader.domain.model.FilterOptions
import com.purecopy.reader.domain.model.FilterParams
import com.purecopy.reader.domain.model.HomeFeed
import com.purecopy.reader.domain.model.MangaChapterContent
import com.purecopy.reader.domain.model.NovelChapterContent
import com.purecopy.reader.domain.model.PagedResult
import com.purecopy.reader.domain.model.RankDateType
import com.purecopy.reader.domain.model.WorkDetail
import com.purecopy.reader.domain.model.WorkSummary

/**
 * Multi-source abstraction layer.
 * PureCopy focuses on CopyManga first, while keeping UI, database, and reader
 * modules decoupled from any single site's protocol.
 */
interface ContentSource {
    val sourceId: String
    val displayName: String

    suspend fun getHome(type: ContentType): HomeFeed
    suspend fun getHomeSectionMore(
        sectionKey: String,
        offset: Int = 0,
        limit: Int = 21,
    ): PagedResult<WorkSummary>
    suspend fun getFilterOptions(type: ContentType): FilterOptions
    suspend fun filterWorks(
        type: ContentType,
        filter: FilterParams,
        offset: Int = 0,
        limit: Int = 21,
    ): PagedResult<WorkSummary>

    suspend fun getRanks(
        type: ContentType,
        dateType: RankDateType,
        audienceType: AudienceType = AudienceType.MALE,
        offset: Int = 0,
        limit: Int = 21,
    ): PagedResult<WorkSummary>

    suspend fun search(
        type: ContentType,
        keyword: String,
        offset: Int = 0,
        limit: Int = 20,
    ): PagedResult<WorkSummary>

    /**
     * @param forceRefresh 跳过书源内部 5 分钟的详情缓存，强制再打一次网络。
     *        详情缓存里缺「最近更新」时用它：否则退出再进来还是同一份精简响应。
     */
    suspend fun getWorkDetail(
        type: ContentType,
        pathWord: String,
        forceRefresh: Boolean = false,
    ): WorkDetail

    suspend fun getChapters(
        type: ContentType,
        pathWord: String,
        groupPathWord: String = "default",
    ): List<ChapterItem>

    suspend fun getMangaChapterContent(
        pathWord: String,
        chapterId: String,
    ): MangaChapterContent

    /**
     * @param rawBody true 时返回未经繁简转换的原文（下载落盘用，导出/阅读时再按开关转换）；
     *         false 时按当前设置转换（在线阅读/预取用）。
     */
    suspend fun getNovelChapterContent(
        pathWord: String,
        volumeId: String,
        rawBody: Boolean = false,
    ): NovelChapterContent

    suspend fun login(
        username: String,
        password: String,
        preferWebChannel: Boolean = true,
    ): CopyUserProfile

    suspend fun verifyToken(token: String): CopyUserProfile

    suspend fun fetchRemoteCollections(
        type: ContentType,
        token: String,
    ): List<WorkSummary>
}
