package com.catmoecircle.areyouok.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTodo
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
                .padding(vertical = 7.dp),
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
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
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

/** 清单里的一行：状态圆点 + 任务内容（最多两行）。 */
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
                .padding(top = 6.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(todoDotColor(todo)),
        )
        Spacer(Modifier.width(8.dp))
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

/** 状态圆点颜色：进行中用主题色，已完成淡出，待处理用描边色。 */
private fun todoDotColor(todo: SessionTodo): Color = when {
    todo.isInProgress -> Color(0xFF3B7CFF)
    todo.isCompleted -> Color(0xFF8A8F99)
    else -> Color(0xFFB9BEC7)
}

/** 读屏用的状态文案。 */
@Composable
private fun todoStatusLabel(status: String): String = when (status) {
    SessionTodo.STATUS_COMPLETED -> stringResource(R.string.composer_todo_status_completed)
    SessionTodo.STATUS_IN_PROGRESS -> stringResource(R.string.composer_todo_status_in_progress)
    else -> stringResource(R.string.composer_todo_status_pending)
}
