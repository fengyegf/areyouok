package com.catmoecircle.areyouok.ui.chat

import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DSH 时间线进度引擎：对照 `@deepseek-ai/dsh-timeline` 的 `measureAll`。
 *
 * 这些用例锁住加权进度、0.9999 封顶、四段占比、状态优先级、优先级继承与折叠展平；
 * 任何一个算错都会直接反映到输入框进度条和看板百分比上。
 */
class TimelineProgressTest {

    private fun task(
        id: String,
        parent: String? = null,
        status: String = SessionTimelineTask.STATUS_PENDING,
        done: List<Double> = listOf(0.0, 1.0),
        share: Double = 1.0,
        remaining: Double? = null,
        mode: String = SessionTimelineTask.MODE_SERIAL,
        priority: String? = null,
        title: String = id,
    ) = SessionTimelineTask(
        id = id,
        parent = parent,
        title = title,
        status = status,
        done = done,
        timeShare = share,
        remaining = remaining,
        mode = mode,
        priority = priority,
    )

    @Test
    fun `weights siblings and splits four progress parts`() {
        val tasks = listOf(
            task("a", status = SessionTimelineTask.STATUS_DONE, done = listOf(1.0, 1.0), share = 3.0),
            task("b", status = SessionTimelineTask.STATUS_PENDING, share = 1.0),
        )
        val measures = TimelineProgress.measureAll(tasks)
        val overall = measures.getValue(null)

        assertEquals(0.75, overall.progress, 1e-9)
        assertEquals(SessionTimelineTask.STATUS_PENDING, overall.status)
        val parts = overall.parts!!
        assertEquals(0.75, parts.done.fraction, 1e-9)
        assertEquals(0.0, parts.active.fraction, 1e-9)
        assertEquals(0.25, parts.pending.fraction, 1e-9)
        assertEquals(0.0, parts.blocked.fraction, 1e-9)
        assertEquals(1, parts.done.leaves)
        assertEquals(listOf("a"), parts.done.titles)
        assertEquals(1, parts.pending.leaves)
        assertEquals(listOf("b"), parts.pending.titles)
        assertEquals(1.0, measures.getValue("a").progress, 1e-9)
        assertEquals(0.0, measures.getValue("b").progress, 1e-9)
    }

    @Test
    fun `groups derive progress from children and cap incomplete work below one`() {
        val tasks = listOf(
            task("g", status = SessionTimelineTask.STATUS_ACTIVE, share = 1.0),
            task("g1", parent = "g", status = SessionTimelineTask.STATUS_ACTIVE, done = listOf(1.0, 2.0), share = 2.0),
            task("g2", parent = "g", status = SessionTimelineTask.STATUS_PENDING, share = 1.0),
        )
        val measures = TimelineProgress.measureAll(tasks)
        val group = measures.getValue("g")
        assertEquals(1.0 / 3.0, group.progress, 1e-9)
        assertEquals(SessionTimelineTask.STATUS_ACTIVE, group.status)
        assertEquals(group.progress, measures.getValue(null).progress, 1e-9)
        // 组任务的存储 done 只是占位，不能覆盖从子任务派生的进度。
        val groupParts = group.parts!!
        assertEquals(1.0 / 3.0, groupParts.done.fraction, 1e-9)
        assertEquals(1.0 / 3.0, groupParts.active.fraction, 1e-9)
        assertEquals(1.0 / 3.0, groupParts.pending.fraction, 1e-9)
        assertEquals(1, groupParts.active.leaves)
        assertEquals(1, groupParts.pending.leaves)
        assertEquals(1.0, groupParts.done.fraction + groupParts.active.fraction +
            groupParts.pending.fraction + groupParts.blocked.fraction, 1e-9)

        val nearlyDone = listOf(
            task("done", status = SessionTimelineTask.STATUS_DONE, done = listOf(1.0, 1.0)),
            task("active", status = SessionTimelineTask.STATUS_ACTIVE, done = listOf(9999.0, 10000.0)),
        )
        val capped = TimelineProgress.measureAll(nearlyDone).getValue(null)
        assertEquals(SessionTimelineTask.STATUS_ACTIVE, capped.status)
        assertTrue(capped.progress <= 0.9999 + 1e-12)
        assertEquals("99.99", TimelineProgress.formatProgress(capped.progress))
    }

    @Test
    fun `status priority follows done active blocked paused pending`() {
        fun rootStatus(vararg statuses: String): String = TimelineProgress.measureAll(
            statuses.mapIndexed { index, status -> task("t$index", status = status) },
        ).getValue(null).status

        assertEquals(
            SessionTimelineTask.STATUS_ACTIVE,
            rootStatus(
                SessionTimelineTask.STATUS_PENDING,
                SessionTimelineTask.STATUS_PAUSED,
                SessionTimelineTask.STATUS_BLOCKED,
                SessionTimelineTask.STATUS_ACTIVE,
            ),
        )
        assertEquals(
            SessionTimelineTask.STATUS_BLOCKED,
            rootStatus(
                SessionTimelineTask.STATUS_PENDING,
                SessionTimelineTask.STATUS_PAUSED,
                SessionTimelineTask.STATUS_BLOCKED,
            ),
        )
        assertEquals(
            SessionTimelineTask.STATUS_PAUSED,
            rootStatus(SessionTimelineTask.STATUS_PENDING, SessionTimelineTask.STATUS_PAUSED),
        )
        assertEquals(
            SessionTimelineTask.STATUS_PENDING,
            rootStatus(SessionTimelineTask.STATUS_PENDING),
        )
        assertEquals(
            SessionTimelineTask.STATUS_DONE,
            rootStatus(SessionTimelineTask.STATUS_DONE, SessionTimelineTask.STATUS_DONE),
        )
    }

    @Test
    fun `remaining respects serial and parallel group mode`() {
        fun remaining(mode: String, vararg values: Double?): Double? = TimelineProgress.measureAll(
            buildList {
                add(task("g", mode = mode))
                values.forEachIndexed { index, value ->
                    add(task("t$index", parent = "g", remaining = value))
                }
            },
        ).getValue("g").remaining

        assertEquals(12.0, remaining(SessionTimelineTask.MODE_SERIAL, 5.0, 7.0)!!, 1e-9)
        assertEquals(7.0, remaining(SessionTimelineTask.MODE_PARALLEL, 5.0, 7.0)!!, 1e-9)
        assertNull(remaining(SessionTimelineTask.MODE_SERIAL, 5.0, null))
    }

    @Test
    fun `effective priorities inherit from ancestors and explicit child wins`() {
        val tasks = listOf(
            task("root", priority = "P1"),
            task("child", parent = "root"),
            task("urgent", parent = "root", priority = "P0"),
            task("grandchild", parent = "urgent"),
            task("plain"),
        )
        val priorities = TimelineProgress.effectivePriorities(tasks)
        assertEquals("P1", priorities["root"])
        assertEquals("P1", priorities["child"])
        assertEquals("P0", priorities["urgent"])
        assertEquals("P0", priorities["grandchild"])
        assertNull(priorities["plain"])
    }

    @Test
    fun `visible rows collapse branches and skip retired tasks`() {
        val tasks = listOf(
            task("a"),
            task("a1", parent = "a"),
            task("a2", parent = "a"),
            task("b", status = SessionTimelineTask.STATUS_RETIRED),
            task("b1", parent = "b"),
            task("c"),
        )
        val measures = TimelineProgress.measureAll(tasks)
        val priorities = TimelineProgress.effectivePriorities(tasks)

        val expanded = TimelineProgress.visibleRows(tasks, measures, priorities, emptySet())
        assertEquals(listOf("a", "a1", "a2", "c"), expanded.map { it.task.id })
        assertEquals(listOf(0, 1, 1, 0), expanded.map { it.depth })
        assertEquals(listOf(true, false, false, false), expanded.map { it.hasChildren })

        val collapsed = TimelineProgress.visibleRows(tasks, measures, priorities, setOf("a"))
        assertEquals(listOf("a", "c"), collapsed.map { it.task.id })
        assertEquals(true, collapsed.first().hasChildren)
    }

    @Test
    fun `leaf summary ignores groups and retired tasks`() {
        val tasks = listOf(
            task("g"),
            task("g1", parent = "g", status = SessionTimelineTask.STATUS_DONE),
            task("g2", parent = "g", status = SessionTimelineTask.STATUS_ACTIVE),
            task("retired", status = SessionTimelineTask.STATUS_RETIRED),
        )
        val summary = TimelineProgress.leafSummary(tasks)
        assertEquals(1, summary.done)
        assertEquals(2, summary.total)
    }

    @Test
    fun `progress and weight formatting match desktop precision rules`() {
        assertEquals("0.00", TimelineProgress.formatProgress(0.0))
        assertEquals("50.00", TimelineProgress.formatProgress(0.5))
        assertEquals("99.99", TimelineProgress.formatProgress(0.9999))
        assertEquals("99.99", TimelineProgress.formatProgress(0.99999))
        assertEquals("100.00", TimelineProgress.formatProgress(1.0))
        assertEquals("99", TimelineProgress.formatProgress(0.9999, decimals = 0))
        assertEquals("99.9", TimelineProgress.formatProgress(0.9999, decimals = 1))
        assertEquals("99.990", TimelineProgress.formatProgress(0.9999, decimals = 3))
        assertEquals("99.999", TimelineProgress.formatProgress(0.99999, decimals = 3))

        assertEquals("3", TimelineProgress.formatWeight(3.0))
        assertEquals("1.26", TimelineProgress.formatWeight(1.256))
        assertEquals("0.5", TimelineProgress.formatWeight(0.5))
        assertEquals("2", TimelineProgress.formatCount(2.0))
        assertEquals("2.5", TimelineProgress.formatCount(2.5))
    }
}
