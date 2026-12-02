package com.catmoecircle.areyouok.ui.chat

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTodo
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.ListView

/** 展开后的任务清单最大高度（超出在卡片内滚动，避免把输入框顶出屏幕）。 */
private val TodoListMaxHeight = 168.dp

/**
 * 输入框托盘里的「任务」卡片（DSH `todos` 投影，对齐桌面端 TodoPanel）。
 *
 * 收起到一排：清单图标 + 「任务」+ 进度摘要（如「2 已完成 · 1 进行中」）+ 展开箭头；
 * 点整行展开/收起，展开后逐条列出状态圆点 + 任务内容。
 * 与目标卡片一样不画背景，底色由 [ComposerTray] 提供。
 */
@Composable
fun TodoCard(
    todos: List<SessionTodo>,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (todos.isEmpty()) return
    val colorScheme = MaterialTheme.colorScheme
    val title = stringResource(R.string.composer_todo_title)
    val progress = todoProgressLabel(todos)
    val actionLabel = stringResource(
        if (expanded) R.string.composer_todo_collapse else R.string.composer_todo_expand,
    )
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onToggle)
                .semantics { contentDescription = "$title，$progress" }
                // 收起状态只占「文字高度 + 一点上下留白」，托盘整体也跟着往下收，
                // 不要把一整行撑得又高又松。
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Regular.ListView,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                color = colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = progress,
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // ChevronForward 默认朝右：收起时顺时针转 90° 朝下，展开时逆时针转 90° 朝上。
            val chevronRotation by animateFloatAsState(
                targetValue = if (expanded) -90f else 90f,
                label = "todoChevron",
            )
            Icon(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(chevronRotation),
            )
        }
        // 卡片贴着输入框、整块靠屏幕底边：只让「高度」变，标题和列表在同一个布局里
        // 一起被顶着直上直下，不再让标题和内容各走各的（那就是之前的分层动画）。
        // 时长按条数递增（每条 22ms），长短不同的清单是同一个「抽」的速度。
        val listDuration = (todos.size.coerceAtMost(12) * 22 + 130).coerceIn(170, 340)
        RevealVertically(visible = expanded, durationMillis = listDuration) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = TodoListMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 6.dp),
            ) {
                todos.forEach { todo -> TodoRow(todo) }
            }
        }
    }
}

/** 清单里的一行：状态指示 + 任务内容（最多两行）。 */
@Composable
private fun TodoRow(todo: SessionTodo) {
    val colorScheme = MaterialTheme.colorScheme
    val statusLabel = todoStatusLabel(todo.status)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, top = 3.dp, bottom = 3.dp)
            .semantics { contentDescription = "$statusLabel，${todo.content}" },
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 5.dp)
                .size(TodoStatusSlot),
            contentAlignment = Alignment.Center,
        ) {
            when {
                // 已完成：实心绿点；进行中：转圈；待处理：灰色圆点（对齐 DSH 桌面端）。
                todo.isCompleted -> TodoDot(TodoDoneColor)
                todo.isInProgress -> CircularProgressIndicator(
                    modifier = Modifier.size(TodoStatusSlot),
                    color = colorScheme.onSurfaceVariant,
                    strokeWidth = 1.5.dp,
                    trackColor = colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
                )
                else -> TodoDot(TodoPendingColor)
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = todo.content,
            color = if (todo.isCompleted) colorScheme.onSurfaceVariant else colorScheme.onSurface,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 进度摘要：与桌面端一致，只拼非零段（已完成 · 进行中 · 待处理）。 */
@Composable
private fun todoProgressLabel(todos: List<SessionTodo>): String {
    val done = todos.count { it.isCompleted }
    val active = todos.count { it.isInProgress }
    val pending = todos.size - done - active
    val parts = buildList {
        if (done > 0) add(stringResource(R.string.composer_todo_done, done))
        if (active > 0) add(stringResource(R.string.composer_todo_active, active))
        if (pending > 0) add(stringResource(R.string.composer_todo_pending, pending))
    }
    return parts.joinToString(" · ")
}

/** 已完成任务的绿点（对齐 DSH 桌面端 `#22C55E`）。 */
private val TodoDoneColor = Color(0xFF22C55E)

/** 待处理任务的灰色圆点（与 DSH 桌面端一致）。 */
private val TodoPendingColor = Color(0xFFB9BEC7)

/** 状态指示占位宽度：圆点 7dp，进行中的转圈比它略大，统一按 10dp 排版。 */
private val TodoStatusSlot = 10.dp

/** 实心圆点。 */
@Composable
private fun TodoDot(color: Color) {
    Box(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color),
    )
}

/**
 * 只做「高度」的展开/收起，内容贴顶摆放、按自身底边裁掉多余部分。
 *
 * 卡片整体贴着屏幕底边，所以高度长多少，标题和列表就一起被顶上去多少：
 * 两段动画方向、速度完全一致，不会再出现「标题往上、内容往下」的分层错位。
 * 收起时同理，高度缩多少，两者一起往下退回输入框那一侧。
 */
@Composable
private fun RevealVertically(
    visible: Boolean,
    durationMillis: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis, easing = FastOutSlowInEasing),
        label = "todoReveal",
    )
    val collapsed = progress <= 0f
    Layout(
        content = content,
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            // 收起到底时把整段从读屏焦点里拿掉，避免念出看不见的清单。
            .then(if (collapsed) Modifier.clearAndSetSemantics {} else Modifier),
    ) { measurables, constraints ->
        val placeable = measurables.firstOrNull()?.measure(
            constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity),
        )
        val width = placeable?.width ?: constraints.minWidth
        val height = placeable?.let { (it.height * progress).roundToInt() } ?: 0
        layout(width, height) {
            placeable?.place(0, 0)
        }
    }
}

/** 读屏用的状态文案。 */
@Composable
private fun todoStatusLabel(status: String): String = when (status) {
    SessionTodo.STATUS_COMPLETED -> stringResource(R.string.composer_todo_status_completed)
    SessionTodo.STATUS_IN_PROGRESS -> stringResource(R.string.composer_todo_status_in_progress)
    else -> stringResource(R.string.composer_todo_status_pending)
}
