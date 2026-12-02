package com.catmoecircle.areyouok.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 浮层（下拉菜单、触点弹窗）投影的统一口径。
 *
 * 投影是画在卡片边界之外的，而 Compose 的动画层与 Popup / Dialog 窗口都按内容尺寸裁剪：
 * AnimatedVisibility 的淡入、缩放会先把内容渲染进一层与内容等大的离屏缓冲，
 * 没留空间时投影只剩下左右两侧，上下被硬切成一条直边——这就是弹出瞬间
 * 「黑色截断方框」的来源。所以卡片四周必须先让出 [PopupShadowRoom]，再交给动画/窗口。
 */
val PopupShadowRoom: Dp = 20.dp

/** 浮层投影高度：比早期的 18dp 收敛一些，浅色画布上不再糊成一团黑色。 */
val PopupShadowElevation: Dp = 12.dp

/** 输入区菜单与「更多」菜单共用的卡片圆角。 */
val PopupCardShape: Shape = RoundedCornerShape(22.dp)

/**
 * 柔和投影。
 *
 * 不用 `Surface(shadowElevation = …)`：那条路径只能用系统黑，深浅完全交给系统按海拔推算，
 * 18dp 在浅色界面上会压出一圈很重的黑影。这里按明暗主题给低透明度黑色，
 * 观感更接近 Miuix 的轻浮层。
 */
@Composable
fun Modifier.popupShadow(
    shape: Shape = PopupCardShape,
    elevation: Dp = PopupShadowElevation,
): Modifier {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.35f
    return shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (dark) 0.26f else 0.08f),
        spotColor = Color.Black.copy(alpha = if (dark) 0.32f else 0.11f),
    )
}
