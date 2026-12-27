package com.catmoecircle.areyouok.ui.chat

import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReport
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReportSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 报告时间尺布局：对照桌面端 `Schedule.tsx` / `TimeScale.ts` / `periods.ts`。
 * 锁住层级周期解析、7 天窗口、密度拟合与封顶、刻度步长、列宽聚焦与报告定位。
 */
class TimelineReportScheduleTest {

    private val minute = TimelineReportSchedule.MINUTE_MS
    private val hour = TimelineReportSchedule.HOUR_MS
    private val baseNow = 1_800_000_000_000L

    private fun report(
        id: String,
        level: Int,
        start: Long,
        end: Long,
        policy: String = "[900000,4,4]",
        source: String = SessionTimelineReport.SOURCE_MODEL,
        progress: String = "进展 $id",
    ) = SessionTimelineReport(
        id = id,
        level = level,
        start = start,
        end = end,
        policy = policy,
        source = source,
        toolCount = 3,
        summary = SessionTimelineReportSummary(progress = listOf(progress)),
    )

    @Test
    fun `saved policy resolves each level period and rejects invalid values`() {
        val level0 = report("r0", 0, 0, minute)
        val level1 = report("r1", 1, 0, hour)
        val level2 = report("r2", 2, 0, 4 * hour)
        assertEquals(15 * minute, TimelineReportSchedule.savedPeriod(level0))
        assertEquals(hour, TimelineReportSchedule.savedPeriod(level1))
        assertEquals(4 * hour, TimelineReportSchedule.savedPeriod(level2))
        assertNull(TimelineReportSchedule.savedPeriod(report("bad", 0, 0, minute, policy = "not-json")))
        assertNull(TimelineReportSchedule.savedPeriod(report("bad", 0, 0, minute, policy = "[]")))
        assertNull(TimelineReportSchedule.savedPeriod(report("bad", 0, 0, minute, policy = "[900000,0]")))
        assertNull(TimelineReportSchedule.savedPeriod(report("bad", 2, 0, minute, policy = "[900000]")))
    }

    @Test
    fun `report periods default to 15m 1h 4h and infer higher saved levels`() {
        val defaults = TimelineReportSchedule.reportPeriods(emptyList())
        assertEquals(listOf("15m", "1h", "4h"), defaults.map { TimelineReportSchedule.formatPeriod(it.periodMs) })

        val higher = TimelineReportSchedule.reportPeriods(
            listOf(report("r3", 3, 0, 16 * hour, policy = "[900000,4,4,4]")),
        )
        assertEquals(4, higher.size)
        assertEquals(16 * hour, higher[3].periodMs)
        assertEquals("16h", TimelineReportSchedule.formatPeriod(higher[3].periodMs))
    }

    @Test
    fun `live anchor is the current minute or a just-created report end`() {
        val now = baseNow + 22_000L
        val clock = TimelineReportSchedule.minuteAt(now)
        assertEquals(clock, TimelineReportSchedule.liveAnchor(emptyList(), now))
        val justNow = report("r", 0, clock - 10 * minute, clock + 20_000L)
        assertEquals(clock + 20_000L, TimelineReportSchedule.liveAnchor(listOf(justNow), now))
        val old = report("old", 0, clock - 30 * minute, clock - 5 * minute)
        assertEquals(clock, TimelineReportSchedule.liveAnchor(listOf(old), now))
    }

    @Test
    fun `layout maps seven days with anchor at top and history at bottom`() {
        val now = baseNow
        val clock = TimelineReportSchedule.minuteAt(now)
        val reports = listOf(
            report("r0-new", 0, clock - 15 * minute, clock - 30_000L),
            report("r0-old", 0, clock - 30 * minute, clock - 15 * minute),
            report("r1", 1, clock - hour, clock),
        )
        val layout = TimelineReportSchedule.layout(
            reports = reports,
            now = now,
            viewportHeightDp = 120f,
            focusedLevel = 0,
        )
        assertEquals(clock, layout.anchorMs)
        assertEquals(clock - TimelineReportSchedule.HISTORY_MS, layout.historyStartMs)
        assertEquals(3, layout.spans.size)
        assertEquals(listOf("r1", "r0-new", "r0-old"), layout.availableReports.map { it.id })
        assertEquals("r0-new", layout.nearestReportId)
        assertEquals(120f, layout.pixelsPerHour, 0.01f)
        assertEquals(168f * 120f, layout.heightDp, 0.1f)
        assertEquals(0f, layout.positionDp(layout.anchorMs), 0.01f)
        assertEquals(layout.heightDp, layout.positionDp(layout.historyStartMs), 0.01f)
        // 最新 15m 报告在锚点前 30s：顶部只偏移约 1dp，再减去 8% 视口后落到 0。
        assertEquals(0f, layout.initialOffsetDp, 0.01f)
    }

    @Test
    fun `layout fits older reports by scrolling to the nearest report`() {
        val clock = TimelineReportSchedule.minuteAt(baseNow)
        val reports = listOf(report("old", 0, clock - 135 * minute, clock - 120 * minute))
        val layout = TimelineReportSchedule.layout(
            reports = reports,
            now = baseNow,
            viewportHeightDp = 120f,
            focusedLevel = 0,
        )
        // 15m 典型报告 → 120dp/h；2 小时前的报告顶端在 240dp，向上留 8% 视口。
        assertEquals(240f - 120f * 0.08f, layout.initialOffsetDp, 0.2f)
        assertEquals("old", layout.nearestReportId)
    }

    @Test
    fun `layout caps content height and picks readable tick spacing`() {
        val clock = TimelineReportSchedule.minuteAt(baseNow)
        val reports = listOf(report("r", 0, clock - 15 * minute, clock - 5 * minute))
        val capped = TimelineReportSchedule.layout(
            reports = reports,
            now = baseNow,
            viewportHeightDp = 600f,
            focusedLevel = 0,
        )
        assertEquals(TimelineReportSchedule.MAX_HEIGHT_DP, capped.heightDp, 0.1f)
        assertEquals(TimelineReportSchedule.MAX_HEIGHT_DP / 168f, capped.pixelsPerHour, 0.01f)
        assertEquals(30 * minute, capped.tickStepMs)
        assertTrue(capped.heightDp <= TimelineReportSchedule.MAX_HEIGHT_DP + 0.1f)

        assertEquals(hour, TimelineReportSchedule.chooseTickStep(120f))
        assertEquals(10 * minute, TimelineReportSchedule.chooseTickStep(420f))
        assertEquals(12 * hour, TimelineReportSchedule.chooseTickStep(10f))
    }

    @Test
    fun `ticks stay inside the seven day window and align to the step`() {
        val clock = TimelineReportSchedule.minuteAt(baseNow) + 7 * minute
        val reports = listOf(report("r", 0, clock - 20 * minute, clock - 5 * minute))
        val layout = TimelineReportSchedule.layout(
            reports = reports,
            now = clock,
            viewportHeightDp = 20f,
            focusedLevel = 0,
        )
        val ticks = TimelineReportSchedule.ticks(layout)
        assertTrue(ticks.isNotEmpty())
        assertTrue(ticks.all { it >= layout.historyStartMs && it <= layout.anchorMs })
        assertTrue(ticks.all { it % layout.tickStepMs == 0L })
        assertTrue(ticks.zipWithNext().all { (a, b) -> b > a })
        assertEquals(layout.anchorMs, TimelineReportSchedule.minuteAt(layout.anchorMs))
    }

    @Test
    fun `focused column is wider than equal columns`() {
        val focused = TimelineReportSchedule.columnWidths(296f, 46f, 3, focusedLevel = 0)
        assertEquals(3, focused.size)
        assertEquals(250f * 5f / 7f, focused[0], 0.01f)
        assertEquals(250f / 7f, focused[1], 0.01f)
        assertEquals(250f, focused.sum(), 0.01f)
        assertTrue(focused[0] > focused[1] * 4f)

        val equal = TimelineReportSchedule.columnWidths(296f, 46f, 3, focusedLevel = null)
        assertEquals(listOf(250f / 3f, 250f / 3f, 250f / 3f), equal.map { it })

        val starts = TimelineReportSchedule.columnStarts(46f, focused)
        assertEquals(46f, starts[0], 0.01f)
        assertEquals(46f + focused[0], starts[1], 0.01f)
        assertEquals(296f, starts.last() + focused.last(), 0.01f)
    }

    @Test
    fun `period and compact duration formatting match desktop`() {
        assertEquals("15m", TimelineReportSchedule.formatPeriod(15 * minute))
        assertEquals("1h", TimelineReportSchedule.formatPeriod(hour))
        assertEquals("4h", TimelineReportSchedule.formatPeriod(4 * hour))
        assertEquals("1.5h", TimelineReportSchedule.formatPeriod(90 * minute))
        assertEquals("1d", TimelineReportSchedule.formatPeriod(TimelineReportSchedule.DAY_MS))
        assertEquals("30s", TimelineReportSchedule.formatPeriod(30_000L))
        assertEquals("1.5m", TimelineReportSchedule.formatPeriod(90_000L))

        assertEquals("30s", TimelineReportSchedule.formatCompactDuration(30_000L))
        assertEquals("16m 20s", TimelineReportSchedule.formatCompactDuration(980_000L))
        assertEquals("1h 5m", TimelineReportSchedule.formatCompactDuration(65 * minute))
        assertEquals("0s", TimelineReportSchedule.formatCompactDuration(-10L))
    }
}
