package com.catmoecircle.areyouok.ui.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReport
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTask
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTree
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineView
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import kotlin.math.roundToInt

/** 右侧时间线面板宽度：320dp；窄屏收到屏宽 88%，与团队面板保持一致。 */
private val TimelinePanelMaxWidth = 320.dp

/** 右侧贴边面板：只给左侧做 20dp 圆角，右侧贴屏幕边保持直角。 */
private val TimelinePanelShape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)

private val TimelineWhitespace = Regex("\\s+")

private enum class TimelineTab {
    TASKS,
    REPORTS,
}

/**
 * 从右侧滑出的时间线看板（顶部「更多」→「时间线」打开）。
 *
 * 上半部分是当前会话的 `timeline` 投影：
 * - 任务树页：任务树切换、总进度概览、可折叠的任务层级、点击任务看详情；
 * - 报告页：定时报告列表、点击看分层摘要、子报告与只读讨论。
 *
 * 数据完全来自 `SessionSummary.timeline`（summary:false 投影，由网关补种 + 增量推送），
 * 面板不需要轮询；切会话 / 断开时由 ChatScreen 收起。
 */
@Composable
fun TimelinePanel(
    open: Boolean,
    timeline: SessionTimelineView?,
    sessionRunning: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val transition = updateTransition(targetState = open, label = "timelinePanel")

    val scrimAlpha by transition.animateFloat(
        transitionSpec = { tween(durationMillis = if (targetState) 200 else 160) },
        label = "timelinePanelScrim",
    ) { isOpen -> if (isOpen) 0.34f else 0f }

    val slide by transition.animateFloat(
        transitionSpec = {
            if (targetState) {
                spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
            } else {
                tween(durationMillis = 200, easing = FastOutLinearInEasing)
            }
        },
        label = "timelinePanelSlide",
    ) { isOpen -> if (isOpen) 0f else 1f }

    val visible = open || scrimAlpha > 0f || slide < 1f

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (!visible) return@BoxWithConstraints

        val panelWidth = minOf(TimelinePanelMaxWidth, maxWidth * 0.88f)
        val panelWidthPx = with(LocalDensity.current) { panelWidth.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .pointerInput(open) {
                    detectTapGestures { onDismiss() }
                },
        )

        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(panelWidth)
                .offset { IntOffset((panelWidthPx * slide).roundToInt(), 0) }
                .shadow(
                    elevation = 18.dp,
                    shape = TimelinePanelShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.12f),
                    spotColor = Color.Black.copy(alpha = 0.18f),
                )
                .clip(TimelinePanelShape)
                .background(colorScheme.surface),
        ) {
            TimelinePanelContent(
                timeline = timeline,
                sessionRunning = sessionRunning,
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun TimelinePanelContent(
    timeline: SessionTimelineView?,
    sessionRunning: Boolean,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(TimelineTab.TASKS) }
    var selectedTreeId by remember { mutableStateOf<String?>(null) }
    var collapsed by remember { mutableStateOf(emptySet<String>()) }
    val detailStack = remember { mutableStateListOf<TimelineDetailTarget>() }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(sessionRunning) {
        while (true) {
            now = System.currentTimeMillis()
            delay(if (sessionRunning) 1_000 else 5_000)
        }
    }

    val selectedTree = timeline?.let { view ->
        selectedTreeId?.let { id -> view.trees.firstOrNull { it.id == id } }
            ?: view.activeTree
            ?: view.trees.firstOrNull()
    }

    LaunchedEffect(timeline?.trees?.map { it.id }, selectedTreeId) {
        val trees = timeline?.trees.orEmpty()
        if (selectedTreeId != null && trees.none { it.id == selectedTreeId }) {
            selectedTreeId = null
        }
    }
    LaunchedEffect(selectedTree?.id) {
        collapsed = emptySet()
    }

    // 返回键优先从任务 / 报告详情退回列表；详情栈为空时由 ChatScreen 收起整个面板。
    BackHandler(enabled = detailStack.isNotEmpty()) {
        detailStack.removeAt(detailStack.lastIndex)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        TimelinePanelHeader(onDismiss = onDismiss)
        TimelineTabs(
            selected = tab,
            reportCount = timeline?.let { TimelineProgress.reportTabCount(it.reports) } ?: 0,
            onSelect = { next ->
                tab = next
                detailStack.clear()
            },
        )

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val currentTarget = detailStack.lastOrNull()
            when {
                timeline == null -> TimelineEmptyState(
                    title = stringResource(R.string.timeline_loading),
                    hint = stringResource(R.string.timeline_loading_hint),
                )

                currentTarget != null -> TimelineDetailContent(
                    timeline = timeline,
                    target = currentTarget,
                    onBack = { detailStack.removeAt(detailStack.lastIndex) },
                    onOpenReport = { reportId -> detailStack.add(TimelineDetailTarget.Report(reportId)) },
                )

                tab == TimelineTab.TASKS -> TimelineTasksTab(
                    timeline = timeline,
                    tree = selectedTree,
                    collapsed = collapsed,
                    now = now,
                    sessionRunning = sessionRunning,
                    onSelectTree = { selectedTreeId = it },
                    onToggleCollapse = { taskId ->
                        collapsed = if (taskId in collapsed) collapsed - taskId else collapsed + taskId
                    },
                    onOpenTask = { treeId, taskId ->
                        detailStack.add(TimelineDetailTarget.Task(treeId, taskId))
                    },
                )

                else -> TimelineReportsTab(
                    timeline = timeline,
                    now = now,
                    onOpenReport = { reportId -> detailStack.add(TimelineDetailTarget.Report(reportId)) },
                )
            }
        }
    }
}

@Composable
private fun TimelinePanelHeader(onDismiss: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.timeline_panel_title),
                color = colorScheme.onSurface,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.timeline_panel_subtitle),
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
        TimelineCloseButton(onDismiss = onDismiss)
    }
}

@Composable
private fun TimelineTabs(
    selected: TimelineTab,
    reportCount: Int,
    onSelect: (TimelineTab) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            TimelineTabButton(
                label = stringResource(R.string.timeline_tab_tasks),
                selected = selected == TimelineTab.TASKS,
                onClick = { onSelect(TimelineTab.TASKS) },
            )
            TimelineTabButton(
                label = stringResource(R.string.timeline_tab_reports),
                count = reportCount.takeIf { it > 0 }?.toString(),
                selected = selected == TimelineTab.REPORTS,
                onClick = { onSelect(TimelineTab.REPORTS) },
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colorScheme.outlineVariant),
        )
    }
}

@Composable
private fun TimelineTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    count: String? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            // 下划线用 fillMaxWidth 跟随文字宽度；若不加 IntrinsicSize.Max，
            // 它会把整个页签撑满 Row，导致后面的「报告」被挤出屏幕。
            .width(IntrinsicSize.Max)
            .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (count != null) {
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = count,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colorScheme.surfaceVariant)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (selected) colorScheme.primary else Color.Transparent),
        )
    }
}

@Composable
private fun TimelineTasksTab(
    timeline: SessionTimelineView,
    tree: SessionTimelineTree?,
    collapsed: Set<String>,
    now: Long,
    sessionRunning: Boolean,
    onSelectTree: (String) -> Unit,
    onToggleCollapse: (String) -> Unit,
    onOpenTask: (String, String) -> Unit,
) {
    if (tree == null) {
        TimelineEmptyState(
            title = stringResource(R.string.timeline_empty_tasks),
            hint = stringResource(R.string.timeline_empty_tasks_hint),
        )
        return
    }

    val measures = remember(tree.tasks) { TimelineProgress.measureAll(tree.tasks, withParts = true) }
    val priorities = remember(tree.tasks) { TimelineProgress.effectivePriorities(tree.tasks) }
    val rows = remember(tree.tasks, measures, priorities, collapsed) {
        TimelineProgress.visibleRows(tree.tasks, measures, priorities, collapsed)
    }
    val overall = measures[null]
    val leaves = remember(tree.tasks) { TimelineProgress.leafSummary(tree.tasks) }
    val lastUpdated = remember(tree.tasks) { tree.tasks.maxOfOrNull { it.updatedAt } ?: tree.createdAt }
    val working = overall?.status == SessionTimelineTask.STATUS_ACTIVE && sessionRunning
    val observedAt = if (working) now else maxOf(tree.createdAt, lastUpdated)
    val elapsed = (observedAt - tree.createdAt).coerceAtLeast(0L)
    val remainingEstimate = overall
        ?.takeIf { working && it.progress > 0.0 }
        ?.let { measure ->
            (elapsed * (1.0 - measure.progress) / measure.progress).toLong().coerceAtLeast(0L)
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "tree-header") {
            TimelineTreeHeader(
                trees = timeline.trees,
                tree = tree,
                onSelectTree = onSelectTree,
            )
        }
        item(key = "overview") {
            TimelineOverviewCard(
                overall = overall,
                leaves = leaves,
                elapsed = elapsed,
                remainingEstimate = remainingEstimate,
            )
        }
        if (!timeline.error.isNullOrBlank()) {
            item(key = "error") {
                TimelineErrorBanner(
                    text = stringResource(R.string.timeline_report_failed, timeline.error.orEmpty()),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        items(items = rows, key = { it.task.id }) { row ->
            TimelineTaskItem(
                row = row,
                expanded = row.task.id !in collapsed,
                onToggle = { onToggleCollapse(row.task.id) },
                onOpen = { onOpenTask(tree.id, row.task.id) },
            )
        }
    }
}

@Composable
private fun TimelineTreeHeader(
    trees: List<SessionTimelineTree>,
    tree: SessionTimelineTree,
    onSelectTree: (String) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val index = trees.indexOfFirst { it.id == tree.id }.coerceAtLeast(0)
    val multiple = trees.size > 1
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multiple) {
            TimelineTreeNavButton(
                icon = MiuixIcons.Regular.ChevronBackward,
                label = stringResource(R.string.timeline_tree_previous),
                enabled = index > 0,
                onClick = { trees.getOrNull(index - 1)?.let { onSelectTree(it.id) } },
            )
        }
        Column(
            modifier = Modifier.weight(1f).padding(vertical = 4.dp),
            horizontalAlignment = if (multiple) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                text = tree.title,
                color = colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (tree.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = tree.description,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (multiple) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.timeline_tree_position, index + 1, trees.size),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
        }
        if (multiple) {
            TimelineTreeNavButton(
                icon = MiuixIcons.Regular.ChevronForward,
                label = stringResource(R.string.timeline_tree_next),
                enabled = index < trees.lastIndex,
                onClick = { trees.getOrNull(index + 1)?.let { onSelectTree(it.id) } },
            )
        }
    }
}

@Composable
private fun TimelineTreeNavButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(
                enabled = enabled,
                onClickLabel = label,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) colorScheme.onSurfaceVariant else colorScheme.onSurfaceVariant.copy(alpha = 0.25f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun TimelineOverviewCard(
    overall: TimelineMeasure?,
    leaves: TimelineLeafSummary,
    elapsed: Long,
    remainingEstimate: Long?,
) {
    val colorScheme = MaterialTheme.colorScheme
    val progress = overall?.progress ?: 0.0
    val status = overall?.status ?: SessionTimelineTask.STATUS_PENDING
    val shape = RoundedCornerShape(16.dp)
    val elapsedLabel = formatTimelineDuration(elapsed)
    val remainingLabel = remainingEstimate?.let { formatTimelineDuration(it) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.85f), shape)
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.timeline_progress),
                color = colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.width(8.dp))
            TimelineStatusPill(status)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${TimelineProgress.formatProgress(progress)}%",
                color = colorScheme.onSurface,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        TimelineProgressBar(
            parts = overall?.parts,
            fallbackProgress = progress,
            status = status,
            modifier = Modifier.fillMaxWidth().height(8.dp),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.timeline_task_count, leaves.done, leaves.total),
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = stringResource(R.string.timeline_elapsed, elapsedLabel),
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
        if (remainingLabel != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.timeline_remaining_estimate, remainingLabel),
                color = colorScheme.onSurfaceVariant.copy(alpha = 0.86f),
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun TimelineTaskItem(
    row: TimelineTaskRow,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val task = row.task
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val openLabel = stringResource(R.string.timeline_task_open)
    val toggleLabel = stringResource(
        if (expanded) R.string.timeline_task_collapse else R.string.timeline_task_expand,
    )
    val priority = row.priority?.takeIf { it.isNotBlank() }
    val note = remember(task.note) { task.note.replace(TimelineWhitespace, " ").trim() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (row.depth * 14).dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) colorScheme.primary.copy(alpha = 0.06f) else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = openLabel,
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(start = 4.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (row.hasChildren) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable(onClickLabel = toggleLabel, role = Role.Button, onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Regular.ChevronForward,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(15.dp)
                        .rotate(if (expanded) 90f else 0f),
                )
            }
        } else {
            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                TimelineLeafStatusIcon(
                    status = task.status,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = task.title.ifBlank { stringResource(R.string.timeline_task_untitled) },
                color = if (task.isDone) colorScheme.onSurfaceVariant else colorScheme.onSurface,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TimelineStatusPill(row.measure.status)
                if (priority != null) {
                    Spacer(modifier = Modifier.width(4.dp))
                    TimelinePriorityBadge(priority)
                }
                if (note.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = note,
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            TimelineProgressBar(
                parts = row.measure.parts,
                fallbackProgress = row.measure.progress,
                status = row.measure.status,
                borderColor = null,
                modifier = Modifier.width(44.dp).height(4.dp),
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "${TimelineProgress.formatProgress(row.measure.progress)}%",
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun TimelineReportsTab(
    timeline: SessionTimelineView,
    now: Long,
    onOpenReport: (String) -> Unit,
) {
    TimelineReportScheduleView(
        timeline = timeline,
        now = now,
        onOpenReport = onOpenReport,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun TimelineCloseButton(onDismiss: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.timeline_panel_close)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onDismiss)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val iconColor = colorScheme.onSurfaceVariant
        Canvas(modifier = Modifier.size(12.dp)) {
            val stroke = 1.8.dp.toPx()
            drawLine(
                color = iconColor,
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = iconColor,
                start = Offset(size.width, 0f),
                end = Offset(0f, size.height),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
