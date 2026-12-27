package com.catmoecircle.areyouok.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTask
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTree
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Tasks

/**
 * 输入框托盘里的时间线进度条（对齐桌面端 `TaskDock`）。
 *
 * 只占一排：任务树标题 + 四段进度条 + 百分比 + 进入看板的箭头。
 * 与 TodoCard / GoalCard 一样不画背景，底色由 [ComposerTray] 提供；
 * 点击整行打开右上角「更多」里的时间线看板（任务树根页）。
 */
@Composable
fun TimelineProgressCard(
    tree: SessionTimelineTree,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val overall = remember(tree.tasks) {
        TimelineProgress.measureAll(tree.tasks, withParts = true)[null]
    }
    val progress = overall?.progress ?: 0.0
    val status = overall?.status ?: SessionTimelineTask.STATUS_PENDING
    val percent = TimelineProgress.formatProgress(progress)
    val openLabel = stringResource(R.string.timeline_dock_open)
    val description = stringResource(R.string.timeline_dock_semantics, tree.title, percent)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    onClickLabel = openLabel,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { contentDescription = description }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Regular.Tasks,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = tree.title,
                color = colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(0.95f),
            )
            Spacer(Modifier.width(8.dp))
            TimelineProgressBar(
                parts = overall?.parts,
                fallbackProgress = progress,
                status = status,
                modifier = Modifier
                    .weight(1.15f)
                    .height(8.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$percent%",
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                textAlign = TextAlign.End,
                modifier = Modifier.width(54.dp),
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
