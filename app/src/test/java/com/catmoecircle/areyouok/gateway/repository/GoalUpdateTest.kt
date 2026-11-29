package com.catmoecircle.areyouok.gateway.repository

import com.catmoecircle.areyouok.gateway.FakeTransport
import com.catmoecircle.areyouok.gateway.protocol.GoalAction
import com.catmoecircle.areyouok.gateway.protocol.GoalActionResponse
import com.catmoecircle.areyouok.gateway.protocol.ModelSelection
import com.catmoecircle.areyouok.gateway.protocol.SessionGoal
import com.catmoecircle.areyouok.gateway.protocol.SessionGoalProjection
import com.catmoecircle.areyouok.gateway.protocol.SessionModelSelection
import com.catmoecircle.areyouok.gateway.protocol.SessionPermissions
import com.catmoecircle.areyouok.gateway.protocol.SessionProjectionValues
import com.catmoecircle.areyouok.gateway.protocol.SessionProjections
import com.catmoecircle.areyouok.gateway.protocol.SessionSummary
import com.catmoecircle.areyouok.gateway.transport.GatewayEndpoint
import com.catmoecircle.areyouok.gateway.transport.GatewayException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * `GatewayRepository.updateGoal`：成功乐观更新 / 失败保持 / 旧网关降级 / 取消透传。
 *
 * 事实源：`docs/goal-card.md` §4.1。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GoalUpdateTest {

    private val endpoint = GatewayEndpoint(baseUrl = "http://127.0.0.1:7788", name = "PC")

    private fun scope(dispatcher: kotlinx.coroutines.CoroutineDispatcher) =
        CoroutineScope(dispatcher + SupervisorJob())

    /** 带完整投影（目标 + 模型 + 权限）的根会话。 */
    private fun sessionWithGoal(
        phase: String = SessionGoal.PHASE_ACTIVE,
        objective: String = "旧目标",
    ): SessionSummary = SessionSummary(
        id = "s1",
        projections = SessionProjections(
            kind = "sequenced",
            asOfSeq = 7,
            values = SessionProjectionValues(
                title = "目标会话",
                modelSelection = SessionModelSelection(
                    lastUsed = ModelSelection("p", "m", "high"),
                ),
                permissions = SessionPermissions(currentValue = "workspace-write"),
                goal = SessionGoalProjection(
                    goal = SessionGoal(
                        id = "g1",
                        revision = 1,
                        objective = objective,
                        phase = phase,
                        maxGoalRounds = 12,
                    ),
                    roundsStarted = 3,
                    createdAt = 100,
                    updatedAt = 100,
                ),
            ),
        ),
    )

    /** 在后台收集 notices（SharedFlow 没有 replay，必须在动作前开始收集）。 */
    private fun TestScope.watchNotices(repository: GatewayRepository): List<GatewayNotice> {
        val notices = mutableListOf<GatewayNotice>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.notices.collect { notices += it }
        }
        return notices
    }

    @Test
    fun `edit goal updates local projection after the gateway accepts`() = runTest {
        val transport = FakeTransport().apply { fakeApi.sessions = listOf(sessionWithGoal()) }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()
        assertEquals("旧目标", repository.sessions.value.single().goal?.objective)

        val ok = repository.updateGoal(GoalAction.EDIT, "  新目标  ")
        advanceUntilIdle()

        assertTrue(ok)
        // 请求带上 trim 后的 objective，sessionId 是当前选中会话。
        assertEquals(
            Triple("s1", GoalAction.EDIT, "新目标"),
            transport.fakeApi.goalRequests.single(),
        )
        val session = repository.sessions.value.single()
        assertEquals("新目标", session.goal?.objective)
        assertEquals(SessionGoal.PHASE_ACTIVE, session.goal?.phase)
        // 乐观更新保留已有投影字段：roundsStarted / 模型 / 权限 / 标题。
        assertEquals(3, session.projections?.values?.goal?.roundsStarted)
        assertEquals(100L, session.projections?.values?.goal?.createdAt)
        assertEquals("high", session.modelSelection?.reasoningEffort)
        assertEquals("workspace-write", session.permissionPreset)
        assertEquals("目标会话", session.displayTitle)
        testScope.cancel()
    }

    @Test
    fun `pause and resume send no objective and flip phase`() = runTest {
        val transport = FakeTransport().apply { fakeApi.sessions = listOf(sessionWithGoal()) }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()

        assertTrue(repository.updateGoal(GoalAction.PAUSE))
        advanceUntilIdle()
        assertEquals(SessionGoal.PHASE_PAUSED, repository.sessions.value.single().goal?.phase)
        assertTrue(repository.sessions.value.single().goal?.isPaused == true)

        assertTrue(repository.updateGoal(GoalAction.RESUME))
        advanceUntilIdle()
        assertEquals(SessionGoal.PHASE_ACTIVE, repository.sessions.value.single().goal?.phase)

        // 非 edit 动作不把 objective 传给网关。
        assertEquals(
            listOf(
                Triple("s1", GoalAction.PAUSE, null),
                Triple("s1", GoalAction.RESUME, null),
            ),
            transport.fakeApi.goalRequests,
        )
        testScope.cancel()
    }

    @Test
    fun `clear goal removes local projection and keeps other fields`() = runTest {
        val transport = FakeTransport().apply {
            fakeApi.sessions = listOf(sessionWithGoal())
            // 契约：clear 成功时响应里的 goal 是 null。
            fakeApi.goalActionResponse = GoalActionResponse(ok = true, sessionId = "s1", goal = null)
        }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()

        assertTrue(repository.updateGoal(GoalAction.CLEAR))
        advanceUntilIdle()

        val session = repository.sessions.value.single()
        assertNull(session.goal)
        assertNull(session.projections?.values?.goal)
        assertEquals("目标会话", session.displayTitle)
        assertEquals("workspace-write", session.permissionPreset)
        testScope.cancel()
    }

    @Test
    fun `blank edit objective is rejected without a request`() = runTest {
        val transport = FakeTransport().apply { fakeApi.sessions = listOf(sessionWithGoal()) }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()
        val notices = watchNotices(repository)

        assertFalse(repository.updateGoal(GoalAction.EDIT, "   "))
        advanceUntilIdle()

        assertTrue(transport.fakeApi.goalRequests.isEmpty())
        assertEquals("旧目标", repository.sessions.value.single().goal?.objective)
        assertTrue(notices.any { it.level == NoticeLevel.WARN && it.text.contains("目标内容不能为空") })
        testScope.cancel()
    }

    @Test
    fun `failed goal action keeps projection and warns`() = runTest {
        val transport = FakeTransport().apply {
            fakeApi.sessions = listOf(sessionWithGoal())
        }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()
        val notices = watchNotices(repository)

        transport.fakeApi.goalActionError = GatewayException("dsh_unavailable", 502, "dsh down")
        assertFalse(repository.updateGoal(GoalAction.CLEAR))
        advanceUntilIdle()

        assertEquals("旧目标", repository.sessions.value.single().goal?.objective)
        assertTrue(
            notices.any { it.level == NoticeLevel.WARN && it.text.contains("更新目标失败") },
        )
        testScope.cancel()
    }

    @Test
    fun `legacy gateway unsupported or 404 asks to upgrade`() = runTest {
        val transport = FakeTransport().apply { fakeApi.sessions = listOf(sessionWithGoal()) }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()
        val notices = watchNotices(repository)

        transport.fakeApi.goalActionError = GatewayException(
            GatewayException.CODE_UNSUPPORTED,
            0,
            "当前网关不支持目标操作",
        )
        assertFalse(repository.updateGoal(GoalAction.PAUSE))
        advanceUntilIdle()
        assertTrue(notices.any { it.text.contains("升级 dsh-gateway") })

        // 真实旧网关对未知路由回 404 not_found：同样按「升级网关」处理，而不是「资源不存在」。
        transport.fakeApi.goalActionError = GatewayException(
            GatewayException.CODE_NOT_FOUND,
            404,
            "no such endpoint",
        )
        assertFalse(repository.updateGoal(GoalAction.PAUSE))
        advanceUntilIdle()
        assertEquals(2, notices.count { it.text.contains("升级 dsh-gateway") })
        // 投影保持原样，卡片不会因为操作失败消失。
        assertEquals("旧目标", repository.sessions.value.single().goal?.objective)
        testScope.cancel()
    }

    @Test
    fun `goal action without a selected session warns and returns false`() = runTest {
        val transport = FakeTransport().apply { fakeApi.sessions = emptyList() }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()
        val notices = watchNotices(repository)

        assertFalse(repository.updateGoal(GoalAction.CLEAR))
        advanceUntilIdle()

        assertTrue(transport.fakeApi.goalRequests.isEmpty())
        assertTrue(notices.any { it.level == NoticeLevel.WARN && it.text.contains("请先选择会话") })
        testScope.cancel()
    }

    @Test
    fun `goal action rethrows cancellation`() = runTest {
        val transport = FakeTransport().apply { fakeApi.sessions = listOf(sessionWithGoal()) }
        val testScope = scope(StandardTestDispatcher(testScheduler))
        val repository = GatewayRepository(transport, testScope)
        repository.connect(endpoint)
        advanceUntilIdle()
        transport.fakeApi.goalActionError = CancellationException("cancelled")

        try {
            repository.updateGoal(GoalAction.CLEAR)
            fail("CancellationException should be rethrown")
        } catch (cancelled: CancellationException) {
            assertEquals("cancelled", cancelled.message)
        }
        testScope.cancel()
    }
}
