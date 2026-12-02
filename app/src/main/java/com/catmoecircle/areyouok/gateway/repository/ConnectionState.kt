package com.catmoecircle.areyouok.gateway.repository

import com.catmoecircle.areyouok.gateway.protocol.MessageFile
import com.catmoecircle.areyouok.gateway.protocol.MessageImage
import com.catmoecircle.areyouok.gateway.protocol.Question
import com.catmoecircle.areyouok.gateway.protocol.QuestionAnswer
import com.catmoecircle.areyouok.gateway.transport.GatewayEndpoint
import com.catmoecircle.areyouok.gateway.transport.GatewayLinkKind

/** 连接状态机（交接文档 §13D：发现 → 连接 → 在线 → 错误/重连）。 */
enum class ConnectionPhase {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR,
    ;

    val isOnline: Boolean get() = this == CONNECTED
    val isBusy: Boolean get() = this == CONNECTING || this == RECONNECTING
}

data class ConnectionState(
    val phase: ConnectionPhase = ConnectionPhase.IDLE,
    val endpoint: GatewayEndpoint? = null,
    /** 网关自报名字（health.name），用于状态栏展示。 */
    val name: String? = null,
    val serverVersion: String? = null,
    val serverSeq: Long = 0L,
    val attempt: Int = 0,
    val error: String? = null,
    val lastErrorAt: Long? = null,
) {
    val isOnline: Boolean get() = phase.isOnline
    val isBusy: Boolean get() = phase.isBusy

    /** 这次连接走的是局域网 / 公网直连 / 远程域名，文案据此区分。 */
    val linkKind: GatewayLinkKind
        get() = GatewayEndpoint.linkKind(endpoint?.baseUrl)

    val displayName: String
        get() = name?.takeIf { it.isNotBlank() } ?: endpoint?.name?.takeIf { it.isNotBlank() } ?: "未连接"
}

/** 消息展示角色。 */
enum class ChatRole {
    USER,
    ASSISTANT,
    /** 模型思考链（reasoning delta），与正文分开存储、默认折叠展示。 */
    THINKING,
    TOOL,
    SYSTEM,
    /** 已作答的提问卡片：问题与用户提交的选择，留在对话里可回看（对齐桌面端）。 */
    QUESTION,
}

/** UI 直接消费的消息模型：流式 delta 会合并进最后一条 assistant 消息。 */
data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val streaming: Boolean = false,
    val pending: Boolean = false,
    val seq: Long? = null,
    val time: Long? = null,
    /** 工具名等附加说明。 */
    val meta: String? = null,
    /** 工具消息的 callId，用于把 call/result 合并成一条。 */
    val callId: String? = null,
    /** 工具调用参数（JSON 文本），展开工具行时展示。 */
    val arguments: String? = null,
    /** 工具结果信封（<path> 标签）里的文件路径，展开工具行时展示「文件」。 */
    val toolPath: String? = null,
    /** 工具结果信封（<type> 标签）里的输出类型，如 image。 */
    val toolType: String? = null,
    /** 工具已派发、结果尚未返回：工作步骤标题据此显示「正在运行命令」等实时状态。 */
    val running: Boolean = false,
    /**
     * 消息附带的图片引用（用户发的图、工具结果里的图）。
     *
     * 只存引用不存字节：点击/可见时按需向网关要预览，PC 上文件没了就显示不出来。
     */
    val images: List<MessageImage> = emptyList(),
    /** 随消息一起发出的文件附件（名称 + 字节数，内容在宿主机上，客户端不下载）。 */
    val files: List<MessageFile> = emptyList(),
    /** 问答卡片的题目列表（仅 [ChatRole.QUESTION] 使用）。 */
    val questions: List<Question> = emptyList(),
    /** 问答卡片里用户提交的回答（仅 [ChatRole.QUESTION] 使用）。 */
    val answers: List<QuestionAnswer> = emptyList(),
    /**
     * 机器注入通知的结束原因（`source.stopReason`，目前只有子代理结算带）。
     *
     * 仅 [ChatRole.SYSTEM] 使用：时间线据此把「子智能体已完成任务」
     * 和「子智能体执行失败 / 已停止」区分开（对齐桌面端的 turn-trigger 卡片）。
     */
    val stopReason: String? = null,
    /**
     * 中途更换模型的通知解析结果（DSH 的 `[model changed: …]` 系统提示）。
     *
     * 仅 [ChatRole.SYSTEM] 使用：有值时时间线不画整段英文灰字，改画一行
     * 「模型已从 A 更改为 B。」（对齐桌面端）。
     */
    val modelSwitch: ModelSwitchNotice? = null,
)

enum class NoticeLevel { INFO, WARN, ERROR }

data class GatewayNotice(
    val level: NoticeLevel,
    val text: String,
    val at: Long = System.currentTimeMillis(),
)
