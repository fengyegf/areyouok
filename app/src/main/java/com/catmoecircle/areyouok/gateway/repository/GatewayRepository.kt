package com.catmoecircle.areyouok.gateway.repository

import com.catmoecircle.areyouok.gateway.protocol.ActivitySubagent
import com.catmoecircle.areyouok.gateway.protocol.EventFrame
import com.catmoecircle.areyouok.gateway.protocol.EventKind
import com.catmoecircle.areyouok.gateway.protocol.GatewayJson
import com.catmoecircle.areyouok.gateway.protocol.GoalAction
import com.catmoecircle.areyouok.gateway.protocol.Intervention
import com.catmoecircle.areyouok.gateway.protocol.InterventionAnswer
import com.catmoecircle.areyouok.gateway.protocol.Message
import com.catmoecircle.areyouok.gateway.protocol.MessageFile
import com.catmoecircle.areyouok.gateway.protocol.MessageImage
import com.catmoecircle.areyouok.gateway.protocol.MessageSource
import com.catmoecircle.areyouok.gateway.protocol.ModelCatalog
import com.catmoecircle.areyouok.gateway.protocol.ModelSelection
import com.catmoecircle.areyouok.gateway.protocol.PermissionCatalog
import com.catmoecircle.areyouok.gateway.protocol.OutgoingAttachment
import com.catmoecircle.areyouok.gateway.protocol.QuestionAnswer
import com.catmoecircle.areyouok.gateway.protocol.SendMessageRequest
import com.catmoecircle.areyouok.gateway.protocol.ServerEvent
import com.catmoecircle.areyouok.gateway.protocol.SessionSummary
import com.catmoecircle.areyouok.gateway.protocol.TeamActivity
import com.catmoecircle.areyouok.gateway.protocol.Topics
import com.catmoecircle.areyouok.gateway.protocol.TranslationProvidersResponse
import com.catmoecircle.areyouok.gateway.protocol.Workspace
import com.catmoecircle.areyouok.gateway.protocol.bool
import com.catmoecircle.areyouok.gateway.protocol.carrySeededProjectionsFrom
import com.catmoecircle.areyouok.gateway.protocol.eventKind
import com.catmoecircle.areyouok.gateway.protocol.long
import com.catmoecircle.areyouok.gateway.protocol.mergeWith
import com.catmoecircle.areyouok.gateway.protocol.string
import com.catmoecircle.areyouok.gateway.protocol.withAgentTeamEnabled
import com.catmoecircle.areyouok.gateway.protocol.withGoal
import com.catmoecircle.areyouok.gateway.protocol.withModelSelection
import com.catmoecircle.areyouok.gateway.protocol.withPermissionPreset
import com.catmoecircle.areyouok.gateway.transport.GatewayEndpoint
import com.catmoecircle.areyouok.gateway.transport.GatewayException
import com.catmoecircle.areyouok.gateway.transport.GatewayTransport
import com.catmoecircle.areyouok.gateway.transport.ReconnectPolicy
import com.catmoecircle.areyouok.gateway.transport.StreamUpdate
import com.catmoecircle.areyouok.gateway.transport.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.builtins.ListSerializer

/**
 * 子智能体对话的只读预览（点右侧团队面板里的子代理打开）。
 *
 * 与主聊天完全隔离：不改 `selectedSessionId` / `messages` / `sessionRunning`，
 * 所以子代理会话不会被当成主会话（浏览它时也无法发消息）。
 * 消息复用主聊天同一套历史映射（工具卡 / 思考链 / 图片照常渲染）。
 */
data class SubagentPreview(
    /** 子代理会话 id。 */
    val sessionId: String,
    /** 直接父会话 id：DSH `subagent` 地址必需。 */
    val parentSessionId: String,
    /** `one-shot` / `continuable` / `unknown`。 */
    val mode: String?,
    val title: String,
    val running: Boolean,
    val model: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    /** 首屏加载中（没有消息时才显示整页进度）。 */
    val loading: Boolean = false,
    /** 最近一次刷新失败的用户文案；有旧消息时继续展示旧消息。 */
    val error: String? = null,
) {
    val displayTitle: String
        get() = title.takeIf { it.isNotBlank() } ?: sessionId.take(8)
}

/**
 * dsh-gateway 客户端状态机。
 *
 * - 连接生命周期：CONNECTING → CONNECTED（REST 自举 + WS 长连接）→ RECONNECTING/ERROR；
 * - 数据：workspaces / sessions / messages / pending interventions 全部以 StateFlow 暴露；
 * - 事件应用：`message.delta` 合并、`intervention.resolved` 撤卡片、`resync` 用 REST 补齐；
 * - 本机操作（send/interrupt/answer）为挂起函数，UI 自己决定并发；回答成功即从 pending 移除。
 */
class GatewayRepository(
    private val transport: GatewayTransport,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    private val _connection = MutableStateFlow(ConnectionState())
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val _workspaces = MutableStateFlow<List<Workspace>>(emptyList())
    val workspaces: StateFlow<List<Workspace>> = _workspaces.asStateFlow()

    private val _selectedWorkspaceId = MutableStateFlow<String?>(null)
    val selectedWorkspaceId: StateFlow<String?> = _selectedWorkspaceId.asStateFlow()

    private val _sessions = MutableStateFlow<List<SessionSummary>>(emptyList())
    val sessions: StateFlow<List<SessionSummary>> = _sessions.asStateFlow()

    private val _selectedSessionId = MutableStateFlow<String?>(null)
    val selectedSessionId: StateFlow<String?> = _selectedSessionId.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _pendingInterventions = MutableStateFlow<List<Intervention>>(emptyList())
    val pendingInterventions: StateFlow<List<Intervention>> = _pendingInterventions.asStateFlow()

    private val _sessionRunning = MutableStateFlow(false)
    val sessionRunning: StateFlow<Boolean> = _sessionRunning.asStateFlow()

    /**
     * 各会话「任务完成后发送」的待发送消息（按会话分组）。
     *
     * 运行中用户选「回答完成后追加发送」时先挂在这里，本轮真正结束后再由
     * [flushPendingMessages] 按加入顺序自动发出；切到别的对话再回来卡片不丢。
     */
    private val _pendingMessages = MutableStateFlow<Map<String, List<PendingMessage>>>(emptyMap())
    val pendingMessages: StateFlow<Map<String, List<PendingMessage>>> = _pendingMessages.asStateFlow()

    /** 当前会话在网关里还有更早的历史（分页）；滚动到顶时加载上一页。 */
    private val _hasOlderMessages = MutableStateFlow(false)
    val hasOlderMessages: StateFlow<Boolean> = _hasOlderMessages.asStateFlow()

    /** 正在加载更早的历史（UI 显示顶部 loading 行，并防止重复请求）。 */
    private val _loadingOlderMessages = MutableStateFlow(false)
    val loadingOlderMessages: StateFlow<Boolean> = _loadingOlderMessages.asStateFlow()

    /** DSH 模型目录；网关未实现/解析失败时是空目录（UI 隐藏模型入口）。 */
    private val _modelCatalog = MutableStateFlow(ModelCatalog())
    val modelCatalog: StateFlow<ModelCatalog> = _modelCatalog.asStateFlow()

    /** 本机沙箱权限目录；网关未实现该端点时是空目录（UI 隐藏权限入口）。 */
    private val _permissionCatalog = MutableStateFlow(PermissionCatalog())
    val permissionCatalog: StateFlow<PermissionCatalog> = _permissionCatalog.asStateFlow()

    /**
     * 右侧「团队协作」面板的数据（`GET /v1/sessions/{id}/activity`）。
     *
     * 只在面板打开时由 UI 每 2s 触发 [refreshTeamActivity]；切会话 / 断开连接 / 连接出错时清空。
     * null 表示「还没有数据」，面板显示空态。
     */
    private val _teamActivity = MutableStateFlow<TeamActivity?>(null)
    val teamActivity: StateFlow<TeamActivity?> = _teamActivity.asStateFlow()

    /** 网关没有 activity 端点（旧 dsh-gateway）：面板显示「不支持」提示而不是空转。 */
    private val _teamActivityUnsupported = MutableStateFlow(false)
    val teamActivityUnsupported: StateFlow<Boolean> = _teamActivityUnsupported.asStateFlow()

    /** 子智能体只读预览；null 表示没打开。与主聊天的会话状态互不影响。 */
    private val _subagentPreview = MutableStateFlow<SubagentPreview?>(null)
    val subagentPreview: StateFlow<SubagentPreview?> = _subagentPreview.asStateFlow()

    /**
     * 思考链翻译状态（按 messageId 缓存，UI 直接按消息 id 查）。
     *
     * 用户展开思考行即开始翻译，**不等整段思考结束**：按空行把思考切成段落，
     * 段落后面一旦出现空行（说明这段已经写完）就立刻送去翻译，边思考边出译文；
     * 还没写完的尾段先显示原文，译完自动替换。失败只落成
     * [ThinkingTranslationStatus.FAILED]，不向 UI 抛异常。
     */
    private val _translations = MutableStateFlow<Map<String, ThinkingTranslation>>(emptyMap())
    val translations: StateFlow<Map<String, ThinkingTranslation>> = _translations.asStateFlow()

    /**
     * 每条思考消息的分段翻译会话（已译段落缓存 + 在飞 worker），按最近使用排序。
     *
     * UI 每次思考增量都会调一次 [translateThinking]：这里只更新「最新原文 / 是否还在流式」，
     * worker 自己循环挑还没译的段落串行请求，所以增量再快也只按段落后台翻译。
     */
    private val translationSessions =
        object : LinkedHashMap<String, TranslationSession>(16, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, TranslationSession>?,
            ): Boolean {
                val evict = size > MAX_TRANSLATION_SESSIONS
                // 淘汰的会话要把在飞的请求停掉，否则后台 worker 会一直翻没人看的内容；
                // 同时丢掉已发布的快照，避免状态表和会话表各留一份长文本。
                eldest?.takeIf { evict }?.let { entry ->
                    entry.value.dispose()
                    _translations.update { current -> current - entry.key }
                }
                return evict
            }
        }

    /** 保护 [translationSessions] / [TranslationSession] 的可变状态与 [_translations] 发布顺序。 */
    private val translationLock = Any()

    /** 网关给的「单次翻译字符上限」缓存；null 表示还没问到，取不到时用 4000。 */
    @Volatile
    private var translationMaxChars: Int? = null

    private val _notices = MutableSharedFlow<GatewayNotice>(extraBufferCapacity = 32)
    val notices: SharedFlow<GatewayNotice> = _notices.asSharedFlow()

    private val _sessionCompletions = MutableSharedFlow<SessionCompletion>(extraBufferCapacity = 16)

    /**
     * 每轮对话结束的提醒（全局流：所有会话，包括当前没打开的）。
     *
     * 判定**只认**网关的 `turn.completed` —— 网关订阅了宿主 `session/event ·
     * turn/end`（每轮结算时恰好一条），而不是让客户端从 `running` 状态翻转去猜：
     *
     * - 状态翻转是「快照」，断线补齐、网关重启后从 `state.json` 恢复的旧
     *   `running: true`、`session.status` 的重复下发，都会把「很久以前就结束
     *   的对话」重新翻一遍 —— 这正是「干活时突然收到别的会话的完成提醒」；
     * - `turn.completed` 是事件，只有真正结束的那一刻才产生；补发的历史事件
     *   由 `seq ≤ ready.seq` 与时间戳新鲜度（[COMPLETION_FRESH_MS]）挡掉，
     *   同 `(sessionId, turn)` 也只提醒一次。
     *
     * 子智能体会话、正常等审批/回答的会话、被用户打断的轮次都不提醒。
     */
    val sessionCompletions: SharedFlow<SessionCompletion> = _sessionCompletions.asSharedFlow()

    /** 已提醒过的轮次键（`sessionId#turn`，有界 LRU）：补发/重复帧不重复打扰。 */
    private val notifiedTurns = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean =
            size > MAX_NOTIFIED_TURNS
    }

    /**
     * 网关与本机的时钟差（`网关时间 - 本机时间`，用 `ready.serverTime` 估算）。
     *
     * 手机和电脑的时钟经常差几秒到几分钟，直接拿本机时间比事件时间会把
     * 「刚结束的一轮」判成历史（或反过来）。取不到时不做时间过滤，只靠 seq。
     */
    @Volatile
    private var serverClockOffsetMs: Long? = null

    /**
     * 最近一次 `ready` 的 seq 边界。
     *
     * WS 连上后会补发 `lastAppliedSeq` 之后的历史事件（seq ≤ ready.seq），其中的
     * `turn.completed` 是过去的一轮，不能再弹「任务完成」；只有 seq 超过这个边界的
     * 新事件才算实时完成。
     */
    @Volatile
    private var replayBoundary: Long? = null

    /** 已经就「网关不支持 turn.completed」提示过的 serverId（重连不刷屏）。 */
    private var turnCapabilityWarnedFor: String? = null

    /** 上次团队活动刷新失败的错误文案（只在内容变化时 WARN 一次，避免 2s 轮询刷屏）。 */
    private var teamActivityWarnKey: String? = null

    private val assembler = MessageAssembler()

    /** 待发送消息 id 单调计数器：本机唯一，避免同毫秒内两条消息撞 id。 */
    private var pendingMessageSeq = 0L

    /**
     * 已作答提问卡片（按会话缓存，LRU 上限）。
     *
     * 切会话/重载历史时时间线由 REST 历史整体重建，而服务端历史里没有问答记录；
     * 缓存一份并在重建后按 seq 锚点插回，用户切走再回来仍能看到选了哪些选项。
     */
    private val answeredQuestions = object : LinkedHashMap<String, List<AnsweredQuestionCard>>(8, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<AnsweredQuestionCard>>?,
        ): Boolean = size > MAX_ANSWERED_QUESTION_SESSIONS
    }

    private var connectionJob: Job? = null
    private var historyJob: Job? = null

    /** 已加载历史里最小的消息 seq（`beforeSeq` 分页游标）；空列表时为 null。 */
    private var oldestSeq: Long? = null

    @Volatile
    private var lastEndpoint: GatewayEndpoint? = null

    /** WS 事件去重水位（由事件 seq 推进；`ready.seq` 只用于展示，不参与去重）。 */
    private var lastAppliedSeq: Long = 0L

    /**
     * 按需取一张图的预览字节（不落盘）。
     *
     * 走当前网关连接：相对路径由 [GatewayApi.fetchImage] 拼成 `/v1/sessions/…`
     * 并带设备令牌；失败返回 null，UI 显示「无法预览」而不是崩掉。
     */
    suspend fun fetchImage(url: String): ByteArray? {
        if (_connection.value.endpoint == null) return null
        return try {
            transport.api.fetchImage(url)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            null
        }
    }

    // ------------------------------------------------------------ 连接生命周期

    fun connect(endpoint: GatewayEndpoint) {
        val sameServer = lastEndpoint?.serverId == endpoint.serverId
        if (!sameServer) lastAppliedSeq = 0L
        connectionJob?.cancel()
        connectionJob = null
        transport.shutdown()
        lastEndpoint = endpoint
        // 换网关后旧的团队活动数据不再可信。
        clearTeamActivity()
        _connection.value = ConnectionState(
            phase = ConnectionPhase.CONNECTING,
            endpoint = endpoint,
            name = endpoint.name,
        )
        // `global` 订阅会收到所有会话的事件：别的会话里的审批/提问也能及时标记到侧边栏。
        transport.subscribe(Topics.GLOBAL)
        connectionJob = scope.launch {
            var attempt = 0
            while (isActive) {
                try {
                    bootstrap()
                    break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    attempt++
                    // 带上目标地址：扫码/发现连不上时能一眼看出打的到底是哪个 URL
                    // （局域网 http://<ip>:7788 还是公网 https://[ipv6]:7789）。
                    val message = error.toUserMessage() + "（" + endpoint.baseUrl + "）"
                    if (attempt >= MAX_BOOTSTRAP_ATTEMPTS) {
                        _connection.value = _connection.value.copy(
                            phase = ConnectionPhase.ERROR,
                            error = message,
                            attempt = attempt,
                            lastErrorAt = clock(),
                        )
                        clearTeamActivity()
                        emitNotice(NoticeLevel.ERROR, "连接失败：$message")
                        return@launch
                    }
                    _connection.value = _connection.value.copy(
                        phase = ConnectionPhase.RECONNECTING,
                        error = message,
                        attempt = attempt,
                        lastErrorAt = clock(),
                    )
                    emitNotice(NoticeLevel.WARN, "连接失败：$message，正在重试")
                    delay(ReconnectPolicy.delayMs(attempt))
                }
            }
            try {
                transport.stream(lastAppliedSeq).collect { update ->
                    handleStreamUpdate(update)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                _connection.value = _connection.value.copy(
                    phase = ConnectionPhase.ERROR,
                    error = error.toUserMessage(),
                    lastErrorAt = clock(),
                )
                clearTeamActivity()
            }
        }
    }

    fun reconnect() {
        val endpoint = lastEndpoint ?: _connection.value.endpoint ?: return
        connect(endpoint)
    }

    fun disconnect() {
        connectionJob?.cancel()
        connectionJob = null
        historyJob?.cancel()
        transport.shutdown()
        clearTeamActivity()
        _connection.value = ConnectionState(
            phase = ConnectionPhase.IDLE,
            endpoint = lastEndpoint,
            name = lastEndpoint?.name,
        )
    }

    /**
     * 忘掉某台网关：清掉用于「重连」的 [lastEndpoint]。
     *
     * 空闲状态下把连接状态里的 endpoint 也抹掉，否则设置页的「设备列表」会把
     * 已删除的网关当成当前连接补回来。正在连接时由调用方先 [disconnect]。
     */
    fun forgetEndpoint(baseUrl: String) {
        val remembered = lastEndpoint ?: return
        val normalizedRemembered = GatewayEndpoint.normalizeBaseUrl(remembered.baseUrl)
            ?: remembered.baseUrl
        val normalizedTarget = GatewayEndpoint.normalizeBaseUrl(baseUrl) ?: baseUrl
        if (normalizedRemembered != normalizedTarget) return
        lastEndpoint = null
        if (_connection.value.phase == ConnectionPhase.IDLE) {
            _connection.value = ConnectionState()
        }
    }

    /** 主动拉一次全量状态（下拉刷新/从错误恢复）。 */
    fun refresh() {
        scope.launch {
            runCatching { reloadSnapshot() }
                .onFailure { emitNotice(NoticeLevel.WARN, "刷新失败：${it.toUserMessage()}") }
        }
    }

    private suspend fun bootstrap() {
        // /v1/health 在公网返回 403（§6.1），但带 Bearer 的其他接口可用，因此不能因它中断。
        val health = try {
            transport.api.health()
        } catch (error: GatewayException) {
            if (error.isForbiddenSource) null else throw error
        }
        _connection.value = _connection.value.copy(
            phase = ConnectionPhase.CONNECTED,
            name = health?.name ?: _connection.value.name,
            serverVersion = health?.dsh ?: _connection.value.serverVersion,
            error = null,
        )
        reloadSnapshot()
        _connection.value = _connection.value.copy(phase = ConnectionPhase.CONNECTED)
    }

    private suspend fun reloadSnapshot() {
        runCatching { transport.api.workspaces() }.onSuccess { _workspaces.value = it }
        val workspaceId = _selectedWorkspaceId.value
        runCatching { transport.api.sessions(workspaceId) }.onSuccess { rawSessions ->
            val sessions = normalizeSessions(rawSessions)
            _sessions.value = sessions
            // running 只是「界面上那个绿点」，不再参与完成判定：
            // 它在网关重启 / 断线补齐后可能是过期快照，旧实现正是因此把
            // 「早就结束的对话」当成了刚跑完（见 sessionCompletions 注释）。
            val selected = _selectedSessionId.value
            if (selected == null || sessions.none { it.id == selected }) {
                sessions.firstOrNull()?.let { selectSessionInternal(it.id) } ?: selectSessionInternal(null)
            } else {
                _sessionRunning.value = sessions.firstOrNull { it.id == selected }?.running ?: false
            }
        }
        runCatching { transport.api.interventions() }.onSuccess { _pendingInterventions.value = it }
        // 两个目录都是「有更好、没有也能用」：失败静默，绝不让连接自举失败。
        runCatching { transport.api.models() }.onSuccess { _modelCatalog.value = it }
        runCatching { transport.api.permissionCatalog() }.onSuccess { _permissionCatalog.value = it }
    }

    private suspend fun handleStreamUpdate(update: StreamUpdate) {
        when (update) {
            is StreamUpdate.Ready -> {
                // ready.seq 之前的事件都是补发：完成提醒只认实时的新事件。
                replayBoundary = update.frame.seq
                // 顺便校准「网关时钟 vs 本机时钟」：补发事件的时间戳靠它判断新旧。
                update.frame.serverTime?.let { serverTime ->
                    serverClockOffsetMs = serverTime - clock()
                }
                noteCapabilities(update.frame.snapshot?.capabilities)
                update.frame.snapshot?.let { snapshot ->
                    if (snapshot.workspaces.isNotEmpty()) _workspaces.value = snapshot.workspaces
                    if (snapshot.sessions.isNotEmpty()) _sessions.value = normalizeSessions(snapshot.sessions)
                    _pendingInterventions.value = snapshot.pending
                    // 快照是 running 的权威值：界面上那个绿点跟着它对一次，
                    // 断线期间漏掉的「已结束」不会一直亮着。
                    _sessionRunning.value = _sessions.value
                        .firstOrNull { it.id == _selectedSessionId.value }
                        ?.running ?: false
                }
                _connection.value = _connection.value.copy(
                    phase = ConnectionPhase.CONNECTED,
                    serverSeq = maxOf(_connection.value.serverSeq, update.frame.seq),
                    attempt = 0,
                    error = null,
                )
                if (_selectedSessionId.value == null) {
                    _sessions.value.firstOrNull()?.let { selectSessionInternal(it.id) }
                }
            }

            is StreamUpdate.Event -> {
                val seq = update.frame.seq
                if (seq != null && seq <= lastAppliedSeq) return
                applyEvent(update.frame, live = isLive(seq))
                if (seq != null) {
                    lastAppliedSeq = seq
                    _connection.value = _connection.value.copy(
                        serverSeq = maxOf(_connection.value.serverSeq, seq),
                    )
                }
            }

            is StreamUpdate.Resynced -> {
                emitNotice(NoticeLevel.WARN, "连接出现缺口，正在重新同步")
                // 先把水位记下来再清零：`sinceSeq` 必须是「我们真正看到过的最后一条」，
                // 否则会退化成「把整个 ring 重新回放一遍」（旧实现的补齐串味就在这里）。
                val since = lastAppliedSeq
                lastAppliedSeq = 0L
                catchUpAfterResync(since)
            }

            is StreamUpdate.ProtocolError -> emitNotice(
                NoticeLevel.WARN,
                "网关错误 ${update.code}：${update.message}",
            )

            is StreamUpdate.Disconnected -> {
                if (_connection.value.phase == ConnectionPhase.ERROR) return
                _connection.value = _connection.value.copy(
                    phase = ConnectionPhase.RECONNECTING,
                    attempt = update.attempt,
                    error = update.cause?.toUserMessage(),
                )
            }
        }
    }

    /** `resync` 后用 `/v1/events?sinceSeq=` 补发；缺口太大则整页刷新。 */
    private suspend fun catchUpAfterResync(since: Long) {
        val page = runCatching { transport.api.events(since.takeIf { it > 0L }) }.getOrNull()
        if (page != null && !page.gap && page.events.isNotEmpty()) {
            page.events.forEach { event ->
                val seq = event.seq
                if (seq != null && seq <= lastAppliedSeq) return@forEach
                // 补齐的事件一律按「历史」处理：可以重建状态，但绝不触发每轮结束提醒。
                applyEvent(event.toEventFrame(), live = false)
                if (seq != null) lastAppliedSeq = seq
            }
            page.seq?.let { seq -> _connection.value = _connection.value.copy(serverSeq = seq) }
        } else {
            lastAppliedSeq = 0L
            runCatching { reloadSnapshot() }
        }
    }

    private fun ServerEvent.toEventFrame(): EventFrame = EventFrame(
        seq = seq,
        id = id,
        topic = topic,
        kind = kind,
        ts = ts,
        data = data,
    )

    /** 实时事件 = 在本次 `ready` 边界之后的、并且不是补齐/重放来的。 */
    private fun isLive(seq: Long?): Boolean {
        val boundary = replayBoundary ?: return false
        return seq != null && seq > boundary
    }

    /**
     * 明确的补发/重放事件（落在本次 `ready` 边界及之前）。
     *
     * 还没见过 `ready` 时不做判断（按实时处理），兼容没有握手帧的旧调用方。
     * 补发的 `turn.start` / `turn.end` / `session.status` 是「过去的状态」，
     * 不能再拿去改界面上的运行状态——否则重连后一轮早已结束的对话会被重新点亮
     * （真机现象：回答完成后末尾一直显示「正在运行命令」）。
     * 连接当下的权威运行状态来自 `ready.snapshot.sessions[].running`。
     */
    private fun isReplay(seq: Long?): Boolean {
        val boundary = replayBoundary ?: return false
        return seq != null && seq <= boundary
    }

    /**
     * 每次 `ready` 检查一次网关能力：没有 `turn.completed` 说明桌面端插件还是旧版，
     * 「每轮结束提醒」会静默失效 —— 明确提示一次，别让用户以为功能坏了。
     *
     * 每个网关（serverId）只提示一次，重连不刷屏。
     */
    private fun noteCapabilities(capabilities: List<String>?) {
        val caps = capabilities.orEmpty()
        val serverId = lastEndpoint?.serverId ?: ""
        if (CAPABILITY_TURN_COMPLETED in caps) {
            if (turnCapabilityWarnedFor == serverId) turnCapabilityWarnedFor = null
            return
        }
        if (turnCapabilityWarnedFor == serverId) return
        turnCapabilityWarnedFor = serverId
        emitNotice(
            NoticeLevel.WARN,
            "桌面端 dsh-gateway 版本较旧：没有「每轮结束」事件，完成提醒不可用；请更新插件并重启 DSH",
        )
    }

    // ------------------------------------------------------------ 事件应用

    private fun applyEvent(frame: EventFrame, live: Boolean = true) {
        val data = frame.data
        val sessionId: String? = data.string("sessionId")
            ?: data.string("agentId")
            ?: Topics.sessionIdOf(frame.topic)

        when (frame.eventKind()) {
            EventKind.SESSION_STATUS -> {
                // 缺 `running` 的畸形帧直接忽略：旧实现按 false 兜底，会把任意一条
                // 形状不对的 status 当成「跑完了」。
                val running = data.bool("running") ?: return
                if (isReplay(frame.seq)) return
                updateSessionRunning(sessionId, running)
            }

            EventKind.SESSION_UPDATED -> {
                val summary = decodeSessionSummary(data) ?: return
                upsertSession(summary)
            }

            EventKind.MESSAGE_USER -> {
                val message = decodeMessage(data) ?: return
                if (!isSelected(sessionId)) return
                // PTC 模式把工具结果（`<path>…</path><type>image</type>` 信封）作为
                // user 消息注入：这不是聊天内容，并回最近一条工具行（聊天里的「工具」卡片），
                // 否则正文会漏出尖括号标签（真机现象）。
                if (MessageMapping.isPtcContext(message) ||
                    (message.source?.kind != "user" && MessageMapping.isToolEnvelopeText(message.text))
                ) {
                    val envelope = parseToolResultEnvelope(message.text)
                    if (envelope.hadEnvelope) {
                        assembler.attachToolEnvelope(envelope.path, envelope.type)
                        publishMessages()
                    }
                    return
                }
                // DSH 会把运行时上下文 / system-reminder / 后台任务完成通知等机器内容
                // 以 user 消息落盘。按 `source.kind` 分类：真人消息才进用户气泡，
                // 系统通知进灰色提示行，纯上下文直接丢弃（详见 MessageMapping）。
                val chats = message.toTimelineMessages()
                if (chats.isEmpty()) return
                val only = chats.singleOrNull()
                if (only != null && only.role == ChatRole.SYSTEM) {
                    assembler.appendContext(message, only.meta)
                } else {
                    assembler.appendFull(message)
                }
                publishMessages()
            }

            EventKind.MESSAGE_ASSISTANT -> {
                val message = decodeMessage(data) ?: return
                if (!isSelected(sessionId)) return
                assembler.appendFull(message)
                publishMessages()
            }

            EventKind.MESSAGE_DELTA -> {
                if (!isSelected(sessionId)) return
                // 补发/重放的增量属于「已经落定」的消息：再按增量往时间线里灌，
                // 会在末尾多出一段孤立的流式残句（真机现象：回答结束后下面又冒出内容）。
                // 这些内容会由随后的完整 `message.assistant` 落定，直接丢弃即可。
                if (isReplay(frame.seq)) return
                val nested = data["message"] as? JsonObject
                val text = data.string("text") ?: data.string("delta") ?: nested?.string("text")
                if (text.isNullOrEmpty()) return
                val messageId = data.string("messageId") ?: nested?.string("id")
                // 网关把流式增量分成 text / reasoning 两类（kind），思考链单独成条，
                // 不能混进 assistant 正文。
                val kind = data.string("kind")
                // 注意：事件 seq ≠ 消息 seq，这里只按 messageId 归并，避免污染历史去重键。
                assembler.appendDelta(text, messageId, kind = kind)
                publishMessages()
            }

            // 补发的开启/结束只是「过去发生过」，不能拿来改当前运行状态：界面上那个
            // 绿点与「正在运行…」标题都以连接时的快照 + 之后的实时事件为准。
            EventKind.TURN_START -> if (!isReplay(frame.seq)) updateSessionRunning(sessionId, true)

            EventKind.TURN_END -> {
                // 补发的旧 turn.end 不能收尾正在跑的这一轮（会把它上面的工具行
                // 误标成「已执行」），所以整段只在非补发时生效。
                if (!isReplay(frame.seq)) {
                    updateSessionRunning(sessionId, false)
                    if (isSelected(sessionId)) {
                        assembler.finishStreaming()
                        publishMessages()
                    }
                }
            }

            EventKind.TURN_COMPLETED -> onTurnCompleted(frame, sessionId, live)

            EventKind.TOOL_CALL -> {
                if (!isSelected(sessionId)) return
                assembler.appendTool(
                    toolName = data.string("toolName") ?: data.string("name") ?: data.string("tool"),
                    callId = data.string("callId") ?: data.string("id"),
                    summary = data.string("summary") ?: data.string("title"),
                    seq = data.long("seq"),
                    arguments = data.string("arguments"),
                    running = true,
                )
                publishMessages()
            }

            EventKind.TOOL_RESULT -> {
                if (!isSelected(sessionId)) return
                assembler.appendTool(
                    toolName = data.string("toolName") ?: data.string("name"),
                    callId = data.string("callId") ?: data.string("id"),
                    summary = data.string("summary") ?: data.string("text") ?: data.string("result"),
                    seq = data.long("seq"),
                    mergeWithPending = true,
                    running = false,
                    images = decodeImages(data),
                )
                publishMessages()
            }

            EventKind.APPROVAL_REQUEST -> addIntervention(
                Intervention.fromEvent(frame.id, sessionId, Intervention.KIND_APPROVAL, data),
            )

            EventKind.QUESTION_REQUEST -> addIntervention(
                Intervention.fromEvent(frame.id, sessionId, Intervention.KIND_QUESTION, data),
            )

            EventKind.INTERVENTION_RESOLVED -> {
                val eventId = data.string("eventId") ?: frame.id ?: return
                removeIntervention(eventId)
                val by = data.string("by")
                if (by != null && by != "this") {
                    emitNotice(NoticeLevel.INFO, "该请求已在其他设备处理")
                }
            }

            EventKind.WORKSPACE_UPDATED -> {
                val workspace = runCatching {
                    GatewayJson.json.decodeFromJsonElement(Workspace.serializer(), data)
                }.getOrNull() ?: return
                if (workspace.key.isNotBlank()) {
                    val current = _workspaces.value
                    val index = current.indexOfFirst { it.key == workspace.key }
                    _workspaces.value = if (index >= 0) {
                        current.toMutableList().also { it[index] = workspace }
                    } else {
                        current + workspace
                    }
                }
            }

            EventKind.UNKNOWN -> Unit
        }
    }

    private fun decodeMessage(data: JsonObject): Message? {
        val source = (data["message"] as? JsonObject) ?: data
        val decoded = runCatching {
            GatewayJson.json.decodeFromJsonElement(Message.serializer(), source)
        }.getOrNull() ?: return null
        val images = decodeImages(data)
        val files = decodeFiles(data)
        // 网关在事件顶层另带 `seq` / `time` / `role` / `text` / `source`：
        // `data.message` 只是 DSH 原始消息（没有 seq），只解码它会丢掉事件 seq。
        // 而 seq 是消息在时间线里的稳定身份：丢了以后重连补发 / 历史分页无法识别
        // 「这条我已经有了」，同一条消息会被再插一条（真机「重连后首条消息重复」）。
        val message = decoded.copy(
            seq = data.long("seq") ?: decoded.seq,
            time = data.long("time") ?: decoded.time,
            role = data.string("role") ?: decoded.role,
            text = decoded.text.ifBlank { data.string("text") ?: "" },
            images = if (images.isNotEmpty()) images else decoded.images,
            files = if (files.isNotEmpty()) files else decoded.files,
            source = decoded.source ?: decodeSource(data["source"] as? JsonObject),
        )
        return message.takeIf {
            it.text.isNotBlank() || it.seq != null || it.images.isNotEmpty() || it.files.isNotEmpty()
        }
    }

    /** 事件顶层的 `files`（网关从 DSH content 块里拆出来的文件附件引用）。 */
    private fun decodeFiles(data: JsonObject): List<MessageFile> {
        val raw = data["files"] as? JsonArray ?: return emptyList()
        return runCatching {
            GatewayJson.json.decodeFromJsonElement(ListSerializer(MessageFile.serializer()), raw)
        }.getOrDefault(emptyList()).filter { it.isUsable }
    }

    /** 事件顶层的 `images`（网关从 DSH content 块里拆出来的图片引用）。 */
    private fun decodeImages(data: JsonObject): List<MessageImage> {
        val raw = data["images"] as? JsonArray ?: return emptyList()
        return runCatching {
            GatewayJson.json.decodeFromJsonElement(ListSerializer(MessageImage.serializer()), raw)
        }.getOrDefault(emptyList()).filter { it.isUsable }
    }

    private fun decodeSource(value: JsonObject?): MessageSource? = value?.let { source ->
        runCatching {
            GatewayJson.json.decodeFromJsonElement(MessageSource.serializer(), source)
        }.getOrNull()
    }

    private fun decodeSessionSummary(data: JsonObject): SessionSummary? {
        // WS `session.updated` 的形状是 `{sessionId, summary:{...}}`；
        // REST/快照则直接是 SessionSummary 本身。
        val source = (data["session"] as? JsonObject)
            ?: (data["summary"] as? JsonObject)
            ?: data
        val summary = runCatching {
            GatewayJson.json.decodeFromJsonElement(SessionSummary.serializer(), source)
        }.getOrNull()
        return summary?.takeIf { it.id.isNotBlank() }
    }

    private fun isSelected(sessionId: String?): Boolean =
        sessionId == null || sessionId == _selectedSessionId.value

    private fun publishMessages() {
        _messages.value = assembler.snapshot()
    }

    /**
     * 过滤掉没有主键的会话、去重，并按 DSH 桌面端的规则隐藏噪音会话：
     *
     * 1. 空 `id`：DSH 的 session 主键字段是 `sessionId`，历史上出现过解出的 `id`
     *    为空串的情况（空 key 在 LazyColumn 里会直接抛 `Key "" was already used` 闪退）。
     * 2. 子代理会话：不在侧边栏展示（REST 已过滤，这里兜底 WS 增量）。
     * 3. 空白会话（`blank`，还没发过任何消息）：只保留「当前选中的那一个」。
     *    DSH 每次新建会话都会留下一条空会话，桌面端同样只显示当前空白会话，
     *    否则侧边栏会出现一堆标题是 `session-…`、点进去什么都没有的行。
     */
    private fun normalizeSessions(list: List<SessionSummary>): List<SessionSummary> {
        val selected = _selectedSessionId.value
        // GET /v1/sessions 与 ready snapshot 只带 summary 投影；todos / timeline 这类
        // summary:false 投影是跟随会话后由网关补种的，整表刷新时必须按会话保留，
        // 否则用户停在当前会话里刷新一次列表，进度条和任务树就会凭空消失。
        val previous = _sessions.value.associateBy { it.id }
        return list
            .map { session -> session.carrySeededProjectionsFrom(previous[session.id]) }
            .filter { it.id.isNotBlank() && !it.isSubagent }
            .distinctBy { it.id }
            .filter { !it.isBlank || it.id == selected }
    }

    private fun upsertSession(summary: SessionSummary) {
        // 空 sessionId 会在 LazyColumn 里产生重复 key（""），直接丢弃；同一会话只保留一行。
        if (summary.id.isBlank()) return
        // 子代理会话、以及「不是当前选中」的空白会话都不进侧边栏（见 normalizeSessions）。
        if (summary.isSubagent) {
            _sessions.value = _sessions.value.filterNot { it.id == summary.id }
            return
        }
        if (summary.isBlank && summary.id != _selectedSessionId.value) {
            _sessions.value = _sessions.value.filterNot { it.id == summary.id }
            return
        }
        val current = _sessions.value
        val index = current.indexOfFirst { it.id == summary.id }
        _sessions.value = if (index >= 0) {
            val existing = current[index]
            current.toMutableList().also { list ->
                list[index] = existing.copy(
                    title = summary.title ?: existing.title,
                    workspaceId = summary.workspaceId ?: existing.workspaceId,
                    running = summary.running,
                    pendingInput = summary.pendingInput,
                    updatedAt = summary.updatedAt ?: existing.updatedAt,
                    lastSeq = summary.lastSeq ?: existing.lastSeq,
                    cwd = summary.cwd ?: existing.cwd,
                    // DSH 的 blank 只会 true → false（第一个 turn 之后），不会回退。
                    blank = existing.blank && summary.blank,
                    // 投影（modelSelection / permissions / agentTeam …）只随
                    // `session.updated` 增量下发：旧实现整体丢掉，会让「智能体团队协作」
                    // 这类只由投影决定的开关在会话里彻底消失。
                    projections = existing.projections.mergeWith(summary.projections),
                )
            }
        } else {
            listOf(summary) + current
        }
        if (summary.id == _selectedSessionId.value) {
            _sessionRunning.value = summary.running
        }
    }

    /** 第一次发消息后会话不再是空白会话，本地先翻转，避免切走后被隐藏。 */
    private fun markSessionPrompted(sessionId: String) {
        _sessions.value = _sessions.value.map {
            if (it.id == sessionId && it.blank) it.copy(blank = false) else it
        }
    }

    private fun updateSessionRunning(sessionId: String?, running: Boolean) {
        val id = sessionId ?: _selectedSessionId.value ?: return
        _sessions.value = _sessions.value.map { if (it.id == id) it.copy(running = running) else it }
        if (id == _selectedSessionId.value) {
            _sessionRunning.value = running
        }
    }

    /**
     * 网关的 `turn.completed`：一轮对话真正结束，决定要不要弹「任务完成」。
     *
     * 过滤顺序（任何一道不通过就静默丢弃，**不**弹提醒）：
     * 1. 必须实时：补齐/重放的事件（[live] 为 false，或 seq 没越过 `ready` 边界）；
     * 2. 必须新鲜：发布时刻到现在的间隔不超过 [COMPLETION_FRESH_MS]（用网关时钟算，
     *    避免手机与电脑时钟不一致）；这是「连上后突然弹一堆早就结束的对话」的最后一道闸；
     * 3. 同一轮只提醒一次（`sessionId#turn`）；
     * 4. 子智能体会话不提醒；
     * 5. 正在等审批/回答的会话不提醒——它没结束，只是卡住了，那种情况由
     *    审批/提问通知负责；
     * 6. 用户主动打断（aborted / cancelled / interrupted）不提醒。
     */
    private fun onTurnCompleted(frame: EventFrame, eventSessionId: String?, live: Boolean) {
        if (!live) return
        val data = frame.data
        val sessionId = data.string("sessionId") ?: eventSessionId ?: return
        if (sessionId.isBlank()) return
        if (data.bool("subagent") == true) return

        val age = turnAgeMs(frame.ts, data.long("time"))
        if (age != null && age > COMPLETION_FRESH_MS) return

        val turn = data.long("turn")
        val key = turnKey(sessionId, turn, frame.id ?: frame.seq)
        if (!markTurnNotified(key)) return

        val summary = _sessions.value.firstOrNull { it.id == sessionId }
        if (summary?.isSubagent == true) return
        if (_pendingInterventions.value.any { it.sessionId == sessionId }) return
        val reason = data.string("reason")
        if (reason != null && ABORT_REASONS.any { reason.contains(it, ignoreCase = true) }) return

        // 结束的会话一定不再 running：界面上那个绿点先落下来（实时事件比快照更新）。
        updateSessionRunning(sessionId, false)
        // 本轮真正跑完：把该会话排队的「任务完成后发送」按顺序自动发出去。
        if (_pendingMessages.value[sessionId].orEmpty().isNotEmpty()) {
            scope.launch { flushPendingMessages(sessionId) }
        }
        _sessionCompletions.tryEmit(
            SessionCompletion(
                sessionId = sessionId,
                title = summary?.displayTitle
                    ?: data.string("title")?.takeIf { it.isNotBlank() },
                time = clock(),
            ),
        )
    }

    /** 事件「距现在多久」（ms）；拿不到时间戳或没有时钟基准时返回 null（不做时间过滤）。 */
    private fun turnAgeMs(frameTs: Long?, eventTime: Long?): Long? {
        val publishedAt = frameTs ?: eventTime ?: return null
        val offset = serverClockOffsetMs ?: return null
        return clock() + offset - publishedAt
    }

    /** 轮次键：优先 `sessionId#turn`，退化成事件 id/seq（同一事件不会重复提醒）。 */
    private fun turnKey(sessionId: String, turn: Long?, fallback: Any?): String {
        val suffix = turn?.toString() ?: fallback?.toString() ?: "?"
        return "$sessionId#$suffix"
    }

    /** 记下「这一轮提醒过了」；返回 true 表示是第一次。 */
    private fun markTurnNotified(key: String): Boolean = synchronized(notifiedTurns) {
        if (notifiedTurns.containsKey(key)) return false
        notifiedTurns[key] = true
        true
    }

    private fun addIntervention(intervention: Intervention) {
        if (intervention.eventId.isBlank()) return
        if (_pendingInterventions.value.any { it.eventId == intervention.eventId }) return
        _pendingInterventions.value = _pendingInterventions.value + intervention
    }

    private fun removeIntervention(eventId: String) {
        _pendingInterventions.value = _pendingInterventions.value.filterNot { it.eventId == eventId }
    }

    // ------------------------------------------------------------ 列表与会话操作

    fun selectWorkspace(workspaceId: String?) {
        _selectedWorkspaceId.value = workspaceId
        scope.launch {
            runCatching { transport.api.sessions(workspaceId) }
                .onSuccess { rawSessions ->
                    val sessions = normalizeSessions(rawSessions)
                    _sessions.value = sessions
                    sessions.firstOrNull()?.let { selectSessionInternal(it.id) }
                        ?: selectSessionInternal(null)
                }
                .onFailure { emitNotice(NoticeLevel.WARN, "会话列表加载失败：${it.toUserMessage()}") }
        }
    }

    fun selectSession(sessionId: String?) {
        selectSessionInternal(sessionId)
        // 用户点进某个对话时补拉一次待处理事件：WS 断线/后台期间漏掉的审批、提问
        // 也能在进入对话后立刻显示，而不是等到下次重连的全量刷新。
        refreshPendingInterventions()
    }

    /** 主动拉一次待处理审批/提问（当前实现由选会话/刷新触发）。 */
    fun refreshPendingInterventions() {
        if (_connection.value.endpoint == null) return
        scope.launch {
            runCatching { transport.api.interventions() }
                .onSuccess { _pendingInterventions.value = it }
                .onFailure { emitNotice(NoticeLevel.WARN, "待处理事件刷新失败：${it.toUserMessage()}") }
        }
    }

    private fun selectSessionInternal(sessionId: String?) {
        if (sessionId == _selectedSessionId.value) return
        val previous = _selectedSessionId.value
        if (previous != null) transport.unsubscribe(Topics.session(previous))
        _selectedSessionId.value = sessionId
        // 团队活动是「当前会话树」的快照：切会话必须清空，不能让上一个会话的子智能体/任务串台。
        clearTeamActivity()
        // 之前选中的空白会话不再是「当前会话」，从侧边栏隐藏（DSH 桌面端同样只留当前空白会话）。
        _sessions.value = _sessions.value.filterNot { it.isBlank && it.id != sessionId }
        historyJob?.cancel()
        assembler.reset(emptyList())
        _messages.value = emptyList()
        oldestSeq = null
        _hasOlderMessages.value = false
        _loadingOlderMessages.value = false
        _sessionRunning.value = false
        if (sessionId == null) return
        transport.subscribe(Topics.session(sessionId))
        val running = _sessions.value.firstOrNull { it.id == sessionId }?.running ?: false
        _sessionRunning.value = running
        historyJob = scope.launch { loadHistory(sessionId) }
    }

    private suspend fun loadHistory(sessionId: String) {
        val page = runCatching {
            transport.api.messages(sessionId = sessionId, limit = HISTORY_LIMIT)
        }.getOrElse { error ->
            emitNotice(NoticeLevel.WARN, "历史加载失败：${error.toUserMessage()}")
            return
        }
        if (_selectedSessionId.value != sessionId) return
        assembler.reset(page.messages.toHistoryChatMessages())
        // 服务端历史里没有「已作答提问」：把本机缓存按锚点插回去，切走再回来不丢。
        restoreAnsweredQuestions(sessionId)
        publishMessages()
        // 记下最老一条消息的 seq 作为下一页游标；`hasMore` 决定顶部是否还能继续加载。
        oldestSeq = page.messages.mapNotNull { it.seq }.minOrNull()
        _hasOlderMessages.value = page.hasMore && oldestSeq != null
        runCatching { transport.api.sessionState(sessionId) }.getOrNull()?.let { state ->
            if (_selectedSessionId.value == sessionId) _sessionRunning.value = state.running
        }
        // 首屏只拿最近一页，DSH 桌面端却是「整轮」一起展示：一轮很长时（例如一次
        // 30 分钟的连续实现），展开的「工作步骤」会缺前半段，尤其是过程中的助手
        // 正文（Now I'll implement…）只在最早那几条消息里。这里把最后一段工作补齐。
        prefetchTurnStart(sessionId)
    }

    /**
     * 静默向前翻页，直到加载到「最后一段工作」的起点（user / system 边界）为止。
     *
     * 只补最后一段工作，不把整个会话历史都拉下来；[MAX_TURN_PREFETCH_PAGES] 兜底，
     * 避免异常会话无限翻页。
     */
    private suspend fun prefetchTurnStart(sessionId: String) {
        var pages = 0
        while (pages < MAX_TURN_PREFETCH_PAGES) {
            if (_selectedSessionId.value != sessionId) return
            if (!_hasOlderMessages.value) return
            val first = assembler.snapshot().firstOrNull() ?: return
            if (first.role == ChatRole.USER || first.role == ChatRole.SYSTEM) return
            if (!loadOlderPage(sessionId)) return
            pages++
        }
    }

    /**
     * 加载当前会话更早的一页历史（滚动到聊天顶部时调用）。
     *
     * 用 `beforeSeq = 已加载的最老 seq` 向网关要上一页，插到时间线头部；
     * 已存在的 seq/id 会去重，所以重连补发/重复触发不会出现重复消息。
     */
    fun loadOlderMessages() {
        val sessionId = _selectedSessionId.value ?: return
        if (!_hasOlderMessages.value || _loadingOlderMessages.value) return
        _loadingOlderMessages.value = true
        scope.launch {
            try {
                loadOlderPage(sessionId)
            } finally {
                _loadingOlderMessages.value = false
            }
        }
    }

    /** 拉一页更早历史并插到头部；返回是否真的插入了新消息。 */
    private suspend fun loadOlderPage(sessionId: String): Boolean {
        val before = oldestSeq ?: return false
        return try {
            val page = transport.api.messages(
                sessionId = sessionId,
                beforeSeq = before,
                limit = OLDER_HISTORY_LIMIT,
            )
            if (_selectedSessionId.value != sessionId) return false
            val added = assembler.prepend(page.messages.toHistoryChatMessages())
            if (added > 0) publishMessages()
            val older = page.messages.mapNotNull { it.seq }.minOrNull()
            if (older != null && (oldestSeq == null || older < oldestSeq!!)) oldestSeq = older
            _hasOlderMessages.value = page.hasMore && added > 0
            added > 0
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.WARN, "更早的消息加载失败：${error.toUserMessage()}")
            _hasOlderMessages.value = false
            false
        }
    }

    /**
     * 新建会话并选中。
     *
     * [workspaceId] 为空时落在当前选中的工作区；侧边栏没有选中工作区时
     * 显式落到 DSH 的默认工作区（没有默认工作区才交给网关默认行为）。
     * 侧边栏项目行右侧的「新对话」会显式传入该项目的 workspaceId，
     * 对应网关 `POST /v1/sessions {workspaceId}`，新会话直接归属该项目。
     */
    suspend fun createSession(
        title: String? = null,
        workspaceId: String? = null,
    ): String? {
        if (_connection.value.endpoint == null) {
            emitNotice(NoticeLevel.WARN, "尚未连接网关")
            return null
        }
        val targetWorkspaceId = workspaceId
            ?: _selectedWorkspaceId.value
            ?: _workspaces.value.firstOrNull { it.isDefaultWorkspace }?.key
        val response = try {
            transport.api.createSession(workspaceId = targetWorkspaceId, title = title)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.ERROR, "新建会话失败：${error.toUserMessage()}")
            return null
        }
        val sessionId = response.resolvedSessionId
        if (sessionId.isNullOrBlank()) {
            emitNotice(NoticeLevel.ERROR, "新建会话失败：响应缺少 sessionId")
            return null
        }
        // 先切到新会话再入库：新会话此刻还是「空白会话」，只有作为当前选中会话才可见。
        selectSessionInternal(sessionId)
        upsertSession(
            response.session ?: SessionSummary(
                id = sessionId,
                workspaceId = targetWorkspaceId,
                title = "新会话",
                updatedAt = clock(),
                agentPreset = response.agentPreset,
                blank = true,
            ),
        )
        // 新会话默认没有投影（`POST /v1/sessions` 只回 sessionId）：拉一次列表把
        // 投影补齐，否则「智能体团队协作」这类只有投影才有的行在新对话里根本不显示。
        refreshSessionProjections(sessionId)
        return sessionId
    }

    /**
     * 从 `GET /v1/sessions` 把某个会话的投影补进本地列表。
     *
     * 新建会话时网关只回 `{sessionId}`，投影（含 `agentTeam`）要等下一帧
     * `session.updated` 或下次列表刷新才有；这中间新对话打开时模型菜单里
     * 没有「启用智能体团队协作」，看起来像功能丢了。只合并投影、不动其它字段：
     * 列表刷新里后端可能还没把这条会话放进项目成员表，整行覆盖会把它从当前分组里弄丢。
     */
    private suspend fun refreshSessionProjections(sessionId: String) {
        // 不带 workspaceId：网关按 workspace.sessionIds 过滤，刚建的会话还没进成员表，
        // 带过滤会直接查不到它。
        val remote = runCatching { transport.api.sessions(null) }
            .getOrNull()
            ?.firstOrNull { it.id == sessionId }
            ?: return
        _sessions.value = _sessions.value.map { session ->
            if (session.id != sessionId) {
                session
            } else {
                session.copy(
                    projections = session.projections.mergeWith(remote.projections),
                    running = remote.running,
                    pendingInput = remote.pendingInput,
                )
            }
        }
    }

    // ------------------------------------------------------------ 本机操作

    /**
     * 发送一条消息。
     *
     * [attachments] 非空时先把每个文件上传到网关（`POST /v1/sessions/{id}/files`），
     * 再把回执 id 一起交给 `session/prompt`；上传失败不会发出半条消息。
     *
     * @return 网关接受（`accepted`）时为 true；无选中会话、空消息、上传或发送失败为 false。
     */
    suspend fun sendMessage(
        text: String,
        mode: String = SendMessageRequest.MODE_QUEUE,
        sessionId: String? = null,
        attachments: List<OutgoingAttachment> = emptyList(),
    ): Boolean {
        val targetSessionId = sessionId?.takeIf { it.isNotBlank() } ?: _selectedSessionId.value
        if (targetSessionId == null) {
            emitNotice(NoticeLevel.WARN, "请先选择会话")
            return false
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return false
        // 只有发给「当前打开着的会话」才做乐观气泡；后台气泡给别的会话布置任务时
        // 不能把消息塞进用户眼前的时间线。只有附件、没有文字时不画乐观气泡：
        // DSH 里这条 user 消息正文为空（文件在附件的 content 块里），等真实消息到达再插入。
        val inSelectedSession = targetSessionId == _selectedSessionId.value
        if (inSelectedSession && trimmed.isNotEmpty()) {
            assembler.appendLocalUser(trimmed, clock())
            publishMessages()
        }
        return try {
            val files = uploadAttachments(targetSessionId, attachments)
            transport.api.sendMessage(targetSessionId, trimmed, mode, files)
            markSessionPrompted(targetSessionId)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (inSelectedSession) {
                assembler.removeLocalUser(trimmed)
                publishMessages()
            }
            val action = if (attachments.isEmpty()) "发送" else "上传/发送"
            emitNotice(NoticeLevel.ERROR, "${action}失败：${error.toUserMessage()}")
            false
        }
    }

    // ------------------------------------------------------------ 待发送消息

    /**
     * 把一条消息挂成「任务完成后发送」。
     *
     * 只在当前会话正在跑时使用（空闲会话直接走 [sendMessage]，不需要排队）。
     * 返回 null 表示消息为空（无正文也无附件），调用方应忽略。
     */
    fun enqueuePendingMessage(
        sessionId: String,
        text: String,
        attachments: List<OutgoingAttachment> = emptyList(),
    ): PendingMessage? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) return null
        val pending = PendingMessage(
            id = "pending-${System.currentTimeMillis()}-${pendingMessageSeq++}",
            sessionId = sessionId,
            text = trimmed,
            attachments = attachments,
        )
        _pendingMessages.value = _pendingMessages.value + (
            sessionId to (_pendingMessages.value[sessionId].orEmpty() + pending)
        )
        return pending
    }

    /** 当前会话的待发送消息（按加入顺序）。 */
    fun pendingMessagesFor(sessionId: String?): List<PendingMessage> =
        _pendingMessages.value[sessionId].orEmpty()

    /** 删除一条待发送消息（点卡片上的删除）。 */
    fun discardPendingMessage(id: String) {
        _pendingMessages.value = _pendingMessages.value.mapValues { (_, queue) ->
            queue.filterNot { it.id == id }
        }.filterValues { it.isNotEmpty() }
    }

    /**
     * 立即发送一条待发送消息（点卡片上的「直接发送」，即 steer 模式）。
     *
     * 先把它从队列里摘掉，再真正发出去；发送失败不再恢复队列（用户可重新输入），
     * 与聊天输入框普通发送失败的语义一致。
     */
    suspend fun sendPendingMessageNow(id: String): Boolean {
        val pending = _pendingMessages.value.values.flatten().firstOrNull { it.id == id }
            ?: return false
        discardPendingMessage(id)
        return sendMessage(
            text = pending.text,
            mode = SendMessageRequest.MODE_STEER,
            sessionId = pending.sessionId,
            attachments = pending.attachments,
        )
    }

    /**
     * 某一轮真正结束后，把该会话排队的待发送消息按加入顺序自动发出去。
     *
     * 逐条串行发（每条都可能上传附件）；某条失败只中断这一条，队列里剩余的消息
     * 仍然保留，等下一轮结束再试（与桌面端队列「失败不吞、继续排队」的直觉一致）。
     */
    private suspend fun flushPendingMessages(sessionId: String) {
        val queue = _pendingMessages.value[sessionId].orEmpty()
        if (queue.isEmpty()) return
        for (pending in queue) {
            if (sendMessage(
                    text = pending.text,
                    mode = SendMessageRequest.MODE_QUEUE,
                    sessionId = pending.sessionId,
                    attachments = pending.attachments,
                )
            ) {
                discardPendingMessage(pending.id)
            } else {
                // 这一条没发出去：保留它和它之后的，等下一轮结束再试。
                break
            }
        }
    }

    /**
     * 逐个上传附件，返回按原顺序排列的回执 id。
     *
     * 一次只传一个：网关按顺序转发给宿主，失败时前面的回执会被丢弃（宿主 TTL 到期），
     * 不会把「只有一半附件」的消息发出去。
     */
    private suspend fun uploadAttachments(
        sessionId: String,
        attachments: List<OutgoingAttachment>,
    ): List<String> {
        if (attachments.isEmpty()) return emptyList()
        val receipts = ArrayList<String>(attachments.size)
        for (attachment in attachments) {
            val response = transport.api.uploadFile(
                sessionId = sessionId,
                name = attachment.name,
                mimeType = attachment.mimeType,
                bytes = attachment.bytes,
            )
            val receiptId = response.receiptId
            if (receiptId.isNullOrBlank()) {
                throw GatewayException(
                    GatewayException.CODE_INVALID_REQUEST,
                    0,
                    "文件上传没有返回回执",
                )
            }
            receipts += receiptId
        }
        return receipts
    }

    /** 会话标题（后台气泡给「别的会话」发任务/展示完成提醒时用）。 */
    fun sessionTitle(sessionId: String?): String? = sessionId
        ?.takeIf { it.isNotBlank() }
        ?.let { id -> _sessions.value.firstOrNull { it.id == id }?.title }
        ?.takeIf { it.isNotBlank() }

    /**
     * 切换当前会话下一次 prompt 使用的模型 / 思考强度（DSH `session/selectModel`）。
     *
     * 成功时**乐观更新**本地 `sessions` 里该会话的 `projections.values.modelSelection.next`：
     * 输入框不必等下一次 `/v1/sessions` 刷新就能显示新选择；服务端投影到达后会覆盖。
     *
     * @return 是否已提交给网关；无选中会话、目录为空/不支持该 provider、接口失败都返回 false。
     */
    suspend fun selectModel(
        provider: String,
        model: String,
        reasoningEffort: String? = null,
    ): Boolean {
        val sessionId = _selectedSessionId.value
        if (sessionId == null) {
            emitNotice(NoticeLevel.WARN, "请先选择会话")
            return false
        }
        if (provider.isBlank() || model.isBlank()) {
            emitNotice(NoticeLevel.WARN, "模型参数无效")
            return false
        }
        val catalog = _modelCatalog.value
        if (catalog.isEmpty) {
            emitNotice(NoticeLevel.WARN, "桌面 DSH 暂无可路由的模型")
            return false
        }
        if (!catalog.canRoute(provider)) {
            emitNotice(NoticeLevel.WARN, "桌面 DSH 不支持该模型提供方：$provider")
            return false
        }
        return try {
            transport.api.selectModel(sessionId, provider, model, reasoningEffort)
            applyModelSelection(sessionId, ModelSelection(provider, model, reasoningEffort))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.WARN, "切换模型失败：${error.toUserMessage()}")
            false
        }
    }

    /**
     * 切换当前会话的沙箱权限预设（`read-only` / `workspace-write` / `danger-full-access`）。
     *
     * 成功时乐观更新 `projections.values.permissions.currentValue`，失败发 WARN 通知并保持原值。
     */
    suspend fun selectPermission(preset: String): Boolean {
        val sessionId = _selectedSessionId.value
        if (sessionId == null) {
            emitNotice(NoticeLevel.WARN, "请先选择会话")
            return false
        }
        val value = preset.trim()
        if (value.isEmpty()) {
            emitNotice(NoticeLevel.WARN, "权限预设无效")
            return false
        }
        return try {
            transport.api.selectPermission(sessionId, value)
            applyPermissionPreset(sessionId, value)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.WARN, "切换权限失败：${error.toUserMessage()}")
            false
        }
    }

    /**
     * 开关当前会话的「智能体团队协作」（DSH `agentTeam` 投影，每根会话一个属性）。
     *
     * DSH 官方不做乐观更新；本实现按约定**在 HTTP 成功之后**才更新本地投影，
     * 避免界面滞后，随后到达的服务端投影会覆盖确认。
     *
     * @return 是否已提交给网关；无选中会话或接口失败返回 false。
     */
    suspend fun setTeamEnabled(enabled: Boolean): Boolean {
        val sessionId = _selectedSessionId.value
        if (sessionId == null) {
            emitNotice(NoticeLevel.WARN, "请先选择会话")
            return false
        }
        return try {
            transport.api.setTeamEnabled(sessionId, enabled)
            _sessions.value = _sessions.value.map {
                if (it.id == sessionId) it.withAgentTeamEnabled(enabled) else it
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.WARN, "切换智能体团队协作失败：${error.toUserMessage()}")
            false
        }
    }

    /**
     * 编辑 / 暂停 / 恢复 / 删除当前会话的目标（DSH goal 系列方法，走 `POST /v1/sessions/{id}/goal`）。
     *
     * DSH 动作成功后会写 `goal/change` 事件 → 投影增量 → 卡片自动刷新；
     * 这里用端点返回的 `goal` 做**即时本地更新**，避免等下一次 `session.updated`。
     *
     * @param objective 仅 [GoalAction.EDIT] 使用；会 trim，空白内容直接拒绝。
     * @return 是否已提交给网关；未选中会话、目标内容为空、旧网关/接口失败都返回 false。
     */
    suspend fun updateGoal(action: GoalAction, objective: String? = null): Boolean {
        val sessionId = _selectedSessionId.value
        if (sessionId == null) {
            emitNotice(NoticeLevel.WARN, "请先选择会话")
            return false
        }
        val nextObjective = objective?.trim()
        if (action == GoalAction.EDIT && nextObjective.isNullOrEmpty()) {
            emitNotice(NoticeLevel.WARN, "目标内容不能为空")
            return false
        }
        return try {
            val response = transport.api.goalAction(
                sessionId = sessionId,
                action = action,
                // 非 edit 动作网关忽略 objective，这里干脆不传。
                objective = nextObjective.takeIf { action == GoalAction.EDIT },
            )
            _sessions.value = _sessions.value.map {
                if (it.id == sessionId) it.withGoal(response.goal) else it
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            // 旧网关没有该路由：默认实现抛 unsupported，真实旧网关是 404 not_found。
            // 两者都提示升级网关，而不是「资源不存在或已结束」。
            val unsupported = error is GatewayException &&
                (error.code == GatewayException.CODE_UNSUPPORTED || error.isNotFound)
            if (unsupported) {
                emitNotice(
                    NoticeLevel.WARN,
                    "更新目标失败：当前网关不支持目标操作，升级 dsh-gateway 后可用",
                )
            } else {
                emitNotice(NoticeLevel.WARN, "更新目标失败：${error.toUserMessage()}")
            }
            false
        }
    }

    /** 乐观更新：只替换目标会话的 `modelSelection.next`，其余字段（title/permissions…）保留。 */
    private fun applyModelSelection(sessionId: String, selection: ModelSelection) {
        _sessions.value = _sessions.value.map { session ->
            if (session.id == sessionId) session.withModelSelection(selection) else session
        }
    }

    /**
     * 拉一次当前会话的团队活动（右侧面板打开期间由 UI 每 2s 调用）。
     *
     * 语义按契约 `docs/team-activity-panel.md` §3.3：
     * - 没有选中会话 / 还没连上网关：直接返回，不发请求；
     * - 成功：更新 [teamActivity]，并清掉「旧网关」标记；
     * - 降级情况（旧网关没有该端点：404 `not_found` 或 `unsupported`）：只置标记，
     *   不弹 toast —— 每 2s 一条会很吵；
     * - 其它失败：保留旧值，且只在错误内容变化时 WARN 一次（网络抖动不该让面板闪空）；
     * - CancellationException 原样抛出（协程取消不能被吞掉）。
     */
    suspend fun refreshTeamActivity() {
        val sessionId = _selectedSessionId.value ?: return
        if (_connection.value.endpoint == null) return
        try {
            val activity = transport.api.sessionActivity(sessionId)
            // 请求期间用户切走了：这份数据属于上一个会话，丢掉。
            if (_selectedSessionId.value != sessionId) return
            _teamActivity.value = activity
            _teamActivityUnsupported.value = false
            teamActivityWarnKey = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (_selectedSessionId.value != sessionId) return
            // 旧网关对「没有该路由」回 HTTP 404 + code not_found（不是 unsupported），
            // 新网关的未知会话也是 404；两者都按降级处理：显示「升级网关」提示，
            // 不要每 2s 弹一条「资源不存在或已结束」的 WARN。
            val degraded = error is GatewayException &&
                (error.code == GatewayException.CODE_UNSUPPORTED || error.isNotFound)
            _teamActivityUnsupported.value = degraded
            if (degraded) return
            val key = error.toUserMessage()
            if (key != teamActivityWarnKey) {
                teamActivityWarnKey = key
                emitNotice(NoticeLevel.WARN, "团队活动刷新失败：$key")
            }
        }
    }

    /** 清空团队活动面板数据（切会话 / 断开 / 连接出错时调用）。 */
    private fun clearTeamActivity() {
        _teamActivity.value = null
        _teamActivityUnsupported.value = false
        teamActivityWarnKey = null
        // 预览属于同一个会话树：切会话/断开时一并关闭，不退回到一个别的会话的子代理。
        _subagentPreview.value = null
    }

    /**
     * 打开某个子智能体的只读对话预览。
     *
     * 没有父会话（无法构造 DSH subagent 地址）时什么都不做：宁可不打开，
     * 也不要拿子代理 id 走主聊天地址被网关 502。
     */
    suspend fun openSubagentPreview(agent: ActivitySubagent) {
        val address = agent.previewAddress() ?: return
        _subagentPreview.value = SubagentPreview(
            sessionId = agent.id,
            parentSessionId = address.first,
            mode = address.second,
            title = agent.title,
            running = agent.running,
            model = agent.model,
            loading = true,
        )
        loadSubagentPreviewPage()
    }

    /**
     * 刷新只读预览（打开期间每 2s）：拉最新一页（limit 100）。
     *
     * 失败保留旧消息、只把错误文案放到 [SubagentPreview.error]；顺便刷新团队活动，
     * 让返回面板时看到的是最新的子代理/任务状态。
     */
    suspend fun refreshSubagentPreview() {
        if (_subagentPreview.value == null) return
        loadSubagentPreviewPage()
        refreshTeamActivity()
        syncSubagentPreviewFromActivity()
    }

    /** 关闭只读预览（返回团队面板 / 切会话 / 断开连接时调用）。 */
    fun closeSubagentPreview() {
        _subagentPreview.value = null
    }

    private suspend fun loadSubagentPreviewPage() {
        val preview = _subagentPreview.value ?: return
        try {
            val page = transport.api.messages(
                sessionId = preview.sessionId,
                limit = SUBAGENT_PREVIEW_LIMIT,
                parentSessionId = preview.parentSessionId,
                mode = preview.mode,
            )
            // 请求期间用户关掉/换了一个子代理：这份数据不要了。
            if (_subagentPreview.value?.sessionId != preview.sessionId) return
            _subagentPreview.value = preview.copy(
                messages = page.messages.toHistoryChatMessages(),
                loading = false,
                error = null,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (_subagentPreview.value?.sessionId != preview.sessionId) return
            _subagentPreview.value = preview.copy(
                loading = false,
                error = error.toUserMessage(),
            )
        }
    }

    /** 用最新的团队活动同步预览头的「运行中 / 标题 / 模型」（活动里没有就保持原样）。 */
    private fun syncSubagentPreviewFromActivity() {
        val preview = _subagentPreview.value ?: return
        val agent = _teamActivity.value?.subagents?.firstOrNull { it.id == preview.sessionId } ?: return
        _subagentPreview.value = preview.copy(
            running = agent.running,
            title = agent.title,
            model = agent.model,
        )
    }

    /** 乐观更新：只替换目标会话的 `permissions.currentValue`，其余字段保留。 */
    private fun applyPermissionPreset(sessionId: String, preset: String) {
        _sessions.value = _sessions.value.map { session ->
            if (session.id == sessionId) session.withPermissionPreset(preset) else session
        }
    }

    suspend fun interrupt(): Boolean {
        val sessionId = _selectedSessionId.value ?: return false
        return try {
            transport.api.interrupt(sessionId)
            emitNotice(NoticeLevel.INFO, "已请求停止当前回合")
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.ERROR, "停止失败：${error.toUserMessage()}")
            false
        }
    }

    /** 提交审批/提问答案的结果：区分「网关接受」与「别的设备已经处理」。 */
    private enum class AnswerOutcome { ACCEPTED, ALREADY_RESOLVED, FAILED }

    suspend fun answer(eventId: String, value: JsonElement): Boolean =
        submitAnswer(eventId, value) != AnswerOutcome.FAILED

    /**
     * 提交一次审批/提问答案。
     *
     * 404/409 表示这次请求已经被别的设备处理：本地待处理事件照样移除，但答案没有被采纳，
     * 调用方不能把它当成「已生效的回答」（提问卡片据此不补记录）。
     */
    private suspend fun submitAnswer(eventId: String, value: JsonElement): AnswerOutcome {
        if (eventId.isBlank()) return AnswerOutcome.FAILED
        return try {
            transport.api.answerIntervention(eventId, value)
            removeIntervention(eventId)
            AnswerOutcome.ACCEPTED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: GatewayException) {
            if (error.isNotFound || error.isConflict) {
                removeIntervention(eventId)
                emitNotice(NoticeLevel.INFO, "该请求已在其他设备处理")
                AnswerOutcome.ALREADY_RESOLVED
            } else {
                emitNotice(NoticeLevel.ERROR, "提交失败：${error.userMessage()}")
                AnswerOutcome.FAILED
            }
        } catch (error: Throwable) {
            emitNotice(NoticeLevel.ERROR, "提交失败：${error.toUserMessage()}")
            AnswerOutcome.FAILED
        }
    }

    suspend fun allowOnce(eventId: String): Boolean =
        answer(eventId, JsonPrimitive(InterventionAnswer.ALLOWED_ONCE))

    suspend fun reject(eventId: String): Boolean =
        answer(eventId, JsonPrimitive(InterventionAnswer.REJECTED))

    /**
     * 提交提问答案批（每个问题一项，`custom` 为自定义回复）。
     *
     * [eventId] 必须是 waterfall 的真 `eventId`（不是 WS 事件帧的 `ev-<seq>`），
     * 否则网关 404、桌面端弹窗不会消失（见 `Intervention.fromEvent`）。
     */
    suspend fun answerQuestion(eventId: String, answers: List<QuestionAnswer>): Boolean {
        // 先取卡片再提交：提交成功后 repository 会把待处理事件移除，题目就没了。
        val intervention = _pendingInterventions.value.firstOrNull { it.eventId == eventId }
        return when (submitAnswer(eventId, InterventionAnswer.question(answers))) {
            // 只有网关真正接受时才补卡片：别的设备已处理时，这次选择并没有生效。
            AnswerOutcome.ACCEPTED -> {
                recordAnsweredQuestion(intervention, answers)
                true
            }
            // 本地待处理事件已经移除，交互层面算成功（只是不记卡片）。
            AnswerOutcome.ALREADY_RESOLVED -> true
            AnswerOutcome.FAILED -> false
        }
    }

    /**
     * 把「已作答的提问」补进当前对话时间线（对齐桌面端：选项与答案在聊天里可见）。
     *
     * 只补当前会话的：别的对话里的提问不该出现在这里。同一次提问只记一条。
     */
    private fun recordAnsweredQuestion(intervention: Intervention?, answers: List<QuestionAnswer>) {
        val card = intervention ?: return
        if (!card.isQuestion) return
        val questions = card.questions
        if (questions.isEmpty() || answers.isEmpty()) return
        val sessionId = card.sessionId
        if (sessionId != null && sessionId != _selectedSessionId.value) return
        val id = "question-${card.eventId}"
        // 锚点取「作答前时间线里最大的消息 seq」：重建后插到第一条 seq 更大的消息之前，
        // 后续助手回复仍在卡片后面。
        val afterSeq = assembler.snapshot().mapNotNull { it.seq }.maxOrNull()
        val time = clock()
        // 先给正在流式的助手消息收尾：卡片之后到达的增量必须另起一条，
        // 否则后续正文会继续长在卡片上方，时间线顺序就错了。
        assembler.finishStreaming()
        if (assembler.appendAnsweredQuestion(questions, answers, id = id, time = time)) {
            publishMessages()
            val sessionId = card.sessionId ?: _selectedSessionId.value ?: return
            val cached = answeredQuestions[sessionId].orEmpty().filterNot { it.id == id }
            answeredQuestions[sessionId] =
                (cached + AnsweredQuestionCard(id, questions, answers, time, afterSeq))
                    .takeLast(MAX_ANSWERED_QUESTIONS_PER_SESSION)
        }
    }

    /** 历史重建后把本机缓存的已作答提问插回时间线（位置按作答时的 seq 锚点）。 */
    private fun restoreAnsweredQuestions(sessionId: String) {
        val cards = answeredQuestions[sessionId] ?: return
        for (card in cards) {
            assembler.insertAnsweredQuestion(card.toChatMessage(), card.afterSeq)
        }
    }

    /** 简化版本：只带选项 label；同样在成功后补时间线卡片。 */
    suspend fun answerQuestion(eventId: String, answers: Map<String, List<String>>): Boolean =
        answerQuestion(eventId, answers.map { (id, selected) -> QuestionAnswer(id = id, selected = selected) })

    /**
     * 清空翻译缓存：切换翻译服务 / 目标语言后调用，展开中的思考行会按新参数重翻。
     *
     * 只清缓存，不主动请求：真正发请求仍然由用户展开的思考行触发。
     */
    fun clearTranslations() {
        val sessions = synchronized(translationLock) {
            translationSessions.values.toList().also { translationSessions.clear() }
        }
        sessions.forEach { it.dispose() }
        _translations.value = emptyMap()
    }

    /**
     * 翻译一条思考消息（展开思考行后，每来一段增量都会调用一次）。
     *
     * **不等整段思考结束**：按空行切段落，段落写完（后面出现空行）就立刻排队翻译，
     * 翻好一段推一次译文，边思考边出结果；还没写完的尾段先显示原文，写完再补译。
     * 已译段落按原文缓存，重复调用（流式增量）不会重复请求。
     *
     * 失败时停下并保留已有译文，**不自动重试**（避免反复打限流接口），由用户点
     * 「重试」走 [retryThinkingTranslation]。
     *
     * @param streaming 这条思考是否还在流式输出：决定最后一段算不算写完。
     */
    suspend fun translateThinking(
        messageId: String,
        text: String,
        provider: String,
        targetLanguage: String,
        streaming: Boolean = false,
    ): ThinkingTranslation {
        if (messageId.isBlank() || text.isBlank()) return ThinkingTranslation.Idle
        val providerId = provider.trim().ifBlank { DEFAULT_TRANSLATION_PROVIDER }
        val target = targetLanguage.trim().ifBlank { DEFAULT_TRANSLATION_TARGET }
        val requestKey = translationRequestKey(providerId, target)
        val limit = translationChunkLimit()
        val session = obtainTranslationSession(messageId, providerId, target, requestKey)
        // 发布和状态更新放在同一把锁里：worker 也可能同时推译文，避免旧快照盖掉新译文。
        val snapshot = synchronized(translationLock) {
            if (session.disposed) return ThinkingTranslation.Idle
            session.update(text, streaming = streaming, maxChars = limit)
            session.snapshot().also { publishTranslation(messageId, it) }
        }
        ensureTranslationWorker(session)
        return snapshot
    }

    /** 用户点「重试」：清掉失败标记，从没译完的段落继续（已译段落直接复用）。 */
    suspend fun retryThinkingTranslation(
        messageId: String,
        text: String,
        provider: String,
        targetLanguage: String,
        streaming: Boolean = false,
    ): ThinkingTranslation {
        synchronized(translationLock) {
            translationSessions[messageId]?.clearFailure()
        }
        return translateThinking(messageId, text, provider, targetLanguage, streaming)
    }

    /**
     * 取（或按新参数重建）一条思考消息的翻译会话。
     *
     * 换 provider / 目标语言时旧译文不再有效：撤掉已发布的译文，避免 UI 顶着旧语言。
     */
    private fun obtainTranslationSession(
        messageId: String,
        provider: String,
        targetLanguage: String,
        requestKey: String,
    ): TranslationSession = synchronized(translationLock) {
        val existing = translationSessions[messageId]
        if (existing != null && !existing.disposed && existing.requestKey == requestKey) {
            return@synchronized existing
        }
        if (existing != null) {
            existing.dispose()
            _translations.update { current -> current - messageId }
        }
        TranslationSession(messageId, provider, targetLanguage, requestKey)
            .also { translationSessions[messageId] = it }
    }

    /** 起一个后台 worker 把「已写完、还没译」的段落按顺序翻掉；同一消息只有一个。 */
    private fun ensureTranslationWorker(session: TranslationSession) {
        synchronized(translationLock) {
            if (session.disposed || session.failure != null || session.job?.isActive == true) return
            session.job = scope.launch { runTranslationWorker(session) }
        }
    }

    /** 段落串行翻译：每译完一段推一次译文，思考继续增长时由下次调用补新段落。 */
    private suspend fun runTranslationWorker(session: TranslationSession) {
        while (true) {
            val text = synchronized(translationLock) {
                if (session.disposed) return
                session.pendingFragment()
            }
            if (text == null) {
                // 收尾：先放掉 job 再看一眼，避免「worker 正要退出时新段落刚好到」丢唤醒。
                val restart = synchronized(translationLock) {
                    session.job = null
                    !session.disposed && session.failure == null && session.pendingFragment() != null
                }
                if (restart) ensureTranslationWorker(session)
                return
            }
            val translated = try {
                val response = transport.api.translate(
                    text = text,
                    targetLanguage = session.targetLanguage,
                    provider = session.provider,
                )
                response.provider.takeIf { it.isNotBlank() }?.let {
                    synchronized(translationLock) { session.actualProvider = it }
                }
                response.text.trim()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                failTranslation(session, error)
                return
            }
            if (translated.isEmpty()) {
                failTranslation(
                    session,
                    GatewayException(GatewayException.CODE_TRANSLATION_FAILED, 0, "翻译结果为空"),
                )
                return
            }
            synchronized(translationLock) {
                if (session.disposed) return
                session.cache[text] = translated
                publishTranslation(session.messageId, session.snapshot())
            }
        }
    }

    private fun failTranslation(session: TranslationSession, error: Throwable) {
        synchronized(translationLock) {
            if (session.disposed) return
            // 先把 job 放掉：worker 已经决定收工，这样用户点「重试」能马上起新的 worker。
            session.job = null
            session.fail(
                message = error.toUserMessage(),
                // 参数错误重试也没用；其余（超时/限流/服务不可用）都值得重试。
                retryable = (error as? GatewayException)?.code != GatewayException.CODE_INVALID_REQUEST,
            )
            publishTranslation(session.messageId, session.snapshot())
        }
    }

    /** 分段上限：优先用网关 /v1/translate/providers 的 maxTextChars，取不到回落 4000。 */
    private suspend fun translationChunkLimit(): Int {
        translationMaxChars?.let { return it }
        val max = try {
            transport.api.translationProviders().effectiveMaxTextChars
        } catch (cancelled: CancellationException) {
            // 取消不能当成「探测失败」：否则会把兜底值缓存下来，之后一直按错的长度切段。
            throw cancelled
        } catch (_: Throwable) {
            DEFAULT_TRANSLATION_MAX_CHARS
        }
        translationMaxChars = max
        return max
    }

    /** 发布译文快照；调用方负责保持在 [translationLock] 内，保证「状态更新 → 发布」有序。 */
    private fun publishTranslation(messageId: String, translation: ThinkingTranslation) {
        _translations.update { current ->
            // 流式增量每来一次就调一次：快照没变就别发，免得整行反复重组。
            if (current[messageId] == translation) current else current + (messageId to translation)
        }
    }

    fun close() {
        clearTranslations()
        disconnect()
        runCatching { transport.shutdown() }
    }

    private fun emitNotice(level: NoticeLevel, text: String) {
        _notices.tryEmit(GatewayNotice(level = level, text = text, at = clock()))
    }

    companion object {
        /** 首屏历史条数（最近一页）。 */
        const val HISTORY_LIMIT = 100

        /** 向上翻页时每次加载的更早历史条数。 */
        const val OLDER_HISTORY_LIMIT = 100

        /** 子智能体只读预览每次拉取的条数（只显示最新一页，不做上翻）。 */
        private const val SUBAGENT_PREVIEW_LIMIT = 100

        /**
         * 打开会话时静默向前翻页，补齐「最后一段工作」的起点；最多翻这么多页，
         * 防止异常会话（没有 user 边界）无限请求。
         */
        private const val MAX_TURN_PREFETCH_PAGES = 20

        /** 首连（REST 自举）最多重试次数，之后转入 ERROR 等用户手动重连。 */
        private const val MAX_BOOTSTRAP_ATTEMPTS = 3

        /**
         * 「每轮结束」提醒的新鲜度窗口：事件发布到现在超过这个时长就不再打扰。
         *
         * 断线很久后重连时，网关会补发这段时间内结束的轮次；刚结束（几分钟内）
         * 的值得提醒，早就结束的只该在会话列表里看到，不该再响一次。
         */
        const val COMPLETION_FRESH_MS = 120_000L

        /** 已提醒轮次的记忆上限（超了按 LRU 丢最旧的）。 */
        private const val MAX_NOTIFIED_TURNS = 256

        /** 已作答提问卡片的缓存上限：最多记多少个会话、每个会话多少条。 */
        private const val MAX_ANSWERED_QUESTION_SESSIONS = 16
        private const val MAX_ANSWERED_QUESTIONS_PER_SESSION = 20

        /** 「不是正常跑完」的 turn/end reason：用户主动打断时不再弹完成提醒。 */
        private val ABORT_REASONS = listOf("abort", "cancel", "interrupt")

        /** 网关 `ready.snapshot.capabilities` 里表示「有每轮结束事件」的取值。 */
        const val CAPABILITY_TURN_COMPLETED = "turn.completed"
    }
}

// ---------------------------------------------------------------- 思考链翻译

/**
 * 思考链翻译状态（UI 只读，不自己跑请求）。
 *
 * - IDLE：还没开始；
 * - LOADING：已有段落送去翻译，但还没有任何译文回来；
 * - PARTIAL：已经译出一部分段落，后面的还在写/还在翻（边思考边出译文）；
 * - DONE：能译的段落都译完了；
 * - FAILED：中途失败，保留已译段落，等用户点「重试」。
 */
enum class ThinkingTranslationStatus { IDLE, LOADING, PARTIAL, DONE, FAILED }

/**
 * 一条思考消息的翻译快照（repository 按 messageId 缓存在 [GatewayRepository.translations]）。
 *
 * 翻译是**按段落增量**做的：`text` 是「已译段落 + 还没译的段落原文」拼起来的可展示文本，
 * 所以句子会一段段变中文，而不是等整段思考结束后才整体出现。
 *
 * 失败只落到 FAILED 并带上可直接展示的中文原因：UI 保留原文 + 显示「重试」，
 * 不会因为翻译失败打断对话。
 */
data class ThinkingTranslation(
    val status: ThinkingTranslationStatus = ThinkingTranslationStatus.IDLE,
    /** 可展示文本；有译文段落或原文时才有值。 */
    val text: String? = null,
    /** 是否至少有一段已经译出（决定要不要给「查看原文 / 查看译文」入口）。 */
    val hasTranslation: Boolean = false,
    /** 实际干活的翻译服务（网关回显）。 */
    val provider: String = "",
    /** 目标语言（BCP-47，如 `zh-CN`）。 */
    val targetLanguage: String = "",
    /** 失败原因（中文）；FAILED 时用于展示。 */
    val message: String? = null,
    /** 失败是否值得重试（参数错误之类重试也没用）。 */
    val retryable: Boolean = true,
    /** 请求参数指纹：provider + 目标语言变了就按新参数重翻。 */
    val requestKey: String = "",
) {
    val isIdle: Boolean get() = status == ThinkingTranslationStatus.IDLE
    val isLoading: Boolean get() = status == ThinkingTranslationStatus.LOADING
    val isPartial: Boolean get() = status == ThinkingTranslationStatus.PARTIAL
    val isDone: Boolean get() = status == ThinkingTranslationStatus.DONE
    val isFailed: Boolean get() = status == ThinkingTranslationStatus.FAILED

    /** 还在翻（有段落等着译）：UI 显示「翻译中…」，但正文照常可看。 */
    val isPending: Boolean get() = isLoading || isPartial

    /** 可展示的译文（空串按「没有译文」处理）。 */
    val displayText: String?
        get() = text?.takeIf { it.isNotBlank() }

    companion object {
        /** 还没翻译（或取消后复位）。 */
        val Idle: ThinkingTranslation = ThinkingTranslation()
    }
}

/** 思考链里「一段已经写完、可以送去翻译」的片段。 */
internal data class TranslationFragment(
    val text: String,
    /** 紧跟在这一段后面的空白（空行），拼接时原样放回，不丢排版。 */
    val suffix: String,
    /** 这段是否已经写完：没写完的尾段先显示原文，写完了再翻译。 */
    val complete: Boolean,
)

/** 默认翻译服务（网关契约里的 defaultProvider）。 */
internal const val DEFAULT_TRANSLATION_PROVIDER = "bing"

/** 「跟随应用」实际使用的目标语言：简体中文。 */
internal const val DEFAULT_TRANSLATION_TARGET = "zh-CN"

/** 网关没给 maxTextChars 时的分段上限。 */
internal const val DEFAULT_TRANSLATION_MAX_CHARS = TranslationProvidersResponse.DEFAULT_MAX_TEXT_CHARS

/** 同时保留多少条思考消息的翻译会话（超了按最近最少使用丢弃，防止长会话内存膨胀）。 */
private const val MAX_TRANSLATION_SESSIONS = 32

/** 翻译请求参数指纹（provider + 目标语言）。 */
internal fun translationRequestKey(provider: String, targetLanguage: String): String =
    provider.trim() + "|" + targetLanguage.trim()

/** 连续 2 个以上换行视为段落分隔（空行）；分隔符会原样留在前一段的 suffix 里。 */
private val PARAGRAPH_SEPARATOR = Regex("\\n{2,}")

/**
 * 已写完的段落数（连续空行的个数）。
 *
 * UI 用它当「该不该再请求一次翻译」的信号：这个数一变就说明又多了一段能翻，
 * 比按正文长度触发省请求——同一段里逐字增长不会触发请求。
 */
internal fun translationParagraphCount(text: String): Int =
    PARAGRAPH_SEPARATOR.findAll(text.replace("\r\n", "\n")).count()

/** 超长段落里优先退让到的空白（含后面的非空白尾巴，用来定位退让点）。 */
private val TRAILING_WHITESPACE_RUN = Regex("\\s+\\S*$")

/** 段首/切点之后的空白：作为前一段的 suffix 保留，拼接时原样放回，但不送去翻译。 */
private val LEADING_WHITESPACE_RUN = Regex("^\\s+")

/**
 * 把（可能还在流式的）思考链切成可翻译片段（纯函数，便于 JVM 单测）。
 *
 * 对齐 DSH 官方 cot-translation 的分片行为：
 * - 以**空行**分段：段落之间的空行留在前一段的 `suffix` 里，拼接时还原原排版；
 * - 只有「后面已经出现空行」或「思考已结束」的段落才算写完（`complete`），
 *   这样模型还在写的那段不会被反复提交、也不会把半句话译坏；
 * - 单段超长时按空白退让切小，仍找不到边界就硬切；
 * - **绝不切断代理对**（emoji 等 4 字节字符）；
 * - 空白不产生空片段（首部空白丢弃，其余原样挂到相邻片段上）；输入为空/全空白返回空列表。
 *
 * 不变式：`fragments.joinToString("") { it.text + it.suffix }` 等于去掉首部空白的原文。
 *
 * @param running 思考是否还在流式输出：true 时最后一段算「没写完」。
 * @param maxChars 单段上限（UTF-16 码元）。
 */
internal fun reasoningFragments(
    text: String,
    running: Boolean,
    maxChars: Int = DEFAULT_TRANSLATION_MAX_CHARS,
): List<TranslationFragment> {
    val limit = maxChars.coerceAtLeast(1)
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    if (normalized.isBlank()) return emptyList()

    val fragments = ArrayList<TranslationFragment>()

    /** 把一段空白挂到上一段末尾（段落分隔、缩进都不送去翻译，只影响排版）。 */
    fun appendWhitespace(whitespace: String) {
        if (whitespace.isEmpty() || fragments.isEmpty()) return
        val last = fragments.removeAt(fragments.lastIndex)
        fragments += last.copy(suffix = last.suffix + whitespace)
    }

    var start = 0
    while (true) {
        val match = PARAGRAPH_SEPARATOR.find(normalized, start)
        val end = match?.range?.first ?: normalized.length
        var body = normalized.substring(start, end)
        val indent = LEADING_WHITESPACE_RUN.find(body)?.value.orEmpty()
        if (indent.isNotEmpty()) {
            body = body.removePrefix(indent)
            appendWhitespace(indent)
        }
        val suffix = match?.value ?: ""
        val settled = match != null || !running
        if (body.length <= limit) {
            if (body.isNotEmpty()) {
                fragments += TranslationFragment(body, suffix, settled)
            } else {
                // 空段（连续空行 / 全空白）：只留排版，不产生空片段。
                appendWhitespace(suffix)
            }
        } else {
            val parts = splitOverlongBody(body, limit)
            parts.forEachIndexed { index, part ->
                val last = index == parts.lastIndex
                fragments += TranslationFragment(
                    text = part.text,
                    suffix = if (last) part.suffix + suffix else part.suffix,
                    complete = if (last) settled else true,
                )
            }
        }
        if (match == null) return fragments
        start = match.range.last + 1
    }
}

/**
 * 超长正文切成 ≤ [limit] 的片段：优先在空白处断，退让至少发生在片段前半段之后
 * 才采用，避免切出大量极短片段；切点修正到不落在代理对中间。
 *
 * 返回片段把切点后的空白留在自己的 `suffix` 里，保证「各段 text + suffix 拼接 == 原文」。
 */
private fun splitOverlongBody(body: String, limit: Int): List<TranslationFragment> {
    val parts = ArrayList<TranslationFragment>()
    var rest = body
    while (rest.length > limit) {
        var cut = safeCut(rest, limit)
        val window = rest.substring(0, cut)
        val whitespace = TRAILING_WHITESPACE_RUN.find(window)?.range?.first ?: -1
        if (whitespace > 0 && whitespace >= cut / 2) cut = safeCut(rest, whitespace)
        val piece = rest.substring(0, cut)
        rest = rest.substring(cut)
        val suffix = LEADING_WHITESPACE_RUN.find(rest)?.value.orEmpty()
        rest = rest.removePrefix(suffix)
        if (piece.isNotEmpty()) parts += TranslationFragment(piece, suffix, true)
    }
    if (rest.isNotEmpty()) parts += TranslationFragment(rest, "", true)
    return parts
}

/**
 * 把 [limit] 修正到「不落在代理对中间」的位置。
 *
 * 若第 limit-1 个码元是高代理、第 limit 个是低代理，则退 1；退到 0 时
 * 反过来前进 1，把整个代理对留在同一片段（宁可超出上限也不切碎 emoji）。
 */
private fun safeCut(text: String, limit: Int): Int {
    if (limit <= 0) return 0
    if (limit >= text.length) return text.length
    val before = text[limit - 1]
    val after = text[limit]
    if (!isHighSurrogate(before) || !isLowSurrogate(after)) return limit
    return if (limit - 1 > 0) limit - 1 else limit + 1
}

private fun isHighSurrogate(c: Char): Boolean = c in '\uD800'..'\uDBFF'

private fun isLowSurrogate(c: Char): Boolean = c in '\uDC00'..'\uDFFF'

/**
 * 一条思考消息的增量翻译会话（由 repository 持有，状态推给 UI 的 StateFlow）。
 *
 * 只记「最新原文 → 片段 + 每段的译文」，真正发请求的是 repository 的 worker：
 * 每次流式增量只更新片段，worker 接着翻还没译的段落，所以增量再密也不会打爆网关。
 * 译文按**段落原文**存：写完的段落文本不会再变，流式追加/重新切段都不会让缓存失效，
 * 同一段原文重复出现也只翻一次。所有状态读写都走 repository 的锁。
 */
private class TranslationSession(
    val messageId: String,
    val provider: String,
    val targetLanguage: String,
    val requestKey: String,
) {
    /** 已译段落：段落原文 → 译文。 */
    val cache = HashMap<String, String>()

    var fragments: List<TranslationFragment> = emptyList()
    var actualProvider: String = provider
    var failure: String? = null
    var retryable: Boolean = true
    var job: Job? = null
    var disposed: Boolean = false

    fun update(text: String, streaming: Boolean, maxChars: Int) {
        fragments = reasoningFragments(text, running = streaming, maxChars = maxChars)
    }

    /** 下一段要翻的原文：已写完、非空、还没译过；失败后不再自动继续。 */
    fun pendingFragment(): String? {
        if (failure != null) return null
        return fragments.firstOrNull {
            it.complete && it.text.isNotBlank() && !cache.containsKey(it.text)
        }?.text
    }

    fun fail(message: String, retryable: Boolean) {
        failure = message
        this.retryable = retryable
    }

    fun clearFailure() {
        failure = null
    }

    fun dispose() {
        disposed = true
        job?.cancel()
        job = null
    }

    /** 拼出当前可展示文本：已译片段用译文，其余保持原文，空白原样放回。 */
    fun displayText(): String = buildString {
        fragments.forEach { fragment ->
            append(cache[fragment.text] ?: fragment.text)
            append(fragment.suffix)
        }
    }

    fun snapshot(): ThinkingTranslation {
        val display = displayText()
        // 还有没译完的（排队的段落，或模型还在写的尾段）：都算「翻译进行中」。
        val more = pendingFragment() != null || fragments.any { !it.complete }
        val status = when {
            failure != null -> ThinkingTranslationStatus.FAILED
            more && cache.isEmpty() -> ThinkingTranslationStatus.LOADING
            more -> ThinkingTranslationStatus.PARTIAL
            cache.isNotEmpty() -> ThinkingTranslationStatus.DONE
            else -> ThinkingTranslationStatus.IDLE
        }
        return ThinkingTranslation(
            status = status,
            text = display.takeIf { it.isNotBlank() },
            // 「有没有可看的译文」看缓存而不是看状态：中途失败时已译的段落仍然值得切过去看。
            hasTranslation = cache.isNotEmpty(),
            provider = actualProvider,
            targetLanguage = targetLanguage,
            message = failure,
            retryable = retryable,
            requestKey = requestKey,
        )
    }
}
