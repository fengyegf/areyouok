package com.catmoecircle.areyouok.ui.gateway

/**
 * 机器注入通知 → 桌面端 turn-trigger 卡片的标题与图标（纯 Kotlin，JVM 单测覆盖）。
 *
 * 对齐 DSH 客户端 `turn-trigger.ts` + `TurnTriggerNodeView.tsx`：一条由机器消息
 * 开启的新一轮（子代理结算、代理间消息、团队消息）在时间线里显示成可折叠卡片，
 * 标题按 `source.kind`（子代理再按 `source.stopReason`）本地化，正文是通知原文。
 *
 * 只有真人可读的通知才画卡片；模型侧上下文（runtime-context / tool-jobs / goal…）
 * 在 [com.catmoecircle.areyouok.gateway.repository.MessageMapping] 里已经被丢弃，
 * 不会走到这里。没有 `source.kind` 的旧网关数据仍按普通系统灰字行展示。
 */
internal enum class TriggerSource {
    /** 子代理结算通知（`subagent-settled`，图标是「人」）。 */
    SUBAGENT,

    /** 代理之间的消息（`agent-message`，图标是「发送」）。 */
    AGENT,

    /** 团队消息（`team-message`，图标是「社区 / 多人」）。 */
    TEAM,
}

/** 卡片标题语义；资源映射在 UI 层（[triggerTitleRes]），保证本文件可纯 JVM 单测。 */
internal enum class TriggerTitle {
    /** 缺 `stopReason` 或出现未知结束原因：不暗示成功。 */
    SUBAGENT_PENDING,
    SUBAGENT_COMPLETED,
    SUBAGENT_ABORTED,
    SUBAGENT_ERROR,
    SUBAGENT_MAX_TOKENS,
    SUBAGENT_REFUSAL,
    AGENT_MESSAGE,
    TEAM_MESSAGE,
}

internal data class TurnTrigger(
    val title: TriggerTitle,
    val source: TriggerSource,
)

/**
 * 一条 [com.catmoecircle.areyouok.gateway.repository.ChatRole.SYSTEM] 通知是否应该
 * 画成 turn-trigger 卡片；返回 null 表示继续按原来的灰字系统行展示。
 *
 * @param kind `source.kind`（[com.catmoecircle.areyouok.gateway.repository.ChatMessage.meta]）
 * @param stopReason `source.stopReason`，仅子代理结算有
 */
internal fun turnTriggerOf(kind: String?, stopReason: String?): TurnTrigger? =
    when (kind?.trim()) {
        "subagent-settled" -> TurnTrigger(
            title = subagentTitle(stopReason),
            source = TriggerSource.SUBAGENT,
        )
        "agent-message" -> TurnTrigger(TriggerTitle.AGENT_MESSAGE, TriggerSource.AGENT)
        "team-message" -> TurnTrigger(TriggerTitle.TEAM_MESSAGE, TriggerSource.TEAM)
        else -> null
    }

/**
 * 子代理结束原因 → 标题。
 *
 * 与桌面端一致：`stopReason` 缺失或是不认识的取值时退回「子任务状态更新」，
 * 绝不把未记录的结束当成成功。
 */
private fun subagentTitle(stopReason: String?): TriggerTitle =
    when (stopReason?.trim()) {
        "completed" -> TriggerTitle.SUBAGENT_COMPLETED
        "aborted" -> TriggerTitle.SUBAGENT_ABORTED
        "error" -> TriggerTitle.SUBAGENT_ERROR
        "max-tokens" -> TriggerTitle.SUBAGENT_MAX_TOKENS
        "refusal" -> TriggerTitle.SUBAGENT_REFUSAL
        else -> TriggerTitle.SUBAGENT_PENDING
    }
