package com.catmoecircle.areyouok.gateway.protocol

import kotlinx.serialization.Serializable

/**
 * DSH `timeline` 会话投影的 wire 视图（`@deepseek-ai/dsh-timeline` 0.3.0-rc.5）。
 *
 * 投影声明了 `summary:false`：`session/list` 不带它，跟随会话后由 dsh-gateway
 * 通过 `session/projections` 补种，后续任务树 / 报告 / 讨论变更由控制流增量整块替换。
 *
 * 服务端只下发原始事实（任务、权重、done 分数等），进度与四段占比由安卓端
 * [com.catmoecircle.areyouok.ui.chat.TimelineProgress] 按与桌面端相同的规则计算。
 */
@Serializable
data class SessionTimelineView(
    val trees: List<SessionTimelineTree> = emptyList(),
    val annotations: List<SessionTimelineAnnotation> = emptyList(),
    val activeTreeId: String? = null,
    val reports: List<SessionTimelineReport> = emptyList(),
    /** 最近一次定时报告生成失败的信息；不影响任务树展示。 */
    val error: String? = null,
) {
    /** 输入框上方进度条跟随的当前任务树；DSH 用 `activeTreeId` 指定。 */
    val activeTree: SessionTimelineTree?
        get() = activeTreeId?.takeIf { it.isNotBlank() }?.let { id -> trees.firstOrNull { it.id == id } }
}

/** 一棵任务树。`tasks` 是扁平数组，通过 `parent` 表达层级。 */
@Serializable
data class SessionTimelineTree(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val tasks: List<SessionTimelineTask> = emptyList(),
    val createdAt: Long = 0L,
    val lastTaskUpdate: Long? = null,
)

/**
 * 任务树里的一个节点。
 *
 * `done` 是 `[已完成量, 总量]`；组任务自身的 `done` / `remaining` 只是占位，
 * 真实进度和剩余时间由子任务派生。`timeShare` 是同一父任务下的相对权重。
 */
@Serializable
data class SessionTimelineTask(
    val id: String = "",
    val parent: String? = null,
    val title: String = "",
    val description: String = "",
    /** `pending` / `active` / `paused` / `blocked` / `done` / `retired`。 */
    val status: String = STATUS_PENDING,
    val done: List<Double> = listOf(0.0, 1.0),
    val timeShare: Double = 1.0,
    val remaining: Double? = null,
    /** `serial` 或 `parallel`，只影响该组子任务的剩余时间汇总。 */
    val mode: String = MODE_SERIAL,
    val note: String = "",
    val details: String = "",
    /** `P0` / `P1` / `P2` / `P3`；null 表示继承父任务优先级。 */
    val priority: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val history: List<SessionTimelineTaskRevision> = emptyList(),
) {
    val doneCompleted: Double get() = done.getOrNull(0) ?: 0.0
    val doneTotal: Double get() = done.getOrNull(1)?.takeIf { it > 0.0 } ?: 1.0
    val isDone: Boolean get() = status == STATUS_DONE
    val isRetired: Boolean get() = status == STATUS_RETIRED

    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_ACTIVE = "active"
        const val STATUS_PAUSED = "paused"
        const val STATUS_BLOCKED = "blocked"
        const val STATUS_DONE = "done"
        const val STATUS_RETIRED = "retired"

        const val MODE_SERIAL = "serial"
        const val MODE_PARALLEL = "parallel"
    }
}

/** 任务的一次更改记录。 */
@Serializable
data class SessionTimelineTaskRevision(
    val parent: String? = null,
    val title: String = "",
    val description: String = "",
    val status: String = SessionTimelineTask.STATUS_PENDING,
    val done: List<Double> = listOf(0.0, 1.0),
    val note: String = "",
    val details: String = "",
    val priority: String? = null,
    val at: Long = 0L,
    /** 保存时的派生进度（0..1）。 */
    val progress: Double = 0.0,
    /** 上一次保存的派生进度；首次记录为 null。 */
    val previousProgress: Double? = null,
    /** 保存时的相对权重快照。 */
    val weight: Double = 1.0,
)

/** 用户对任务树、任务或报告的讨论 / 暂停继续请求。 */
@Serializable
data class SessionTimelineAnnotation(
    val id: String = "",
    val target: SessionTimelineAnnotationTarget = SessionTimelineAnnotationTarget(),
    val text: String = "",
    val createdAt: Long = 0L,
    val reply: SessionTimelineAnnotationReply? = null,
    val control: SessionTimelineAnnotationControl? = null,
)

@Serializable
data class SessionTimelineAnnotationTarget(
    /** `tree` / `task` / `report`。 */
    val kind: String = KIND_TREE,
    val tree: String? = null,
    val task: String? = null,
    val report: String? = null,
) {
    companion object {
        const val KIND_TREE = "tree"
        const val KIND_TASK = "task"
        const val KIND_REPORT = "report"
    }
}

@Serializable
data class SessionTimelineAnnotationReply(
    val text: String = "",
    val createdAt: Long = 0L,
)

@Serializable
data class SessionTimelineAnnotationControl(
    /** `pause` 或 `resume`。 */
    val action: String = "",
    /** `sending` / `accepted` / `unknown`。 */
    val delivery: String = "",
    val outcome: SessionTimelineAnnotationOutcome? = null,
)

@Serializable
data class SessionTimelineAnnotationOutcome(
    val status: String = "",
    val at: Long = 0L,
)

/** 定时生成的进展报告；`level` 0..4，数字越大汇总的层级越高。 */
@Serializable
data class SessionTimelineReport(
    val id: String = "",
    val level: Int = 0,
    val start: Long = 0L,
    val end: Long = 0L,
    val createdAt: Long? = null,
    /** 生成时的报告周期策略（JSON 数组，首项为 15m 基准，后续为逐级倍率）。 */
    val policy: String = "",
    val children: List<String> = emptyList(),
    /** `model` 或 `no-activity`。 */
    val source: String = SOURCE_MODEL,
    val toolCount: Int = 0,
    val covered: Int = 0,
    val contextSeq: Long = 0L,
    val workMs: Double? = null,
    val summary: SessionTimelineReportSummary = SessionTimelineReportSummary(),
) {
    val isNoActivity: Boolean get() = source == SOURCE_NO_ACTIVITY

    companion object {
        const val SOURCE_MODEL = "model"
        const val SOURCE_NO_ACTIVITY = "no-activity"
    }
}

@Serializable
data class SessionTimelineReportSummary(
    val progress: List<String> = emptyList(),
    val uncertainties: List<String> = emptyList(),
    val userActions: List<String> = emptyList(),
)
