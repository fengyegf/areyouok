package com.catmoecircle.areyouok.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionGoal
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Pause
import top.yukonga.miuix.kmp.icon.extended.Play
import top.yukonga.miuix.kmp.icon.extended.Send

/**
 * 输入框托盘里的「进行中的目标」卡片（DSH `goal` 投影）。
 *
 * 与 [PendingMessageCard] 同一个托盘容器：本身不画背景，底色由 [ComposerTray] 提供。
 * 只占一排：前置 [MiuixIcons.Regular.Send] 图标 + 目标正文（单行省略），点卡片向上
 * 弹出 [GoalActionMenu]。`phase == complete` 的目标不会传进来（调用方已过滤）。
 */
@Composable
fun GoalCard(
    goal: SessionGoal,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val objective = goal.objective.trim()
    val actionLabel = stringResource(R.string.composer_goal_actions)
    // 视觉上只有一排内容；读屏保留状态前缀（进行中 / 已暂停 / 受阻）。
    val spoken = goalPhaseLabel(goal) + if (objective.isEmpty()) "" else "，$objective"
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = actionLabel, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MiuixIcons.Regular.Send,
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = objective,
            color = colorScheme.onSurface,
            fontSize = 15.sp,
            lineHeight = 19.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 目标的内联编辑态（点「编辑目标」后，卡片原地变成可编辑输入框）。
 *
 * 外观参考桌面端目标编辑条：浅色底 + 主题色描边，右侧「保存 / 取消」两个圆按钮；
 * 正文最多 5 行，超出在框内滚动。进入编辑即自动聚焦并弹出键盘。
 */
@Composable
fun GoalEditCard(
    objective: String,
    onObjectiveChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colorScheme.surface)
            .border(1.dp, colorScheme.primary.copy(alpha = 0.72f), shape)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = objective,
            onValueChange = onObjectiveChange,
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester),
            textStyle = TextStyle(
                color = colorScheme.onSurface,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            ),
            cursorBrush = SolidColor(colorScheme.primary),
            maxLines = 5,
            decorationBox = { inner ->
                Box {
                    if (objective.isEmpty()) {
                        Text(
                            text = stringResource(R.string.composer_goal_edit_hint),
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 15.sp,
                        )
                    }
                    inner()
                }
            },
        )
        GoalEditAction(
            label = stringResource(R.string.composer_goal_save),
            icon = MiuixIcons.Regular.Ok,
            tint = colorScheme.primary,
            enabled = objective.isNotBlank(),
            onClick = onSave,
        )
        GoalEditAction(
            label = stringResource(R.string.composer_goal_cancel),
            icon = MiuixIcons.Regular.Close,
            tint = colorScheme.onSurfaceVariant,
            enabled = true,
            onClick = onCancel,
        )
    }
}

/** 内联编辑框右侧的圆按钮（图标 + 语义说明）。 */
@Composable
private fun GoalEditAction(
    label: String,
    icon: ImageVector,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .padding(start = 2.dp)
            .size(30.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 目标操作菜单（点托盘卡片后向上弹出）。
 *
 * 行顺序与桌面端一致：编辑目标 / 暂停目标或恢复目标 / 删除目标；
 * 删除用 error 色文案，提醒这是破坏性操作（真正删除前还有确认框）。
 */
@Composable
fun GoalActionMenu(
    goal: SessionGoal,
    onEdit: () -> Unit,
    onTogglePause: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    ComposerMenuCard(modifier = modifier) {
        ComposerMenuRow(
            label = stringResource(R.string.composer_goal_edit),
            description = null,
            selected = false,
            onClick = onEdit,
            leadingIcon = MiuixIcons.Regular.Edit,
        )
        ComposerMenuRow(
            label = stringResource(
                if (goal.isResumable) R.string.composer_goal_resume else R.string.composer_goal_pause,
            ),
            description = null,
            selected = false,
            onClick = onTogglePause,
            leadingIcon = if (goal.isResumable) MiuixIcons.Regular.Play else MiuixIcons.Regular.Pause,
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 6.dp),
            color = colorScheme.outline.copy(alpha = 0.16f),
        )
        ComposerMenuRow(
            label = stringResource(R.string.composer_goal_clear),
            description = null,
            selected = false,
            onClick = onClear,
            leadingIcon = MiuixIcons.Regular.Delete,
            labelColorOverride = colorScheme.error,
        )
    }
}

/**
 * 暂停 / 删除目标前的确认框（与「完全权限」确认框同一个视觉语言）。
 *
 * 暂停可逆但会立刻停止自动续行；删除会清空当前目标，所以两者都先确认再下发。
 */
@Composable
fun GoalConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    destructive: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colorScheme.surface,
            contentColor = colorScheme.onSurface,
            shadowElevation = 24.dp,
        ) {
            Column(modifier = Modifier.padding(22.dp)) {
                Text(
                    text = title,
                    color = colorScheme.onSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(12.dp))
                Text(
                    text = body,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.size(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.composer_goal_cancel))
                    }
                    TextButton(onClick = onConfirm) {
                        Text(
                            text = confirmLabel,
                            color = if (destructive) colorScheme.error else colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/** 卡片/读屏用的状态文案：只按 `phase` 区分（active / paused / blocked）。 */
@Composable
private fun goalPhaseLabel(goal: SessionGoal): String = when (goal.phase) {
    SessionGoal.PHASE_PAUSED -> stringResource(R.string.composer_goal_paused)
    SessionGoal.PHASE_BLOCKED -> stringResource(R.string.composer_goal_blocked)
    else -> stringResource(R.string.composer_goal_active)
}
