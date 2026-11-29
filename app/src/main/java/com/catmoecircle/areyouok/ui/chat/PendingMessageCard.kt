package com.catmoecircle.areyouok.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.repository.PendingMessage
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Edit

/**
 * 一条「任务完成后发送」的待发送消息，作为 [ComposerTray] 的内容展示。
 *
 * 本身不画背景：底色由托盘提供，输入框盖住托盘底部。
 */
@Composable
fun PendingMessageCard(
    pending: PendingMessage,
    onSendNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    // 一排：左边正文（最多两行），右边「发送 / 修改 / 删除」三个圆按钮。
    Row(
        modifier = modifier
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
            if (pending.text.isNotBlank()) {
                Text(
                    text = pending.text,
                    color = colorScheme.onSurface,
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pending.attachments.isNotEmpty()) {
                Text(
                    text = stringResource(
                        R.string.composer_pending_attachments,
                        pending.attachments.size,
                    ),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        }
        PendingCardAction(
            label = stringResource(R.string.composer_pending_send_now),
            icon = MiuixIcons.Regular.Back,
            tint = colorScheme.primary,
            onClick = onSendNow,
            // Back 图标朝左，顺时针转 90° 变成朝上的「发送」箭头。
            rotation = 90f,
        )
        PendingCardAction(
            label = stringResource(R.string.composer_pending_edit),
            icon = MiuixIcons.Regular.Edit,
            tint = colorScheme.onSurfaceVariant,
            onClick = onEdit,
        )
        PendingCardAction(
            label = stringResource(R.string.composer_pending_delete),
            icon = MiuixIcons.Regular.Delete,
            tint = colorScheme.onSurfaceVariant,
            onClick = onDelete,
        )
    }
}

/** 卡片右上角的小圆形操作按钮（图标 + 语义说明）。 */
@Composable
private fun PendingCardAction(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
    rotation: Float = 0f,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .padding(start = 6.dp)
            .size(26.dp)
            .clip(CircleShape)
            .background(colorScheme.surface.copy(alpha = 0.85f))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .size(14.dp)
                .rotate(rotation),
        )
    }
}
