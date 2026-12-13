package com.purecopy.reader.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.purecopy.reader.core.ui.EinkPagedGrid
import com.purecopy.reader.core.ui.components.EmptyStateView
import com.purecopy.reader.core.ui.components.WorkGridCard
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.HomeSection

/**
 * 墨水屏首页：没有横幅轮播、没有横向滑动、没有惯性滚动。
 *
 * 板块用按钮切换，一屏固定 4×3 = 12 部，用「上一页 / 下一页」整页翻。
 * 数据仍由 [HomeViewModel] 提供，这里只换呈现方式。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EinkHomeFeed(
    sections: List<HomeSection>,
    onOpenDetail: (ContentType, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (sections.isEmpty()) {
        EmptyStateView("暂无首页内容", "回上一页重试，或在网络工具箱切换域名", modifier)
        return
    }
    var sectionIndex by rememberSaveable { mutableStateOf(0) }
    var page by rememberSaveable(sectionIndex) { mutableStateOf(0) }
    val index = sectionIndex.coerceIn(0, sections.lastIndex)
    val section = sections[index]

    Column(modifier.fillMaxSize()) {
        // 板块切换：FlowRow 不滚动，按钮换行排列
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            sections.forEachIndexed { i, s ->
                OutlinedButton(
                    onClick = {
                        if (i != index) {
                            sectionIndex = i
                            page = 0
                        }
                    },
                    enabled = i != index,
                ) {
                    Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        EinkPagedGrid(
            itemCount = section.items.size,
            page = page,
            onPageChange = { page = it },
            modifier = Modifier.fillMaxSize(),
            header = {
                Text(
                    text = "${section.title}（${section.items.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            },
        ) { i ->
            val work = section.items.getOrNull(i) ?: return@EinkPagedGrid
            WorkGridCard(
                work = work,
                onClick = { onOpenDetail(work.contentType, work.pathWord) },
            )
        }
    }
}
