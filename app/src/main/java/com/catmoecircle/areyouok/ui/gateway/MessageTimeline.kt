package com.catmoecircle.areyouok.ui.gateway

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.repository.ChatMessage
import com.catmoecircle.areyouok.gateway.repository.ChatRole
import com.catmoecircle.areyouok.gateway.repository.ModelSwitchNotice
import com.catmoecircle.areyouok.gateway.repository.ThinkingTranslation
import com.catmoecircle.areyouok.gateway.repository.toolPathFileName
import com.catmoecircle.areyouok.gateway.repository.translationParagraphCount
import com.catmoecircle.areyouok.ui.gateway.markdown.MarkdownText
import com.catmoecircle.areyouok.ui.settings.WorkStepCollapseTiming
import com.catmoecircle.areyouok.ui.settings.WorkStepDisplay
import com.catmoecircle.areyouok.ui.settings.WorkStepFoldedReplies
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Community
import top.yukonga.miuix.kmp.icon.extended.Contacts
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Send

private val UserBubbleShape = RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp)
private val ToolCardShape = RoundedCornerShape(10.dp)
private val ThinkingShape = RoundedCornerShape(9.dp)
private val GroupShape = RoundedCornerShape(12.dp)
private val TriggerShape = RoundedCornerShape(14.dp)
private val prettyJson = Json { prettyPrint = true }

/** turn-trigger 卡片展开后的正文高度上限（对齐桌面端的 240px，卡片内部滚动）。 */
private val TriggerBodyMaxHeight = 240.dp

/** 通知卡片右上角的时间（`HH:mm`，跟随系统时区）。 */
private val triggerClockFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** 列表底部为输入区留出的空间（磨砂栏 + 展开态操作行 + 手势条）。 */
private val ComposerClearance = 168.dp

/** 「回到底部」按钮与输入区之间的留白。 */
private val ScrollToBottomClearance = 104.dp

/**
 * 会话消息时间线。
 *
 * - user：右对齐气泡（纯文本，保留换行；长按可选中复制，和助手正文一致）；
 * - thinking：思考链折叠行（默认收起，流式时显示「思考中…」）；
 * - assistant：左对齐 Markdown 正文，始终作为普通消息展示；
 * - tool：按 [WorkStepDisplay] 渲染工作步骤折叠行；
 * - 工作步骤按「段」折叠：一轮里连续的思考 / 工具调用收成一个分组，助手回复把它截断。
 *   运行中分组标题显示实时活动（「正在运行命令 · git status」），结束后显示完成摘要
 *   （「已读取文件、执行了命令」）；分组默认收起，点按展开；
 * - 「详细」档运行中逐条展示、结束后折叠，「完全展开」档不分组；
 * - system：系统通知。中途换模型的通知只占一行「模型已从 A 更改为 B。」（点开看说明）；
 *   子代理结算 / 代理消息 / 团队消息画成桌面端那种可折叠的 turn-trigger 卡片
 *   （「子智能体已完成任务 · 14:57」，展开看通知原文）；
 *   其它来源仍是折叠灰字行——它永远不会画成用户自己的话；
 * - 顶部还有更早历史时（[hasOlder]）滚到顶自动加载上一页，并保持阅读位置。
 *
 * 收起时机与保留哪些回复见 [WorkStepCollapseTiming] / [WorkStepFoldedReplies]。
 */
@Composable
fun MessageTimeline(
    messages: List<ChatMessage>,
    workStepDisplay: WorkStepDisplay = WorkStepDisplay.DEFAULT,
    workStepCollapseTiming: WorkStepCollapseTiming = WorkStepCollapseTiming.DEFAULT,
    workStepFoldedReplies: WorkStepFoldedReplies = WorkStepFoldedReplies.DEFAULT,
    /** 思考链翻译开关：打开后展开的思考行显示译文/原文切换（折叠摘要永远原文）。 */
    translationEnabled: Boolean = false,
    /** 按 messageId 索引的翻译状态（repository 的 `translations`）。 */
    translations: Map<String, ThinkingTranslation> = emptyMap(),
    /** 请求翻译（展开或点「重试」时触发）；默认空实现，旧调用方行为不变。 */
    onTranslate: (ChatMessage) -> Unit = {},
    /** 翻译失败后重试：清掉失败标记，从没译完的段落继续；默认与 [onTranslate] 相同。 */
    onRetryTranslate: (ChatMessage) -> Unit = onTranslate,
    running: Boolean = false,
    hasOlder: Boolean = false,
    loadingOlder: Boolean = false,
    onLoadOlder: () -> Unit = {},
    /** 当前会话 id：图片预览按会话解析 PC 上的本地路径。 */
    sessionId: String? = null,
    /** 按需取图（不落盘）；null 时不加载图片，只留文字。 */
    imageFetcher: ImageFetcher? = null,
    /**
     * 模型引用（`provider/model`）→ 显示名（`模型名 · 提供方`）。
     *
     * 中途换模型的通知里只有 wire 引用，UI 用它换成目录里的好看名字；
     * 不提供时原样显示引用（子代理预览这类没有目录的地方也能编过）。
     */
    modelLabel: (String) -> String = { it },
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    // 用户是否仍在跟随最新消息。键盘改变视口高度时不改动这个值，
    // 避免布局收缩后的瞬时“不在底部”把原本贴底的阅读位置误判成用户上滑。
    var followLatest by remember { mutableStateOf(true) }

    val groupWorkSteps = workStepDisplay.groupsWorkSteps
    val groupWhileRunning = workStepDisplay.groupsWhileRunning
    val deferCollapse = workStepCollapseTiming == WorkStepCollapseTiming.NEXT_INPUT
    val keepAllReplies = workStepFoldedReplies == WorkStepFoldedReplies.ALL
    val entries = remember(
        messages,
        running,
        groupWorkSteps,
        groupWhileRunning,
        deferCollapse,
        keepAllReplies,
    ) {
        buildTimelineEntries(
            messages,
            running,
            groupWorkSteps = groupWorkSteps,
            groupWhileRunning = groupWhileRunning,
            deferCollapse = deferCollapse,
            keepAllReplies = keepAllReplies,
        )
    }
    val keys = remember(entries) { uniqueEntryKeys(entries) }
    var lastCount by remember { mutableStateOf(0) }

    // 顶部翻页状态：锚定当前阅读位置（key + 偏移），插入更早消息后滚回原处。
    var anchorKey by remember { mutableStateOf<String?>(null) }
    var anchorOffset by remember { mutableStateOf(0) }
    var loadArmed by remember { mutableStateOf(true) }
    var settled by remember { mutableStateOf(false) }
    val headerCount = if (hasOlder) 1 else 0

    // 新消息或流式增量到达时贴底；用户上滑阅读历史时不再强行拉回。
    LaunchedEffect(entries.size, entries.lastOrNull()?.lastTextLength()) {
        if (entries.isEmpty()) {
            lastCount = 0
            settled = false
            loadArmed = true
            anchorKey = null
            return@LaunchedEffect
        }
        val countChanged = entries.size != lastCount
        lastCount = entries.size
        if (!countChanged && !followLatest) return@LaunchedEffect
        listState.scrollToTimelineEnd(
            index = entries.lastIndex + headerCount,
            bottomClearancePx = with(density) { ComposerClearance.toPx() },
        )
        followLatest = true
        settled = true
    }

    // 更早的一页插入后：把锚定的那条消息滚回原来的屏幕位置，避免列表整体跳动。
    LaunchedEffect(entries.size, hasOlder) {
        val key = anchorKey ?: return@LaunchedEffect
        val index = keys.indexOf(key)
        if (index >= 0) listState.scrollToItem(index + headerCount, anchorOffset)
        anchorKey = null
        loadArmed = true
    }

    // 滚到最早一条时自动加载上一页；首屏定位完成后才触发，一次加载只触发一次。
    LaunchedEffect(listState.firstVisibleItemIndex, hasOlder, loadingOlder, entries.size, settled) {
        if (!settled || !hasOlder || loadingOlder) return@LaunchedEffect
        val entryIndex = listState.firstVisibleItemIndex - headerCount
        if (entryIndex > 0) {
            loadArmed = true
            return@LaunchedEffect
        }
        if (!loadArmed || entries.isEmpty()) return@LaunchedEffect
        loadArmed = false
        anchorKey = entries.first().key
        anchorOffset = listState.firstVisibleItemScrollOffset
        onLoadOlder()
    }

    if (entries.isEmpty()) {
        EmptyChatHint(modifier)
        return
    }

    val showScrollToBottom by remember(listState) {
        derivedStateOf { !listState.isAtBottom(margin = 24) }
    }

    // 只有用户主动滚动时才更新“跟随最新消息”状态；布局因键盘变化而缩短不会改变它。
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.isScrollInProgress to listState.isAtBottom(margin = 24)
        }.collect { (scrolling, atBottom) ->
            if (scrolling || atBottom) followLatest = atBottom
        }
    }

    // 键盘展开时滚动范围增加，需要按同一增量跟到底部。收起时滚动范围减少，
    // LazyColumn 会自动把越界位置夹回新的最大值；这里不能再补负增量，
    // 否则每次收起都会把内容额外往下推一截，反复开合后逐渐被输入框遮挡。
    LaunchedEffect(listState, density, imeInsets) {
        var lastImeBottom = imeInsets.getBottom(density)
        snapshotFlow { imeInsets.getBottom(density) }.collect { current ->
            val delta = current - lastImeBottom
            lastImeBottom = current
            if (delta <= 0f) return@collect
            if (listState.layoutInfo.totalItemsCount == 0) return@collect
            if (!followLatest) return@collect
            listState.scrollBy(delta.toFloat())
        }
    }

    CompositionLocalProvider(
        LocalImageFetcher provides imageFetcher,
        LocalImageSessionId provides sessionId,
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .imePadding(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 18.dp,
                    end = 18.dp,
                    top = 8.dp,
                    // 输入区留白；键盘高度已经由外层 imePadding 缩短视口。
                    bottom = ComposerClearance,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasOlder) {
                    item(key = "__older_history__") {
                        OlderHistoryRow(loading = loadingOlder, onLoad = onLoadOlder)
                    }
                }
                items(count = entries.size, key = { index -> keys[index] }) { index ->
                    // 只有运行中会话的最后一条（正在进行的工具调用）才显示「调用中…」，
                    // 历史里未被结果配对的调用不会误显示成还在跑。
                    val liveTail = running && index == entries.lastIndex
                    when (val entry = entries[index]) {
                        is TimelineEntry.Single -> MessageRow(
                            message = entry.message,
                            workStepDisplay = workStepDisplay,
                            live = liveTail,
                            translationEnabled = translationEnabled,
                            translations = translations,
                            onTranslate = onTranslate,
                            onRetryTranslate = onRetryTranslate,
                            modelLabel = modelLabel,
                        )
                        is TimelineEntry.WorkGroup -> WorkGroupCard(
                            group = entry,
                            level = workStepDisplay,
                            translationEnabled = translationEnabled,
                            translations = translations,
                            onTranslate = onTranslate,
                            onRetryTranslate = onRetryTranslate,
                        )
                    }
                }
            }

            ScrollToBottomButton(
                visible = showScrollToBottom,
                onClick = {
                    scope.launch {
                        val lastIndex = entries.lastIndex + headerCount
                        listState.scrollToTimelineEnd(
                            index = lastIndex,
                            bottomClearancePx = with(density) { ComposerClearance.toPx() },
                        )
                        followLatest = true
                        settled = true
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = ScrollToBottomClearance),
            )
        }
    }
}

/**
 * 先定位最后一条，再补上条目自身溢出和输入区预留高度。
 * 这样最后一条消息会停在输入框上方，而不是停在列表的视口底边。
 */
private suspend fun LazyListState.scrollToTimelineEnd(index: Int, bottomClearancePx: Float) {
    scrollToItem(index)
    val info = layoutInfo
    val lastInfo = info.visibleItemsInfo.lastOrNull() ?: return
    val overflow = (lastInfo.offset + lastInfo.size - info.viewportEndOffset).coerceAtLeast(0)
    val delta = overflow + bottomClearancePx
    if (delta > 0f) {
        runCatching<Unit> { scrollBy(delta) }
    }
}

/** 消息下方还有内容时出现的快捷按钮；点击后直接跳到时间线末尾。 */
@Composable
private fun ScrollToBottomButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.chat_scroll_to_bottom)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(120)) + scaleIn(
            initialScale = 0.9f,
            animationSpec = tween(140),
        ),
        exit = fadeOut(tween(90)) + scaleOut(
            targetScale = 0.9f,
            animationSpec = tween(110),
        ),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .shadow(
                    elevation = 8.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.10f),
                    spotColor = Color.Black.copy(alpha = 0.14f),
                )
                .clip(CircleShape)
                .background(colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = colorScheme.outline.copy(alpha = 0.24f),
                    shape = CircleShape,
                )
                .clickable(
                    onClickLabel = label,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = null,
                tint = colorScheme.onSurface,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(90f),
            )
        }
    }
}

/** 顶部「加载更早消息」行：自动翻页时显示进度，加载失败/内容不足时可手动点。 */
@Composable
private fun OlderHistoryRow(loading: Boolean, onLoad: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .clickable(enabled = !loading, onClick = onLoad)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.5.dp,
                    color = colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.gateway_history_loading),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
        } else {
            Text(
                text = stringResource(R.string.gateway_history_load),
                color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                fontSize = 11.sp,
            )
        }
    }
}

private fun TimelineEntry.lastTextLength(): Int = when (this) {
    is TimelineEntry.Single -> message.text.length
    is TimelineEntry.WorkGroup -> items.sumOf { it.text.length }
}

@Composable
private fun EmptyChatHint(modifier: Modifier = Modifier) {
    val colorScheme = MaterialTheme.colorScheme
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(R.string.gateway_chat_empty),
            color = colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 40.dp),
        )
    }
}

// ------------------------------------------------------------------ 分组

/** 条目 key 去重，避免 LazyColumn 重复 key 闪退。 */
private fun uniqueEntryKeys(entries: List<TimelineEntry>): List<String> {
    val seen = HashMap<String, Int>(entries.size)
    return entries.map { entry ->
        val base = entry.key
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        if (count == 1) base else "$base#$count"
    }
}

/** 视口是否已经贴在列表底部（尚未完成首帧布局时按「是」处理）。 */
private fun LazyListState.isAtBottom(margin: Int = 8): Boolean {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return true
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index >= info.totalItemsCount - 1 &&
        last.offset + last.size <= info.viewportEndOffset + margin
}

// ------------------------------------------------------------------ 渲染

@Composable
private fun MessageRow(
    message: ChatMessage,
    workStepDisplay: WorkStepDisplay,
    live: Boolean,
    translationEnabled: Boolean,
    translations: Map<String, ThinkingTranslation>,
    onTranslate: (ChatMessage) -> Unit,
    onRetryTranslate: (ChatMessage) -> Unit,
    modelLabel: (String) -> String,
) {
    when (message.role) {
        ChatRole.USER -> UserBubble(message)
        ChatRole.ASSISTANT -> AssistantBubble(message)
        ChatRole.THINKING -> ThinkingRow(
            message = message,
            level = workStepDisplay,
            translationEnabled = translationEnabled,
            translation = translations[message.id],
            onTranslate = onTranslate,
            onRetryTranslate = onRetryTranslate,
        )
        ChatRole.TOOL -> ToolStepRow(message, workStepDisplay, live)
        ChatRole.SYSTEM -> {
            // 中途换模型的通知：桌面端只显示一行「模型已从 A 更改为 B。」，
            // 默认展开成整段英文灰字既难读也占满一屏（真机现象）。
            val modelSwitch = message.modelSwitch
            val trigger = turnTriggerOf(message.meta, message.stopReason)
            when {
                modelSwitch != null -> ModelSwitchLine(message, modelSwitch, modelLabel)
                trigger != null -> TurnTriggerCard(message, trigger)
                else -> SystemLine(message)
            }
        }
        ChatRole.QUESTION -> AnsweredQuestionCard(message)
    }
}

@Composable
private fun UserBubble(message: ChatMessage) {
    val colorScheme = MaterialTheme.colorScheme
    val sessionId = LocalImageSessionId.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (message.images.size == 1) {
            val only = message.images[0]
            RemoteImage(
                url = attachmentPreviewUrl(only, sessionId),
                contentDescription = only.name,
                maxWidth = 240.dp,
                maxHeight = 320.dp,
            )
        } else if (message.images.size > 1) {
            // 多图排成紧凑网格：一张图一行会把对话挤走，翻起来特别费劲。
            UserImageGrid(images = message.images, sessionId = sessionId)
        }
        // 随消息发出的文件：只展示名称和大小，内容在宿主机上由模型按路径读取。
        for (file in message.files) {
            FileAttachmentChip(
                name = file.name,
                bytes = file.bytes,
            )
        }
        if (message.text.isNotBlank()) {
            // 自己发的气泡也要能复制：和助手正文一样套 SelectionContainer，
            // 长按选中后走系统文本选择工具条复制。
            SelectionContainer {
                Text(
                    text = message.text,
                    color = colorScheme.onSurface,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    modifier = Modifier
                        .clip(UserBubbleShape)
                        .background(colorScheme.primary.copy(alpha = if (message.pending) 0.10f else 0.16f))
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun AssistantBubble(message: ChatMessage) {
    // 长按可选中复制：Markdown 渲染后的正文仍然支持文本选择。
    SelectionContainer {
        MarkdownText(
            markdown = message.text,
            modifier = Modifier.padding(vertical = 2.dp),
            showCursor = message.streaming,
        )
    }
}

/**
 * 思考链折叠行：默认收起，档位决定折叠态露出多少（简洁无摘要、标准起露出首行），
 * 点开看完整思考过程。与正文严格分开，避免「思考内容」混进汇报里。
 *
 * 打开翻译开关后，展开即自动翻译，**不等整段思考结束**：每写完一段就翻一段，
 * 正文上方只有一个「查看原文 / 查看译文」入口 + 翻译状态（翻译中 / 失败重试）。
 * 折叠摘要（hint）永远是原文首行：
 * 摘要不翻译，避免「没展开就看到译文」和列表里闪来闪去。
 */
@Composable
private fun ThinkingRow(
    message: ChatMessage,
    level: WorkStepDisplay,
    translationEnabled: Boolean,
    translation: ThinkingTranslation?,
    onTranslate: (ChatMessage) -> Unit,
    /** 翻译失败后点「重试」：清掉失败标记，从没译完的段落继续。 */
    onRetryTranslate: (ChatMessage) -> Unit = onTranslate,
    /** 分组内由分组正文统一限高滚动，行自己不再套一层滚动。 */
    capsBody: Boolean = true,
) {
    val colorScheme = MaterialTheme.colorScheme
    var expanded by rememberSaveable(
        message.id,
        level,
        key = "thinking#${message.id}#${level.name}",
    ) {
        mutableStateOf(false)
    }
    val hint = if (level.showsRowHint) {
        message.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.takeIf { it.isNotEmpty() }
    } else {
        null
    }
    // 展开态默认看译文；用户切回原文后记住选择（换 provider / 目标语言不重置）。
    var showTranslated by rememberSaveable(
        message.id,
        key = "thinking-lang#${message.id}",
    ) {
        mutableStateOf(true)
    }
    // onTranslate 每次重组都是新 lambda：用 rememberUpdatedState 取最新实现，避免效应抖动。
    val requestTranslation = rememberUpdatedState(onTranslate)
    val retryTranslation = rememberUpdatedState(onRetryTranslate)

    // 「开关打开 + 已展开」就跟着段落翻译：每写出一段（空行分隔）就请求一次，
    // 思考结束时再请求一次翻最后那段。repository 按段落去重，只翻还没译的段落，
    // 所以这里是「段落翻译」而不是「等整段思考结束再翻」。失败后不自动重试。
    val paragraphCount = remember(message.text) { translationParagraphCount(message.text) }
    LaunchedEffect(
        translationEnabled,
        expanded,
        message.id,
        paragraphCount,
        message.streaming,
        translation?.requestKey,
    ) {
        if (!translationEnabled || !expanded) return@LaunchedEffect
        if (message.text.isBlank()) return@LaunchedEffect
        if (translation?.isFailed == true) return@LaunchedEffect
        requestTranslation.value(message)
    }

    StepRow(
        shape = ThinkingShape,
        label = stringResource(R.string.gateway_thinking),
        labelColor = colorScheme.onSurfaceVariant,
        hint = hint,
        streaming = message.streaming,
        streamingText = stringResource(R.string.gateway_thinking_streaming),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        capExpandedHeight = capsBody,
    ) {
        if (translationEnabled) {
            ThinkingTranslationBar(
                translation = translation,
                showTranslated = showTranslated,
                onShowTranslatedChange = { showTranslated = it },
                onRetry = { retryTranslation.value(message) },
            )
        }
        // 有译文段落就先显示译文（没译完的尾段保持原文），边思考边看得到结果。
        val translatedText = translation?.takeIf { it.hasTranslation }?.displayText
        when {
            // 没开翻译 / 用户切回原文：原文永远可访问。
            !translationEnabled || !showTranslated -> ThinkingOriginalText(message)
            translatedText != null -> ThinkingTranslatedText(translatedText)
            // 译文还没就绪（第一段还没翻完 / 失败）时先看原文：展开不出现空白面板，
            // 翻完第一段自动切换到译文；失败时工具行上有「重试」。
            else -> ThinkingOriginalText(message)
        }
    }
}

/** 思考原文：与译文共用同一套 Markdown 样式，切换时视觉不跳。 */
@Composable
private fun ThinkingOriginalText(message: ChatMessage) {
    val colorScheme = MaterialTheme.colorScheme
    SelectionContainer {
        MarkdownText(
            markdown = message.text,
            color = colorScheme.onSurfaceVariant.copy(alpha = 0.92f),
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

/** 译文正文：同样走 Markdown（思考链里常有列表、代码片段和链接）。 */
@Composable
private fun ThinkingTranslatedText(text: String) {
    val colorScheme = MaterialTheme.colorScheme
    SelectionContainer {
        MarkdownText(
            markdown = text,
            color = colorScheme.onSurfaceVariant.copy(alpha = 0.92f),
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}

/**
 * 展开思考行顶部的翻译入口：一个常显的「查看原文 / 查看译文」入口 + 状态。
 *
 * 与 DSH 桌面端一致：展开即翻译，正文默认译文，入口写「查看原文」；点一下切回原文，
 * 入口变成「查看译文」。翻译是逐段进行的：翻好第一段就出现切换入口，
 * 后面还在翻时入口旁边带一个「翻译中…」；失败时入口让位给原因 + 重试。
 * 这条工具行只在展开态出现——折叠摘要永远原文，不翻译。
 */
@Composable
private fun ThinkingTranslationBar(
    translation: ThinkingTranslation?,
    showTranslated: Boolean,
    onShowTranslatedChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val pending = translation?.isPending == true
    val translated = translation?.hasTranslation == true
    val failed = translation?.isFailed == true

    // 失败且没有译文：保留原文，入口让位给「翻译失败 + 重试」。
    if (failed && !translated) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            TranslationStatusText(
                text = translation.message?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.thinking_translation_failed),
                color = colorScheme.error.copy(alpha = 0.85f),
                modifier = Modifier.weight(1f, fill = false),
            )
            if (translation.retryable) {
                TranslationStatusText(
                    text = stringResource(R.string.thinking_translation_retry),
                    color = colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onRetry)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        return
    }

    // 第一段还没翻好：正文仍是原文，这一行只报状态。
    if (!translated) {
        if (!pending) return
        TranslationStatusText(
            text = stringResource(R.string.thinking_translation_loading),
            color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
        return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 单一入口：当前看译文 → 「查看原文」；当前看原文 → 「查看译文」。
        Text(
            text = stringResource(
                if (showTranslated) {
                    R.string.thinking_translation_show_original
                } else {
                    R.string.thinking_translation_show_translated
                },
            ),
            color = colorScheme.primary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button) { onShowTranslatedChange(!showTranslated) }
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        // 后面还在翻 / 翻到一半失败：入口旁边带状态，已译好的部分照常可读。
        if (pending) {
            TranslationStatusText(
                text = stringResource(R.string.thinking_translation_partial),
                color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        } else if (failed) {
            TranslationStatusText(
                text = translation.message?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.thinking_translation_failed),
                color = colorScheme.error.copy(alpha = 0.85f),
                modifier = Modifier.weight(1f, fill = false),
            )
            if (translation.retryable) {
                TranslationStatusText(
                    text = stringResource(R.string.thinking_translation_retry),
                    color = colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(role = Role.Button, onClick = onRetry)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** 工具行里的状态字：单行、浅色，不抢正文。 */
@Composable
private fun TranslationStatusText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/**
 * 工作步骤折叠组：一行标题概括这一段工作，默认收起。
 *
 * 运行中标题是实时活动（「正在运行命令 · git status」），结束后是完成摘要
 * （「已读取文件、执行了命令」）；点按展开组内每一行。
 */
@Composable
private fun WorkGroupCard(
    group: TimelineEntry.WorkGroup,
    level: WorkStepDisplay,
    translationEnabled: Boolean,
    translations: Map<String, ThinkingTranslation>,
    onTranslate: (ChatMessage) -> Unit,
    onRetryTranslate: (ChatMessage) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    var expanded by rememberSaveable(
        group.key,
        level,
        key = "work#${group.key}#${level.name}",
    ) {
        mutableStateOf(false)
    }
    val summary = remember(group.items, group.closed) { summarizeWork(group.items) }
    val live = !group.closed
    // 展开后正文限高：对齐 DSH 的 min(400px, 50vh)，超长时卡片内部滚动、标题保持可见。
    val bodyMaxHeight = workStepBodyMaxHeight(LocalConfiguration.current.screenHeightDp)
    val bodyScroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(GroupShape)
            .background(colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, colorScheme.outline.copy(alpha = 0.18f), GroupShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            Spacer(Modifier.width(6.dp))
            if (live) {
                LivePulse(Modifier.padding(end = 7.dp))
            }
            WorkGroupTitle(
                live = live,
                summary = summary,
                level = level,
                modifier = Modifier.weight(1f),
            )
        }

        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    .heightIn(max = bodyMaxHeight)
                    .verticalScroll(bodyScroll),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                group.items.forEach { item ->
                    WorkItem(
                        message = item,
                        level = level,
                        live = live,
                        translationEnabled = translationEnabled,
                        translations = translations,
                        onTranslate = onTranslate,
                        onRetryTranslate = onRetryTranslate,
                    )
                }
            }
        }
    }
}

/** 分组标题：运行中显示带高光的实时活动，结束后显示完成摘要。 */
@Composable
private fun WorkGroupTitle(
    live: Boolean,
    summary: WorkSummary,
    level: WorkStepDisplay,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    if (!live) {
        Text(
            text = doneTitle(summary),
            color = colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
        return
    }

    val alpha = rememberLivePulseAlpha()
    val activity = summary.running ?: WorkActivity.THINKING
    val label = stringResource(workStepLiveLabelRes(activity))
    val detail = if (level.showsLiveDetail) summary.runningDetail else ""
    val separator = stringResource(R.string.work_step_live_detail_separator)
    val title = buildAnnotatedString {
        withStyle(SpanStyle(color = colorScheme.onSurface.copy(alpha = alpha))) {
            append(label)
        }
        if (detail.isNotBlank()) {
            withStyle(SpanStyle(color = colorScheme.onSurfaceVariant.copy(alpha = alpha * 0.88f))) {
                append(separator)
                append(detail)
            }
        }
    }
    Text(
        text = title,
        color = colorScheme.onSurface,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** 结束后的标题：按出现次数取前三类活动，拼成「已读取文件、执行了命令」。 */
@Composable
private fun doneTitle(summary: WorkSummary): String {
    val activities = summary.titleActivities
    if (activities.isEmpty()) return stringResource(R.string.work_step_done_thinking)
    val labels = activities.map { stringResource(workStepDoneLabelRes(it)) }
    val title = when (labels.size) {
        1 -> labels[0]
        2 -> {
            val prefix = stringResource(R.string.work_step_done_shared_prefix)
            val second = if (prefix.isNotEmpty() &&
                labels[0].startsWith(prefix) &&
                labels[1].startsWith(prefix)
            ) {
                labels[1].removePrefix(prefix)
            } else {
                labels[1]
            }
            stringResource(R.string.work_step_done_join_two, labels[0], second)
        }
        else -> labels.joinToString(stringResource(R.string.work_step_done_separator))
    }
    return if (summary.titleHasMore) stringResource(R.string.work_step_done_more, title) else title
}

/** 运行中的呼吸透明度：标题与圆点共用一个由亮到弱的循环。 */
@Composable
private fun rememberLivePulseAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "work-step-live")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.45f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "work-step-live-alpha",
    )
    return alpha
}

@Composable
private fun LivePulse(modifier: Modifier = Modifier) {
    val alpha = rememberLivePulseAlpha()
    Box(
        modifier = modifier
            .size(6.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha)),
    )
}

@StringRes
private fun workStepLiveLabelRes(activity: WorkActivity): Int = when (activity) {
    WorkActivity.THINKING -> R.string.work_step_live_thinking
    WorkActivity.READ -> R.string.work_step_live_read
    WorkActivity.READ_IMAGE -> R.string.work_step_live_read_image
    WorkActivity.SEARCH -> R.string.work_step_live_search
    WorkActivity.WRITE -> R.string.work_step_live_write
    WorkActivity.EDIT -> R.string.work_step_live_edit
    WorkActivity.COMMANDS -> R.string.work_step_live_commands
    WorkActivity.CODE -> R.string.work_step_live_code
    WorkActivity.WEB_SEARCH -> R.string.work_step_live_web_search
    WorkActivity.WEB_FETCH -> R.string.work_step_live_web_fetch
    WorkActivity.SUBAGENTS -> R.string.work_step_live_subagents
    WorkActivity.PLAN -> R.string.work_step_live_plan
    WorkActivity.QUESTIONS -> R.string.work_step_live_questions
    WorkActivity.TOOLS -> R.string.work_step_live_tools
}

@StringRes
private fun workStepDoneLabelRes(activity: WorkActivity): Int = when (activity) {
    WorkActivity.THINKING -> R.string.work_step_done_thinking
    WorkActivity.READ -> R.string.work_step_done_read
    WorkActivity.READ_IMAGE -> R.string.work_step_done_read_image
    WorkActivity.SEARCH -> R.string.work_step_done_search
    WorkActivity.WRITE -> R.string.work_step_done_write
    WorkActivity.EDIT -> R.string.work_step_done_edit
    WorkActivity.COMMANDS -> R.string.work_step_done_commands
    WorkActivity.CODE -> R.string.work_step_done_code
    WorkActivity.WEB_SEARCH -> R.string.work_step_done_web_search
    WorkActivity.WEB_FETCH -> R.string.work_step_done_web_fetch
    WorkActivity.SUBAGENTS -> R.string.work_step_done_subagents
    WorkActivity.PLAN -> R.string.work_step_done_plan
    WorkActivity.QUESTIONS -> R.string.work_step_done_questions
    WorkActivity.TOOLS -> R.string.work_step_done_tools
}

@Composable
private fun WorkItem(
    message: ChatMessage,
    level: WorkStepDisplay,
    live: Boolean,
    translationEnabled: Boolean,
    translations: Map<String, ThinkingTranslation>,
    onTranslate: (ChatMessage) -> Unit,
    onRetryTranslate: (ChatMessage) -> Unit,
) {
    when (message.role) {
        ChatRole.THINKING -> ThinkingRow(
            message = message,
            level = level,
            translationEnabled = translationEnabled,
            translation = translations[message.id],
            onTranslate = onTranslate,
            onRetryTranslate = onRetryTranslate,
            capsBody = false,
        )
        ChatRole.TOOL -> ToolStepRow(message, level, live, capsBody = false)
        // 中间说明：工作过程里的 assistant 文字，弱化显示。
        else -> {
            SelectionContainer {
                MarkdownText(
                    markdown = message.text,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.9f),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    showCursor = message.streaming,
                )
            }
        }
    }
}

/**
 * 工具调用折叠行。
 *
 * - 简洁：只露「工具调用」标签；
 * - 标准 / 详细：露出工具名；
 * - 结果未回时标签后带「 · 调用中…」，与分组标题的实时活动一致；
 * - 展开后显示参数与输出；是否收进分组由档位决定。
 */
@Composable
private fun ToolStepRow(
    message: ChatMessage,
    level: WorkStepDisplay,
    live: Boolean,
    /** 分组内由分组正文统一限高滚动，行自己不再套一层滚动。 */
    capsBody: Boolean = true,
) {
    val colorScheme = MaterialTheme.colorScheme
    val toolName = message.meta?.takeIf { it.isNotBlank() }
    val output = message.text.takeIf { it.isNotBlank() && it != message.meta }
    // 工具结果信封（<path>/<type>/<content>）已在仓储层解析：这里只消费解析后的字段。
    val toolPath = message.toolPath?.trim()?.takeIf { it.isNotEmpty() }
    val isImageResult = message.toolType?.trim()?.equals("image", ignoreCase = true) == true
    val fileName = toolPathFileName(toolPath)
    val imageLabel = stringResource(R.string.gateway_tool_image)
    val sessionId = LocalImageSessionId.current
    // 图片信封的路径交给网关现场读；取不到图就不画，不影响输出文本。
    val previewUrl = remember(toolPath, isImageResult, sessionId) {
        if (isImageResult) markdownImageUrl(toolPath.orEmpty(), sessionId) else null
    }
    // key 里带上档位：切换「工作步骤展示」后按新档位重新取默认展开态，
    // 避免 LazyColumn 的 SaveableStateHolder 把上一档的展开状态张冠李戴。
    var expanded by rememberSaveable(
        message.id,
        level,
        key = "tool#${message.id}#${level.name}",
    ) {
        mutableStateOf(false)
    }

    val label = if (level.showsRowHint) {
        toolName ?: stringResource(R.string.gateway_tool_call)
    } else {
        stringResource(R.string.gateway_tool_call)
    }

    // 收起态摘要：优先文件名（image 结果再标出「图片」），没有路径时至少标出类型。
    val hint = if (level.showsRowHint) {
        when {
            fileName != null && isImageResult -> "$fileName · $imageLabel"
            fileName != null -> fileName
            isImageResult -> imageLabel
            else -> null
        }
    } else {
        null
    }

    StepRow(
        shape = ToolCardShape,
        label = label,
        labelColor = colorScheme.onSurface,
        hint = hint,
        streaming = live && message.running,
        streamingText = stringResource(R.string.gateway_tool_running),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        capExpandedHeight = capsBody,
    ) {
        // 只有展开时才做 JSON 美化：折叠状态下大参数不占主线程。
        val arguments = remember(message.arguments) { formatArguments(message.arguments) }
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for (image in message.images) {
                    RemoteImage(
                        url = attachmentPreviewUrl(image, sessionId),
                        contentDescription = image.name,
                        maxWidth = 300.dp,
                        maxHeight = 420.dp,
                    )
                }
                if (toolPath != null) {
                    Text(
                        text = stringResource(R.string.gateway_tool_file),
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    Text(
                        text = toolPath,
                        color = colorScheme.onSurface,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        lineHeight = 17.sp,
                    )
                    if (previewUrl != null) {
                        RemoteImage(
                            url = previewUrl,
                            contentDescription = fileName,
                            maxWidth = 300.dp,
                            maxHeight = 420.dp,
                        )
                    }
                }
                if (!arguments.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.gateway_tool_args),
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    CodeSurface(text = arguments)
                }
                if (!output.isNullOrBlank()) {
                    Text(
                        text = stringResource(R.string.gateway_tool_output),
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                    CodeSurface(text = output)
                }
                if (arguments.isNullOrBlank() && output.isNullOrBlank() &&
                    message.images.isEmpty() && toolPath == null
                ) {
                    Text(
                        text = stringResource(R.string.gateway_tool_running),
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

/**
 * 展开的工作步骤正文最大高度，对齐 DSH 的 `max-height: min(400px, 50vh)`。
 *
 * 超过后不再整段摊开，而是在卡片内部滚动（标题固定可见），避免一条超长思考/工具输出
 * 把整个会话顶走。
 */
private fun workStepBodyMaxHeight(screenHeightDp: Int) = minOf(400.dp, screenHeightDp.dp * 0.5f)

/**
 * 折叠行通用骨架：一行「箭头 + 标签 + 可选摘要」，点按展开内容。
 * 思考行和工具行共用；档位只影响 [hint] 是否为空；展开内容默认限高滚动。
 */
@Composable
private fun StepRow(
    shape: RoundedCornerShape,
    label: String,
    labelColor: Color,
    hint: String?,
    expanded: Boolean,
    onToggle: () -> Unit,
    streaming: Boolean = false,
    streamingText: String = "",
    /** 展开内容是否限高并在卡片内滚动（对齐 DSH `min(400px, 50vh)`）。 */
    capExpandedHeight: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val bodyMaxHeight = workStepBodyMaxHeight(LocalConfiguration.current.screenHeightDp)
    val bodyScroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colorScheme.surfaceVariant.copy(alpha = 0.32f))
            .border(1.dp, colorScheme.outline.copy(alpha = 0.15f), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = labelColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (streaming) {
                Text(
                    text = " · $streamingText",
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                )
            }
            if (!expanded && !hint.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = hint,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 9.dp)
                    .then(
                        if (capExpandedHeight) {
                            Modifier.heightIn(max = bodyMaxHeight).verticalScroll(bodyScroll)
                        } else {
                            Modifier
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                content()
            }
        }
    }
}

/** 工具参数 / 输出的等宽代码块：长内容内部滚动，横向可滚动。 */
@Composable
private fun CodeSurface(text: String) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 320.dp)
            .clip(shape)
            .background(colorScheme.surface.copy(alpha = 0.6f))
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = text,
            color = colorScheme.onSurface,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 7.dp),
        )
    }
}

/** 工具参数优先按 JSON 美化；不是 JSON 就原样显示。 */
private fun formatArguments(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return trimmed
    return runCatching {
        val element: JsonElement = prettyJson.parseToJsonElement(trimmed)
        prettyJson.encodeToString(JsonElement.serializer(), element)
    }.getOrDefault(trimmed)
}

@Composable
private fun SystemLine(message: ChatMessage) {
    val colorScheme = MaterialTheme.colorScheme
    // 系统通知（后台任务完成 / 子代理结算 / 团队消息…）可能很长：默认只显示 3 行，
    // 点按展开全文；它永远不是用户气泡，避免被误认为「我发的话」。
    var expanded by rememberSaveable(message.id, key = "sys#${message.id}") {
        mutableStateOf(false)
    }
    val canExpand = message.text.length > 120 || message.text.count { it == '\n' } > 2
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text = message.text,
            color = colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            fontSize = 11.sp,
            lineHeight = 16.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = canExpand) { expanded = !expanded }
                .background(colorScheme.surfaceVariant.copy(alpha = 0.28f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/**
 * 中途换模型的通知（对齐桌面端）：一行「图标 + 模型已从 A 更改为 B。+ ⓘ」。
 *
 * 旧实现把 DSH 的整段英文提示原样铺成系统灰字，既看不出换了什么模型，又占满屏幕
 * （真机现象）。这里只留一句话：模型引用换成目录里的显示名（换不到就原样显示），
 * 点这一行或右侧 ⓘ 看说明。
 */
@Composable
private fun ModelSwitchLine(
    message: ChatMessage,
    notice: ModelSwitchNotice,
    modelLabel: (String) -> String,
) {
    val colorScheme = MaterialTheme.colorScheme
    var infoOpen by rememberSaveable(message.id, key = "model-switch#${message.id}") {
        mutableStateOf(false)
    }
    val from = modelLabel(notice.from)
    val to = modelLabel(notice.to)
    val infoLabel = stringResource(R.string.chat_model_switch_info)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClickLabel = infoLabel, role = Role.Button) { infoOpen = true }
            .padding(horizontal = 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MiuixIcons.Regular.Layers,
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = stringResource(R.string.chat_model_switch_notice, from, to),
            color = colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            fontSize = 12.sp,
            lineHeight = 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = MiuixIcons.Regular.Info,
            contentDescription = infoLabel,
            tint = colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.size(13.dp),
        )
    }
    if (infoOpen) {
        ModelSwitchInfoDialog(
            from = from,
            to = to,
            onDismiss = { infoOpen = false },
        )
    }
}

/** 模型切换说明：之前的回复由旧模型生成，这一轮起的回复由新模型生成。 */
@Composable
private fun ModelSwitchInfoDialog(
    from: String,
    to: String,
    onDismiss: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colorScheme.surface,
            contentColor = colorScheme.onSurface,
            shadowElevation = 24.dp,
        ) {
            Column(modifier = Modifier.padding(22.dp)) {
                Text(
                    text = stringResource(R.string.chat_model_switch_title),
                    color = colorScheme.onSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.chat_model_switch_body, from, to),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.chat_model_switch_confirm),
                            color = colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 机器通知卡片（对齐桌面端 `TurnTriggerNodeView`）：子代理结算 / 代理间消息 / 团队消息。
 *
 * 收起时是一行「图标 + 标题 + 时间」；展开后显示说明与通知原文，
 * 正文限高、卡片内滚动（对齐桌面端的 240px）。它代表「这条通知开启了这一轮」，
 * 所以永远不用用户气泡样式，也不会被折进工作步骤分组（SYSTEM 是分组边界）。
 */
@Composable
private fun TurnTriggerCard(message: ChatMessage, trigger: TurnTrigger) {
    val colorScheme = MaterialTheme.colorScheme
    var expanded by rememberSaveable(message.id, key = "trigger#${message.id}") {
        mutableStateOf(false)
    }
    val title = stringResource(triggerTitleRes(trigger.title))
    val actionLabel = stringResource(
        if (expanded) R.string.turn_trigger_collapse else R.string.turn_trigger_expand,
    )
    val time = remember(message.time) { message.time?.takeIf { it > 0 }?.let(::triggerClock) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(TriggerShape)
            .background(colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .border(1.dp, colorScheme.outline.copy(alpha = 0.18f), TriggerShape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = actionLabel, role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = triggerIcon(trigger.source),
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                color = colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (time != null) {
                Text(
                    text = time,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    // 与标题文字左对齐（图标 15dp + 间距 8dp）。
                    .padding(start = 35.dp, end = 12.dp, bottom = 12.dp)
                    .heightIn(max = TriggerBodyMaxHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.turn_trigger_explanation),
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = message.text,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

/** 通知触发时间的 `HH:mm`（跟随系统时区；没有时间就不显示）。 */
private fun triggerClock(time: Long): String =
    Instant.ofEpochMilli(time)
        .atZone(ZoneId.systemDefault())
        .format(triggerClockFormatter)

/** 通知来源对应的图标（对齐桌面端：子代理=人、代理消息=发送、团队=社区）。 */
private fun triggerIcon(source: TriggerSource): ImageVector = when (source) {
    TriggerSource.SUBAGENT -> MiuixIcons.Regular.Contacts
    TriggerSource.AGENT -> MiuixIcons.Regular.Send
    TriggerSource.TEAM -> MiuixIcons.Regular.Community
}

@StringRes
private fun triggerTitleRes(title: TriggerTitle): Int = when (title) {
    TriggerTitle.SUBAGENT_PENDING -> R.string.turn_trigger_subagent
    TriggerTitle.SUBAGENT_COMPLETED -> R.string.turn_trigger_subagent_completed
    TriggerTitle.SUBAGENT_ABORTED -> R.string.turn_trigger_subagent_aborted
    TriggerTitle.SUBAGENT_ERROR -> R.string.turn_trigger_subagent_error
    TriggerTitle.SUBAGENT_MAX_TOKENS -> R.string.turn_trigger_subagent_max_tokens
    TriggerTitle.SUBAGENT_REFUSAL -> R.string.turn_trigger_subagent_refusal
    TriggerTitle.AGENT_MESSAGE -> R.string.turn_trigger_agent
    TriggerTitle.TEAM_MESSAGE -> R.string.turn_trigger_team
}
