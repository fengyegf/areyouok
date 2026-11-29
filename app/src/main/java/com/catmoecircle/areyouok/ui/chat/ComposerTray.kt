package com.catmoecircle.areyouok.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp

/** 托盘内容：以 Column 方式纵向排列，任何功能（待发送、提示、引用……）都可以放进来。 */
typealias ComposerTrayContent = @Composable ColumnScope.() -> Unit

/** 托盘被输入框盖住的高度：输入框圆角下面那一截。 */
val ComposerTrayOverlap = 22.dp

/** 托盘比输入框左右各收进去的宽度，露出「垫在后面」的层次。 */
private val ComposerTrayInset = 10.dp

private val ComposerTrayShape = RoundedCornerShape(20.dp)

/** 给托盘阴影留出的绘制空间：展开动画会裁剪到内容边界，不留空间阴影会被切掉。 */
private val ComposerTrayShadowRoom = 10.dp

private class TrayContentRef {
    var content: ComposerTrayContent? = null
}

/**
 * 输入框 + 背后托盘的通用容器。
 *
 * 托盘画在输入框下层：顶部露出，底部 [ComposerTrayOverlap] 被输入框盖住；
 * [tray] 为 null 时托盘向下收进输入框背后消失，非 null 时从输入框背后长出来。
 */
@Composable
fun ComposerTrayHost(
    tray: ComposerTrayContent?,
    modifier: Modifier = Modifier,
    composer: @Composable () -> Unit,
) {
    // 收起动画期间 tray 已经是 null，仍要用最后一次的内容把动画播完。
    val ref = remember { TrayContentRef() }
    if (tray != null) ref.content = tray

    Layout(
        modifier = modifier,
        content = {
            Box {
                AnimatedVisibility(
                    visible = tray != null,
                    enter = expandVertically(tween(220), expandFrom = Alignment.Bottom) +
                        fadeIn(tween(160)),
                    exit = shrinkVertically(tween(200), shrinkTowards = Alignment.Bottom) +
                        fadeOut(tween(140)),
                ) {
                    ref.content?.let { content ->
                        Box(
                            modifier = Modifier.padding(
                                start = ComposerTrayShadowRoom,
                                end = ComposerTrayShadowRoom,
                                top = ComposerTrayShadowRoom,
                            ),
                        ) {
                            ComposerTray(content = content)
                        }
                    }
                }
            }
            Box { composer() }
        },
    ) { measurables, constraints ->
        val insetPx = ComposerTrayInset.roundToPx()
        val overlapPx = ComposerTrayOverlap.roundToPx()
        val shadowPx = ComposerTrayShadowRoom.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val composerPlaceable = measurables[1].measure(loose)
        val fullWidth = if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            composerPlaceable.width
        }
        val trayWidth = (fullWidth - insetPx * 2 + shadowPx * 2).coerceAtLeast(0)
        val trayPlaceable = measurables[0].measure(
            loose.copy(minWidth = trayWidth, maxWidth = trayWidth),
        )
        val trayVisible = (trayPlaceable.height - overlapPx).coerceAtLeast(0)
        val width = maxOf(fullWidth, composerPlaceable.width)
        layout(width, trayVisible + composerPlaceable.height) {
            // 先放托盘再放输入框：输入框画在上层，盖住托盘底部。
            // 托盘底边始终落在输入框顶边下方 overlap 处；展开动画初期整块都藏在输入框背后。
            trayPlaceable.place(insetPx - shadowPx, trayVisible + overlapPx - trayPlaceable.height)
            composerPlaceable.place(0, trayVisible)
        }
    }
}

/** 托盘本体：浅灰不透明卡片，底部留出被输入框盖住的那一截。 */
@Composable
fun ComposerTray(
    modifier: Modifier = Modifier,
    content: ComposerTrayContent,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.35f
    val tint = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    // 必须不透明：托盘背后是磨砂模糊层，半透明会透出消息内容。
    val background = tint.compositeOver(colorScheme.surface)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 8.dp,
                shape = ComposerTrayShape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.5f else 0.12f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.5f else 0.14f),
            )
            .clip(ComposerTrayShape)
            .background(background)
            .border(1.dp, colorScheme.outline.copy(alpha = 0.12f), ComposerTrayShape)
            .animateContentSize(tween(200))
            .padding(
                start = 14.dp,
                end = 10.dp,
                top = 6.dp,
                bottom = ComposerTrayOverlap + 4.dp,
            ),
        content = content,
    )
}
