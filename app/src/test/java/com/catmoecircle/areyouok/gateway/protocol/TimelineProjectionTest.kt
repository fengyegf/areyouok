package com.catmoecircle.areyouok.gateway.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DSH `timeline` 投影的 JSON 契约、合并语义与列表刷新保留规则。
 *
 * 事实源：`@deepseek-ai/dsh-timeline` 0.3.0-rc.5 的 `records.ts` / `projection.ts`。
 * 该投影是 `summary:false`：`session/list` 不带它，跟随会话后由网关补种；
 * 之后每次变更整块下发 View。
 */
class TimelineProjectionTest {

    private val sampleJson = """
        {"sessionId":"s-tl","projections":{"kind":"sequenced","asOfSeq":42,"values":{
          "title":"时间线会话",
          "timeline":{
            "trees":[{
              "id":"tree-1","title":"适配时间线","description":"任务树描述","createdAt":100,"lastTaskUpdate":200,
              "tasks":[
                {"id":"t1","parent":null,"title":"调研","description":"调研细节","status":"done",
                 "done":[3,3],"timeShare":3,"remaining":0,"mode":"serial","note":"已完成调研","details":"完整说明",
                 "priority":"P1","createdAt":100,"updatedAt":150,
                 "history":[{"parent":null,"title":"调研","description":"调研细节","status":"done","done":[3,3],
                             "note":"已完成调研","details":"","priority":"P1","at":150,"progress":1.0,
                             "previousProgress":0.5,"weight":3}]},
                {"id":"t2","parent":null,"title":"实现","description":"","status":"active",
                 "done":[1,2],"timeShare":1,"remaining":30,"mode":"parallel","note":"正在写","details":"",
                 "priority":null,"createdAt":100,"updatedAt":180,"history":[]}
              ]
            }],
            "annotations":[{
              "id":"note-0123456789abcdef","target":{"kind":"task","tree":"tree-1","task":"t2"},
              "text":"请优先处理这个任务","createdAt":180,
              "reply":{"text":"好的，已经调整","createdAt":190}
            }],
            "activeTreeId":"tree-1",
            "reports":[{
              "id":"report-1","level":1,"start":100,"end":200,"createdAt":210,"policy":"[]",
              "children":["report-0"],"source":"model","toolCount":4,"covered":2,"contextSeq":9,
              "workMs":50000,"summary":{"progress":["完成调研"],"uncertainties":["接口待确认"],"userActions":[]}
            }],
            "error":"上一次报告生成失败",
            "unknownFutureField":{"ignored":true}
          }
        }}}
    """.trimIndent()

    @Test
    fun `real timeline view decodes trees tasks annotations and reports`() {
        val summary = GatewayJson.json.decodeFromString<SessionSummary>(sampleJson)
        val timeline = summary.timeline!!
        assertNotNull(timeline)
        assertEquals("tree-1", timeline.activeTreeId)
        assertEquals("tree-1", timeline.activeTree?.id)
        assertEquals("适配时间线", timeline.activeTree?.title)
        assertEquals(1, timeline.trees.size)

        val tree = timeline.trees.single()
        assertEquals(100L, tree.createdAt)
        assertEquals(200L, tree.lastTaskUpdate)
        val first = tree.tasks[0]
        assertEquals("t1", first.id)
        assertNull(first.parent)
        assertTrue(first.isDone)
        assertEquals(3.0, first.doneCompleted, 0.0)
        assertEquals(3.0, first.doneTotal, 0.0)
        assertEquals("P1", first.priority)
        assertEquals(1, first.history.size)
        assertEquals(0.5, first.history.single().previousProgress!!, 0.0)
        assertEquals(3.0, first.history.single().weight, 0.0)

        val second = tree.tasks[1]
        assertEquals("t2", second.id)
        assertEquals(SessionTimelineTask.STATUS_ACTIVE, second.status)
        assertEquals(1.0, second.doneCompleted, 0.0)
        assertEquals(2.0, second.doneTotal, 0.0)
        assertEquals(1.0, second.timeShare, 0.0)
        assertEquals(30.0, second.remaining!!, 0.0)
        assertEquals(SessionTimelineTask.MODE_PARALLEL, second.mode)
        assertNull(second.priority)

        val annotation = timeline.annotations.single()
        assertEquals("task", annotation.target.kind)
        assertEquals("t2", annotation.target.task)
        assertEquals("请优先处理这个任务", annotation.text)
        assertEquals("好的，已经调整", annotation.reply?.text)

        val report = timeline.reports.single()
        assertEquals(1, report.level)
        assertEquals(100L, report.start)
        assertEquals(200L, report.end)
        assertEquals(listOf("report-0"), report.children)
        assertEquals(4, report.toolCount)
        assertEquals(50000.0, report.workMs!!, 0.0)
        assertEquals(listOf("完成调研"), report.summary.progress)
        assertEquals(listOf("接口待确认"), report.summary.uncertainties)
        assertTrue(report.summary.userActions.isEmpty())
        assertEquals("上一次报告生成失败", timeline.error)
    }

    @Test
    fun `missing or null timeline stays null for old gateways`() {
        val missing = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"values":{"title":"旧会话"}}}""",
        )
        assertNull(missing.timeline)
        assertNull(missing.projections?.values?.timeline)

        val explicitNull = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s2","projections":{"values":{"timeline":null}}}""",
        )
        assertNull(explicitNull.timeline)
    }

    @Test
    fun `merge keeps known timeline when increment lacks the key and accepts full replacements`() {
        val base = GatewayJson.json.decodeFromString<SessionSummary>(sampleJson)
        val increment = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s-tl","projections":{"kind":"sequenced","asOfSeq":43,"values":{"title":"新标题"}}}""",
        )
        val merged = base.copy(projections = base.projections.mergeWith(increment.projections))
        assertEquals("新标题", merged.displayTitle)
        assertEquals(43L, merged.projections?.asOfSeq)
        assertEquals("tree-1", merged.timeline?.activeTreeId)
        assertEquals(2, merged.timeline?.activeTree?.tasks?.size)

        // 完整 View 变更（包括清空为 {trees:[]}）是权威值，必须替换旧视图。
        val cleared = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s-tl","projections":{"kind":"sequenced","asOfSeq":44,"values":{"timeline":{
                "trees":[],"annotations":[],"activeTreeId":null,"reports":[],"error":null}}}}""",
        )
        val replaced = base.copy(projections = base.projections.mergeWith(cleared.projections))
        assertNotNull(replaced.timeline)
        assertTrue(replaced.timeline?.trees.orEmpty().isEmpty())
        assertNull(replaced.timeline?.activeTree)
    }

    @Test
    fun `list refresh hints do not wipe seeded timeline or todos`() {
        val previous = GatewayJson.json.decodeFromString<SessionSummary>(sampleJson).let { summary ->
            summary.copy(
                projections = summary.projections?.copy(
                    values = summary.projections.values?.copy(
                        todos = listOf(SessionTodo("写测试", SessionTodo.STATUS_IN_PROGRESS)),
                    ),
                ),
            )
        }
        // GET /v1/sessions 的摘要 hints：只有 title 等 summary 投影，没有 timeline/todos。
        val hint = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s-tl","projections":{"kind":"sequenced","asOfSeq":45,"values":{
                "title":"刷新后的标题","workingDirectory":"E:/work"}}}""",
        )
        val carried = hint.carrySeededProjectionsFrom(previous)
        assertEquals("刷新后的标题", carried.displayTitle)
        assertEquals("tree-1", carried.timeline?.activeTreeId)
        assertEquals(2, carried.timeline?.activeTree?.tasks?.size)
        assertEquals(1, carried.todos.size)
        assertEquals("写测试", carried.todos.single().content)

        // 远端明确带回空数组 / 空视图，是权威清除，不能继续保留旧值。
        val authoritative = hint.copy(
            projections = hint.projections?.copy(
                values = hint.projections.values?.copy(
                    timeline = SessionTimelineView(),
                    todos = emptyList(),
                ),
            ),
        )
        val cleared = authoritative.carrySeededProjectionsFrom(previous)
        assertNotNull(cleared.timeline)
        assertTrue(cleared.timeline?.trees.orEmpty().isEmpty())
        assertTrue(cleared.todos.isEmpty())

        // 没有任何已补种值时原样返回（旧网关 / 新会话）。
        assertEquals(hint, hint.carrySeededProjectionsFrom(null))
    }
}
