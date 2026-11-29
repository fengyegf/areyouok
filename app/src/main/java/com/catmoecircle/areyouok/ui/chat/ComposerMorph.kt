package com.catmoecircle.areyouok.ui.chat

/**
 * 输入框「胶囊 ↔ 卡片」展开进度在方向翻转时的保护。
 *
 * 进度本身逐帧跟随软键盘高度（当前高度 ÷ 完全展开高度）：键盘上升时卡片同步长高、
 * 下降时同步收窄，与系统键盘动画共用同一条时间线。
 *
 * 但收起动画跑到一半时用户又点回输入框，键盘会掉头向上，而系统可能还有一两帧
 * 沿用上一段收起动画的高度。照抄这几帧，卡片就会「先继续下掉一截、再升回来」，
 * 看起来像上下两段动画在打架。这里只加一条约束：键盘正在向上动画期间，进度不允许回退。
 *
 * 键盘真正开始收起后（目标高度回到 0）保护自动失效，进度继续跟随键盘，
 * 因此不会把卡片卡在半空。
 */
internal fun composerMorphOnReversal(
    raw: Float,
    previous: Float,
    imeBottom: Int,
    imeTargetBottom: Int,
): Float = if (imeTargetBottom > imeBottom && raw < previous) previous else raw

/** 判断进度是否真的在动：小于这个浮点容差的变化视为同一帧，避免动画抖帧时来回切换。 */
internal const val ComposerMorphEpsilon = 0.0005f

/**
 * 有草稿时输入框宽度应该停在收起还是展开的尺寸。
 *
 * 宽度逐帧插值时，文字可用宽度每帧都跟着变，多行草稿会逐帧重新折行，
 * 看起来就像有一个字一个字打出来的打字机效果。所以有草稿时方向一确认就把宽度切到终点：
 * 收起瞬间收窄、展开瞬间撑满；高度仍然跟随键盘，不会和键盘动画脱节。
 *
 * 返回 `null` 表示跟随逐帧插值（空草稿保留原来的平滑形变）；
 * 返回 0f / 1f 表示直接用收起 / 展开尺寸。
 *
 * 结果锁存到下一次方向反转：键盘动画掉帧、某帧进度没变时宽度不会来回跳。
 */
internal fun composerWidthTargetNext(
    hasContent: Boolean,
    morph: Float,
    previous: Float,
    current: Float?,
): Float? = when {
    !hasContent -> null
    morph > previous + ComposerMorphEpsilon -> 1f
    morph < previous - ComposerMorphEpsilon -> 0f
    morph <= 0f -> 0f
    morph >= 1f -> 1f
    else -> current
}

/**
 * 发送键的纵向落点：0f = 顶、0.5f = 内容区正中、1f = 底（底部操作行）。
 *
 * 有草稿时底部操作行常驻，rowProgress = 1 让发送键单独站在一排、文字全在它上方，
 * 点选文字时不会误触；空草稿时 rowProgress 随「胶囊 → 卡片」进度从 0 到 1，
 * 发送键就从胶囊正中滑到底部操作行。
 */
internal fun composerActionVerticalFraction(rowProgress: Float): Float = 0.5f + 0.5f * rowProgress

/**
 * 键盘收起完成后，至少等这么久再决定是否清焦点。
 *
 * 取值覆盖一次键盘收起动画（约 250–350ms）：收起途中点回输入框时，键盘需要时间重新出现，
 * 提前清焦点会把这次弹出掐掉。
 */
internal const val ComposerImeFocusGraceMs = 600L

/**
 * 键盘收起后是否应该释放输入框焦点。
 *
 * 只处理「用户按返回键/手势收起键盘」：键盘不可见、目标高度也是 0。
 * 键盘目标高度不为 0 说明它正在重新弹出，这时清焦点会把刚发起的弹出掐掉，
 * 表现为键盘弹出一半又掉回去的抽搐。
 */
internal fun shouldReleaseComposerFocus(
    focused: Boolean,
    imeVisible: Boolean,
    imeTargetBottom: Int,
): Boolean = focused && !imeVisible && imeTargetBottom == 0
