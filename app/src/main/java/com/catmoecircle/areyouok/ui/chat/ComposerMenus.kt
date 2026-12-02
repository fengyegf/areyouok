package com.catmoecircle.areyouok.ui.chat

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.ui.theme.PopupCardShape
import com.catmoecircle.areyouok.ui.theme.popupShadow
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.icon.extended.Unlock

/**
 * 输入框「模型 / 思考强度 / 权限」菜单的纯展示组件。
 *
 * 与网关 DTO 解耦：这里只接收已经映射好的 UI 模型（[ComposerModelOption] 等），
 * 便于在 ChatScreen 里把 `ModelCatalog` / `PermissionCatalog` 映射成中文文案，
 * 也便于单测与 @Preview。
 */

/** 当前模型选择：provider + model + 可选思考强度。 */
data class ComposerModelSelection(
    val provider: String,
    val model: String,
    val effort: String? = null,
)

/** 一个思考强度选项（对应 DSH `reasoning.efforts[]`）。 */
data class ComposerEffortOption(
    val id: String,
    val label: String,
    val description: String? = null,
)

/** 一个可选模型（厂商 + 型号 + 该型号支持的思考强度）。 */
data class ComposerModelOption(
    val provider: String,
    val providerLabel: String,
    val model: String,
    val label: String,
    val description: String? = null,
    val efforts: List<ComposerEffortOption> = emptyList(),
    val defaultEffort: String? = null,
)

/** 一个权限档位（对应 DSH `permissionPresets/catalog.options[]`）。 */
data class ComposerPermissionOption(
    val value: String,
    val label: String,
    val description: String? = null,
)

/** 需要二次确认的高风险权限档位：完全访问、自动审查。 */
val ComposerPermissionOption.requiresConfirmation: Boolean
    get() = value == PERMISSION_FULL_ACCESS || value == PERMISSION_AUTO || value == PERMISSION_AUTO_REVIEW

const val PERMISSION_READ_ONLY = "read-only"
const val PERMISSION_WORKSPACE_WRITE = "workspace-write"
const val PERMISSION_FULL_ACCESS = "danger-full-access"
const val PERMISSION_AUTO = "auto"
const val PERMISSION_AUTO_REVIEW = "auto-review"

/** 当前权限在输入框左侧的图标。 */
@Composable
fun permissionIcon(value: String?): ImageVector = when (value) {
    PERMISSION_READ_ONLY -> MiuixIcons.Regular.Lock
    PERMISSION_FULL_ACCESS -> MiuixIcons.Regular.Unlock
    else -> MiuixIcons.Regular.Lock
}

/**
 * 输入框左侧的权限按钮：只显示一个盾牌/锁形图标，点按弹出 3 档权限菜单。
 *
 * 参考图里该按钮不带文字；当前档位的完整名称在菜单里以勾选表示。
 */
@Composable
fun ComposerPermissionButton(
    currentValue: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.composer_permission_control)
    // 权限切换时图标与颜色一起渐变，而不是「啪」地换成另一个图标。
    val tint by animateColorAsState(
        targetValue = if (currentValue == PERMISSION_FULL_ACCESS) {
            colorScheme.error
        } else {
            colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 220),
        label = "permissionTint",
    )
    val icon = permissionIcon(currentValue)
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = icon,
            animationSpec = tween(durationMillis = 180),
            label = "permissionIcon",
        ) { current ->
            Icon(
                imageVector = current,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * 输入框右侧的模型胶囊：显示「模型名 + 思考强度」，点按依次进入
 * 「智能（思考强度）→ 模型（厂商/型号）」两级菜单。
 */
@Composable
fun ComposerModelChip(
    modelLabel: String,
    effortLabel: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val label = stringResource(R.string.composer_model_control)
    val text = listOfNotNull(
        modelLabel.takeIf { it.isNotBlank() },
        effortLabel?.takeIf { it.isNotBlank() },
    ).joinToString(" ")
    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .widthIn(max = 150.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 菜单卡片的统一外观：圆角、投影响应参考图的浮层。 */
@Composable
fun ComposerMenuCard(
    modifier: Modifier = Modifier,
    /** 内容超出可用高度时是否在卡片内滚动（气泡等小窗口场景）。 */
    scrollable: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier
            .fillMaxWidth(0.94f)
            .widthIn(max = 340.dp)
            // 投影走统一的 popupShadow：柔和、随主题收敛；卡片四周的空白由外层
            // 容器的 PopupShadowRoom 让出（见 ChatScreen 里的菜单容器）。
            .popupShadow(),
        shape = PopupCardShape,
        color = colorScheme.surface,
        contentColor = colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .padding(vertical = 8.dp)
                .then(
                    if (scrollable) {
                        // 小窗口（如气泡）里菜单会超出可用高度：限高 + 内部滚动，
                        // 避免内容被卡片裁掉、只剩半截。普通窗口内容不超高时行为不变。
                        Modifier
                            .heightIn(max = 400.dp)
                            .verticalScroll(rememberScrollState())
                    } else {
                        Modifier
                    },
                ),
            content = content,
        )
    }
}

/** 菜单里的一行：可选图标 + 标题/说明 + 当前项勾选。 */
@Composable
internal fun ComposerMenuRow(
    label: String,
    description: String?,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
    /** 覆盖标题颜色（如「删除目标」用 error 色）；null 时按选中态取主题色。 */
    labelColorOverride: Color? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    // 选中态用渐变过渡：切换权限/强度时勾是「滑过去」的，不是瞬移。
    val selectedProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "menuRowSelected",
    )
    val defaultLabelColor by animateColorAsState(
        targetValue = if (selected) colorScheme.primary else colorScheme.onSurface,
        animationSpec = tween(durationMillis = 180),
        label = "menuRowLabel",
    )
    val labelColor = labelColorOverride ?: defaultLabelColor
    val leadingColor by animateColorAsState(
        targetValue = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 180),
        label = "menuRowLeading",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = leadingColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = labelColor,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!description.isNullOrBlank()) {
                Text(
                    text = description,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(18.dp)
                .graphicsLayer {
                    // 0 → 1：淡入并从 0.7 倍放大到原尺寸；反向则淡出缩小。
                    alpha = selectedProgress
                    val scale = 0.7f + 0.3f * selectedProgress
                    scaleX = scale
                    scaleY = scale
                },
        ) {
            Icon(
                imageVector = MiuixIcons.Regular.Ok,
                contentDescription = null,
                tint = colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * 第一级菜单：思考强度（智能）+ 「模型」入口。
 *
 * 参考图里「智能」下面直接列 低/高/Max，「模型」行右侧是箭头，点按进入厂商/型号列表。
 */
@Composable
fun ComposerModelMenu(
    currentModelLabel: String,
    effortOptions: List<ComposerEffortOption>,
    currentEffort: String?,
    onSelectEffort: (String) -> Unit,
    onOpenModelPicker: () -> Unit,
    /** 是否展示「智能体团队协作」开关行（子代理会话不展示）。 */
    teamVisible: Boolean = false,
    /** 当前会话投影里的开关值；null 表示未知（禁用开关）。 */
    teamEnabled: Boolean? = null,
    /** 会话运行中：DSH 不允许中途改团队开关。 */
    teamLocked: Boolean = false,
    /** 请求进行中：避免连点。 */
    teamPending: Boolean = false,
    onToggleTeam: (Boolean) -> Unit = {},
    onShowTeamInfo: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    // 智能 / 模型 / 团队三块加起来较高，气泡等小窗口里必须能滚动。
    ComposerMenuCard(modifier = modifier, scrollable = true) {
        if (effortOptions.isNotEmpty()) {
            Text(
                text = stringResource(R.string.composer_intelligence),
                color = colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 2.dp),
            )
            effortOptions.forEach { option ->
                ComposerMenuRow(
                    label = option.label,
                    // 参考图「智能」区只列档位名，不显示说明，保持干净。
                    description = null,
                    selected = option.id == currentEffort,
                    onClick = { onSelectEffort(option.id) },
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = colorScheme.outline.copy(alpha = 0.16f),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onOpenModelPicker)
                .padding(horizontal = 18.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.composer_model),
                    color = colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = currentModelLabel,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
            Icon(
                imageVector = MiuixIcons.Regular.ChevronForward,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (teamVisible) {
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = colorScheme.outline.copy(alpha = 0.16f),
            )
            val teamSwitchEnabled = teamEnabled != null && !teamPending && !teamLocked
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // 与桌面端一致：整行可点切换；ⓘ 有自己的 clickable，会先消费点击。
                    .clickable(enabled = teamSwitchEnabled, role = Role.Button) {
                        onToggleTeam(teamEnabled != true)
                    }
                    .padding(start = 18.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.composer_team_label),
                        color = if (teamSwitchEnabled) colorScheme.onSurface
                        else colorScheme.onSurfaceVariant,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(6.dp))
                    // 说明入口：点 ⓘ 弹「关于智能体团队协作」，不切换开关。
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onShowTeamInfo),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Regular.Info,
                            contentDescription = stringResource(R.string.composer_team_info),
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Switch(
                    checked = teamEnabled == true,
                    onCheckedChange = { onToggleTeam(it) },
                    enabled = teamSwitchEnabled,
                )
            }
        }
    }
}

/** 第二级菜单：搜索 + 按厂商分组的模型列表。 */
@Composable
fun ComposerModelPickerMenu(
    options: List<ComposerModelOption>,
    selection: ComposerModelSelection?,
    onSelect: (ComposerModelOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(options, query) {
        val keyword = query.trim()
        if (keyword.isEmpty()) {
            options
        } else {
            options.filter { option ->
                option.label.contains(keyword, ignoreCase = true) ||
                    option.model.contains(keyword, ignoreCase = true) ||
                    option.providerLabel.contains(keyword, ignoreCase = true) ||
                    option.provider.contains(keyword, ignoreCase = true)
            }
        }
    }
    val groups = remember(filtered) {
        filtered.groupBy { it.provider to it.providerLabel }
    }

    ComposerMenuCard(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colorScheme.surfaceVariant.copy(alpha = 0.55f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Regular.Search,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colorScheme.onSurface),
                cursorBrush = SolidColor(colorScheme.primary),
                modifier = Modifier.weight(1f),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.composer_model_search_hint),
                                color = colorScheme.onSurfaceVariant,
                                fontSize = 13.sp,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }

        if (filtered.isEmpty()) {
            Text(
                text = stringResource(R.string.composer_model_empty),
                color = colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
            )
            return@ComposerMenuCard
        }

        LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
            groups.forEach { (groupKey, models) ->
                item(key = "header-${groupKey.first}") {
                    Text(
                        text = groupKey.second,
                        color = colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 2.dp),
                    )
                }
                items(models, key = { "${it.provider}:${it.model}" }) { option ->
                    val selected = selection != null &&
                        selection.provider == option.provider &&
                        selection.model == option.model
                    ComposerMenuRow(
                        label = option.label,
                        // 模型行只显示型号名，不显示厂商给的介绍文案（保持列表干净）。
                        description = null,
                        selected = selected,
                        onClick = { onSelect(option) },
                    )
                }
            }
        }
    }
}

/** 权限菜单：DSH 只有 3 档（只读 / 工作区内修改 / 完全权限）。 */
@Composable
fun ComposerPermissionMenu(
    options: List<ComposerPermissionOption>,
    currentValue: String?,
    onSelect: (ComposerPermissionOption) -> Unit,
    modifier: Modifier = Modifier,
) {
    ComposerMenuCard(modifier = modifier) {
        options.forEach { option ->
            ComposerMenuRow(
                label = option.label,
                description = option.description,
                selected = option.value == currentValue,
                leadingIcon = permissionIcon(option.value),
                onClick = { onSelect(option) },
            )
        }
    }
}

/**
 * 选择「完全权限」时的风险确认弹窗（参考图 6）：
 * 勾选「我已了解风险」后才允许启用。
 */
@Composable
fun FullAccessConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    var acknowledged by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colorScheme.surface,
            contentColor = colorScheme.onSurface,
            shadowElevation = 24.dp,
        ) {
            Column(modifier = Modifier.padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.composer_full_access_title),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "×",
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 20.sp,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, colorScheme.error, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "!",
                            color = colorScheme.error,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.composer_full_access_body),
                        color = colorScheme.onSurface,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Checkbox) { acknowledged = !acknowledged },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = acknowledged,
                        onCheckedChange = { acknowledged = it },
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.composer_full_access_ack),
                        color = colorScheme.onSurface,
                        fontSize = 14.sp,
                    )
                }
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.composer_cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (acknowledged) colorScheme.onSurface
                                else colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                            .clickable(
                                enabled = acknowledged,
                                role = Role.Button,
                                onClick = {
                                    acknowledged = false
                                    onConfirm()
                                },
                            )
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.composer_full_access_confirm),
                            color = colorScheme.surface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 「关于智能体团队协作」说明弹窗（团队行 ⓘ 入口）。
 *
 * 文案取官方说明：共享任务板协调多个智能体的分工与进度，复杂任务表现更佳，token 开销更高。
 */
@Composable
fun ComposerTeamInfoDialog(onDismiss: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colorScheme.surface,
            contentColor = colorScheme.onSurface,
            shadowElevation = 24.dp,
        ) {
            Column(modifier = Modifier.padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.composer_team_info_title),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "×",
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 20.sp,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.composer_team_info_body),
                    color = colorScheme.onSurface,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(colorScheme.onSurface)
                            .clickable(role = Role.Button, onClick = onDismiss)
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.composer_team_info_ok),
                            color = colorScheme.surface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 停用「智能体团队协作」的确认弹窗。
 *
 * 对话已经跑过（`modelSelection.lastUsed` 非空）时先弹这个，说明停用会断开共享任务板、
 * 影响缓存复用与后续 token 开销；用户确认后才真正下发 `enabled=false`。
 */
@Composable
fun ComposerTeamDisableDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.composer_team_disable_title),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "×",
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 20.sp,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.composer_team_disable_desc),
                    color = colorScheme.onSurface,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.composer_team_disable_warning),
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.composer_cancel))
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(colorScheme.onSurface)
                            .clickable(role = Role.Button, onClick = onConfirm)
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.composer_team_disable_confirm),
                            color = colorScheme.surface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 运行中再发第二条消息时的「发送时机」菜单（对齐桌面端两种状态）。
 *
 * - 立即发送（steer）：马上交给 AI，引导/纠正当前回答；
 * - 回答完成后追加（queue）：等这一轮跑完，作为下一条消息发送。
 *
 * 只有运行中且输入框有内容时才会出现；普通发送仍然是点一下直接发出。
 */
@Composable
fun ComposerSendModeMenu(
    onSendNow: () -> Unit,
    onSendAfter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    ComposerMenuCard(modifier = modifier) {
        Text(
            text = stringResource(R.string.composer_send_mode_title),
            color = colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
        )
        ComposerMenuRow(
            label = stringResource(R.string.composer_send_now),
            description = stringResource(R.string.composer_send_now_desc),
            selected = false,
            onClick = onSendNow,
        )
        ComposerMenuRow(
            label = stringResource(R.string.composer_send_after),
            description = stringResource(R.string.composer_send_after_desc),
            selected = false,
            onClick = onSendAfter,
        )
    }
}
