package com.catmoecircle.areyouok.ui.chat

import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReport
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

internal data class TimelineReportSpan(
    val level: Int,
    val periodMs: Long,
)

internal data class TimelineReportLayout(
    val anchorMs: Long,
    val historyStartMs: Long,
    /** 竖向时间尺密度（dp / 小时）。 */
    val pixelsPerHour: Float,
    /** 7 天完整历史窗口的滚动内容高度。 */
    val heightDp: Float,
    val viewportHeightDp: Float,
    val initialOffsetDp: Float,
    val spans: List<TimelineReportSpan>,
    /** null 表示等宽显示所有列；非 null 时该列被聚焦加宽。 */
    val focusedLevel: Int?,
    val tickStepMs: Long,
    /** 当前 7 天窗口内、落在锚点之前的报告（按结束时间倒序）。 */
    val availableReports: List<SessionTimelineReport>,
    val nearestReportId: String?,
) {
    /** 时间戳 → 内容顶部起算的竖向位置（dp）；锚点在上、历史在下。 */
    fun positionDp(timeMs: Long): Float {
        val clamped = timeMs.coerceIn(historyStartMs, anchorMs)
        val fraction = (clamped - historyStartMs).toDouble() / TimelineReportSchedule.HISTORY_MS.toDouble()
        return (heightDp * (1.0 - fraction)).toFloat()
    }
}

/**
 * 报告页竖向时间尺的纯布局逻辑（对照 `@deepseek-ai/dsh-timeline` 0.3.0-rc.5 的
 * `client/Schedule.tsx`、`client/TimeScale.ts`、`periods.ts`）。
 *
 * - 锚点（顶部）= 当前分钟，或用户点「跳转到最后一份报告」后的历史锚点；
 * - 整条时间尺覆盖最近 7 天，越往下越早；
 * - 每层报告占一列，列宽默认聚焦某层；再点该列头可等宽显示所有列；
 * - 密度按聚焦层最近报告的典型时长拟合（让一份报告大约占视口 1/4），
 *   再按安卓端可用高度封顶，避免超长滚动容器；
 * - 报告块位置使用未四舍五入的墙钟时间映射，刻度保持分钟对齐。
 */
internal object TimelineReportSchedule {

    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L
    const val HISTORY_MS = 7L * DAY_MS
    const val DEFAULT_BASE_MS = 15L * MINUTE_MS

    /** 与 DSH 默认配置一致：15 分钟基础报告，4 倍 → 1 小时，4 倍 → 4 小时。 */
    val DEFAULT_PERIODS: List<Long> = listOf(DEFAULT_BASE_MS, HOUR_MS, 4L * HOUR_MS)

    /** 安卓端滚动容器最大内容高度（dp）：约 2.8 万 dp，兼顾可读性与渲染成本。 */
    const val MAX_HEIGHT_DP = 28_000f

    /** 移动端聚焦列宽权重：比桌面 12:1 温和，给其他层级保留可见色块。 */
    const val FOCUSED_COLUMN_WEIGHT = 5f

    const val AXIS_WIDTH_DP = 46f

    private val TICK_STEPS_MS = longArrayOf(
        MINUTE_MS,
        2L * MINUTE_MS,
        5L * MINUTE_MS,
        10L * MINUTE_MS,
        15L * MINUTE_MS,
        30L * MINUTE_MS,
        HOUR_MS,
        2L * HOUR_MS,
        3L * HOUR_MS,
        6L * HOUR_MS,
        12L * HOUR_MS,
        DAY_MS,
    )

    private val policyJson = Json { isLenient = true }

    fun minuteAt(timeMs: Long): Long = Math.floorDiv(timeMs, MINUTE_MS) * MINUTE_MS

    /**
     * 解析单份报告保存时的名义周期。`policy` 是 JSON 数组：首项为基础间隔，
     * 后续项为逐级倍率；第 N 层 = 前 N+1 项依次相乘并四舍五入。
     */
    fun savedPeriod(report: SessionTimelineReport): Long? {
        val values = runCatching {
            val array = policyJson.parseToJsonElement(report.policy) as? JsonArray ?: return@runCatching null
            array.map { element ->
                val value = (element as? JsonPrimitive)?.doubleOrNull ?: return@runCatching null
                if (!value.isFinite() || value <= 0.0 || value > DAY_MS) return@runCatching null
                value
            }
        }.getOrNull() ?: return null
        if (report.level !in values.indices) return null
        var period = values[0]
        for (index in 1..report.level) {
            period = (period * values[index]).roundToLong().toDouble()
        }
        return period.roundToLong()
    }

    /**
     * 时间尺要展示的层级列：默认配置的前三层 + 历史报告里出现过的更高层级。
     * 更高层用该层最近报告保存的 `policy` 还原周期。
     */
    fun reportPeriods(reports: List<SessionTimelineReport>): List<TimelineReportSpan> {
        val maxLevel = reports.maxOfOrNull { it.level } ?: -1
        val count = maxOf(DEFAULT_PERIODS.size, maxLevel + 1)
        return (0 until count).map { index ->
            val period = DEFAULT_PERIODS.getOrNull(index)
                ?: reports.lastOrNull { it.level == index }?.let(::savedPeriod)
                ?: MINUTE_MS
            TimelineReportSpan(level = index, periodMs = period)
        }
    }

    /** 实时锚点：当前分钟；若刚生成的报告落在当前分钟内，锚到该报告结束时间。 */
    fun liveAnchor(reports: List<SessionTimelineReport>, now: Long): Long {
        val clock = minuteAt(now)
        return reports.fold(clock) { anchor, report ->
            if (report.end < clock + MINUTE_MS) max(anchor, report.end) else anchor
        }
    }

    fun layout(
        reports: List<SessionTimelineReport>,
        now: Long,
        viewportHeightDp: Float,
        focusedLevel: Int?,
        anchorOverride: Long? = null,
    ): TimelineReportLayout {
        val viewport = viewportHeightDp.takeIf { it.isFinite() && it > 0f } ?: 420f
        val live = liveAnchor(reports, now)
        val anchor = anchorOverride ?: live
        val historyStart = anchor - HISTORY_MS
        val spans = reportPeriods(reports)
        val blocks = reports.sortedByDescending { it.end }
        val available = blocks.filter { it.end > historyStart && it.start < anchor }
        val firstLevel = available.minOfOrNull { it.level } ?: 0
        val densityLevel = focusedLevel ?: firstLevel
        val candidates = blocks.filter {
            it.level == densityLevel && it.end > historyStart && it.start < anchor
        }
        val nearest = candidates.minByOrNull { distanceToAnchor(it, anchor) }

        val typicalMs = if (nearest == null) {
            spans.getOrNull(densityLevel)?.periodMs ?: DEFAULT_BASE_MS
        } else {
            val position = candidates.indexOf(nearest)
            val first = (position - 1).coerceAtLeast(0).coerceAtMost(max(0, candidates.size - 3))
            val durations = candidates.drop(first).take(3)
                .map { (it.end - it.start).coerceAtLeast(1L) }
                .sorted()
            durations[durations.size / 2]
        }
        val fitted = viewport.toDouble() * HOUR_MS / (typicalMs.toDouble() * 4.0)
        val readable = if (nearest != null && nearest.end - nearest.start < MINUTE_MS) {
            13.0 * 8.0 * HOUR_MS / max(1L, nearest.end - nearest.start).toDouble()
        } else {
            0.0
        }
        val minDensity = viewport.toDouble() / 168.0
        val maxDensity = viewport.toDouble() * 60.0
        val fittedDensity = max(minDensity, min(maxDensity, max(fitted, readable)))
        val density = min(fittedDensity, MAX_HEIGHT_DP.toDouble() / 168.0).toFloat()
        val height = 168f * density
        val nearestEnd = nearest?.end ?: anchor
        val nearestPosition = height * (1.0 - (nearestEnd.coerceIn(historyStart, anchor) - historyStart).toDouble() / HISTORY_MS)
        val initialOffset = (nearestPosition.toFloat() - viewport * 0.08f)
            .coerceIn(0f, max(0f, height - viewport))

        return TimelineReportLayout(
            anchorMs = anchor,
            historyStartMs = historyStart,
            pixelsPerHour = density,
            heightDp = height,
            viewportHeightDp = viewport,
            initialOffsetDp = initialOffset,
            spans = spans,
            focusedLevel = focusedLevel,
            tickStepMs = chooseTickStep(density),
            availableReports = available,
            nearestReportId = nearest?.id,
        )
    }

    private fun distanceToAnchor(report: SessionTimelineReport, anchor: Long): Long =
        maxOf(report.start - anchor, anchor - report.end, 0L)

    /** 选择让相邻刻度标签至少相隔约 64dp 的时间步长。 */
    fun chooseTickStep(pixelsPerHour: Float): Long {
        for (step in TICK_STEPS_MS) {
            if (step.toDouble() / HOUR_MS * pixelsPerHour >= 64.0) return step
        }
        return DAY_MS
    }

    /** 生成当前 7 天窗口内、对齐到 [TimelineReportLayout.tickStepMs] 的时间刻度（升序）。 */
    fun ticks(layout: TimelineReportLayout): List<Long> {
        val step = layout.tickStepMs.coerceAtLeast(MINUTE_MS)
        var current = Math.floorDiv(layout.historyStartMs, step) * step
        val result = ArrayList<Long>()
        while (current <= layout.anchorMs) {
            if (current >= layout.historyStartMs) result.add(current)
            current += step
        }
        return result
    }

    /**
     * 各层级列宽（dp）。时间轴占 [axisWidthDp]，剩余宽度按权重分：
     * 聚焦列 [FOCUSED_COLUMN_WEIGHT]，其它列 1；[focusedLevel] 为 null 时等宽。
     */
    fun columnWidths(
        totalWidthDp: Float,
        axisWidthDp: Float,
        spansCount: Int,
        focusedLevel: Int?,
    ): List<Float> {
        if (spansCount <= 0) return emptyList()
        val remaining = (totalWidthDp - axisWidthDp).coerceAtLeast(0f)
        val weights = (0 until spansCount).map { index ->
            if (focusedLevel != null && index == focusedLevel) FOCUSED_COLUMN_WEIGHT else 1f
        }
        val totalWeight = weights.sum()
        return weights.map { weight -> remaining * weight / totalWeight }
    }

    /** 每列左边界（dp），第一列紧贴时间轴右侧。 */
    fun columnStarts(axisWidthDp: Float, widths: List<Float>): List<Float> {
        val starts = ArrayList<Float>(widths.size)
        var x = axisWidthDp
        for (width in widths) {
            starts.add(x)
            x += width
        }
        return starts
    }

    /** 周期短文案：15m / 1h / 4h / 1d（最多两位小数、去尾零）。 */
    fun formatPeriod(ms: Long): String {
        val (unit, size) = when {
            ms >= DAY_MS -> "d" to DAY_MS
            ms >= HOUR_MS -> "h" to HOUR_MS
            ms >= MINUTE_MS -> "m" to MINUTE_MS
            else -> "s" to 1_000L
        }
        val value = ms.toDouble() / size
        val rounded = (value * 100.0).roundToLong() / 100.0
        val text = if (rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", rounded).trimEnd('0').trimEnd('.')
        }
        return "$text$unit"
    }

    /** 报告块 / 详情里的紧凑时长：`16m 20s`、`1h 5m`、`30s`（对齐桌面端）。 */
    fun formatCompactDuration(ms: Long): String {
        val seconds = max(0L, ms) / 1_000L
        return when {
            seconds < 60L -> "${seconds}s"
            seconds < 3_600L -> "${seconds / 60L}m ${seconds % 60L}s"
            else -> "${seconds / 3_600L}h ${(seconds % 3_600L) / 60L}m"
        }
    }
}
