package com.purecopy.reader.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.purecopy.reader.core.ui.LocalEinkMode

/** 跑道形（两端半圆的胶囊）——非分类筛选标签与非文件夹按钮统一使用。 */
val CapsuleShape: Shape = RoundedCornerShape(percent = 50)

/**
 * 统一筛选标签（跑道形胶囊）。
 *
 * 仅「分类」页与书架文件夹栏的筛选标签保留原方角样式；其余页面的筛选标签都走这里。
 * 墨水屏下选中黑底白字加粗、未选中白底黑框，灰阶下一眼可辨。
 */
@Composable
fun PillFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    labelContent: (@Composable () -> Unit)? = null,
) {
    val eink = LocalEinkMode.current
    if (eink) {
        FilterChip(
            selected = selected,
            onClick = onClick,
            shape = CapsuleShape,
            label = {
                if (labelContent != null) {
                    labelContent()
                } else {
                    Text(
                        text = label,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color.White,
                labelColor = Color.Black,
                selectedContainerColor = Color.Black,
                selectedLabelColor = Color.White,
                disabledContainerColor = Color.White,
                disabledLabelColor = Color(0xFF8A8A8A),
            ),
            border = BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) Color.Black else Color(0xFF555555),
            ),
            modifier = modifier,
        )
    } else {
        FilterChip(
            selected = selected,
            onClick = onClick,
            shape = CapsuleShape,
            label = {
                if (labelContent != null) {
                    labelContent()
                } else {
                    Text(label, maxLines = 1)
                }
            },
            modifier = modifier,
        )
    }
}

/**
 * 统一按钮（跑道形胶囊）。
 *
 * - [primary] 主操作：实心（普通模式主题主色 / 墨水屏纯黑底白字）；
 * - 次操作：浅底（普通模式）/ 白底黑框（墨水屏）；
 * - [danger] 危险操作：普通模式红字，墨水屏仍为黑白高对比；
 * - [compact] 用于底栏「全选 / 完成」这类小按钮。
 */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    compact: Boolean = false,
    height: Dp = if (compact) 36.dp else 44.dp,
) {
    val eink = LocalEinkMode.current
    val container = when {
        !eink -> if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh
        !enabled -> Color.White
        primary -> Color.Black
        else -> Color.White
    }
    val content = when {
        !eink -> when {
            primary -> MaterialTheme.colorScheme.onPrimary
            danger -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurface
        }
        !enabled -> Color(0xFF8A8A8A)
        primary -> Color.White
        else -> Color.Black
    }
    val borderColor = when {
        !eink -> if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        !enabled -> Color(0xFFB0B0B0)
        primary -> Color.Black
        else -> Color.Black
    }
    val borderWidth = if (eink) 1.5.dp else 1.dp
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CapsuleShape,
        color = container,
        contentColor = content,
        border = BorderStroke(borderWidth, borderColor),
        modifier = modifier.height(height),
    ) {
        Row(
            modifier = Modifier
                .fillMaxHeight()
                .padding(horizontal = if (compact) 10.dp else 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
                Spacer(Modifier.width(if (compact) 4.dp else 5.dp))
            }
            Text(
                text = text,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                fontWeight = if (eink) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 批量选择底栏：书架 / 下载管理 / 历史等批量环境统一复用。
 *
 * 墨水屏下为固定白底 + 黑色顶线、无阴影；普通模式为浅色底栏。上行状态和次级操作（全选/完成），
 * 下行主要操作。
 */
@Composable
fun SelectionBar(
    title: String,
    subtitle: String?,
    headerActions: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
) {
    val eink = LocalEinkMode.current
    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (eink) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (eink) Color.Black else MaterialTheme.colorScheme.onSurface,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (eink) Color(0xFF333333) else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                headerActions()
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
    if (eink) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White),
        ) {
            HorizontalDivider(thickness = 1.dp, color = Color.Black)
            content()
        }
    } else {
        Surface(tonalElevation = 3.dp) {
            content()
        }
    }
}

/** 墨水屏选择圆标：未选空心黑框、已选黑底白勾（与书架卡片的选择标记一致）。 */
@Composable
fun EinkSelectMark(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (checked) Color.Black else Color.White)
            .border(1.5.dp, Color.Black, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "已选中",
                tint = Color.White,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}
