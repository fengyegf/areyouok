package com.catmoecircle.areyouok.gateway.repository

import com.catmoecircle.areyouok.gateway.FakeTransport
import com.catmoecircle.areyouok.gateway.protocol.TranslateResponse
import com.catmoecircle.areyouok.gateway.protocol.TranslationProvidersResponse
import com.catmoecircle.areyouok.gateway.transport.GatewayException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 思考链翻译：按段落增量翻译（不等整段思考结束）、段落缓存去重、失败不抛、
 * 已译段落保留、重试从断点继续。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThinkingTranslationTest {

    private fun repo(transport: FakeTransport, scope: CoroutineScope): GatewayRepository =
        GatewayRepository(transport, scope)

    @Test
    fun `successful translation publishes done and caches the result`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m1", "hello", "bing", "zh-CN")
        advanceUntilIdle()

        val done = repository.translations.value.getValue("m1")
        assertTrue(done.isDone)
        assertEquals("[zh-CN]hello", done.text)
        assertEquals("bing", done.provider)
        assertEquals("zh-CN", done.targetLanguage)
        assertNull(done.message)

        // 同一 messageId + provider + 目标语言直接复用，不再打第二次。
        repository.translateThinking("m1", "hello", "bing", "zh-CN")
        advanceUntilIdle()
        assertEquals(1, transport.fakeApi.translationRequests.size)
        repoScope.cancel()
    }

    @Test
    fun `loading state is published before the first paragraph comes back`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val transport = FakeTransport().apply {
            fakeApi.translateHandler = { text, target, _, provider ->
                gate.await()
                TranslateResponse(text = "译:$text", provider = provider ?: "bing", targetLanguage = target)
            }
        }
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m2", "hello", "bing", "zh-CN")
        runCurrent()
        val loading = repository.translations.value.getValue("m2")
        assertTrue(loading.isLoading)
        assertTrue(loading.isPending)
        assertFalse(loading.hasTranslation)

        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(repository.translations.value.getValue("m2").isDone)
        repoScope.cancel()
    }

    @Test
    fun `settled paragraphs are translated while the reasoning is still streaming`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        // 第一段已写完（后面有空行），第二段还在写：只翻第一段，不整段等。
        repository.translateThinking("m10", "第一段\n\n第二段还", "bing", "zh-CN", streaming = true)
        advanceUntilIdle()
        val partial = repository.translations.value.getValue("m10")
        assertEquals(listOf("第一段"), transport.fakeApi.translationRequests.map { it.text })
        assertTrue(partial.isPartial)
        assertTrue(partial.hasTranslation)
        assertEquals("[zh-CN]第一段\n\n第二段还", partial.text)

        // 第二段写完：接着翻第二段，已译的第一段走缓存不重复请求。
        repository.translateThinking("m10", "第一段\n\n第二段写完", "bing", "zh-CN", streaming = false)
        advanceUntilIdle()
        assertEquals(
            listOf("第一段", "第二段写完"),
            transport.fakeApi.translationRequests.map { it.text },
        )
        assertEquals("[zh-CN]第一段\n\n[zh-CN]第二段写完", repository.translations.value.getValue("m10").text)
        repoScope.cancel()
    }

    @Test
    fun `streaming deltas do not re-request paragraphs already translated`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m12", "甲\n\n乙\n\n", "bing", "zh-CN", streaming = true)
        advanceUntilIdle()
        repository.translateThinking("m12", "甲\n\n乙\n\n丙", "bing", "zh-CN", streaming = true)
        advanceUntilIdle()

        // 甲、乙各翻一次；丙还没写完，不送。
        assertEquals(listOf("甲", "乙"), transport.fakeApi.translationRequests.map { it.text })
        assertEquals("[zh-CN]甲\n\n[zh-CN]乙\n\n丙", repository.translations.value.getValue("m12").text)
        repoScope.cancel()
    }

    @Test
    fun `changing provider or target triggers a new request`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m3", "hello", "bing", "zh-CN")
        advanceUntilIdle()
        repository.translateThinking("m3", "hello", "google", "zh-CN")
        advanceUntilIdle()
        repository.translateThinking("m3", "hello", "google", "en")
        advanceUntilIdle()

        assertEquals(3, transport.fakeApi.translationRequests.size)
        assertEquals("google", transport.fakeApi.translationRequests[1].provider)
        assertEquals("en", transport.fakeApi.translationRequests[2].targetLanguage)
        repoScope.cancel()
    }

    @Test
    fun `failure marks failed without throwing and can be retried`() = runTest {
        val transport = FakeTransport().apply {
            fakeApi.translationError =
                GatewayException(GatewayException.CODE_TRANSLATION_TIMEOUT, 504, "翻译超时")
        }
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m4", "hello", "bing", "zh-CN")
        advanceUntilIdle()
        val failed = repository.translations.value.getValue("m4")
        assertTrue(failed.isFailed)
        assertEquals("翻译超时，请重试", failed.message)
        assertTrue(failed.retryable)
        assertFalse(failed.hasTranslation)

        // 失败后增量不再自动重试，避免反复打限流接口。
        repository.translateThinking("m4", "hello there", "bing", "zh-CN")
        advanceUntilIdle()
        assertEquals(0, transport.fakeApi.translationRequests.size)

        // 用户点「重试」：清掉失败标记后重新请求并成功。
        transport.fakeApi.translationError = null
        repository.retryThinkingTranslation("m4", "hello", "bing", "zh-CN")
        advanceUntilIdle()
        assertTrue(repository.translations.value.getValue("m4").isDone)
        assertEquals(1, transport.fakeApi.translationRequests.size)
        repoScope.cancel()
    }

    @Test
    fun `a later paragraph failure keeps the paragraphs already translated`() = runTest {
        val transport = FakeTransport().apply {
            fakeApi.translationProvidersResponse = TranslationProvidersResponse(maxTextChars = 100)
        }
        var index = 0
        transport.fakeApi.translateHandler = { text, target, _, provider ->
            index += 1
            if (index == 2) {
                throw GatewayException(GatewayException.CODE_TRANSLATION_FAILED, 502, "挂了")
            }
            TranslateResponse(text = "T:$text", provider = provider ?: "bing", targetLanguage = target)
        }
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m9", "甲\n\n乙\n\n丙", "bing", "zh-CN")
        advanceUntilIdle()

        val translation = repository.translations.value.getValue("m9")
        assertTrue(translation.isFailed)
        // 甲已译出并保留；乙、丙回退到原文。
        assertEquals("T:甲\n\n乙\n\n丙", translation.text)
        repoScope.cancel()
    }

    @Test
    fun `paragraphs are translated serially in order`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m5", "aaaa\n\nbbbb\n\ncccc", "bing", "zh-CN")
        advanceUntilIdle()

        assertEquals(
            listOf("aaaa", "bbbb", "cccc"),
            transport.fakeApi.translationRequests.map { it.text },
        )
        assertEquals("[zh-CN]aaaa\n\n[zh-CN]bbbb\n\n[zh-CN]cccc", repository.translations.value.getValue("m5").text)
        repoScope.cancel()
    }

    @Test
    fun `overlong paragraph is split before it is sent`() = runTest {
        val transport = FakeTransport().apply {
            fakeApi.translationProvidersResponse = TranslationProvidersResponse(maxTextChars = 10)
        }
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        // 超长单段先按上限切小再送；三段内容互不相同，确保都被翻到。
        repository.translateThinking(
            "m13",
            "a".repeat(10) + "b".repeat(10) + "c".repeat(5),
            "bing",
            "zh-CN",
        )
        advanceUntilIdle()

        assertEquals(
            listOf("a".repeat(10), "b".repeat(10), "c".repeat(5)),
            transport.fakeApi.translationRequests.map { it.text },
        )
        repoScope.cancel()
    }

    @Test
    fun `providers failure still translates with the contract fallback limit`() = runTest {
        val transport = FakeTransport().apply {
            fakeApi.translationProvidersError =
                GatewayException(GatewayException.CODE_TRANSLATION_UNAVAILABLE, 503, "no")
        }
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m6", "hello", "bing", "zh-CN")
        advanceUntilIdle()

        assertTrue(repository.translations.value.getValue("m6").isDone)
        repoScope.cancel()
    }

    @Test
    fun `blank text or blank message id is a no-op`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        assertTrue(repository.translateThinking("", "hello", "bing", "zh-CN").isIdle)
        assertTrue(repository.translateThinking("m7", "   ", "bing", "zh-CN").isIdle)
        advanceUntilIdle()
        assertEquals(0, transport.fakeApi.translationRequests.size)
        assertTrue(repository.translations.value.isEmpty())
        repoScope.cancel()
    }

    @Test
    fun `clearing the cache re-translates with the new settings`() = runTest {
        val transport = FakeTransport()
        val repoScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val repository = repo(transport, repoScope)

        repository.translateThinking("m8", "hello", "bing", "zh-CN")
        advanceUntilIdle()
        repository.clearTranslations()
        assertTrue(repository.translations.value.isEmpty())

        // 设置页换了服务/语言后清缓存：下次展开按新参数重新请求，而不是复用旧译文。
        repository.translateThinking("m8", "hello", "google", "zh-CN")
        advanceUntilIdle()
        assertEquals(2, transport.fakeApi.translationRequests.size)
        repoScope.cancel()
    }
}
