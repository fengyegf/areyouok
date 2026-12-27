package com.catmoecircle.areyouok.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineAnnotation
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReport
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTask
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTaskRevision
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTree
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineView
import com.catmoecircle.areyouok.ui.gateway.markdown.MarkdownText
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward

/** 时间线看板里的详情页目标；列表栈由 [TimelinePanel] 持有。 */
internal sealed interface TimelineDetailTarget {
    data class Task(val treeId: String, val taskId: String) : TimelineDetailTarget
    data class Report(val reportId: String) : TimelineDetailTarget
}

/**
 * 时间线详情分发：任务详情 / 报告详情；数据在查看期间被删除时显示不可用占位。
 */
@Composable
internal fun TimelineDetailContent(
    timeline: SessionTimelineView,
    target: TimelineDetailTarget,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
) {
    when (target) {
        is TimelineDetailTarget.Task -> {
            val tree = timeline.trees.firstOrNull { it.id == target.treeId }
            val task = tree?.tasks?.firstOrNull { it.id == target.taskId }
            if (tree == null || task == null) {
                TimelineUnavailableDetail(onBack)
            } else {
                TimelineTaskDetail(
                    view = timeline,
                    tree = tree,
                    task = task,
                    onBack = onBack,
                )
            }
        }

        is TimelineDetailTarget.Report -> {
            val report = timeline.reports.firstOrNull { it.id == target.reportId }
            if (report == null) {
                TimelineUnavailableDetail(onBack)
            } else {
                TimelineReportDetail(
                    view = timeline,
                    report = report,
                    onBack = onBack,
                    onOpenReport = onOpenReport,
                )
            }
        }
    }
}

@Composable
private fun TimelineUnavailableDetail(onBack: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        TimelineBackRow(onBack)
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.timeline_details_unavailable),
            color = colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
        )
    }
}

@Composable
private fun TimelineTaskDetail(
    view: SessionTimelineView,
    tree: SessionTimelineTree,
    task: SessionTimelineTask,
    onBack: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val measures = remember(tree.tasks) { TimelineProgress.measureAll(tree.tasks, withParts = true) }
    val priorities = remember(tree.tasks) { TimelineProgress.effectivePriorities(tree.tasks) }
    val measure = measures[task.id]
    val progress = measure?.progress ?: 0.0
    val status = measure?.status ?: task.status
    val isGroup = remember(tree.tasks, task.id) {
        tree.tasks.any { it.parent == task.id && !it.isRetired }
    }
    val priority = priorities[task.id]?.takeIf { it.isNotBlank() }
    val annotations = remember(view.annotations, tree.id, task.id) {
        TimelineProgress.annotationsForTask(view, tree.id, task.id)
    }
    var historyExpanded by remember(task.id) { mutableStateOf(false) }
    val scrollState = remember(task.id) { ScrollState(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
    ) {
        TimelineBackRow(onBack)
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = task.title,
                color = colorScheme.onSurface,
                fontSize = 19.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            TimelineStatusPill(status, modifier = Modifier.padding(top = 3.dp))
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tree.title,
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (priority != null) {
                Spacer(modifier = Modifier.width(8.dp))
                TimelinePriorityBadge(priority)
            }
        }

        if (task.description.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            MarkdownText(
                markdown = task.description,
                color = colorScheme.onSurface,
                fontSize = 14.sp,
                lineHeight = 21.sp,
            )
        }

        if (task.note.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(12.dp),
            ) {
                TimelineSectionTitle(text = stringResource(R.string.timeline_task_latest_note))
                Spacer(modifier = Modifier.height(4.dp))
                MarkdownText(
                    markdown = task.note,
                    color = colorScheme.onSurface,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TimelineMetricCell(
                label = stringResource(R.string.timeline_progress),
                value = "${TimelineProgress.formatProgress(progress)}%",
                modifier = Modifier.weight(1f),
            )
            TimelineMetricCell(
                label = stringResource(R.string.timeline_task_weight),
                value = TimelineProgress.formatWeight(task.timeShare),
                modifier = Modifier.weight(1f),
            )
            if (!isGroup) {
                TimelineMetricCell(
                    label = stringResource(R.string.timeline_task_completed_units),
                    value = "${TimelineProgress.formatCount(task.doneCompleted)} / " +
                        TimelineProgress.formatCount(task.doneTotal),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (task.details.isNotBlank()) {
            Spacer(modifier = Modifier.height(16.dp))
            TimelineSectionTitle(text = stringResource(R.string.timeline_task_details))
            Spacer(modifier = Modifier.height(6.dp))
            MarkdownText(
                markdown = task.details,
                color = colorScheme.onSurface,
                fontSize = 14.sp,
                lineHeight = 21.sp,
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button) { historyExpanded = !historyExpanded }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineSectionTitle(
                text = "${stringResource(R.string.timeline_task_history)} · ${task.history.size}",
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(if (historyExpanded) 90f else 0f),
            )
        }
        if (historyExpanded) {
            if (task.history.isEmpty()) {
                Text(
                    text = stringResource(R.string.timeline_task_history_empty),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            } else {
                task.history.asReversed().forEach { revision ->
                    TimelineRevisionCard(
                        revision = revision,
                        currentTitle = task.title,
                    )
                }
            }
        }

        if (annotations.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            TimelineAnnotationsSection(annotations = annotations)
        }
    }
}

@Composable
private fun TimelineRevisionCard(
    revision: SessionTimelineTaskRevision,
    currentTitle: String,
) {
    val colorScheme = MaterialTheme.colorScheme
    val currentPercent = TimelineProgress.formatProgress(revision.progress)
    val previousPercent = revision.previousProgress?.let { TimelineProgress.formatProgress(it) }
    val progressText = if (previousPercent == null || previousPercent == currentPercent) {
        "$currentPercent%"
    } else {
        "$previousPercent% → $currentPercent%"
    }
    val priority = revision.priority?.takeIf { it.isNotBlank() }
    val preview = listOf(
        revision.note.takeIf { it.isNotBlank() },
        revision.details.takeIf { it.isNotBlank() },
        revision.description.takeIf { it.isNotBlank() },
    ).filterNotNull().joinToString("\n")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = formatTimelineClock(revision.at),
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.width(6.dp))
            TimelineStatusPill(revision.status)
            if (priority != null) {
                Spacer(modifier = Modifier.width(4.dp))
                TimelinePriorityBadge(priority)
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = progressText,
                color = colorScheme.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
        if (revision.title.isNotBlank() && revision.title != currentTitle) {
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = revision.title,
                color = colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.timeline_task_history_weight,
                    TimelineProgress.formatWeight(revision.weight),
                ),
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            if (revision.done.size >= 2) {
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "${TimelineProgress.formatCount(revision.done[0])} / " +
                        TimelineProgress.formatCount(revision.done[1]),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
        }
        if (preview.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = preview,
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TimelineReportDetail(
    view: SessionTimelineView,
    report: SessionTimelineReport,
    onBack: () -> Unit,
    onOpenReport: (String) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val duration = formatTimelineDuration((report.end - report.start).coerceAtLeast(0L))
    val workDuration = report.workMs?.takeIf { it > 0.0 }?.toLong()?.let { formatTimelineDuration(it) }
    val savedPeriod = remember(report) { TimelineReportSchedule.savedPeriod(report) }
    val children = remember(view.reports, report.children) {
        report.children.mapNotNull { id -> view.reports.firstOrNull { it.id == id } }
    }
    val annotations = remember(view.annotations, report.id) {
        TimelineProgress.annotationsForReport(view, report.id)
    }
    val scrollState = remember(report.id) { ScrollState(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
    ) {
        TimelineBackRow(onBack)
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineLevelDot(level = report.level, modifier = Modifier.size(8.dp))
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = "${stringResource(R.string.timeline_tab_reports)} · " +
                    stringResource(R.string.timeline_report_level, report.level + 1),
                color = colorScheme.onSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = duration,
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(
                R.string.timeline_report_time_range,
                formatTimelineDateTime(report.start),
                formatTimelineDateTime(report.end),
            ),
            color = colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.timeline_report_tool_count, report.toolCount),
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            if (workDuration != null) {
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.timeline_report_work, workDuration),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
            }
            if (report.isNoActivity) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.timeline_report_no_activity),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colorScheme.surfaceVariant)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        if (savedPeriod != null) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = stringResource(
                    R.string.timeline_report_saved_period,
                    TimelineReportSchedule.formatPeriod(savedPeriod),
                ),
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
        }

        TimelineReportSummarySection(
            label = stringResource(R.string.timeline_report_progress),
            lines = report.summary.progress,
        )
        TimelineReportSummarySection(
            label = stringResource(R.string.timeline_report_uncertainties),
            lines = report.summary.uncertainties,
        )
        TimelineReportSummarySection(
            label = stringResource(R.string.timeline_report_user_actions),
            lines = report.summary.userActions,
        )

        if (children.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            TimelineSectionTitle(
                text = stringResource(R.string.timeline_report_children, children.size),
            )
            Spacer(modifier = Modifier.height(6.dp))
            children.forEach { child ->
                TimelineReportChildCard(
                    report = child,
                    onClick = { onOpenReport(child.id) },
                )
            }
        }

        if (annotations.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            TimelineAnnotationsSection(annotations = annotations)
        }
    }
}

@Composable
private fun TimelineReportSummarySection(
    label: String,
    lines: List<String>,
) {
    if (lines.isEmpty()) return
    val colorScheme = MaterialTheme.colorScheme
    Spacer(modifier = Modifier.height(14.dp))
    TimelineSectionTitle(text = label)
    Spacer(modifier = Modifier.height(6.dp))
    lines.forEach { line ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                text = "•",
                color = colorScheme.primary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                modifier = Modifier.width(14.dp),
            )
            Text(
                text = line,
                color = colorScheme.onSurface,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun TimelineReportChildCard(
    report: SessionTimelineReport,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val duration = formatTimelineDuration((report.end - report.start).coerceAtLeast(0L))
    val excerpt = report.summary.progress.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.timeline_report_empty_excerpt)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(shape)
            .background(colorScheme.surfaceVariant.copy(alpha = 0.38f))
            .border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.75f), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimelineLevelDot(level = report.level, modifier = Modifier.size(6.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.timeline_report_level, report.level + 1),
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = duration,
                color = colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "›",
                color = colorScheme.onSurfaceVariant,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = excerpt,
            color = colorScheme.onSurface,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TimelineAnnotationsSection(annotations: List<SessionTimelineAnnotation>) {
    Column(modifier = Modifier.fillMaxWidth()) {
        TimelineSectionTitle(
            text = "${stringResource(R.string.timeline_annotations)} · ${annotations.size}",
        )
        Spacer(modifier = Modifier.height(6.dp))
        annotations.forEach { annotation ->
            TimelineAnnotationCard(annotation)
        }
    }
}

@Composable
private fun TimelineAnnotationCard(annotation: SessionTimelineAnnotation) {
    val colorScheme = MaterialTheme.colorScheme
    val isControl = annotation.control != null
    val role = stringResource(
        if (isControl) R.string.timeline_annotation_request else R.string.timeline_annotation_you,
    )
    val statusRes = annotationStatusRes(annotation)
    val statusColor = when (statusRes) {
        R.string.timeline_annotation_pending,
        R.string.timeline_annotation_waiting -> colorScheme.primary
        R.string.timeline_annotation_replied,
        R.string.timeline_annotation_outcome_applied,
        R.string.timeline_annotation_outcome_completed -> TimelineDoneGreen
        R.string.timeline_annotation_outcome_superseded -> colorScheme.onSurfaceVariant
        else -> TimelineWarningAmber
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = role,
                color = colorScheme.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(statusRes),
                color = statusColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = formatTimelineClock(annotation.createdAt),
                color = colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
            )
        }
        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = annotation.text,
            color = colorScheme.onSurface,
            fontSize = 13.sp,
            lineHeight = 19.sp,
        )
        annotation.reply?.let { reply ->
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(TimelineDoneGreen.copy(alpha = 0.07f))
                    .padding(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.timeline_annotation_agent),
                        color = colorScheme.onSurface,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = formatTimelineClock(reply.createdAt),
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = reply.text,
                    color = colorScheme.onSurface,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        }
    }
}

private fun annotationStatusRes(annotation: SessionTimelineAnnotation): Int {
    val control = annotation.control
    if (control != null) {
        return when (control.outcome?.status) {
            "applied" -> R.string.timeline_annotation_outcome_applied
            "completed" -> R.string.timeline_annotation_outcome_completed
            "unavailable" -> R.string.timeline_annotation_outcome_unavailable
            "answered" -> R.string.timeline_annotation_outcome_answered
            "superseded" -> R.string.timeline_annotation_outcome_superseded
            else -> if (control.delivery == "unknown") {
                R.string.timeline_annotation_unknown
            } else {
                R.string.timeline_annotation_waiting
            }
        }
    }
    return if (annotation.reply != null) {
        R.string.timeline_annotation_replied
    } else {
        R.string.timeline_annotation_pending
    }
}

@Composable
private fun TimelineMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colorScheme.surfaceVariant.copy(alpha = 0.40f))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            color = colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            color = colorScheme.onSurface,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TimelineSectionTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
