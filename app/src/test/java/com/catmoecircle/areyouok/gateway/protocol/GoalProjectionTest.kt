package com.catmoecircle.areyouok.gateway.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 目标（DSH `goal` 投影 + `POST /v1/sessions/{id}/goal`）的 JSON 契约。
 *
 * 事实源：`docs/goal-card.md` §2/§4.1；形状抓自真实网关缓存。
 */
class GoalProjectionTest {

    @Test
    fun `real goal projection decodes all fields`() {
        val summary = GatewayJson.json.decodeFromString<SessionSummary>(
            """
            {"sessionId":"session-goal","projections":{"kind":"sequenced","asOfSeq":12,"values":{
              "title":"目标会话",
              "goal":{
                "goal":{"id":"goal-49b63bd6","revision":3,"objective":"重构 /recommend","phase":"active",
                        "maxGoalRounds":12,"activation":"armed","unknownField":true},
                "roundsStarted":2,"createdAt":1795934185206,"updatedAt":1795934185300}}}}
            """.trimIndent(),
        )

        val goal = summary.goal
        assertEquals("goal-49b63bd6", goal?.id)
        assertEquals(3L, goal?.revision)
        assertEquals("重构 /recommend", goal?.objective)
        assertEquals(SessionGoal.PHASE_ACTIVE, goal?.phase)
        assertEquals(12, goal?.maxGoalRounds)
        assertNull(goal?.blockedReason)
        // 投影里的 roundsStarted / 时间戳原样保留（卡片只透传，不参与展示）。
        val projection = summary.projections?.values?.goal
        assertEquals(2, projection?.roundsStarted)
        assertEquals(1795934185206L, projection?.createdAt)
        assertEquals(1795934185300L, projection?.updatedAt)
        assertEquals("目标会话", summary.displayTitle)
    }

    @Test
    fun `blocked goal decodes blocked reason and phases`() {
        val blocked = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"values":{"goal":{
                "goal":{"id":"g1","revision":1,"objective":"x","phase":"blocked","maxGoalRounds":4,
                        "blockedReason":{"code":"goal_blocked","message":"等待用户输入"}},
                "roundsStarted":1}}}}""",
        )
        assertEquals(SessionGoal.PHASE_BLOCKED, blocked.goal?.phase)
        assertEquals("goal_blocked", blocked.goal?.blockedReason?.code)
        assertEquals("等待用户输入", blocked.goal?.blockedReason?.message)
        // 受阻的目标和暂停一样给「恢复目标」（桌面端 resume = phase !== 'active'）。
        assertEquals(true, blocked.goal?.isResumable)

        // phase 缺省时按 active 处理（字段全有默认值，旧 DSH 也不会崩）。
        val bare = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s2","projections":{"values":{"goal":{"goal":{"id":"g2"}}}}}""",
        )
        assertEquals(SessionGoal.PHASE_ACTIVE, bare.goal?.phase)
        assertEquals(false, bare.goal?.isComplete)
        assertEquals(false, bare.goal?.isPaused)
        assertEquals(false, bare.goal?.isResumable)
    }

    @Test
    fun `goal key null means no goal`() {
        // 键存在、值是 null：这是「没有当前目标」的正常形态（实测 353/356 条会话如此）。
        val none = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"values":{"title":"无目标","goal":null}}}""",
        )
        assertNull(none.goal)
        assertNull(none.projections?.values?.goal)
        assertEquals("无目标", none.displayTitle)

        // 极少数旧会话连键都没有：同样是 null，不抛。
        assertNull(
            GatewayJson.json.decodeFromString<SessionSummary>(
                """{"sessionId":"s2","projections":{"values":{"title":"旧会话"}}}""",
            ).goal,
        )
        assertNull(SessionSummary(id = "s3").goal)
    }

    @Test
    fun `merge with takes goal value verbatim so null clears it`() {
        val base = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"kind":"sequenced","asOfSeq":7,"values":{
                "title":"标题",
                "goal":{"goal":{"id":"g1","revision":1,"objective":"旧目标","phase":"active"},
                        "roundsStarted":3,"createdAt":100,"updatedAt":100},
                "permissions":{"currentValue":"read-only"}}}}""",
        )
        // session.updated 的 values 是全量合并结果：`goal:null` 表示目标已清除，必须覆盖旧值。
        val cleared = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"kind":"sequenced","asOfSeq":9,"values":{"goal":null}}}""",
        )
        val mergedClear = base.copy(projections = base.projections.mergeWith(cleared.projections))
        assertNull(mergedClear.goal)
        // 其它投影字段仍然保留。
        assertEquals("标题", mergedClear.displayTitle)
        assertEquals("read-only", mergedClear.permissionPreset)
        assertEquals(9L, mergedClear.projections?.asOfSeq)

        // 增量带新目标时直接替换。
        val updated = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"kind":"sequenced","asOfSeq":10,"values":{
                "goal":{"goal":{"id":"g1","revision":2,"objective":"新目标","phase":"paused"},
                        "roundsStarted":4}}}}""",
        )
        val mergedUpdate = base.copy(projections = base.projections.mergeWith(updated.projections))
        assertEquals("新目标", mergedUpdate.goal?.objective)
        assertEquals(SessionGoal.PHASE_PAUSED, mergedUpdate.goal?.phase)
        assertEquals(4, mergedUpdate.projections?.values?.goal?.roundsStarted)
        assertEquals("标题", mergedUpdate.displayTitle)
    }

    @Test
    fun `with goal wraps goal view and keeps other projection fields`() {
        val summary = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"kind":"sequenced","asOfSeq":5,"values":{
                "title":"标题",
                "modelSelection":{"lastUsed":{"provider":"p","model":"m"}},
                "permissions":{"currentValue":"workspace-write"},
                "goal":{"goal":{"id":"g1","revision":1,"objective":"旧","phase":"active"},
                        "roundsStarted":6,"createdAt":111,"updatedAt":222}}}}""",
        )
        val next = SessionGoal(
            id = "g1",
            revision = 2,
            objective = "新目标内容",
            phase = SessionGoal.PHASE_PAUSED,
            maxGoalRounds = 12,
        )
        val updated = summary.withGoal(next)

        assertEquals("新目标内容", updated.goal?.objective)
        assertEquals(SessionGoal.PHASE_PAUSED, updated.goal?.phase)
        // 已有投影里的 roundsStarted / createdAt 不能被乐观更新清零。
        assertEquals(6, updated.projections?.values?.goal?.roundsStarted)
        assertEquals(111L, updated.projections?.values?.goal?.createdAt)
        // 其它投影字段原样保留。
        assertEquals("m", updated.modelSelection?.model)
        assertEquals("workspace-write", updated.permissionPreset)
        assertEquals("标题", updated.displayTitle)
        assertEquals(5L, updated.projections?.asOfSeq)

        // null 表示目标已删除：整个投影值置 null。
        assertNull(updated.withGoal(null).goal)
        assertEquals("标题", updated.withGoal(null).displayTitle)

        // 完全没有 projections 的旧网关：新建一个，只带 goal。
        val bare = SessionSummary(id = "s9").withGoal(next)
        assertEquals("新目标内容", bare.goal?.objective)
        assertEquals(0, bare.projections?.values?.goal?.roundsStarted)
    }

    @Test
    fun `goal action request and response json`() {
        // edit：action 用 wire 值，objective 一起发出。
        val edit = GatewayJson.json.encodeToString(
            GoalActionRequest.serializer(),
            GoalActionRequest(action = GoalAction.EDIT, objective = "继续重构"),
        )
        assertTrue("unexpected body: $edit", edit.contains("\"action\":\"edit\""))
        assertTrue("unexpected body: $edit", edit.contains("\"objective\":\"继续重构\""))

        // clear：explicitNulls=false，objective 不出现在 JSON 里。
        val clear = GatewayJson.json.encodeToString(
            GoalActionRequest.serializer(),
            GoalActionRequest(action = GoalAction.CLEAR),
        )
        assertEquals("{\"action\":\"clear\"}", clear)
        assertEquals("pause", GoalAction.PAUSE.wire)
        assertEquals("resume", GoalAction.RESUME.wire)

        val cleared = GatewayJson.json.decodeFromString<GoalActionResponse>(
            """{"ok":true,"sessionId":"s1","goal":null}""",
        )
        assertTrue(cleared.ok)
        assertEquals("s1", cleared.sessionId)
        assertNull(cleared.goal)

        val paused = GatewayJson.json.decodeFromString<GoalActionResponse>(
            """{"ok":true,"sessionId":"s1","goal":{"id":"g1","revision":2,"objective":"x",
                "phase":"paused","maxGoalRounds":12},"extra":"ignored"}""",
        )
        assertEquals("g1", paused.goal?.id)
        assertEquals(SessionGoal.PHASE_PAUSED, paused.goal?.phase)
    }
}
