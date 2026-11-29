package com.catmoecircle.areyouok.gateway.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务清单（DSH `todos` 投影）的 JSON 契约与合并语义。
 *
 * 事实源：`@deepseek-ai/dsh-tool-todo` 的 `todos` 投影单元（`summary: false`）——
 * `session/list` 不带它，跟随会话后网关补的 `session/projections` 精确快照才带；
 * 元素形状是 `{content, status: pending|in_progress|completed}`。
 */
class TodoProjectionTest {

    @Test
    fun `real todos projection decodes items and status flags`() {
        val summary = GatewayJson.json.decodeFromString<SessionSummary>(
            """
            {"sessionId":"session-todo","projections":{"kind":"sequenced","asOfSeq":42,"values":{
              "title":"任务会话",
              "todos":[
                {"content":"写测试","status":"completed"},
                {"content":"跑通全量","status":"in_progress"},
                {"content":"更新文档","status":"pending"}
              ]}}}
            """.trimIndent(),
        )

        val todos = summary.todos
        assertEquals(3, todos.size)
        assertTrue(todos[0].isCompleted)
        assertTrue(todos[1].isInProgress)
        assertTrue(todos[2].isPending)
        assertEquals("写测试", todos[0].content)
        // 未知 status 按待处理兜底（不崩、不吞行）。
        val unknown = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s2","projections":{"values":{"todos":[{"content":"x","status":"blocked"}]}}}""",
        )
        assertEquals(1, unknown.todos.size)
        assertTrue(unknown.todos[0].isPending)
    }

    @Test
    fun `todos null or absent means empty list`() {
        // DSH 在首次 todo_write 之前（以及 turn/start 之后）把该投影置为 null。
        val nullTodos = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s1","projections":{"values":{"todos":null}}}""",
        )
        assertTrue(nullTodos.todos.isEmpty())
        // session/list 的摘要不带这个 summary:false 键。
        val absent = GatewayJson.json.decodeFromString<SessionSummary>(
            """{"sessionId":"s2","projections":{"values":{"title":"旧会话"}}}""",
        )
        assertTrue(absent.todos.isEmpty())
        assertNull(absent.projections?.values?.todos)
    }

    @Test
    fun `merge keeps the known todo list when the increment lacks the key`() {
        val previous = SessionProjections(
            kind = "sequenced",
            asOfSeq = 10,
            values = SessionProjectionValues(
                title = "任务会话",
                todos = listOf(SessionTodo("写测试", SessionTodo.STATUS_COMPLETED)),
            ),
        )
        // 普通 session.updated（如 tokenUsage）只带变化过的 key：不能把清单抹掉。
        val increment = SessionProjections(
            kind = "sequenced",
            asOfSeq = 11,
            values = SessionProjectionValues(title = "新标题"),
        )
        val merged = previous.mergeWith(increment)
        assertEquals("新标题", merged?.values?.title)
        assertEquals(1, merged?.values?.todos?.size)

        // todos 变更（含空数组清除）是权威值，直接覆盖。
        val cleared = previous.mergeWith(
            SessionProjections(values = SessionProjectionValues(todos = emptyList())),
        )
        assertTrue(cleared?.values?.todos.isNullOrEmpty())
    }
}
