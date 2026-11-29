package com.catmoecircle.areyouok.gateway.repository

import com.catmoecircle.areyouok.gateway.protocol.OutgoingAttachment

/**
 * 一条「任务完成后发送」的待发送消息。
 *
 * 运行中用户再输入内容并选择「回答完成后追加发送」时，消息不会立刻交给网关，
 * 而是先挂成这张待发送卡片（可以修改 / 删除 / 立即发送）；当前这一轮真正跑完后，
 * 由 [GatewayRepository] 自动按加入顺序把它发出去。
 *
 * 按会话保留在内存里：切到别的对话再回来，待发送卡片不丢（对齐桌面端的队列体验）。
 *
 * @param id 本机唯一标识（用于删除 / 修改 / 发送后移除）。
 * @param sessionId 归属会话；自动发送与卡片展示都按它过滤。
 * @param text 待发送正文；可能为空（仅附件）。
 * @param attachments 随消息一起发送的附件（已在选文件时读进内存）。
 */
data class PendingMessage(
    val id: String,
    val sessionId: String,
    val text: String,
    val attachments: List<OutgoingAttachment> = emptyList(),
)
