package com.catmoecircle.areyouok.ui.gateway

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.catmoecircle.areyouok.gateway.protocol.SessionSummary
import com.catmoecircle.areyouok.gateway.protocol.Workspace
import com.catmoecircle.areyouok.gateway.repository.SessionProject
import com.catmoecircle.areyouok.ui.theme.AreYouOKTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 侧边栏分组的展开规则：
 * - 默认全部收起，只自动展开「有任务」（运行中 / 等待输入 / 待审批提问）的分组；
 * - 侧边栏关闭时整个面板会离开组合（`ModalSidebar` 的 `if (visible)`），
 *   这里同时验证手动展开/收起的状态在面板重建后仍然保留。
 */
@RunWith(AndroidJUnit4::class)
class GatewayProjectListStateTest {

    @get:Rule
    val composeRule = createComposeRule()

    // Alpha / Gamma 都是空闲分组，Beta 里有一个运行中的会话。
    private val projects = listOf(
        SessionProject(
            workspace = Workspace(workspaceId = "w1", title = "Alpha"),
            sessions = listOf(SessionSummary(id = "s1", title = "alpha-chat")),
        ),
        SessionProject(
            workspace = Workspace(workspaceId = "w2", title = "Beta"),
            sessions = listOf(SessionSummary(id = "s2", title = "beta-chat", running = true)),
        ),
        SessionProject(
            workspace = Workspace(workspaceId = "w3", title = "Gamma"),
            sessions = listOf(SessionSummary(id = "s3", title = "gamma-chat")),
        ),
    )

    @Test
    fun onlyGroupsWithActiveTasksStartExpanded() {
        setContent(pendingSessionIds = emptySet())

        // 只有运行中会话所在的 Beta 默认展开，其余分组保持收起。
        composeRule.onNodeWithText("beta-chat").assertIsDisplayed()
        composeRule.onNodeWithText("alpha-chat").assertDoesNotExist()
        composeRule.onNodeWithText("gamma-chat").assertDoesNotExist()
    }

    @Test
    fun pendingInterventionExpandsItsGroup() {
        setContent(pendingSessionIds = setOf("s1"))

        // Alpha 里没有运行中的会话，但有等用户处理的审批/提问 → 展开。
        composeRule.onNodeWithText("alpha-chat").assertIsDisplayed()
        composeRule.onNodeWithText("gamma-chat").assertDoesNotExist()
    }

    @Test
    fun sessionWithRunningSubagentShowsRunningStatus() {
        // 主会话 s1 自身已经不 running（turn 结束），但它的子智能体还在跑。
        val withSubagent = listOf(
            SessionProject(
                workspace = Workspace(workspaceId = "w1", title = "Alpha"),
                sessions = listOf(SessionSummary(id = "s1", title = "alpha-chat", running = false)),
            ),
        )
        composeRule.setContent {
            AreYouOKTheme {
                GatewayProjectList(
                    projects = withSubagent,
                    selectedSessionId = "s1",
                    onSelectSession = {},
                    onNewSessionIn = {},
                    subagentRunningSessionIds = setOf("s1"),
                )
            }
        }

        // 主会话 turn 结束但子代理仍在跑 → 会话行仍显示「运行中」。
        composeRule.onNodeWithText("alpha-chat").assertIsDisplayed()
        composeRule.onAllNodesWithText("运行中").assertCountEquals(1)
    }

    @Test
    fun manualToggleSurvivesPanelRecreation() {
        var showPanel by mutableStateOf(true)

        composeRule.setContent {
            AreYouOKTheme {
                val stateHolder = rememberSaveableStateHolder()
                if (showPanel) {
                    stateHolder.SaveableStateProvider("sidebar-panel") {
                        GatewayProjectList(
                            projects = projects,
                            selectedSessionId = null,
                            onSelectSession = {},
                            onNewSessionIn = {},
                            pendingSessionIds = emptySet(),
                        )
                    }
                }
            }
        }

        // 初始：Beta（有任务）展开，Alpha / Gamma 收起。
        composeRule.onNodeWithText("beta-chat").assertIsDisplayed()
        composeRule.onNodeWithText("gamma-chat").assertDoesNotExist()

        // 手动展开 Gamma、收起 Beta。
        composeRule.onNodeWithText("Gamma").performClick()
        composeRule.onNodeWithText("gamma-chat").assertIsDisplayed()
        composeRule.onNodeWithText("Beta").performClick()
        composeRule.onNodeWithText("beta-chat").assertDoesNotExist()

        // 关闭侧边栏（面板离开组合）再重新打开。
        showPanel = false
        composeRule.waitForIdle()
        showPanel = true
        composeRule.waitForIdle()

        // 手动状态保留：Gamma 仍展开，Beta 不会被「有任务自动展开」重新弹开。
        composeRule.onNodeWithText("gamma-chat").assertIsDisplayed()
        composeRule.onNodeWithText("beta-chat").assertDoesNotExist()
        composeRule.onNodeWithText("alpha-chat").assertDoesNotExist()
    }

    private fun setContent(pendingSessionIds: Set<String>) {
        composeRule.setContent {
            AreYouOKTheme {
                GatewayProjectList(
                    projects = projects,
                    selectedSessionId = null,
                    onSelectSession = {},
                    onNewSessionIn = {},
                    pendingSessionIds = pendingSessionIds,
                )
            }
        }
    }
}
