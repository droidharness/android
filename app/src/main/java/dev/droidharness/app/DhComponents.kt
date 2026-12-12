package dev.droidharness.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 统一的控件库（Compose 版）。所有页面只用这里的控件，
 * 视觉细节（圆角、描边、间距、禁用态）就不会各写一套。
 */

@Composable
fun DhCard(
    modifier: Modifier = Modifier,
    padding: Dp = LocalDh.current.s3,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalDh.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.shape.lg))
            .background(t.colors.surface)
            .border(1.dp, t.colors.divider, RoundedCornerShape(t.shape.lg))
            .padding(padding),
        content = content,
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    val t = LocalDh.current
    Text(
        text = text,
        modifier = modifier.padding(start = t.s1, top = t.s4, bottom = t.s2),
        color = t.colors.accent,
        fontSize = t.type.section,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
fun DhDivider(modifier: Modifier = Modifier) {
    val t = LocalDh.current
    Box(
        modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(t.colors.divider),
    )
}

/** 主次两种按钮，统一胶囊形与最小点按高度。 */
@Composable
fun DhButton(
    text: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val t = LocalDh.current
    val bg = if (primary) t.colors.accent else t.colors.chipBg
    val fg = if (primary) t.colors.onAccent else t.colors.chipFg
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(t.shape.pill))
            .background(if (enabled) bg else bg.copy(alpha = 0.4f))
            .then(
                if (primary) Modifier
                else Modifier.border(1.dp, t.colors.divider, RoundedCornerShape(t.shape.pill)),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = t.s4, vertical = t.s3),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) fg else fg.copy(alpha = 0.6f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

/** 顶栏上的文字动作（返回 / 设置 / 新建）。 */
@Composable
fun DhTextAction(text: String, onClick: () -> Unit) {
    val t = LocalDh.current
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(t.shape.md))
            .clickable(onClick = onClick)
            .padding(horizontal = t.s3),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = t.colors.accent, fontSize = 15.sp)
    }
}

/** 可选中的胶囊标签。 */
@Composable
fun DhChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val t = LocalDh.current
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(t.shape.pill))
            .background(if (selected) t.colors.accent else t.colors.chipBg)
            .then(
                if (selected) Modifier
                else Modifier.border(1.dp, t.colors.divider, RoundedCornerShape(t.shape.pill)),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = t.s3, vertical = t.s2),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) t.colors.onAccent else t.colors.chipFg,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 一排等宽的可选项。 */
@Composable
fun ChipRow(
    options: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val t = LocalDh.current
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(t.s1)) {
        options.forEachIndexed { index, label ->
            DhChip(
                text = label,
                selected = index == selectedIndex,
                modifier = Modifier.weight(1f),
            ) { onSelect(index) }
        }
    }
}

/** 圆形（或主题指定的圆角方形）头像，中间一个字符。 */
@Composable
fun DhAvatar(
    letter: String,
    color: Color,
    sizeDp: Dp,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val t = LocalDh.current
    val shape = if (t.shape.roundedAvatar) RoundedCornerShape(t.shape.md) else CircleShape
    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(shape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            color = contrastOn(color),
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** 三横线（抽屉入口）。不依赖图标库，直接画。 */
@Composable
fun DhHamburger(onClick: () -> Unit) {
    val t = LocalDh.current
    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(20.dp)) {
            val stroke = 2.dp.toPx()
            val left = 1.dp.toPx()
            val right = size.width - 1.dp.toPx()
            listOf(0f, size.height / 2, size.height).forEachIndexed { i, y ->
                drawLine(
                    color = t.colors.onBg,
                    start = Offset(left, y.coerceIn(0f, size.height)),
                    end = Offset(right, y.coerceIn(0f, size.height)),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** 空态：头像 + 一行标题 + 一行说明。 */
@Composable
fun DhEmptyState(letter: String, color: Color, title: String, hint: String) {
    val t = LocalDh.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        DhAvatar(letter, color, 56.dp, 24.sp)
        Text(
            text = title,
            modifier = Modifier.padding(top = t.s3),
            color = t.colors.onBg,
            fontSize = t.type.title,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = hint,
            modifier = Modifier.padding(top = t.s1),
            color = t.colors.onBgHint,
            fontSize = t.type.section,
        )
    }
}

/** 一行「标题 + 副标题 + ›」，设置一级列表与抽屉历史都用它。 */
@Composable
fun DhListRow(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val t = LocalDh.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = t.s1, vertical = t.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = t.colors.onBg,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    modifier = Modifier.padding(top = 2.dp),
                    color = t.colors.onBgMuted,
                    fontSize = t.type.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}
