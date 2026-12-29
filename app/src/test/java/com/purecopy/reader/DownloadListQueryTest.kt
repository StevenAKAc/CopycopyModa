package com.purecopy.reader

import com.purecopy.reader.core.database.DownloadTaskEntity
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.feature.download.DownloadListQuery
import com.purecopy.reader.feature.download.DownloadSort
import com.purecopy.reader.feature.download.DownloadWorkGroup
import org.junit.Assert.assertEquals
import org.junit.Test

/** 下载列表的本地搜索 / 类型筛选 / 排序，必须与网络搜索相互独立。 */
class DownloadListQueryTest {

    private fun task(title: String, chapter: String, type: ContentType, at: Long) = DownloadTaskEntity(
        taskId = "$title-$chapter",
        contentType = type.name,
        pathWord = title,
        workTitle = title,
        cover = "",
        chapterId = chapter,
        chapterName = chapter,
        status = "COMPLETED",
        createdAt = at,
    )

    private fun group(
        title: String,
        type: ContentType,
        chapters: List<String>,
        size: Long,
        at: Long,
    ): DownloadWorkGroup {
        val tasks = chapters.mapIndexed { i, c -> task(title, c, type, at + i) }
        return DownloadWorkGroup(
            key = title,
            title = title,
            contentLabel = type.name,
            contentType = type,
            pathWord = title,
            tasks = tasks,
            completedCount = tasks.size,
            failedCount = 0,
            sizeBytes = size,
            latestAt = at,
        )
    }

    private val data = listOf(
        group("败北女角", ContentType.NOVEL, listOf("第一卷", "第二卷"), 500, 300),
        group("脑洞学生会", ContentType.MANGA, listOf("第01话", "第02话"), 900, 200),
        group("魅魔小姐", ContentType.MANGA, listOf("第01话"), 300, 100),
    )

    @Test
    fun filtersByTypeOnly() {
        val novels = DownloadListQuery.filterAndSort(data, "", ContentType.NOVEL, DownloadSort.RECENT)
        assertEquals(listOf("败北女角"), novels.map { it.title })
        val all = DownloadListQuery.filterAndSort(data, "", null, DownloadSort.RECENT)
        assertEquals(3, all.size)
    }

    @Test
    fun searchMatchesTitleAndChapterName() {
        // 命中章节名也能把整部作品捞出来
        val byChapter = DownloadListQuery.filterAndSort(data, "第02话", null, DownloadSort.RECENT)
        assertEquals(listOf("脑洞学生会"), byChapter.map { it.title })
        val byTitle = DownloadListQuery.filterAndSort(data, "魅魔", null, DownloadSort.RECENT)
        assertEquals(listOf("魅魔小姐"), byTitle.map { it.title })
    }

    @Test
    fun directionToggleReversesOrder() {
        val desc = DownloadListQuery.filterAndSort(data, "", null, DownloadSort.SIZE, ascending = false)
        val asc = DownloadListQuery.filterAndSort(data, "", null, DownloadSort.SIZE, ascending = true)
        assertEquals(desc.map { it.title }, asc.map { it.title }.reversed())
    }

    @Test
    fun sortsByRecentNameSizeChapters() {
        assertEquals(
            listOf("败北女角", "脑洞学生会", "魅魔小姐"),
            DownloadListQuery.filterAndSort(data, "", null, DownloadSort.RECENT).map { it.title },
        )
        assertEquals(
            listOf("脑洞学生会", "败北女角", "魅魔小姐"),
            DownloadListQuery.filterAndSort(data, "", null, DownloadSort.SIZE).map { it.title },
        )
        assertEquals(
            listOf("败北女角", "脑洞学生会", "魅魔小姐"),
            DownloadListQuery.filterAndSort(data, "", null, DownloadSort.CHAPTERS).map { it.title },
        )
    }

    @Test
    fun nameSortUsesChinesePinyinOrderNotUnicodeCodepoint() {
        val titles = listOf("香蕉", "苹果", "阿狸", "中国", "白色", "测试")
        val groups = titles.mapIndexed { i, t ->
            group(t, ContentType.MANGA, listOf("第01话"), 100, 1_000L + i)
        }
        val asc = DownloadListQuery.filterAndSort(groups, "", null, DownloadSort.NAME, ascending = true)
            .map { it.title }
        // 拼音首字母/拼写顺序：a(阿) < bai(白) < ce(测) < ping(苹) < xiang(香) < zhong(中)
        assertEquals(listOf("阿狸", "白色", "测试", "苹果", "香蕉", "中国"), asc)
        val desc = DownloadListQuery.filterAndSort(groups, "", null, DownloadSort.NAME, ascending = false)
            .map { it.title }
        assertEquals(asc.reversed(), desc)
    }

    @Test
    fun otherSortModesRemainByTimeSizeAndChapterCount() {
        val recent = DownloadListQuery.filterAndSort(data, "", null, DownloadSort.RECENT, ascending = false)
        assertEquals(listOf(300L, 200L, 100L), recent.map { it.latestAt })
        val sizeAsc = DownloadListQuery.filterAndSort(data, "", null, DownloadSort.SIZE, ascending = true)
        assertEquals(listOf(300L, 500L, 900L), sizeAsc.map { it.sizeBytes })
        val chaptersDesc = DownloadListQuery.filterAndSort(data, "", null, DownloadSort.CHAPTERS, ascending = false)
        assertEquals(listOf(2, 2, 1), chaptersDesc.map { it.tasks.size })
    }

    @Test
    fun nameSortHandlesPolyphonicPhrasesAndTraditionalTitles() {
        val titles = listOf("轉生", "重生", "長生", "系統", "香蕉", "魔法", "魅魔", "測試", "阿狸")
        val groups = titles.mapIndexed { i, t ->
            group(t, ContentType.MANGA, listOf("第01话"), 100, 2_000L + i)
        }
        val sorted = DownloadListQuery.filterAndSort(groups, "", null, DownloadSort.NAME, ascending = true)
            .map { it.title }
        assertEquals(
            listOf("阿狸", "測試", "長生", "重生", "魅魔", "魔法", "系統", "香蕉", "轉生"),
            sorted,
        )
    }
}
