package com.purecopy.reader.core.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.purecopy.reader.domain.model.ContentType
import com.purecopy.reader.domain.model.WorkSummary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContentTypeSegmentedBar(
    selected: ContentType,
    onSelect: (ContentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        ContentType.MANGA to "漫画",
        ContentType.NOVEL to "轻小说",
    )
    val eink = com.purecopy.reader.core.ui.LocalEinkMode.current
    SingleChoiceSegmentedButtonRow(modifier = modifier.width(172.dp)) {
        options.forEachIndexed { index, (type, label) ->
            val isSelected = selected == type
            SegmentedButton(
                selected = isSelected,
                onClick = { onSelect(type) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                // 墨水屏：选中项反白（黑底白字），未选中白底黑框——灰阶下也能一眼分辨
                colors = if (eink) {
                    SegmentedButtonDefaults.colors(
                        activeContainerColor = Color.Black,
                        activeContentColor = Color.White,
                        activeBorderColor = Color.Black,
                        inactiveContainerColor = Color.White,
                        inactiveContentColor = Color.Black,
                        inactiveBorderColor = Color(0xFF6B6B6B),
                    )
                } else {
                    SegmentedButtonDefaults.colors()
                },
                icon = {},
                label = {
                    Text(
                        label,
                        maxLines = 1,
                        softWrap = false,
                        fontWeight = if (eink && isSelected) FontWeight.Bold else FontWeight.Normal,
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WorkGridCard(
    work: WorkSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    showUpdateDot: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    /** 批量选择模式下的选中态（描边 + 左上角勾选圆标） */
    selected: Boolean = false,
    /** 批量选择模式：墨水屏下未选中的卡片也显示空心圆框，明确提示可点选 */
    selectionMode: Boolean = false,
) {
    val eink = com.purecopy.reader.core.ui.LocalEinkMode.current
    val placeholderColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val placeholderPainter = remember(placeholderColor) { ColorPainter(placeholderColor) }
    var loadFailed by remember(work.cover) { mutableStateOf(false) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            // 墨水屏：卡片填满整行高度，避免行内留下一条空白
            .then(if (eink) Modifier.fillMaxHeight() else Modifier)
            .then(
                if (selected) {
                    Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(10.dp),
                    )
                } else {
                    Modifier
                },
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        ),
    ) {
        Column(modifier = if (eink) Modifier.fillMaxSize() else Modifier) {
            Box(
                // 墨水屏：图片吃掉「行高 − 文字块」的剩余高度（整页 4×3 才放得下），
                // 普通包仍按封面比例排，卡片高度由内容决定
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (eink) Modifier.weight(1f) else Modifier.aspectRatio(0.73f))
                    .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)),
            ) {
                // AsyncImage instead of SubcomposeAsyncImage: the subcompose-based variant
                // costs a layout+measure pass per list item and was the main cause of the
                // low frame rate while scrolling the grid-heavy pages (issue #4).
                AsyncImage(
                    model = work.cover,
                    contentDescription = work.title,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    // 墨水屏：封面直接压成灰度，彩色会糊成脏灰
                    colorFilter = if (eink) com.purecopy.reader.core.ui.EinkGrayscale else null,
                    placeholder = placeholderPainter,
                    error = placeholderPainter,
                    onSuccess = { loadFailed = false },
                    onError = { loadFailed = true },
                    modifier = Modifier.fillMaxSize(),
                )

                // The plain AsyncImage API has no subcomposable error slot, so the
                // "broken image" hint is drawn as an overlay instead (tinted properly,
                // otherwise it is invisible on the dark theme).
                if (loadFailed) {
                    Icon(
                        imageVector = Icons.Rounded.BrokenImage,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                if (badgeText != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                if (showUpdateDot) {
                    Badge(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp),
                        containerColor = MaterialTheme.colorScheme.error,
                    ) {
                        Text("更")
                    }
                }

                if (selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(5.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "已选中",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                } else if (eink && selectionMode) {
                    // 墨水屏批量选择：未选中卡片左上角给空心圆提示，选中后变实心黑底白勾
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(5.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .border(1.5.dp, Color.Black, CircleShape),
                    )
                }

                val caption = work.lastChapterName ?: work.statusDisplay
                if (caption.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                                )
                            )
                            .padding(horizontal = 5.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp)) {
                Text(
                    text = work.title,
                    // 墨水屏：书名放大到正文号，远看也能分辨
                    style = if (eink) MaterialTheme.typography.bodyMedium
                    else MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (work.authors.isNotEmpty()) {
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = work.authors.joinToString(" / "),
                        style = if (eink) MaterialTheme.typography.labelMedium
                        else MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
fun ErrorRetryView(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "加载失败",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("重试")
        }
    }
}

@Composable
fun EmptyStateView(
    title: String,
    subtitle: String = "",
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
        )
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
