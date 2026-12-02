package com.catmoecircle.areyouok.gateway.repository

import com.catmoecircle.areyouok.gateway.protocol.Message
import com.catmoecircle.areyouok.gateway.protocol.MessageImage
import com.catmoecircle.areyouok.gateway.protocol.Question
import com.catmoecircle.areyouok.gateway.protocol.QuestionAnswer

/**
 * 把 REST 历史与 WS 增量（`message.delta` / 完整消息 / 工具事件）拼成时间线。
 *
 * 三条规则：
 * 1. `seq` 相同的历史/完整消息只保留一条；没有 `seq` 时用消息 `id` 当稳定身份
 *    （重连补发 / 历史分页重叠都不会重复；绝不按正文文本去重，同文本的两条真实消息各占一行）；
 * 2. 流式 delta 合并进最后一条 streaming assistant 消息，完整消息到达后落定；
 * 3. 本机发送的乐观 user 消息在服务端回显时原地替换，避免闪两条。
 *
 * 纯 Kotlin，无 Android 依赖，JVM 单测直接覆盖。
 */
class MessageAssembler {

    private val items = mutableListOf<ChatMessage>()
    private var localCounter = 0
    private var streamCounter = 0

    /**
     * 当前时间线窗口里最早一条消息的 seq（历史首页 / 往前翻页更新）。
     *
     * 比它更旧的事件属于已经翻过去的历史，不能塞进当前列表——否则会跑到第一条
     * 对话上方（真机现象：重连后工具卡/旧消息出现在最前面）。
     */
    private var windowStartSeq: Long? = null

    fun snapshot(): List<ChatMessage> = items.toList()

    fun reset(messages: List<ChatMessage>) {
        items.clear()
        items.addAll(messages)
        windowStartSeq = messages.mapNotNull { it.seq }.minOrNull()
    }

    /**
     * 迟到的消息/工具事件该插到哪一行。
     *
     * 实时事件的 `seq` 递增，插到末尾（行为与旧实现一致）；断线重连、历史与实时
     * 交错时，补发的旧事件可能比已经加载的消息还旧，必须插回它真正的位置：
     * - 落在已加载窗口内：插到「第一条 seq 更大的消息」前面。直接 append 会让它跑到
     *   时间线末尾（真机现象：回答已经结束，回答下面还挂着一张「执行了命令」的卡）；
     * - 比窗口里最早的一条还旧：属于已经翻过去的历史，当前时间线里不应该再出现
     *   （真机现象：重连后工具卡跑到第一条对话上方）。
     *
     * @return 插入下标；比窗口还旧时返回 -1（调用方丢弃这条事件）。
     */
    private fun insertionIndexFor(seq: Long?): Int {
        if (seq == null) return items.size
        val newest = items.asReversed().firstNotNullOfOrNull { it.seq }
        if (newest == null || seq >= newest) return items.size
        // 比已加载窗口还旧：当前时间线里不该出现（历史翻页会自己带回来）。
        val windowStart = windowStartSeq
        if (windowStart != null && seq < windowStart) return -1
        var index = items.size
        while (index > 0) {
            val previous = items[index - 1].seq
            // 没有 seq 的行（乐观气泡、思考派生行、本地系统提示）不参与比较，
            // 新行插在它们前面。
            if (previous != null && previous < seq) return index
            index--
        }
        return 0
    }

    /**
     * 头部拼接更早的历史（分页加载）。
     *
     * - 已存在的 `seq` / `id`（历史消息与实时消息可能重叠）不重复插入；
     * - 返回真正插入的条数，UI 用它判断「还要不要继续向上翻页」。
     */
    fun prepend(messages: List<ChatMessage>): Int {
        if (messages.isEmpty()) return 0
        val knownSeq = items.mapNotNullTo(HashSet()) { it.seq }
        val knownIds = items.mapTo(HashSet()) { it.id }
        val fresh = ArrayList<ChatMessage>(messages.size)
        for (message in messages) {
            val seq = message.seq
            if (seq != null && seq in knownSeq) continue
            if (message.id in knownIds) continue
            fresh += message
            if (seq != null) knownSeq += seq
            knownIds += message.id
        }
        if (fresh.isEmpty()) return 0
        items.addAll(0, fresh)
        // 窗口起点跟着往前挪：更早的事件现在属于已加载范围，不能再被当成「窗口外」丢弃。
        fresh.mapNotNull { it.seq }.minOrNull()?.let { freshStart ->
            windowStartSeq = windowStartSeq?.let { minOf(it, freshStart) } ?: freshStart
        }
        mergeToolBoundary(fresh.size)
        return fresh.size
    }

    /**
     * 分页边界上的一次工具调用：更早一页的最后一条是 `tool.call`（结果还没来），
     * 已加载页的第一条是它的结果。插到头部后把这两行并成一行，避免一次调用显示两次。
     */
    private fun mergeToolBoundary(insertedCount: Int) {
        if (insertedCount <= 0 || insertedCount >= items.size) return
        val callIndex = insertedCount - 1
        val resultIndex = insertedCount
        val call = items[callIndex]
        val result = items[resultIndex]
        val awaitingResult = call.role == ChatRole.TOOL &&
            call.callId == null &&
            call.meta != null &&
            call.text.isBlank()
        val resultRow = result.role == ChatRole.TOOL && result.meta == null
        if (!awaitingResult || !resultRow) return
        items[callIndex] = call.copy(
            text = result.text,
            toolPath = result.toolPath,
            toolType = result.toolType,
        )
        items.removeAt(resultIndex)
    }

    /**
     * 合并一条完整消息（REST 历史或 `message.user`/`message.assistant` 事件）。
     *
     * 身份以 `seq` 优先、其次消息 `id`：网关重连时会重放同一批持久消息
     * （帧 seq 是新的，但消息 seq/id 不变），命中已有行就原地更新，不再追加。
     */
    fun appendFull(message: Message, optimisticText: String? = null): Boolean {
        val role = message.role.toChatRole()
        val text = message.text
        val seq = message.seq
        val images = message.usableImages()
        val files = message.usableFiles()

        // 稳定身份：seq 优先，没有 seq 时用消息 id（重连补发 / 历史分页重叠时据此合并）。
        val identity = message.id
        val existing = items.indexOfFirst { item ->
            !item.pending &&
                ((seq != null && item.seq == seq) || (identity != null && item.id == identity))
        }
        if (existing >= 0) {
            items[existing] = items[existing].copy(
                text = text.ifBlank { items[existing].text },
                seq = seq ?: items[existing].seq,
                streaming = false,
                images = if (images.isNotEmpty()) images else items[existing].images,
                files = if (files.isNotEmpty()) files else items[existing].files,
            )
            return false
        }

        if (role == ChatRole.USER) {
            val optimisticIndex = items.indexOfLast { item ->
                item.pending && item.role == ChatRole.USER &&
                    (item.text == text || (optimisticText != null && item.text == optimisticText))
            }
            if (optimisticIndex >= 0) {
                items[optimisticIndex] = ChatMessage(
                    id = message.id ?: items[optimisticIndex].id,
                    role = role,
                    text = text,
                    seq = seq,
                    time = message.time ?: items[optimisticIndex].time,
                    meta = message.kind,
                    images = images,
                    files = files,
                )
                return true
            }
        }

        if (role == ChatRole.ASSISTANT) {
            finishThinking()
            val streamIndex = items.indexOfLast { it.streaming && it.role == ChatRole.ASSISTANT }
            if (streamIndex >= 0) {
                val current = items[streamIndex]
                items[streamIndex] = ChatMessage(
                    id = message.id ?: current.id,
                    role = role,
                    text = text.ifBlank { current.text },
                    streaming = false,
                    seq = seq ?: current.seq,
                    time = message.time ?: current.time,
                    meta = message.kind ?: current.meta,
                    images = if (images.isNotEmpty()) images else current.images,
                )
                return true
            }
            // 只有思考链 + 工具调用的 step：正文为空，这条 assistant 记录不是一条
            // 可见回复。早前会照样追加一条空 assistant 行，时间线在它这里被截断，
            // 于是每个工具步都单独成组（「运行了代码」卡片之间隔着一条看不见的空行），
            // 空行本身也渲染成一段空白。历史重建会丢掉空正文（见 MessageHistory），
            // 所以只有实时流能看到这个现象。
            if (text.isBlank() && images.isEmpty()) return false
        }

        val row = ChatMessage(
            id = message.id ?: seq?.let { "seq-$it" } ?: "msg-${++localCounter}",
            role = role,
            text = text,
            seq = seq,
            time = message.time,
            meta = message.kind,
            images = images,
            files = files,
            modelSwitch = if (role == ChatRole.SYSTEM) parseModelSwitchNotice(text) else null,
        )
        return insert(row, seq)
    }

    /** 按 [seq] 插到正确位置；比当前窗口还旧的历史事件直接丢弃（见 [insertionIndexFor]）。 */
    private fun insert(message: ChatMessage, seq: Long?): Boolean {
        val index = insertionIndexFor(seq)
        if (index < 0) return false
        if (index == items.size) items += message else items.add(index, message)
        return true
    }

    /**
     * 流式增量：`kind` 为 `reasoning` 时并入「思考过程」消息，否则并入最后一条 streaming assistant。
     *
     * DSH 的 `message.delta` 带 `kind: "text" | "reasoning"`，之前不分流导致思考链
     * 被当成正文显示。这里把 reasoning 单独存一条 [ChatRole.THINKING] 消息，
     * 正文增量到达时把思考消息落定，UI 可分别折叠展示。
     */
    fun appendDelta(
        delta: String,
        messageId: String? = null,
        seq: Long? = null,
        kind: String? = null,
    ): Boolean {
        if (delta.isEmpty()) return false

        if (kind == KIND_REASONING) {
            val thinkingIndex = items.indexOfLast { it.streaming && it.role == ChatRole.THINKING }
            if (thinkingIndex >= 0) {
                val current = items[thinkingIndex]
                items[thinkingIndex] = current.copy(text = current.text + delta)
                return false
            }
            items += ChatMessage(
                id = messageId ?: "thinking-${++streamCounter}",
                role = ChatRole.THINKING,
                text = delta,
                streaming = true,
            )
            return true
        }

        // 正文开始输出：把仍在流式的思考链落定，避免它继续吞后续正文。
        finishThinking()

        val streamIndex = items.indexOfLast { it.streaming && it.role == ChatRole.ASSISTANT }
        if (streamIndex >= 0) {
            val current = items[streamIndex]
            items[streamIndex] = current.copy(
                text = current.text + delta,
                seq = seq ?: current.seq,
            )
            return false
        }
        items += ChatMessage(
            id = messageId ?: "stream-${++streamCounter}",
            role = ChatRole.ASSISTANT,
            text = delta,
            streaming = true,
            seq = seq,
        )
        return true
    }

    /** 工具调用/结果：同一个 callId 复用一条工具摘要。 */
    fun appendTool(
        toolName: String?,
        callId: String?,
        summary: String?,
        seq: Long? = null,
        arguments: String? = null,
        /** 结果事件：历史里的工具调用没有 callId，结果到达时并回最近一条等待中的调用行。 */
        mergeWithPending: Boolean = false,
        /** 调用事件为 true、结果事件为 false；工作步骤标题据此显示实时活动。 */
        running: Boolean = false,
        /** 工具结果里的图片（`read_image` 之类）：只存引用，显示时按需预览。 */
        images: List<MessageImage> = emptyList(),
    ): Boolean {
        // 工具结果正文可能带 <path>/<type>/<content> 信封（DSH 把输出落盘路径写在正文里）：
        // 先解析，正文只留 content，路径/类型单独存字段，卡片展开时展示。
        val parsed = summary?.let { parseToolResultEnvelope(it) }
        val resultText = parsed?.content
        val resultPath = parsed?.path
        val resultType = parsed?.type
        if (callId != null) {
            val existing = items.indexOfLast { it.role == ChatRole.TOOL && it.callId == callId }
            if (existing >= 0) {
                val current = items[existing]
                items[existing] = current.copy(
                    text = resultText?.takeIf { it.isNotBlank() } ?: current.text,
                    meta = toolName ?: current.meta,
                    seq = seq ?: current.seq,
                    arguments = arguments ?: current.arguments,
                    running = running,
                    images = if (images.isNotEmpty()) images else current.images,
                    toolPath = resultPath ?: current.toolPath,
                    toolType = resultType ?: current.toolType,
                )
                return false
            }
        }
        // 同一事件的重连补发：seq 是稳定身份，命中时并回原行（历史里的工具行没有 callId）。
        if (seq != null) {
            val existing = items.indexOfLast { it.role == ChatRole.TOOL && it.seq == seq }
            if (existing >= 0) {
                val current = items[existing]
                items[existing] = current.copy(
                    text = resultText?.takeIf { it.isNotBlank() } ?: current.text,
                    meta = toolName ?: current.meta,
                    callId = callId ?: current.callId,
                    arguments = arguments ?: current.arguments,
                    running = running,
                    images = if (images.isNotEmpty()) images else current.images,
                    toolPath = resultPath ?: current.toolPath,
                    toolType = resultType ?: current.toolType,
                )
                return false
            }
        }
        // 补发的事件可能落在已加载窗口的中间（甚至更早），先算出它真正的位置。
        val slot = insertionIndexFor(seq)
        if (slot < 0) return false
        if (mergeWithPending) {
            // 历史里已经合并好的「调用 + 结果」行保留的是**调用**的 seq，补发的结果
            // 事件带的是**结果**的 seq，按 seq 对不上：不判断就会在末尾再挂一条同样的
            // 结果行（真机现象：回答结束后时间线底部还多一张工具卡）。
            if (isDuplicateToolResult(slot, seq, toolName, resultText)) return false
            // 历史记录里的 tool.call 没有 callId（只剩「工具名 + 空正文」），
            // 结果到达时并回**离它最近**的那条等待中的调用，不要并到更早的轮次里。
            val pending = pendingCallBefore(slot)
            if (pending >= 0) {
                val current = items[pending]
                items[pending] = current.copy(
                    text = resultText?.takeIf { it.isNotBlank() } ?: current.text,
                    meta = toolName ?: current.meta,
                    seq = seq ?: current.seq,
                    arguments = arguments ?: current.arguments,
                    running = running,
                    toolPath = resultPath ?: current.toolPath,
                    toolType = resultType ?: current.toolType,
                )
                return false
            }
        }
        val text = resultText?.takeIf { it.isNotBlank() }
            ?: toolName?.takeIf { it.isNotBlank() }
            ?: "工具调用"
        return insert(
            ChatMessage(
                id = callId ?: "tool-${++localCounter}",
                role = ChatRole.TOOL,
                text = text,
                seq = seq,
                meta = toolName,
                callId = callId,
                arguments = arguments,
                running = running,
                images = images,
                toolPath = resultPath,
                toolType = resultType,
            ),
            seq,
        )
    }

    /**
     * 补发的结果事件是否已经并进了某条历史工具行。
     *
     * 结果一定紧跟在自己的调用后面，所以只看插入位置前面最近的那条带 seq 的行：
     * 它是一次同名的、已经有输出的工具调用，就说明这一对已经合并过了。
     */
    private fun isDuplicateToolResult(
        slot: Int,
        seq: Long?,
        toolName: String?,
        resultText: String?,
    ): Boolean {
        if (seq == null) return false
        if (toolName.isNullOrBlank() && resultText.isNullOrBlank()) return false
        var index = if (slot in 0..items.size) slot else items.size
        while (index > 0 && items[index - 1].seq == null) index--
        if (index == 0) return false
        val neighbour = items[index - 1]
        val neighbourSeq = neighbour.seq ?: return false
        if (neighbourSeq >= seq) return false
        if (neighbour.role != ChatRole.TOOL || neighbour.text.isBlank()) return false
        // 工具名对得上，或者输出一模一样：都说明这一对已经合并过了。
        val sameName = !toolName.isNullOrBlank() && neighbour.meta == toolName
        val sameOutput = !resultText.isNullOrBlank() && neighbour.text == resultText
        return sameName || sameOutput
    }

    /**
     * 插入位置之前最近的一条「等待结果」的历史工具行（工具名 + 空正文）。
     *
     * 只往回找到本轮的用户输入为止：上一轮的调用不可能等到这一轮的结果，
     * 旧实现按全表 `indexOfLast` 查找，结果常常并到了很久以前的卡片上。
     */
    private fun pendingCallBefore(limit: Int): Int {
        var index = minOf(limit, items.size) - 1
        while (index >= 0) {
            val item = items[index]
            // 只以「用户输入 / 提问卡片」为界：系统灰字提示（重命名、后台任务完成）
            // 夹在中间不影响同一条调用与它的结果配对。
            if (item.role == ChatRole.USER || item.role == ChatRole.QUESTION) {
                return -1
            }
            if (item.role == ChatRole.TOOL && item.callId == null &&
                item.meta != null && item.text.isBlank()
            ) {
                return index
            }
            index--
        }
        return -1
    }

    /**
     * 把 PTC 模式注入的工具结果信封（`<path>` / `<type>`）并回最近一条工具行。
     *
     * 真机现象：工具返回图片/文件时，DSH 会把 `<path>…</path><type>image</type>`
     * 作为一条新的 user 消息注入给模型；旧实现把它当系统灰字原样显示，正文里
     * 漏出尖括号标签。它描述的其实是一次工具调用的产物，应当归到「工具」行。
     *
     * @return 是否找到并更新了工具行；没有工具行时返回 false（调用方丢弃这条消息）。
     */
    fun attachToolEnvelope(path: String?, type: String?): Boolean {
        if (path.isNullOrBlank() && type.isNullOrBlank()) return false
        val index = items.indexOfLast { it.role == ChatRole.TOOL }
        if (index < 0) return false
        val current = items[index]
        items[index] = current.copy(
            toolPath = path ?: current.toolPath,
            toolType = type ?: current.toolType,
        )
        return true
    }

    /**
     * turn 结束：所有流式消息（正文与思考链）落定，**工具行也一起落定**。
     *
     * 真机现象：一轮结束后时间线末尾还挂着一张「正在运行命令」的卡。工具结果事件
     * 丢失（断线、打断、网关只补发了调用）时 `running` 会一直是 true，只有这里把它
     * 清掉，标题才会回到「已执行了命令」。
     */
    fun finishStreaming() {
        for (index in items.indices) {
            val item = items[index]
            if (item.streaming || (item.role == ChatRole.TOOL && item.running)) {
                items[index] = item.copy(
                    streaming = false,
                    running = if (item.role == ChatRole.TOOL) false else item.running,
                )
            }
        }
    }

    /** 思考链落定：正文开始输出或完整消息到达时调用。 */
    private fun finishThinking() {
        for (index in items.indices) {
            val item = items[index]
            if (item.streaming && item.role == ChatRole.THINKING) {
                items[index] = item.copy(streaming = false)
            }
        }
    }

    fun appendLocalUser(text: String, time: Long): ChatMessage {
        val message = ChatMessage(
            id = "local-${++localCounter}",
            role = ChatRole.USER,
            text = text,
            pending = true,
            time = time,
        )
        items += message
        return message
    }

    fun removeLocalUser(text: String) {
        items.removeAll { it.pending && it.role == ChatRole.USER && it.text == text }
    }

    fun appendSystem(text: String): ChatMessage {
        val message = ChatMessage(id = "sys-${++localCounter}", role = ChatRole.SYSTEM, text = text)
        items += message
        return message
    }

    /**
     * 系统通知（DSH 的 `user/message` 但 `source.kind` 不是 `user`：后台任务完成、
     * 子代理结算、团队消息…）。按 seq 去重，作为 [ChatRole.SYSTEM] 追加，绝不进用户气泡。
     *
     * [meta] 是来源 kind、[Message.source].stopReason 是子代理结算的结束原因：
     * 时间线据此把通知画成桌面端那样的 turn-trigger 卡片。
     */
    fun appendContext(message: Message, meta: String?): Boolean {
        val seq = message.seq
        val identity = message.id
        if (items.any { item ->
                !item.pending &&
                    ((seq != null && item.seq == seq) || (identity != null && item.id == identity))
            }
        ) {
            return false
        }
        val row = ChatMessage(
            id = message.id ?: seq?.let { "seq-$it" } ?: "context-${++localCounter}",
            role = ChatRole.SYSTEM,
            text = message.text,
            seq = seq,
            time = message.time,
            meta = meta,
            stopReason = message.source?.stopReason,
            // 中途换模型的通知：解析出旧/新模型引用，时间线画成一行「模型已从 A 更改为 B。」。
            modelSwitch = parseModelSwitchNotice(message.text),
        )
        return insert(row, seq)
    }

    /**
     * 记录一次「已作答的提问」：把题目和用户选择追加成时间线里的一张卡片。
     *
     * 桌面端会把提问与答案留在对话里，App 提交后卡片消失、聊天记录里什么都没有，
     * 回看时不知道刚才选了什么。这里在提交成功后补一条 [ChatRole.QUESTION]，
     * 之后再来的流式正文自然排在它后面（顺序与真实对话一致）。
     *
     * 同一次提问只记一条（重试提交 / 补发不会重复）；[id] 用提问的 eventId 派生。
     */
    fun appendAnsweredQuestion(
        questions: List<Question>,
        answers: List<QuestionAnswer>,
        id: String,
        time: Long? = null,
    ): Boolean {
        if (questions.isEmpty()) return false
        if (items.any { it.id == id }) return false
        items += ChatMessage(
            id = id,
            role = ChatRole.QUESTION,
            text = "",
            time = time,
            questions = questions,
            answers = answers,
        )
        return true
    }

    /**
     * 历史重建后把缓存的「已作答提问」插回时间线（切会话再回来不丢卡片）。
     *
     * [afterSeq] 是作答时时间线里最大的消息 seq：插到第一条 seq 更大的消息之前，
     * 这样后续助手回复仍在卡片后面，顺序与作答当时一致。找不到锚点（历史分页没覆盖、
     * 或还没有新消息）时追加到末尾。同 id 已存在则跳过，避免重复。
     */
    fun insertAnsweredQuestion(card: ChatMessage, afterSeq: Long?): Boolean {
        if (items.any { it.id == card.id }) return false
        if (afterSeq == null) {
            items += card
            return true
        }
        val index = items.indexOfFirst { item -> item.seq != null && item.seq > afterSeq }
        if (index < 0) items += card else items.add(index, card)
        return true
    }

    private fun String.toChatRole(): ChatRole = when (lowercase()) {
        "user" -> ChatRole.USER
        "tool" -> ChatRole.TOOL
        "system" -> ChatRole.SYSTEM
        else -> ChatRole.ASSISTANT
    }

    companion object {
        /** DSH `message.delta` 的 kind：思考链增量（不是正文）。 */
        const val KIND_REASONING = "reasoning"
    }
}
