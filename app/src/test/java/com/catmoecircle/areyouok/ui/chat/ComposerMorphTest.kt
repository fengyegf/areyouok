package com.catmoecircle.areyouok.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 输入框展开进度在「收起途中又点回输入框」时不能继续倒退，焦距释放也不能抢走刚发起的弹出。 */
class ComposerMorphTest {

    private val tolerance = 0.0001f

    @Test
    fun `rising keyboard holds progress instead of letting it fall again`() {
        // 收起动画跑到一半（0.42），键盘开始回升但系统还上报了一帧 0.30：保持 0.42。
        val morph = composerMorphOnReversal(
            raw = 0.30f,
            previous = 0.42f,
            imeBottom = 300,
            imeTargetBottom = 900,
        )

        assertEquals(0.42f, morph, tolerance)
    }

    @Test
    fun `rising keyboard follows progress once it moves forward`() {
        val morph = composerMorphOnReversal(
            raw = 0.61f,
            previous = 0.42f,
            imeBottom = 549,
            imeTargetBottom = 900,
        )

        assertEquals(0.61f, morph, tolerance)
    }

    @Test
    fun `collapsing keyboard follows progress without holding`() {
        // 真正收起时（目标高度 0）不做保护，卡片继续跟着键盘回落。
        val morph = composerMorphOnReversal(
            raw = 0.30f,
            previous = 0.42f,
            imeBottom = 300,
            imeTargetBottom = 0,
        )

        assertEquals(0.30f, morph, tolerance)
    }

    @Test
    fun `settled keyboard follows progress without holding`() {
        val morph = composerMorphOnReversal(
            raw = 0.55f,
            previous = 0.42f,
            imeBottom = 500,
            imeTargetBottom = 500,
        )

        assertEquals(0.55f, morph, tolerance)
    }

    @Test
    fun `focus is released only when the keyboard is really gone`() {
        assertTrue(shouldReleaseComposerFocus(focused = true, imeVisible = false, imeTargetBottom = 0))
        assertFalse(shouldReleaseComposerFocus(focused = true, imeVisible = false, imeTargetBottom = 900))
        assertFalse(shouldReleaseComposerFocus(focused = true, imeVisible = true, imeTargetBottom = 0))
        assertFalse(shouldReleaseComposerFocus(focused = false, imeVisible = false, imeTargetBottom = 0))
    }

    @Test
    fun `draft makes the collapse width jump to the collapsed size`() {
        // 收起第一帧：有草稿，直接切到收起尺寸，文字只重排一次。
        val target = composerWidthTargetNext(
            hasContent = true,
            morph = 0.74f,
            previous = 1f,
            current = null,
        )
        assertNotNull(target)
        assertEquals(0f, target!!, tolerance)
        // 动画掉帧、进度暂时没变时保持锁存，宽度不会跳回去再跳回来。
        val stalled = composerWidthTargetNext(
            hasContent = true,
            morph = 0.74f,
            previous = 0.74f,
            current = 0f,
        )
        assertNotNull(stalled)
        assertEquals(0f, stalled!!, tolerance)
    }

    @Test
    fun `draft also makes the expansion width jump to the expanded size`() {
        val target = composerWidthTargetNext(
            hasContent = true,
            morph = 0.10f,
            previous = 0f,
            current = 0f,
        )
        assertNotNull(target)
        assertEquals(1f, target!!, tolerance)
    }

    @Test
    fun `empty draft still animates the width with the keyboard`() {
        assertNull(
            composerWidthTargetNext(hasContent = false, morph = 0.74f, previous = 1f, current = 0f),
        )
    }

    @Test
    fun `settled composer keeps its own end width`() {
        val collapsed = composerWidthTargetNext(
            hasContent = true,
            morph = 0f,
            previous = 0f,
            current = null,
        )
        assertNotNull(collapsed)
        assertEquals(0f, collapsed!!, tolerance)

        val expanded = composerWidthTargetNext(
            hasContent = true,
            morph = 1f,
            previous = 1f,
            current = null,
        )
        assertNotNull(expanded)
        assertEquals(1f, expanded!!, tolerance)
    }

    @Test
    fun `send button gets its own bottom row while there is a draft`() {
        // rowProgress = 1：发送键落在底部操作行，文字全在它上方。
        assertEquals(1f, composerActionVerticalFraction(rowProgress = 1f), tolerance)
        // 空草稿收起：胶囊正中；展开后滑到底部操作行。
        assertEquals(0.5f, composerActionVerticalFraction(rowProgress = 0f), tolerance)
        assertEquals(0.75f, composerActionVerticalFraction(rowProgress = 0.5f), tolerance)
    }
}
