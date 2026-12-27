package com.catmoecircle.areyouok.ui.chat

import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineAnnotation
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReport
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTask
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineView
import java.util.Locale
import kotlin.math.min
import kotlin.math.pow

/**
 * DSH 时间线的进度引擎（纯 Kotlin，无 Compose / Android 依赖，JVM 单测覆盖）。
 *
 * 事实源：`@deepseek-ai/dsh-timeline` 0.3.0-rc.5 的 `tasks.ts#measureAll`。
 * 服务端只下发任务、同级权重与 done 分数；客户端按以下规则派生：
 * - 叶子：`progress = done[0] / done[1]`，done 状态强制 1；
 * - 组：按同一父任务下的 timeShare 加权平均，未全部完成时封顶 0.9999；
 * - 状态优先级：全 done > 有 active > 有 blocked > 有 paused > pending；
 * - 四段占比：done / active / pending / blocked，父任务把未完成份额按比例缩放。
 */
internal enum class TimelineSegment {
    DONE,
    ACTIVE,
    PENDING,
    BLOCKED,
}

internal data class TimelineProgressPart(
    val fraction: Double = 0.0,
    val leaves: Int = 0,
    val titles: List<String> = emptyList(),
)

internal data class TimelineProgressParts(
    val done: TimelineProgressPart = TimelineProgressPart(),
    val active: TimelineProgressPart = TimelineProgressPart(),
    val pending: TimelineProgressPart = TimelineProgressPart(),
    val blocked: TimelineProgressPart = TimelineProgressPart(),
) {
    operator fun get(segment: TimelineSegment): TimelineProgressPart = when (segment) {
        TimelineSegment.DONE -> done
        TimelineSegment.ACTIVE -> active
        TimelineSegment.PENDING -> pending
        TimelineSegment.BLOCKED -> blocked
    }
}

internal data class TimelineMeasure(
    val progress: Double,
    val remaining: Double?,
    val status: String,
    val parts: TimelineProgressParts? = null,
)

internal data class TimelineTaskRow(
    val task: SessionTimelineTask,
    val depth: Int,
    val hasChildren: Boolean,
    val measure: TimelineMeasure,
    /** 沿父链继承后的有效优先级（P0..P3 或 null）。 */
    val priority: String?,
)

internal data class TimelineLeafSummary(
    val done: Int,
    val total: Int,
)

internal object TimelineProgress {

    private const val COMPLETION_CAP = 0.9999
    private const val MAX_PART_TITLES = 6

    /**
     * 计算虚拟根（key = null）和每个非 retired 任务的进度。
     *
     * @param tasks 一棵树的扁平任务数组（通过 `parent` 关联）
     * @param withParts 是否同时计算四段占比（输入框进度条 / 看板默认开启）
     */
    fun measureAll(
        tasks: List<SessionTimelineTask>,
        withParts: Boolean = true,
    ): Map<String?, TimelineMeasure> {
        val children = LinkedHashMap<String?, MutableList<SessionTimelineTask>>()
        for (task in tasks) {
            if (task.isRetired) continue
            children.getOrPut(task.parent) { mutableListOf() }.add(task)
        }
        val result = HashMap<String?, TimelineMeasure>()

        fun visit(id: String?, mode: String): TimelineMeasure? {
            val rows = children[id] ?: return null
            val weighted = rows.map { task ->
                val nested = visit(task.id, task.mode)
                val value = nested ?: leafMeasure(task, withParts)
                result[task.id] = value
                task to value
            }
            val largest = rows.maxOf { weightOf(it) }
            val total = weighted.sumOf { (task, _) -> weightOf(task) / largest }
            val states = weighted.map { it.second.status }
            val status = when {
                states.all { it == SessionTimelineTask.STATUS_DONE } -> SessionTimelineTask.STATUS_DONE
                SessionTimelineTask.STATUS_ACTIVE in states -> SessionTimelineTask.STATUS_ACTIVE
                SessionTimelineTask.STATUS_BLOCKED in states -> SessionTimelineTask.STATUS_BLOCKED
                SessionTimelineTask.STATUS_PAUSED in states -> SessionTimelineTask.STATUS_PAUSED
                else -> SessionTimelineTask.STATUS_PENDING
            }
            val progress = if (status == SessionTimelineTask.STATUS_DONE) {
                1.0
            } else {
                min(
                    COMPLETION_CAP,
                    weighted.sumOf { (task, value) ->
                        (weightOf(task) / largest) * value.progress
                    } / total,
                )
            }
            val remaining = if (weighted.any { it.second.remaining == null }) {
                null
            } else {
                val durations = weighted.map { it.second.remaining ?: 0.0 }
                if (mode == SessionTimelineTask.MODE_PARALLEL) durations.maxOrNull() ?: 0.0 else durations.sum()
            }
            val parts = if (!withParts) {
                null
            } else {
                val rawFractions = HashMap<TimelineSegment, Double>()
                val leaves = HashMap<TimelineSegment, Int>()
                val titles = HashMap<TimelineSegment, MutableList<String>>()
                for (segment in TimelineSegment.values()) {
                    rawFractions[segment] = 0.0
                    leaves[segment] = 0
                    titles[segment] = mutableListOf()
                }
                for ((task, value) in weighted) {
                    val share = weightOf(task) / largest / total
                    val childParts = value.parts ?: continue
                    for (segment in TimelineSegment.values()) {
                        val part = childParts[segment]
                        rawFractions[segment] = (rawFractions[segment] ?: 0.0) + share * part.fraction
                        leaves[segment] = (leaves[segment] ?: 0) + part.leaves
                        val bucket = titles.getValue(segment)
                        if (bucket.size < MAX_PART_TITLES) {
                            bucket.addAll(part.titles.take(MAX_PART_TITLES - bucket.size))
                        }
                    }
                }
                rawFractions[TimelineSegment.DONE] = progress
                val rest = rawFractions.getValue(TimelineSegment.ACTIVE) +
                    rawFractions.getValue(TimelineSegment.PENDING) +
                    rawFractions.getValue(TimelineSegment.BLOCKED)
                val fractions = HashMap<TimelineSegment, Double>()
                fractions[TimelineSegment.DONE] = progress
                for (segment in listOf(
                    TimelineSegment.ACTIVE,
                    TimelineSegment.PENDING,
                    TimelineSegment.BLOCKED,
                )) {
                    fractions[segment] = if (rest == 0.0) {
                        0.0
                    } else {
                        rawFractions.getValue(segment) / rest * (1.0 - progress)
                    }
                }
                if (rest == 0.0) {
                    fractions[remainderState(status)] = 1.0 - progress
                }
                TimelineProgressParts(
                    done = TimelineProgressPart(
                        fraction = fractions.getValue(TimelineSegment.DONE),
                        leaves = leaves.getValue(TimelineSegment.DONE),
                        titles = titles.getValue(TimelineSegment.DONE).toList(),
                    ),
                    active = TimelineProgressPart(
                        fraction = fractions.getValue(TimelineSegment.ACTIVE),
                        leaves = leaves.getValue(TimelineSegment.ACTIVE),
                        titles = titles.getValue(TimelineSegment.ACTIVE).toList(),
                    ),
                    pending = TimelineProgressPart(
                        fraction = fractions.getValue(TimelineSegment.PENDING),
                        leaves = leaves.getValue(TimelineSegment.PENDING),
                        titles = titles.getValue(TimelineSegment.PENDING).toList(),
                    ),
                    blocked = TimelineProgressPart(
                        fraction = fractions.getValue(TimelineSegment.BLOCKED),
                        leaves = leaves.getValue(TimelineSegment.BLOCKED),
                        titles = titles.getValue(TimelineSegment.BLOCKED).toList(),
                    ),
                )
            }
            val value = TimelineMeasure(progress, remaining, status, parts)
            result[id] = value
            return value
        }

        visit(null, SessionTimelineTask.MODE_SERIAL)
        return result
    }

    private fun leafMeasure(task: SessionTimelineTask, withParts: Boolean): TimelineMeasure {
        val progress = if (task.isDone) 1.0 else clamp01(task.doneCompleted / task.doneTotal)
        val remaining = if (task.isDone) 0.0 else task.remaining
        val parts = if (!withParts) {
            null
        } else {
            val fractions = HashMap<TimelineSegment, Double>()
            val leaves = HashMap<TimelineSegment, Int>()
            val titles = HashMap<TimelineSegment, MutableList<String>>()
            for (segment in TimelineSegment.values()) {
                fractions[segment] = 0.0
                leaves[segment] = 0
                titles[segment] = mutableListOf()
            }
            fractions[TimelineSegment.DONE] = progress
            val remainder = remainderState(task.status)
            fractions[remainder] = (fractions[remainder] ?: 0.0) + (1.0 - progress)
            val bucket = if (task.isDone) TimelineSegment.DONE else remainder
            leaves[bucket] = 1
            titles[bucket] = mutableListOf(task.title)
            TimelineProgressParts(
                done = TimelineProgressPart(
                    fraction = fractions.getValue(TimelineSegment.DONE),
                    leaves = leaves.getValue(TimelineSegment.DONE),
                    titles = titles.getValue(TimelineSegment.DONE).toList(),
                ),
                active = TimelineProgressPart(
                    fraction = fractions.getValue(TimelineSegment.ACTIVE),
                    leaves = leaves.getValue(TimelineSegment.ACTIVE),
                    titles = titles.getValue(TimelineSegment.ACTIVE).toList(),
                ),
                pending = TimelineProgressPart(
                    fraction = fractions.getValue(TimelineSegment.PENDING),
                    leaves = leaves.getValue(TimelineSegment.PENDING),
                    titles = titles.getValue(TimelineSegment.PENDING).toList(),
                ),
                blocked = TimelineProgressPart(
                    fraction = fractions.getValue(TimelineSegment.BLOCKED),
                    leaves = leaves.getValue(TimelineSegment.BLOCKED),
                    titles = titles.getValue(TimelineSegment.BLOCKED).toList(),
                ),
            )
        }
        return TimelineMeasure(progress, remaining, task.status, parts)
    }

    private fun weightOf(task: SessionTimelineTask): Double =
        task.timeShare.takeIf { it.isFinite() && it > 0.0 } ?: 1.0

    private fun remainderState(status: String): TimelineSegment = when (status) {
        SessionTimelineTask.STATUS_ACTIVE -> TimelineSegment.ACTIVE
        SessionTimelineTask.STATUS_BLOCKED -> TimelineSegment.BLOCKED
        else -> TimelineSegment.PENDING
    }

    private fun clamp01(value: Double): Double =
        if (value.isFinite()) value.coerceIn(0.0, 1.0) else 0.0

    /**
     * 有效优先级：子任务显式设置覆盖父级，否则沿父链继承最近祖先。
     * 与桌面端 `prioritiesOf` 一致，包含 retired 任务的继承关系。
     */
    fun effectivePriorities(tasks: List<SessionTimelineTask>): Map<String, String?> {
        val byId = tasks.associateBy { it.id }
        val result = HashMap<String, String?>()
        val visiting = HashSet<String>()
        fun resolve(task: SessionTimelineTask): String? {
            if (result.containsKey(task.id)) return result[task.id]
            if (!visiting.add(task.id)) return null
            val own = task.priority?.takeIf { it.isNotBlank() }
            val parent = task.parent?.let { byId[it] }
            val priority = own ?: parent?.let { resolve(it) }
            visiting.remove(task.id)
            result[task.id] = priority
            return priority
        }
        for (task in tasks) resolve(task)
        return result
    }

    /**
     * 深度优先展平当前可见的任务行：跳过 retired 分支，折叠的父任务不展开子项。
     * 同级顺序保持服务端 `tasks` 数组的原始顺序。
     */
    fun visibleRows(
        tasks: List<SessionTimelineTask>,
        measures: Map<String?, TimelineMeasure>,
        priorities: Map<String, String?>,
        collapsed: Set<String>,
    ): List<TimelineTaskRow> {
        val byParent = tasks.filter { !it.isRetired }.groupBy { it.parent }
        val rows = mutableListOf<TimelineTaskRow>()
        fun walk(parent: String?, depth: Int) {
            for (task in byParent[parent].orEmpty()) {
                val children = byParent[task.id].orEmpty()
                val measure = measures[task.id] ?: TimelineMeasure(
                    progress = if (task.isDone) 1.0 else clamp01(task.doneCompleted / task.doneTotal),
                    remaining = if (task.isDone) 0.0 else task.remaining,
                    status = task.status,
                    parts = null,
                )
                rows += TimelineTaskRow(
                    task = task,
                    depth = depth,
                    hasChildren = children.isNotEmpty(),
                    measure = measure,
                    priority = priorities[task.id],
                )
                if (children.isNotEmpty() && task.id !in collapsed) {
                    walk(task.id, depth + 1)
                }
            }
        }
        walk(null, 0)
        return rows
    }

    /** 叶子任务（没有非 retired 子项）的完成数 / 总数；retired 不参与。 */
    fun leafSummary(tasks: List<SessionTimelineTask>): TimelineLeafSummary {
        val activeTasks = tasks.filter { !it.isRetired }
        val parentIds = activeTasks.map { it.parent }.toSet()
        val leaves = activeTasks.filter { it.id !in parentIds }
        return TimelineLeafSummary(
            done = leaves.count { it.isDone },
            total = leaves.size,
        )
    }

    /**
     * 百分比文案：固定 [decimals] 位小数；未完成时按显示精度封顶，
     * 不会把 99.996% 四舍五入成 100%。与桌面端 `formatProgress` 一致。
     */
    fun formatProgress(value: Double, decimals: Int = 2): String {
        val digits = decimals.coerceIn(0, 3)
        val clamped = clamp01(value)
        val percent = clamped * 100.0
        val cap = if (clamped < 1.0) 100.0 - 10.0.pow(-digits) else 100.0
        val shown = min(percent, cap)
        return String.format(Locale.US, "%.${digits}f", shown)
    }

    /** 权重展示：最多两位小数、去尾零（桌面端 `formatWeight`）。 */
    fun formatWeight(weight: Double): String {
        if (!weight.isFinite()) return "0"
        val text = String.format(Locale.US, "%.2f", weight).trimEnd('0').trimEnd('.')
        return if (text.isEmpty() || text == "-0") "0" else text
    }

    /** done 分数等数字的紧凑展示：整数不带 `.0`，小数最多两位并去尾零。 */
    fun formatCount(value: Double): String {
        if (!value.isFinite()) return "0"
        val rounded = Math.round(value * 100.0) / 100.0
        if (rounded == rounded.toLong().toDouble()) return rounded.toLong().toString()
        return String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
    }

    /** 报告页签计数：只算真正由模型生成的报告，不把 no-activity 占位算进去。 */
    fun reportTabCount(reports: List<SessionTimelineReport>): Int =
        reports.count { !it.isNoActivity }

    /** 报告按结束时间倒序（最新在前）。 */
    fun reportsNewestFirst(reports: List<SessionTimelineReport>): List<SessionTimelineReport> =
        reports.sortedByDescending { it.end }

    fun annotationsForTask(
        view: SessionTimelineView,
        treeId: String,
        taskId: String,
    ): List<SessionTimelineAnnotation> = view.annotations.filter {
        it.target.kind == "task" && it.target.tree == treeId && it.target.task == taskId
    }

    fun annotationsForReport(
        view: SessionTimelineView,
        reportId: String,
    ): List<SessionTimelineAnnotation> = view.annotations.filter {
        it.target.kind == "report" && it.target.report == reportId
    }
}
