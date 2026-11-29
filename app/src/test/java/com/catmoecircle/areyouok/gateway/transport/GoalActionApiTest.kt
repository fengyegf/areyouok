package com.catmoecircle.areyouok.gateway.transport

import com.catmoecircle.areyouok.gateway.protocol.GoalAction
import com.catmoecircle.areyouok.gateway.protocol.SessionGoal
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `POST /v1/sessions/{id}/goal` 的 OkHttp 实现（契约 `docs/goal-card.md` §3）。
 *
 * 用 OkHttp `Interceptor` 回放响应（测试类路径没有 MockWebServer，与 [OkHttpGatewayApiTest] 一致），
 * 覆盖 path/body、响应解析、clear 的 `goal:null` 与错误信封。
 */
class GoalActionApiTest {

    private val endpoint = GatewayEndpoint(baseUrl = "http://127.0.0.1:7788", name = "PC")

    private fun apiReturning(
        code: Int,
        body: String,
        requests: MutableList<Request>? = null,
    ): OkHttpGatewayApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests?.add(request)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("test")
                    .body(body.toResponseBody(JSON_MEDIA_TYPE))
                    .build()
            }
            .build()
        return OkHttpGatewayApi(client, { endpoint })
    }

    @Test
    fun `edit goal posts action and objective then decodes goal view`() = runTest {
        val requests = mutableListOf<Request>()
        val api = apiReturning(
            200,
            """{"ok":true,"sessionId":"s1","goal":{"id":"g1","revision":2,"objective":"新目标",
                "phase":"active","maxGoalRounds":12,"roundsStarted":1,"createdAt":100,"updatedAt":200}}""",
            requests,
        )

        val response = api.goalAction("s1", GoalAction.EDIT, "新目标")

        assertEquals("/v1/sessions/s1/goal", requests.single().url.encodedPath)
        val body = requests.single().bodyText()
        assertTrue("unexpected body: $body", body.contains("\"action\":\"edit\""))
        assertTrue("unexpected body: $body", body.contains("\"objective\":\"新目标\""))
        assertEquals("s1", response.sessionId)
        assertEquals("g1", response.goal?.id)
        assertEquals("新目标", response.goal?.objective)
        assertEquals(SessionGoal.PHASE_ACTIVE, response.goal?.phase)
    }

    @Test
    fun `clear goal omits objective and decodes null goal`() = runTest {
        val requests = mutableListOf<Request>()
        val api = apiReturning(
            200,
            """{"ok":true,"sessionId":"s1","goal":null}""",
            requests,
        )

        val response = api.goalAction("s1", GoalAction.CLEAR)

        assertEquals("/v1/sessions/s1/goal", requests.single().url.encodedPath)
        // explicitNulls=false：objective 不出现。
        assertEquals("{\"action\":\"clear\"}", requests.single().bodyText())
        assertTrue(response.ok)
        assertEquals("s1", response.sessionId)
        assertNull(response.goal)
    }

    @Test
    fun `http error envelope becomes gateway exception`() = runTest {
        val api = apiReturning(
            409,
            """{"ok":false,"error":{"code":"no_goal","message":"no current goal to mutate"}}""",
        )

        val error = runCatching { api.goalAction("s1", GoalAction.PAUSE) }.exceptionOrNull()

        assertTrue("expected GatewayException, got $error", error is GatewayException)
        error as GatewayException
        assertEquals("no_goal", error.code)
        assertEquals(409, error.httpStatus)
        assertEquals("no current goal to mutate", error.message)
    }

    @Test
    fun `200 ok false envelope becomes gateway exception`() = runTest {
        val api = apiReturning(
            200,
            """{"ok":false,"error":{"code":"goal_rejected","message":"resume completed goal"}}""",
        )

        val error = runCatching { api.goalAction("s1", GoalAction.RESUME) }.exceptionOrNull()

        assertTrue("expected GatewayException, got $error", error is GatewayException)
        error as GatewayException
        assertEquals("goal_rejected", error.code)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** 读出请求体文本（OkHttp 的 RequestBody 是一次性流）。 */
        private fun Request.bodyText(): String {
            val requestBody = body ?: return ""
            val buffer = okio.Buffer()
            requestBody.writeTo(buffer)
            return buffer.readUtf8()
        }
    }
}
