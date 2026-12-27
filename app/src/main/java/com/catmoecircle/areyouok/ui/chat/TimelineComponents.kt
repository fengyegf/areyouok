package com.catmoecircle.areyouok.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTask
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 与 TodoCard 的完成绿点保持同一色值。 */
internal val TimelineDoneGreen = Color(0xFF22C55E)

/** 阻塞 / 高优先级警示色（与现有 Miuix 中性主题搭配）。 */
internal val TimelineWarningAmber = Color(0xFFF59E0B)

/** 报告层级 2（4h 列）的强调色，与桌面端截图里的紫色层级一致。 */
private val TimelineViolet = Color(0xFF8B5CF6)

internal fun timelineStatusLabelRes(status: String): Int = when (status) {
    SessionTimelineTask.STATUS_DONE -> R.string.timeline_status_done
    SessionTimelineTask.STATUS_ACTIVE -> R.string.timeline_status_active
    SessionTimelineTask.STATUS_BLOCKED -> R.string.timeline_status_blocked
    SessionTimelineTask.STATUS_PAUSED -> R.string.timeline_status_paused
    SessionTimelineTask.STATUS_PENDING -> R.string.timeline_status_pending
    SessionTimelineTask.STATUS_RETIRED -> R.string.timeline_status_retired
    else -> R.string.timeline_status_unknown
}

@Composable
internal fun timelineStatusLabel(status: String): String = stringResource(timelineStatusLabelRes(status))

@Composable
internal fun timelineStatusColor(status: String): Color {
    val colorScheme = MaterialTheme.colorScheme
    return when (status) {
        SessionTimelineTask.STATUS_DONE -> TimelineDoneGreen
        SessionTimelineTask.STATUS_ACTIVE -> colorScheme.primary
        SessionTimelineTask.STATUS_BLOCKED -> TimelineWarningAmber
        else -> colorScheme.onSurfaceVariant
    }
}

@Composable
internal fun timelineLevelColor(level: Int): Color {
    val colorScheme = MaterialTheme.colorScheme
    return when (level) {
        0 -> colorScheme.primary
        1 -> TimelineDoneGreen
        2 -> TimelineViolet
        3 -> TimelineWarningAmber
        else -> colorScheme.error
    }
}

/** 小号状态标签：淡色底 + 状态色文字，对齐桌面端 Tag 的语义色。 */
@Composable
internal fun TimelineStatusPill(
    status: String,
    modifier: Modifier = Modifier,
) {
    val color = timelineStatusColor(status)
    Text(
        text = timelineStatusLabel(status),
        color = color,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 有效优先级徽标：P0 红 / P1 琥珀 / P2 蓝 / P3 灰。 */
@Composable
internal fun TimelinePriorityBadge(
    priority: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val color = when (priority) {
        "P0" -> colorScheme.error
        "P1" -> TimelineWarningAmber
        "P2" -> colorScheme.primary
        else -> colorScheme.onSurfaceVariant
    }
    Text(
        text = priority,
        color = color,
        fontSize = 10.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * 分段进度条：已完成 / 进行中 / 待开始 / 已阻塞。
 *
 * 颜色遵循现有安卓主题：完成用 TodoCard 的绿色，进行中用主题蓝，
 * 待开始用轨道上的 surface 留白，阻塞用中性斜纹（与桌面端一致）。
 * 百分比宽度用未四舍五入的 fraction，避免各段之和与显示值不一致。
 */
@Composable
internal fun TimelineProgressBar(
    parts: TimelineProgressParts?,
    fallbackProgress: Double,
    status: String,
    modifier: Modifier = Modifier,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    pendingColor: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color? = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
) {
    val colorScheme = MaterialTheme.colorScheme
    val activeColor = colorScheme.primary
    val blockedBase = colorScheme.onSurfaceVariant.copy(alpha = 0.10f)
    val blockedStripe = colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val fallbackColor = timelineStatusColor(status)

    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas
        val radius = CornerRadius(height / 2f, height / 2f)
        val clip = Path().apply {
            addRoundRect(RoundRect(Rect(0f, 0f, width, height), radius, radius))
        }
        clipPath(clip) {
            drawRect(trackColor)
            if (parts == null) {
                val progress = fallbackProgress.coerceIn(0.0, 1.0).toFloat()
                if (progress > 0f) {
                    drawRect(
                        color = fallbackColor,
                        topLeft = Offset.Zero,
                        size = Size(width * progress, height),
                    )
                }
            } else {
                var x = 0f
                for (segment in TimelineSegment.values()) {
                    val fraction = parts[segment].fraction.coerceAtLeast(0.0).toFloat()
                    val segmentWidth = width * fraction
                    if (segmentWidth <= 0f) continue
                    when (segment) {
                        TimelineSegment.DONE -> drawRect(
                            color = TimelineDoneGreen,
                            topLeft = Offset(x, 0f),
                            size = Size(segmentWidth, height),
                        )
                        TimelineSegment.ACTIVE -> drawRect(
                            color = activeColor,
                            topLeft = Offset(x, 0f),
                            size = Size(segmentWidth, height),
                        )
                        TimelineSegment.PENDING -> drawRect(
                            color = pendingColor,
                            topLeft = Offset(x, 0f),
                            size = Size(segmentWidth, height),
                        )
                        TimelineSegment.BLOCKED -> {
                            drawRect(
                                color = blockedBase,
                                topLeft = Offset(x, 0f),
                                size = Size(segmentWidth, height),
                            )
                            clipRect(left = x, top = 0f, right = x + segmentWidth, bottom = height) {
                                val step = 6.dp.toPx()
                                val stroke = 1.8.dp.toPx()
                                var startX = x - height
                                while (startX < x + segmentWidth + height) {
                                    drawLine(
                                        color = blockedStripe,
                                        start = Offset(startX, height),
                                        end = Offset(startX + height, 0f),
                                        strokeWidth = stroke,
                                    )
                                    startX += step
                                }
                            }
                        }
                    }
                    x += segmentWidth
                }
            }
        }
        if (borderColor != null) {
            drawRoundRect(
                color = borderColor,
                style = Stroke(width = 0.75.dp.toPx()),
                cornerRadius = radius,
            )
        }
    }
}

/** 叶子任务状态：完成绿勾、进行中蓝点、阻塞琥珀点、暂停/待开始中性点。 */
@Composable
internal fun TimelineLeafStatusIcon(
    status: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val color = timelineStatusColor(status)
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f
        when (status) {
            SessionTimelineTask.STATUS_DONE -> {
                drawCircle(color = TimelineDoneGreen, radius = radius)
                val check = Path().apply {
                    moveTo(center.x - radius * 0.42f, center.y)
                    lineTo(center.x - radius * 0.10f, center.y + radius * 0.32f)
                    lineTo(center.x + radius * 0.46f, center.y - radius * 0.34f)
                }
                drawPath(
                    path = check,
                    color = Color.White,
                    style = Stroke(
                        width = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
            SessionTimelineTask.STATUS_ACTIVE -> {
                drawCircle(color = color.copy(alpha = 0.20f), radius = radius)
                drawCircle(color = color, radius = radius * 0.52f)
            }
            SessionTimelineTask.STATUS_BLOCKED,
            SessionTimelineTask.STATUS_PAUSED -> {
                drawCircle(color = color.copy(alpha = 0.22f), radius = radius)
                drawCircle(color = color, radius = radius * 0.46f)
            }
            else -> {
                drawCircle(
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    radius = radius * 0.46f,
                    style = Stroke(width = 1.2.dp.toPx()),
                )
            }
        }
    }
}

/** 报告层级圆点。 */
@Composable
internal fun TimelineLevelDot(
    level: Int,
    modifier: Modifier = Modifier,
) {
    val color = timelineLevelColor(level)
    Canvas(modifier = modifier) {
        drawCircle(color = color)
    }
}

/** 看板里的短日期时间：月-日 时:分（本地时区）。 */
internal fun formatTimelineDateTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

/** 讨论 / 更改记录里的短时间：时:分。 */
internal fun formatTimelineClock(millis: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

/** 时长文案：不足 1 分钟 / N 分钟 / X 小时 Y 分钟 / X 天 Y 小时。 */
@Composable
internal fun formatTimelineDuration(ms: Long): String {
    val totalMinutes = (ms.coerceAtLeast(0L) / 60_000L)
    return when {
        totalMinutes < 1L -> stringResource(R.string.timeline_duration_lt_minute)
        totalMinutes < 60L -> stringResource(R.string.timeline_duration_minutes, totalMinutes.toInt())
        totalMinutes < 24L * 60L -> stringResource(
            R.string.timeline_duration_hours_minutes,
            (totalMinutes / 60L).toInt(),
            (totalMinutes % 60L).toInt(),
        )
        else -> stringResource(
            R.string.timeline_duration_days_hours,
            (totalMinutes / (24L * 60L)).toInt(),
            ((totalMinutes % (24L * 60L)) / 60L).toInt(),
        )
    }
}

/** 详情页左上角的「‹ 返回」。 */
@Composable
internal fun TimelineBackRow(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.timeline_back)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = label, role = Role.Button, onClick = onBack)
            .padding(vertical = 8.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "‹",
            color = colorScheme.primary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = colorScheme.primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 时间线空态 / 加载态。 */
@Composable
internal fun TimelineEmptyState(
    title: String,
    hint: String? = null,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                color = colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 报告失败等提示条。 */
@Composable
internal fun TimelineErrorBanner(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Text(
        text = text,
        color = colorScheme.error,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colorScheme.error.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    )
}
