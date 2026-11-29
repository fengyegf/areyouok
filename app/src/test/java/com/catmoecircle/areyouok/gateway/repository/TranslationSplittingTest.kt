package com.catmoecircle.areyouok.gateway.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 思考链分段纯函数：段落边界 / 上限 / 代理对 / 空段 / 流式未完成尾段。 */
class TranslationSplittingTest {

    private fun texts(
        text: String,
        running: Boolean = false,
        maxChars: Int = DEFAULT_TRANSLATION_MAX_CHARS,
    ): List<String> = reasoningFragments(text, running = running, maxChars = maxChars).map { it.text }

    @Test
    fun `blank text yields no fragments`() {
        assertTrue(reasoningFragments("", running = false).isEmpty())
        assertTrue(reasoningFragments("   \n\n  \n ", running = false).isEmpty())
    }

    @Test
    fun `short text stays a single complete fragment`() {
        val fragments = reasoningFragments("hello world", running = false, maxChars = 100)
        assertEquals(listOf("hello world"), fragments.map { it.text })
        assertTrue(fragments.single().complete)
    }

    @Test
    fun `a settled paragraph is returned even while thinking is still running`() {
        // 第一段写完（后面有空行）就能翻；尾段还在写，标成未完成。
        val fragments = reasoningFragments("第一段\n\n第二段还在", running = true)
        assertEquals(listOf("第一段", "第二段还在"), fragments.map { it.text })
        assertTrue(fragments[0].complete)
        assertFalse(fragments[1].complete)
        assertEquals("\n\n", fragments[0].suffix)
    }

    @Test
    fun `text joins back to the original through text plus suffix`() {
        val text = "第一段\n\n第二段\n\n\n第三段"
        val fragments = reasoningFragments(text, running = false)
        assertEquals(text, fragments.joinToString("") { it.text + it.suffix })
    }

    @Test
    fun `windows newlines are normalized`() {
        assertEquals(
            listOf("a", "b"),
            reasoningFragments("a\r\n\r\nb", running = false).map { it.text },
        )
    }

    @Test
    fun `every fragment is non blank even with runs of empty lines`() {
        val fragments = reasoningFragments("\n\n  \n\n第一段\n\n\n\n第二段\n\n", running = false, maxChars = 6)
        assertEquals(listOf("第一段", "第二段"), fragments.map { it.text })
    }

    @Test
    fun `overlong paragraph is split without losing content`() {
        val paragraph = (1..40).joinToString(" ") { "word$it" }
        val fragments = reasoningFragments(paragraph, running = false, maxChars = 30)
        assertTrue("fragments=$fragments", fragments.size > 1)
        fragments.forEach { fragment ->
            assertTrue("piece too long: ${fragment.text.length}", fragment.text.length <= 30)
        }
        assertEquals(paragraph, fragments.joinToString("") { it.text + it.suffix })
    }

    @Test
    fun `unbroken text is hard split at the limit`() {
        val fragments = reasoningFragments("a".repeat(25), running = false, maxChars = 10)
        assertEquals(listOf("a".repeat(10), "a".repeat(10), "a".repeat(5)), fragments.map { it.text })
    }

    @Test
    fun `surrogate pairs are never split`() {
        // 每个 emoji 占 2 个 UTF-16 码元；上限取奇数，逼边界落在代理对中间。
        val text = "😀".repeat(10)
        val fragments = reasoningFragments(text, running = false, maxChars = 3)
        assertTrue("fragments=$fragments", fragments.size > 1)
        for (fragment in fragments) {
            assertFalse("leading low surrogate", fragment.text[0] in '\uDC00'..'\uDFFF')
            assertFalse("trailing high surrogate", fragment.text.last() in '\uD800'..'\uDBFF')
        }
        assertEquals(text, fragments.joinToString("") { it.text + it.suffix })
    }

    @Test
    fun `limit below a surrogate pair keeps the pair together`() {
        assertEquals(listOf("😀"), reasoningFragments("😀", running = false, maxChars = 1).map { it.text })
    }

    @Test
    fun `paragraph count only grows when a blank line appears`() {
        // UI 用它决定「要不要再请求一次翻译」：同一段里逐字增长不能变。
        assertEquals(0, translationParagraphCount("第一段还在写"))
        assertEquals(0, translationParagraphCount("第一段还在写，又多几个字"))
        assertEquals(1, translationParagraphCount("第一段\n\n第二段"))
        assertEquals(2, translationParagraphCount("第一段\n\n第二段\n\n第三段"))
        assertEquals(2, translationParagraphCount("a\r\n\r\nb\r\n\r\nc"))
    }
}
