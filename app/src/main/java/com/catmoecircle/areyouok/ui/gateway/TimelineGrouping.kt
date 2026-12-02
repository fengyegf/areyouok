package com.catmoecircle.areyouok.ui.gateway

import com.catmoecircle.areyouok.gateway.repository.ChatMessage
import com.catmoecircle.areyouok.gateway.repository.ChatRole

/**
 * 聊天时间线的展示分组（纯 Kotlin，无 Compose 依赖，JVM 单测覆盖）。
 *
 * 与 DSH 客户端一致：一轮（user → 下一个 user 之间）里，**连续的思考 / 工具调用**
 * 收成一个工作步骤分组，助手回复把它截断——回答、调工具、再回答、再调工具时
 * 会出现多个分组，回答本身始终作为普通消息展示（分段折叠）。
 *
 * 参数：
 * - [groupWorkSteps]：false（「完全展开」档）时完全不分组，工作步骤按普通消息逐条展示；
 * - [groupWhileRunning]：true（「简洁 / 标准」）时运行中也分组（标题显示实时活动），
 *   false（「详细」）时运行中逐条实时展示，回答结束后再折叠；
 * - [deferCollapse]：true（「下次有新消息时」）时最新一轮完成后保持逐条展开，
 *   直到后面出现新的用户输入；
 * - [keepAllReplies]：true（「全部回复」）时所有 assistant 回复都留在分组外；
 *   false（「仅最终回答」）时整轮结束后，中间回复并入它前面的工作步骤分组。
 */
internal sealed interface TimelineEntry {
    val key: String

    data class Single(val message: ChatMessage) : TimelineEntry {
        override val key: String get() = "m:${message.id}"
    }

    data class WorkGroup(
        val id: String,
        val items: List<ChatMessage>,
        /** 分组已结束：标题显示「已读取文件、执行了命令」，否则显示实时活动。 */
        val closed: Boolean,
    ) : TimelineEntry {
        override val key: String get() = "w:$id"
    }
}

internal fun buildTimelineEntries(
    messages: List<ChatMessage>,
    running: Boolean,
    groupWorkSteps: Boolean = true,
    groupWhileRunning: Boolean = true,
    deferCollapse: Boolean = false,
    keepAllReplies: Boolean = true,
): List<TimelineEntry> {
    if (messages.isEmpty()) return emptyList()
    // 空正文的 assistant 只是「这一步没有回复」的落盘记录（工具步只有 reasoning +
    // tool-call）：不展示，也绝不截断工作步骤分组。
    val visible = messages.filterNot {
        it.role == ChatRole.ASSISTANT && it.text.isBlank() && it.images.isEmpty()
    }
    if (visible.isEmpty()) return emptyList()
    // 「下次有新消息时」只推迟最新一轮；末尾只有 system 通知时仍算最新。
    val latestRunStart = latestRunStart(visible)

    val entries = ArrayList<TimelineEntry>()
    var index = 0
    while (index < visible.size) {
        val message = visible[index]
        if (message.role.isTimelineBoundary) {
            entries += TimelineEntry.Single(message)
            index++
            continue
        }
        val start = index
        while (index < visible.size && !visible[index].role.isTimelineBoundary) {
            index++
        }
        val run = visible.subList(start, index).toList()
        val live = running && start == latestRunStart
        val streaming = run.any { it.streaming }
        val complete = !live && !streaming
        val deferred = deferCollapse && start == latestRunStart && complete
        if (!groupWorkSteps || deferred || (!complete && !groupWhileRunning)) {
            run.forEach { entries += TimelineEntry.Single(it) }
        } else {
            appendTurn(entries, run, live = live && !complete, keepAllReplies = keepAllReplies, complete = complete)
        }
    }
    return entries
}

/** 最新一轮的起始下标；最后一条可见消息是 user 时返回 -1（下一次输入已经到来）。 */
private fun latestRunStart(messages: List<ChatMessage>): Int {
    val last = messages.indexOfLast { it.role != ChatRole.SYSTEM }
    if (last < 0 || messages[last].role.isTimelineBoundary) return -1
    var start = last
    while (start > 0 && !messages[start - 1].role.isTimelineBoundary) {
        start--
    }
    return start
}

/**
 * 是否把时间线切成「独立一条」的边界角色。
 *
 * 用户输入、系统通知、问答卡片都把工作步骤分组截断：问答卡片是对话内容的一部分，
 * 不能被折叠进「工作步骤」里。
 */
private val ChatRole.isTimelineBoundary: Boolean
    get() = this == ChatRole.USER || this == ChatRole.SYSTEM || this == ChatRole.QUESTION

/** 一轮里的片段：一段连续的工作步骤，或一条助手回复。 */
private sealed interface TurnSegment {
    class Process(val items: List<ChatMessage>) : TurnSegment
    class Reply(val message: ChatMessage) : TurnSegment
}

/**
 * 一轮工作的分组规则：助手回复处收束上一段工作步骤，末尾那段在整轮结束后才结束。
 *
 * 「仅最终回答」只在整轮结束后生效：中间回复并入它前面的工作步骤分组（展开分组可见），
 * 最后一条回复始终留在分组外。
 */
private fun appendTurn(
    entries: MutableList<TimelineEntry>,
    run: List<ChatMessage>,
    live: Boolean,
    keepAllReplies: Boolean,
    complete: Boolean,
) {
    val segments = ArrayList<TurnSegment>()
    var pending = ArrayList<ChatMessage>()
    for (message in run) {
        if (message.role == ChatRole.ASSISTANT) {
            if (pending.isNotEmpty()) {
                segments += TurnSegment.Process(pending)
                pending = ArrayList()
            }
            segments += TurnSegment.Reply(message)
        } else {
            pending += message
        }
    }
    if (pending.isNotEmpty()) segments += TurnSegment.Process(pending)
    if (segments.isEmpty()) return

    // 一轮结束后的最后一条一定是回复：回复之后还漏进来的工作步骤（重连补发的旧
    // 工具事件、迟到的结果）不能再单独画一张卡挂在回答下面（真机现象：「回答完成
    // 后，对话末尾还多一张工具卡」），并回最终回复前面那段工作步骤里。
    if (complete) foldTrailingProcess(segments)

    val finalReplyIndex = segments.indexOfLast { it is TurnSegment.Reply }
    val foldReplies = complete && !keepAllReplies

    var groupIndex = -1
    segments.forEachIndexed { index, segment ->
        when (segment) {
            is TurnSegment.Process -> {
                val id = segment.items.first().id.ifBlank { "turn-${segment.items.first().hashCode()}" }
                entries += TimelineEntry.WorkGroup(
                    id = id,
                    items = segment.items,
                    // 后面还有回复（分组被截断）或整轮已经结束：标题改为完成摘要。
                    closed = index != segments.lastIndex || !live,
                )
                groupIndex = entries.lastIndex
            }
            is TurnSegment.Reply -> {
                val hide = foldReplies && index != finalReplyIndex
                val group = entries.getOrNull(groupIndex) as? TimelineEntry.WorkGroup
                if (hide && group != null) {
                    entries[groupIndex] = group.copy(items = group.items + segment.message)
                } else {
                    entries += TimelineEntry.Single(segment.message)
                }
            }
        }
    }
}

/**
 * 完成的一轮里，最终回复之后的工作步骤并回它前面那段分组。
 *
 * 只在整轮已经结束时做：运行中回复后面的工具调用是下一步的实时活动，必须留着。
 * 最终回复前没有工作步骤时保持原样，避免把行挪到用户消息前面。
 */
private fun foldTrailingProcess(segments: MutableList<TurnSegment>) {
    val lastReply = segments.indexOfLast { it is TurnSegment.Reply }
    if (lastReply < 0 || lastReply == segments.lastIndex) return
    val trailing = ArrayList<ChatMessage>()
    for (index in lastReply + 1 until segments.size) {
        val segment = segments[index]
        if (segment is TurnSegment.Process) trailing += segment.items
    }
    if (trailing.isEmpty()) return
    val target = (0 until lastReply).lastOrNull { segments[it] is TurnSegment.Process } ?: return
    val process = segments[target] as TurnSegment.Process
    segments[target] = TurnSegment.Process(process.items + trailing)
    segments.subList(lastReply + 1, segments.size).clear()
}
