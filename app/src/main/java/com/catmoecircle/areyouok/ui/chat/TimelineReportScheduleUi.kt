package com.catmoecircle.areyouok.ui.chat

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineReport
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

private val ReportClockFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val ReportDateFormatter = DateTimeFormatter.ofPattern("MM-dd", Locale.getDefault())
private val ReportNowFormatter = DateTimeFormatter.ofPattern("MM月dd日 HH:mm", Locale.getDefault())

/**
 * 报告页：竖向时间尺（对齐桌面端 `Schedule`）。
 *
 * 顶部是层级列头（默认聚焦第一层，点击其它列切换；再点当前列等宽显示）；
 * 下方是可滚动时间轴：越往下越早，报告按结束时间落在各自层级列里，
 * 最新报告自动出现在视口附近；点报告块打开详情，「回到现在」回到实时锚点。
 */
@Composable
internal fun TimelineReportScheduleView(
    timeline: SessionTimelineView,
    now: Long,
    onOpenReport: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reports = timeline.reports
    val nowMinute = remember(now) { TimelineReportSchedule.minuteAt(now) }
    var focusedLevel by remember { mutableStateOf<Int?>(null) }
    var equalColumns by remember { mutableStateOf(false) }
    var anchorOverride by remember { mutableStateOf<Long?>(null) }
    val error = timeline.error?.takeIf { it.isNotBlank() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp),
    ) {
        if (error != null) {
            Spacer(modifier = Modifier.height(8.dp))
            TimelineErrorBanner(text = stringResource(R.string.timeline_report_failed, error))
        }

        if (reports.isEmpty()) {
            ReportEmptyArea(
                latest = null,
                onJumpLatest = {},
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            return@Column
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.timeline_report_scroll_hint),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp,
            lineHeight = 15.sp,
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 6.dp),
        ) {
            val contentWidthDp = if (maxWidth.value.isFinite()) maxWidth.value else 296f
            val headerHeightDp = 40f
            val viewportHeightDp = if (maxHeight.value.isFinite()) {
                (maxHeight.value - headerHeightDp - 4f).coerceAtLeast(80f)
            } else {
                420f
            }

            // 第一遍先取锚点与可用报告，确定默认聚焦层级；第二遍按聚焦层级拟合密度。
            val baseLayout = remember(reports, nowMinute, anchorOverride, viewportHeightDp) {
                TimelineReportSchedule.layout(
                    reports = reports,
                    now = nowMinute,
                    viewportHeightDp = viewportHeightDp,
                    focusedLevel = null,
                    anchorOverride = anchorOverride,
                )
            }
            val firstLevel = baseLayout.availableReports.minOfOrNull { it.level } ?: 0
            val effectiveFocused = if (equalColumns) null else (focusedLevel ?: firstLevel)
            val layout = remember(reports, nowMinute, anchorOverride, viewportHeightDp, effectiveFocused) {
                TimelineReportSchedule.layout(
                    reports = reports,
                    now = nowMinute,
                    viewportHeightDp = viewportHeightDp,
                    focusedLevel = effectiveFocused,
                    anchorOverride = anchorOverride,
                )
            }

            Column(modifier = Modifier.fillMaxSize()) {
                if (layout.availableReports.isEmpty()) {
                    ReportEmptyArea(
                        latest = reports.maxByOrNull { it.end },
                        onJumpLatest = { latest ->
                            anchorOverride = maxOf(latest.end, latest.start + 1L)
                            equalColumns = false
                            focusedLevel = latest.level
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                } else {
                    TimelineReportColumnHeader(
                        layout = layout,
                        effectiveFocused = effectiveFocused,
                        contentWidthDp = contentWidthDp,
                        onColumnClick = { index ->
                            if (!equalColumns && effectiveFocused == index) {
                                equalColumns = true
                            } else {
                                equalColumns = false
                                focusedLevel = index
                            }
                        },
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    TimelineReportViewport(
                        layout = layout,
                        effectiveFocused = effectiveFocused,
                        contentWidthDp = contentWidthDp,
                        anchorOverride = anchorOverride,
                        onOpenReport = onOpenReport,
                        onResetAnchor = { anchorOverride = null },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ReportEmptyArea(
    latest: SessionTimelineReport?,
    onJumpLatest: (SessionTimelineReport) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.timeline_empty_reports),
                color = colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(R.string.timeline_empty_reports_hint),
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            if (latest != null) {
                Text(
                    text = stringResource(R.string.timeline_report_jump_latest),
                    color = colorScheme.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .border(1.dp, colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                        .clickable(role = Role.Button) { onJumpLatest(latest) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun TimelineReportColumnHeader(
    layout: TimelineReportLayout,
    effectiveFocused: Int?,
    contentWidthDp: Float,
    onColumnClick: (Int) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val widths = remember(layout.spans, contentWidthDp, effectiveFocused) {
        TimelineReportSchedule.columnWidths(
            totalWidthDp = contentWidthDp,
            axisWidthDp = TimelineReportSchedule.AXIS_WIDTH_DP,
            spansCount = layout.spans.size,
            focusedLevel = effectiveFocused,
        )
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(40.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(TimelineReportSchedule.AXIS_WIDTH_DP.dp)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.timeline_report_time_axis),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                )
            }
            layout.spans.forEachIndexed { index, span ->
                val width = widths.getOrElse(index) { 0f }
                val selected = effectiveFocused == index
                val levelColor = timelineLevelColor(index)
                val periodLabel = TimelineReportSchedule.formatPeriod(span.periodMs)
                val clickLabel = if (selected) {
                    stringResource(R.string.timeline_report_equal_columns)
                } else {
                    stringResource(R.string.timeline_report_focus_column, periodLabel)
                }
                Column(
                    modifier = Modifier
                        .width(width.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                        .clickable(
                            onClickLabel = clickLabel,
                            role = Role.Button,
                        ) { onColumnClick(index) }
                        .background(if (selected) levelColor.copy(alpha = 0.07f) else Color.Transparent)
                        .padding(top = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        TimelineLevelDot(level = index, modifier = Modifier.size(6.dp))
                        if (width >= 28f) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = periodLabel,
                                color = if (selected) colorScheme.onSurface else colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Clip,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(if (selected) levelColor else Color.Transparent),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colorScheme.outlineVariant.copy(alpha = 0.65f)),
        )
    }
}

@Composable
private fun TimelineReportViewport(
    layout: TimelineReportLayout,
    effectiveFocused: Int?,
    contentWidthDp: Float,
    anchorOverride: Long?,
    onOpenReport: (String) -> Unit,
    onResetAnchor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val widths = remember(layout.spans, contentWidthDp, effectiveFocused) {
        TimelineReportSchedule.columnWidths(
            totalWidthDp = contentWidthDp,
            axisWidthDp = TimelineReportSchedule.AXIS_WIDTH_DP,
            spansCount = layout.spans.size,
            focusedLevel = effectiveFocused,
        )
    }
    val starts = remember(widths) {
        TimelineReportSchedule.columnStarts(TimelineReportSchedule.AXIS_WIDTH_DP, widths)
    }
    val ticks = remember(layout) { TimelineReportSchedule.ticks(layout) }
    val tickLabels = remember(layout, ticks) {
        ticks.map { tick -> formatReportTick(tick, layout.tickStepMs) }
    }
    val focusKey = remember(effectiveFocused, layout.spans.size) { Any() }

    // 首次进入 / 切换聚焦列：把视口滚到最近一份报告附近。
    LaunchedEffect(focusKey) {
        val targetPx = with(density) { layout.initialOffsetDp.dp.roundToPx() }
        scrollState.scrollTo(targetPx)
    }
    // 锚点变化：跳到历史最后一份报告时对齐到最近报告；回到实时锚点时回到顶部（现在）。
    // 首次组合由上面的 focusKey 负责，这里跳过以免两个初始滚动互相覆盖。
    var anchorSeen by remember { mutableStateOf(false) }
    LaunchedEffect(anchorOverride) {
        if (!anchorSeen) {
            anchorSeen = true
            return@LaunchedEffect
        }
        if (anchorOverride != null) {
            val targetPx = with(density) { layout.initialOffsetDp.dp.roundToPx() }
            scrollState.scrollTo(targetPx)
        } else {
            scrollState.animateScrollTo(0)
        }
    }

    val tickColor = colorScheme.onSurfaceVariant
    val nowColor = colorScheme.primary
    val focusedColor = effectiveFocused?.let { timelineLevelColor(it) }
    val tickPaint = remember(density, tickColor) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tickColor.toArgb()
            textSize = with(density) { 9.sp.toPx() }
        }
    }
    val nowPaint = remember(density, nowColor) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = nowColor.toArgb()
            textSize = with(density) { 9.sp.toPx() }
        }
    }
    val nowLabel = stringResource(
        if (anchorOverride != null) R.string.timeline_report_history_label else R.string.timeline_report_now_label,
        ReportNowFormatter.format(Instant.ofEpochMilli(layout.anchorMs).atZone(ZoneId.systemDefault())),
    )

    Box(
        modifier = modifier.clipToBounds(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(layout.heightDp.dp),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val scaleX = if (contentWidthDp > 0f) size.width / contentWidthDp else 1f
                    val scaleY = if (layout.heightDp > 0f) size.height / layout.heightDp else 1f

                    // 聚焦列淡色底
                    if (effectiveFocused != null && focusedColor != null) {
                        val index = effectiveFocused
                        val x = starts.getOrNull(index)
                        val width = widths.getOrNull(index)
                        if (x != null && width != null) {
                            drawRect(
                                color = focusedColor.copy(alpha = 0.035f),
                                topLeft = Offset(x * scaleX, 0f),
                                size = Size(width * scaleX, size.height),
                            )
                        }
                    }

                    // 时间轴与各层级列分隔线
                    val dividerColor = colorScheme.outlineVariant.copy(alpha = 0.65f)
                    val dividerStroke = 0.5.dp.toPx()
                    drawLine(
                        color = dividerColor,
                        start = Offset(TimelineReportSchedule.AXIS_WIDTH_DP * scaleX, 0f),
                        end = Offset(TimelineReportSchedule.AXIS_WIDTH_DP * scaleX, size.height),
                        strokeWidth = dividerStroke,
                    )
                    starts.drop(1).forEach { start ->
                        drawLine(
                            color = dividerColor,
                            start = Offset(start * scaleX, 0f),
                            end = Offset(start * scaleX, size.height),
                            strokeWidth = dividerStroke,
                        )
                    }

                    // 刻度线与时间标签
                    val gridColor = tickColor.copy(alpha = 0.24f)
                    val gridStroke = 0.5.dp.toPx()
                    ticks.forEachIndexed { index, tick ->
                        val yDp = layout.positionDp(tick)
                        val y = yDp * scaleY
                        drawLine(
                            color = gridColor,
                            start = Offset(TimelineReportSchedule.AXIS_WIDTH_DP * scaleX, y),
                            end = Offset(size.width, y),
                            strokeWidth = gridStroke,
                        )
                        if (yDp >= 12f) {
                            drawContext.canvas.nativeCanvas.drawText(
                                tickLabels.getOrElse(index) { "" },
                                3.dp.toPx(),
                                y - 2.dp.toPx(),
                                tickPaint,
                            )
                        }
                    }

                    // 顶部锚点线：现在 / 历史锚点
                    drawLine(
                        color = nowColor,
                        start = Offset(0f, 0.5.dp.toPx()),
                        end = Offset(size.width, 0.5.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        nowLabel,
                        4.dp.toPx(),
                        13.dp.toPx(),
                        nowPaint,
                    )
                }

                // 报告块：按结束时间定位，点按打开报告详情
                layout.availableReports.forEach { report ->
                    val column = report.level
                    val width = widths.getOrNull(column) ?: return@forEach
                    val x = starts.getOrNull(column) ?: return@forEach
                    if (width <= 0f) return@forEach
                    val topDp = layout.positionDp(report.end)
                    val bottomDp = layout.positionDp(report.start)
                    val blockHeight = (bottomDp - topDp).coerceAtLeast(18f)
                    TimelineReportBlock(
                        report = report,
                        widthDp = (width - 4f).coerceAtLeast(0f),
                        heightDp = blockHeight,
                        onClick = { onOpenReport(report.id) },
                        modifier = Modifier.offset(
                            x = (x + 2f).dp,
                            y = topDp.dp,
                        ),
                    )
                }
            }
        }

        TimelineReturnNowButton(
            scrollState = scrollState,
            forceShow = anchorOverride != null,
            onResetAnchor = onResetAnchor,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp),
        )
    }
}

/**
 * 滚动后才显示的「回到现在」胶囊。
 *
 * 把 `scrollState.value` 的读取隔离在这个小 composable 里，滚动时只有它重组，
 * 不会带着整条巨大时间尺和所有报告块逐帧重组。
 */
@Composable
private fun TimelineReturnNowButton(
    scrollState: androidx.compose.foundation.ScrollState,
    forceShow: Boolean,
    onResetAnchor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrolled by remember { derivedStateOf { scrollState.value > 8 } }
    if (!scrolled && !forceShow) return
    val colorScheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    Row(
        modifier = modifier
            .shadow(4.dp, RoundedCornerShape(20.dp), clip = false)
            .clip(RoundedCornerShape(20.dp))
            .background(colorScheme.surface)
            .border(1.dp, colorScheme.outlineVariant, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button) {
                onResetAnchor()
                scope.launch { scrollState.animateScrollTo(0) }
            }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "↑",
            color = colorScheme.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.timeline_report_return_now),
            color = colorScheme.primary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun TimelineReportBlock(
    report: SessionTimelineReport,
    widthDp: Float,
    heightDp: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val levelColor = timelineLevelColor(report.level)
    val shape = RoundedCornerShape(6.dp)
    val compact = widthDp < 64f
    val background = if (report.isNoActivity) {
        colorScheme.surfaceVariant.copy(alpha = 0.55f)
    } else {
        levelColor.copy(alpha = 0.09f).compositeOver(colorScheme.surface)
    }
    val barColor = if (report.isNoActivity) colorScheme.outline else levelColor
    val excerpt = report.summary.progress.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.timeline_report_empty_excerpt)
    val openLabel = stringResource(R.string.timeline_report_open)

    Box(
        modifier = modifier
            .width(widthDp.dp)
            .height(heightDp.dp)
            .clip(shape)
            .background(background)
            .border(
                width = 0.75.dp,
                color = levelColor.copy(alpha = if (report.isNoActivity) 0.18f else 0.38f),
                shape = shape,
            )
            .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onClick),
    ) {
        if (compact) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(3.dp)
                    .background(barColor),
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 5.dp, vertical = 4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(barColor),
                )
                Spacer(modifier = Modifier.width(5.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (heightDp >= 24f) {
                        Text(
                            text = "${formatTimelineClock(report.end)} · " +
                                TimelineReportSchedule.formatCompactDuration(report.end - report.start),
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 9.sp,
                            lineHeight = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (heightDp >= 34f) {
                        Spacer(modifier = Modifier.height(2.dp))
                        val maxLines = when {
                            heightDp >= 76f -> 4
                            heightDp >= 56f -> 3
                            heightDp >= 42f -> 2
                            else -> 1
                        }
                        Text(
                            text = excerpt,
                            color = if (report.isNoActivity) colorScheme.onSurfaceVariant else colorScheme.onSurface,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            maxLines = maxLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

private fun formatReportTick(timeMs: Long, stepMs: Long): String {
    val dateTime = Instant.ofEpochMilli(timeMs).atZone(ZoneId.systemDefault())
    val useDate = stepMs >= 12L * TimelineReportSchedule.HOUR_MS ||
        (dateTime.hour == 0 && dateTime.minute == 0)
    return if (useDate) ReportDateFormatter.format(dateTime) else ReportClockFormatter.format(dateTime)
}
