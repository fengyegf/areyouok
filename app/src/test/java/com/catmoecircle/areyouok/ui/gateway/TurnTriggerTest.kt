package com.catmoecircle.areyouok.ui.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 机器通知 → turn-trigger 卡片的映射（对齐桌面端 `turn-trigger.ts`）。
 *
 * 关键约束：没有 `stopReason` 或取值不认识时**不能**当成成功。
 */
class TurnTriggerTest {

    @Test
    fun `subagent settlement maps every recorded stop reason`() {
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_COMPLETED, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", "completed"),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_ABORTED, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", "aborted"),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_ERROR, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", "error"),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_MAX_TOKENS, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", "max-tokens"),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_REFUSAL, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", "refusal"),
        )
    }

    @Test
    fun `missing or unfamiliar stop reason never claims success`() {
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_PENDING, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", null),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_PENDING, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", ""),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_PENDING, TriggerSource.SUBAGENT),
            turnTriggerOf("subagent-settled", "paused-by-backend"),
        )
    }

    @Test
    fun `agent and team messages get their own titles`() {
        assertEquals(
            TurnTrigger(TriggerTitle.AGENT_MESSAGE, TriggerSource.AGENT),
            turnTriggerOf("agent-message", null),
        )
        assertEquals(
            TurnTrigger(TriggerTitle.TEAM_MESSAGE, TriggerSource.TEAM),
            turnTriggerOf("team-message", null),
        )
    }

    @Test
    fun `kinds without a desktop card fall back to the plain system line`() {
        assertNull(turnTriggerOf(null, "completed"))
        assertNull(turnTriggerOf("", "completed"))
        assertNull(turnTriggerOf("runtime-context", null))
        assertNull(turnTriggerOf("tool-jobs", null))
        assertNull(turnTriggerOf("user", null))
    }

    @Test
    fun `kind is trimmed before matching`() {
        assertEquals(
            TurnTrigger(TriggerTitle.SUBAGENT_COMPLETED, TriggerSource.SUBAGENT),
            turnTriggerOf(" subagent-settled ", " completed "),
        )
    }
}
