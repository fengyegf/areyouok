package com.catmoecircle.areyouok.ui.chat

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.catmoecircle.areyouok.R
import com.catmoecircle.areyouok.gateway.GatewayRuntime
import com.catmoecircle.areyouok.gateway.GatewaySettings
import com.catmoecircle.areyouok.gateway.discovery.DiscoveredGateway
import com.catmoecircle.areyouok.gateway.pairing.PairInvite
import com.catmoecircle.areyouok.gateway.pairing.PairInviteParser
import com.catmoecircle.areyouok.gateway.protocol.Intervention
import com.catmoecircle.areyouok.gateway.protocol.GoalAction
import com.catmoecircle.areyouok.gateway.protocol.ModelCatalog
import com.catmoecircle.areyouok.gateway.protocol.ModelSelection
import com.catmoecircle.areyouok.gateway.protocol.OutgoingAttachment
import com.catmoecircle.areyouok.gateway.protocol.PermissionCatalog
import com.catmoecircle.areyouok.gateway.protocol.PermissionOption
import com.catmoecircle.areyouok.gateway.protocol.QuestionAnswer
import com.catmoecircle.areyouok.gateway.protocol.ReasoningEffort
import com.catmoecircle.areyouok.gateway.protocol.SendMessageRequest
import com.catmoecircle.areyouok.gateway.protocol.SessionGoal
import com.catmoecircle.areyouok.gateway.protocol.SessionTimelineTree
import com.catmoecircle.areyouok.gateway.protocol.SessionTodo
import com.catmoecircle.areyouok.gateway.protocol.SessionSummary
import com.catmoecircle.areyouok.gateway.protocol.ActivitySubagent
import com.catmoecircle.areyouok.gateway.protocol.TeamActivity
import com.catmoecircle.areyouok.gateway.protocol.effectivePermissionPreset
import com.catmoecircle.areyouok.gateway.repository.ChatMessage
import com.catmoecircle.areyouok.gateway.repository.ChatRole
import com.catmoecircle.areyouok.gateway.repository.PendingMessage
import com.catmoecircle.areyouok.gateway.repository.SessionProject
import com.catmoecircle.areyouok.gateway.repository.SessionProjectGrouping
import com.catmoecircle.areyouok.gateway.repository.SubagentPreview
import com.catmoecircle.areyouok.gateway.repository.ConnectionState
import com.catmoecircle.areyouok.gateway.repository.ConnectionPhase
import com.catmoecircle.areyouok.gateway.repository.ThinkingTranslation
import com.catmoecircle.areyouok.gateway.repository.modelReferenceLabel
import com.catmoecircle.areyouok.gateway.service.GatewayService
import com.catmoecircle.areyouok.gateway.transport.GatewayEndpoint
import com.catmoecircle.areyouok.gateway.transport.toUserMessage
import com.catmoecircle.areyouok.ui.gateway.InterventionDock
import com.catmoecircle.areyouok.ui.gateway.ImageFetcher
import com.catmoecircle.areyouok.ui.gateway.MessageTimeline
import com.catmoecircle.areyouok.ui.gateway.rememberQrImageScannerLauncher
import com.catmoecircle.areyouok.ui.gateway.rememberQrScannerLauncher
import com.catmoecircle.areyouok.ui.settings.SettingsScreen
import com.catmoecircle.areyouok.ui.settings.WorkStepCollapseTiming
import com.catmoecircle.areyouok.ui.settings.openAppNotificationSettings
import com.catmoecircle.areyouok.ui.settings.openApprovalChannelSettings
import com.catmoecircle.areyouok.ui.settings.openBackgroundPopupSettings
import com.catmoecircle.areyouok.ui.settings.openConversationChannelSettings
import com.catmoecircle.areyouok.ui.settings.openTaskChannelSettings
import com.catmoecircle.areyouok.ui.settings.WorkStepDisplay
import com.catmoecircle.areyouok.ui.settings.WorkStepFoldedReplies
import com.catmoecircle.areyouok.ui.theme.AreYouOKTheme
import com.catmoecircle.areyouok.ui.theme.PopupShadowRoom
import com.catmoecircle.areyouok.ui.theme.popupShadow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.blur.BlendColorEntry
import top.yukonga.miuix.kmp.blur.BlurDefaults
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.ProgressiveBlur
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.progressiveTextureBlur
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Community
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Folder
import top.yukonga.miuix.kmp.icon.extended.More
import top.yukonga.miuix.kmp.icon.extended.Tasks

/** 输入框胶囊高度，聚焦前后保持一致。 */
private val ComposerHeight = 50.dp

/** 胶囊圆角半径，50dp 高度下正好是完整胶囊形。 */
private val ComposerShape = RoundedCornerShape(25.dp)

/**
 * 参考图中未聚焦时胶囊左右留白约占屏宽 9%，聚焦后收到约 3%。
 * 固定 dp 值与参考图在 393dp 宽设备上的比例一致。
 */
private val ComposerSideInsetCollapsed = 36.dp
private val ComposerSideInsetExpanded = 13.dp

private val ComposerTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontSize = 17.sp,
    lineHeight = 24.sp,
    letterSpacing = 0.sp,
)

/** 输入框底部浮层的形态：思考强度、模型列表、权限。 */
private enum class ComposerMenu { NONE, MODEL, MODEL_PICKER, PERMISSION }

/** 目标操作的确认框类型：暂停 / 删除（恢复不确认）。 */
private enum class GoalConfirm { PAUSE, CLEAR }

/**
 * 聊天页的数据快照，便于预览与测试时构造稳定状态。
 */
data class ChatScreenState(
    val connection: ConnectionState = ConnectionState(),
    val projects: List<SessionProject> = emptyList(),
    val selectedSessionId: String? = null,
    val selectedSession: SessionSummary? = null,
    val messages: List<ChatMessage> = emptyList(),
    val pendingInterventions: List<Intervention> = emptyList(),
    val running: Boolean = false,
    /** 历史是否还有更早的一页（滚动到顶自动加载）。 */
    val hasOlderMessages: Boolean = false,
    /** 更早历史正在加载。 */
    val loadingOlderMessages: Boolean = false,
    /** DSH 模型目录（含厂商分组与思考强度）；空目录时输入框不显示模型入口。 */
    val modelCatalog: ModelCatalog = ModelCatalog(),
    /** DSH 沙箱权限目录；空目录时输入框不显示权限入口。 */
    val permissionCatalog: PermissionCatalog = PermissionCatalog(),
)

/**
 * 单页聊天界面：没有底部导航，左上角是侧边栏入口，底部是磨砂输入区。
 *
 * 接线 dsh-gateway：消息来自 [com.catmoecircle.areyouok.gateway.repository.GatewayRepository]，
 * 底部输入框发送（queue 模式），running 时同一位置变成停止按钮；
 * 待处理审批/提问以顶部浮层卡片展示，「允许一次 / 拒绝」立即回写网关。
 */
@Composable
fun ChatScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val runtime = remember(context) { GatewayRuntime.get(context) }
    val repository = runtime.repository
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    // 这些文案会随重组（配置变化）更新，避免在回调里用 LocalContext 取字符串。
    val notificationDeniedText = stringResource(R.string.settings_notifications_permission_denied)
    val scanFailedText = stringResource(R.string.gateway_scan_failed)
    val scanImageFailedText = stringResource(R.string.gateway_scan_image_failed)
    val invalidUrlText = stringResource(R.string.gateway_pair_invalid)
    val attachmentReadFailedText = stringResource(R.string.composer_attachment_read_failed)

    val connection by repository.connection.collectAsState()
    val sessions by repository.sessions.collectAsState()
    val workspaces by repository.workspaces.collectAsState()
    val projects = remember(workspaces, sessions) {
        SessionProjectGrouping.group(workspaces, sessions)
    }
    val selectedSessionId by repository.selectedSessionId.collectAsState()
    val messages by repository.messages.collectAsState()
    val running by repository.sessionRunning.collectAsState()
    val hasOlderMessages by repository.hasOlderMessages.collectAsState()
    val loadingOlderMessages by repository.loadingOlderMessages.collectAsState()
    val pendingInterventions by repository.pendingInterventions.collectAsState()
    val modelCatalog by repository.modelCatalog.collectAsState()
    val permissionCatalog by repository.permissionCatalog.collectAsState()
    val teamActivity by repository.teamActivity.collectAsState()
    val teamActivityUnsupported by repository.teamActivityUnsupported.collectAsState()
    val subagentPreview by repository.subagentPreview.collectAsState()
    val translations by repository.translations.collectAsState()
    val pendingMessages by repository.pendingMessages.collectAsState()
    val selectedSession = remember(sessions, selectedSessionId) {
        sessions.firstOrNull { it.id == selectedSessionId }
    }
    val invite by runtime.pendingInvite.collectAsState()
    val discoveredGateways by runtime.discovery.gateways.collectAsState()
    val openSessionRequest by runtime.openSessionRequest.collectAsState()

    var draft by rememberSaveable { mutableStateOf("") }
    // 输入框里待发送的附件：选文件时读进内存，发送成功后清空（切会话也清空）。
    var attachments by remember { mutableStateOf<List<ComposerAttachment>>(emptyList()) }
    var sidebarOpen by rememberSaveable { mutableStateOf(false) }
    // 右侧「团队协作」面板（顶部「更多」菜单里的入口）：与左侧边栏互斥。
    var teamPanelOpen by rememberSaveable { mutableStateOf(false) }
    // 右侧「时间线」看板（顶部「更多」菜单里的入口）：与团队协作、左侧边栏互斥。
    var timelinePanelOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var pairing by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }
    // 扫码失败后用来预填网关页的邀请（不写进 runtime 的深链 pendingInvite，避免互相覆盖）。
    var scannedInvite by remember { mutableStateOf<PairInvite?>(null) }
    var notificationsEnabled by remember { mutableStateOf(runtime.settings.notificationsEnabled) }
    var notifyApprovals by remember { mutableStateOf(runtime.settings.notifyApprovals) }
    var notifyQuestions by remember { mutableStateOf(runtime.settings.notifyQuestions) }
    var notifyCompletion by remember { mutableStateOf(runtime.settings.notifyCompletion) }
    var workStepDisplay by remember {
        mutableStateOf(WorkStepDisplay.fromStorage(runtime.settings.workStepDisplay))
    }
    var workStepCollapseTiming by remember {
        mutableStateOf(WorkStepCollapseTiming.fromStorage(runtime.settings.workStepCollapseTiming))
    }
    var workStepFoldedReplies by remember {
        mutableStateOf(WorkStepFoldedReplies.fromStorage(runtime.settings.workStepFoldedReplies))
    }
    // 思考链翻译：开关/服务/目标语言都存本地偏好，展开思考行时才真正发请求。
    var translationEnabled by remember { mutableStateOf(runtime.settings.translationEnabled) }
    var translationProvider by remember { mutableStateOf(runtime.settings.translationProvider) }
    var translationTarget by remember { mutableStateOf(runtime.settings.translationTarget) }
    var notificationPermissionGranted by remember {
        mutableStateOf(isNotificationPermissionGranted(context))
    }
    // 通知气泡：在设置页里开关；是否以气泡显示由系统决定。
    var bubbleEnabled by remember { mutableStateOf(runtime.settings.bubbleNotificationsEnabled) }
    // 这个 ChatScreen 是否跑在气泡窗口里。气泡里的 ON_RESUME 不能再刷新通知：
    // 重发常驻气泡通知会让系统销毁当前气泡窗口再建一个，表现为「气泡一出现就被销毁」。
    val isBubbleHost = context is android.app.Activity &&
        context::class.java.name == "com.catmoecircle.areyouok.ui.gateway.BubbleActivity"
    // 记录是否已经在设置页点过授权：第一次被拒只提示，再次被拒（系统不再弹窗）才兜底去系统设置。
    var permissionDeniedOnce by rememberSaveable { mutableStateOf(false) }
    var knownDevices by remember { mutableStateOf(runtime.settings.recent()) }

    // 用户可能去系统设置里改通知权限；回到前台时同步一次，避免设置页显示过期状态。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationPermissionGranted = isNotificationPermissionGranted(context)
                // 用户可能刚从系统设置回来：通知按当前开关重发一次。
                // 气泡窗口里跳过：重发常驻气泡通知会销毁当前气泡，形成「一出现就没」的循环。
                if (!isBubbleHost) GatewayService.refreshNotifications(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    /**
     * 开启气泡提醒并立即激活气泡：让前台服务按气泡格式发一条通知，点完即完成。
     *
     * 各设备的气泡行为本就不同（系统允许就显示气泡，不允许就退回普通通知），不再引导用户
     * 去系统设置里调整，也不在界面上标「已激活 / 未激活」。
     */
    fun enableBubbleAlerts() {
        runtime.settings.bubbleNotificationsEnabled = true
        bubbleEnabled = true
        GatewayService.activateBubble(context)
        Toast.makeText(
            context,
            context.getString(R.string.bubbles_activated_toast),
            Toast.LENGTH_SHORT,
        ).show()
    }

    // 首启拒绝通知权限后，用户仍可在设置页重新授权：这里再申请一次。
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationPermissionGranted = granted || isNotificationPermissionGranted(context)
        if (granted) {
            notificationsEnabled = true
            runtime.settings.notificationsEnabled = true
            GatewayService.refreshNotifications(context)
        } else {
            Toast.makeText(
                context,
                notificationDeniedText,
                Toast.LENGTH_SHORT,
            ).show()
            // 第一次拒绝只提示；再次点击仍被拒说明系统不再弹授权框，兜底打开系统通知设置。
            if (permissionDeniedOnce) {
                openAppNotificationSettings(context)
            }
            permissionDeniedOnce = true
        }
    }

    // 添加文件：系统文件选择器（可多选），读进内存后作为待发送附件挂在输入框上方。
    val attachmentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val picked = ArrayList<ComposerAttachment>(uris.size)
            uris.forEachIndexed { index, uri ->
                readComposerAttachment(
                    context = context,
                    uri = uri,
                    id = "attachment-${System.currentTimeMillis()}-$index",
                )?.let { attachment -> picked += attachment }
            }
            if (picked.size < uris.size) {
                Toast.makeText(context, attachmentReadFailedText, Toast.LENGTH_SHORT).show()
            }
            if (picked.isNotEmpty()) attachments = attachments + picked
        }
    }

    // 配对新网关的公共流程：配对码为空按局域网直连，否则先 POST /v1/pair 换 token。
    suspend fun performConnect(url: String, code: String, invite: PairInvite?): GatewayEndpoint {
        val baseUrl = GatewayEndpoint.normalizeBaseUrl(url)
            ?: throw IllegalArgumentException(invalidUrlText)
        // 二维码里可能写进了代理/TUN 网卡（如 Clash 的 198.18.0.1）或本机回环地址：
        // 手机自己的 VPN 也占用这些网段，连过去会被劫持，最后只看到一句「TLS 握手失败」。
        // 这类地址必然连不上，配对前就拦下并说明该换什么地址。
        GatewayEndpoint.virtualAddressHint(baseUrl)?.let { throw IllegalArgumentException(it) }
        // 公网 HTTPS 网关用自签证书：先把二维码里带的证书固定进 App（不写系统库），
        // 后面的 POST /v1/pair、REST 与 wss 才能通过 TLS 校验。
        runtime.adoptInvite(invite)
        // 邀请里的网关名只对同一个地址有效；手改地址后不再沿用。
        val inviteName = invite
            ?.takeIf { GatewayEndpoint.normalizeBaseUrl(it.baseUrl) == baseUrl }
            ?.name
        val endpoint = if (code.isBlank()) {
            runtime.pairing.endpointFor(baseUrl, inviteName)
        } else {
            runtime.pairing.pair(
                PairInvite(baseUrl = baseUrl, code = code, name = inviteName),
                runtime.deviceName,
            ).endpoint
        }
        runtime.connect(endpoint)
        return endpoint
    }

    // 扫码（相机或本地图片）识别成功后的公共处理：解析邀请后直接配对/连接，
    // 不再要求用户回到网关页手动点「连接」。
    fun handleScanned(raw: String) {
        val scanned = PairInviteParser.parse(raw)
        if (scanned == null) {
            Toast.makeText(context, scanFailedText, Toast.LENGTH_SHORT).show()
            return
        }

        val targetName = scanned.name
            ?: GatewayEndpoint.normalizeBaseUrl(scanned.baseUrl)
            ?: scanned.baseUrl
        pairError = null
        scannedInvite = null
        Toast.makeText(
            context,
            context.getString(R.string.settings_connecting_toast, targetName),
            Toast.LENGTH_SHORT,
        ).show()

        scope.launch {
            pairing = true
            try {
                val endpoint = performConnect(scanned.baseUrl, scanned.code, scanned)
                runtime.consumeInvite()
                knownDevices = runtime.settings.recent()
                settingsOpen = false
                Toast.makeText(
                    context,
                    context.getString(
                        R.string.settings_connected_toast,
                        endpoint.name ?: targetName,
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (error: Throwable) {
                // 失败时留在设置页：把扫码内容预填到网关页，用户可改地址/配对码后重试。
                pairError = error.toUserMessage()
                scannedInvite = scanned
                settingsOpen = true
            } finally {
                pairing = false
            }
        }
    }

    // 两个扫码入口：点按扫码走相机，长按扫码按钮（或设置页「从相册选择」）走本地图片。
    val launchScanner = rememberQrScannerLauncher(
        prompt = stringResource(R.string.gateway_scan_prompt),
    ) { raw -> handleScanned(raw) }
    val launchImageScanner = rememberQrImageScannerLauncher(
        onScanned = { raw -> handleScanned(raw) },
        onUnreadable = {
            Toast.makeText(context, scanImageFailedText, Toast.LENGTH_SHORT).show()
        },
    )

    LaunchedEffect(Unit) {
        repository.notices.collect { notice ->
            Toast.makeText(context, notice.text, Toast.LENGTH_SHORT).show()
        }
    }

    // 通知点击（审批 / 提问 / 任务完成）：切到通知对应的会话。
    // 冷启动时先等连接和会话列表就绪，否则会被「默认选中第一个会话」覆盖。
    LaunchedEffect(openSessionRequest, connection.phase, sessions) {
        val request = openSessionRequest ?: return@LaunchedEffect
        if (!connection.isOnline || sessions.isEmpty()) return@LaunchedEffect
        settingsOpen = false
        sidebarOpen = false
        focusManager.clearFocus()
        repository.selectSession(request.sessionId)
        runtime.consumeOpenSession()
    }

    LaunchedEffect(invite) {
        if (invite != null) {
            pairError = null
            settingsOpen = true
        }
    }

    // 连接成功后刷新设备列表；首次进入也扫一次本地记录。
    LaunchedEffect(connection.endpoint?.baseUrl) {
        knownDevices = runtime.settings.recent()
    }

    // 未连接时持续做 mDNS 发现，连上后由 GatewayRuntime 关闭以省电。
    LaunchedEffect(connection.phase) {
        if (connection.phase == com.catmoecircle.areyouok.gateway.repository.ConnectionPhase.IDLE ||
            connection.phase == com.catmoecircle.areyouok.gateway.repository.ConnectionPhase.ERROR
        ) {
            runtime.startDiscovery()
        }
    }

    // 设置页打开期间也保持发现：已连接时网关页仍能看到局域网里的其他网关；
    // 关闭设置页且当前在线时恢复省电，停掉浏览。
    LaunchedEffect(settingsOpen, connection.isOnline) {
        if (settingsOpen) {
            runtime.startDiscovery()
        } else if (connection.isOnline) {
            runtime.stopDiscovery()
        }
    }

    // 切换会话时丢弃未发送的附件：上一段对话的草稿不该跟着跑到新会话里。
    LaunchedEffect(selectedSessionId) {
        attachments = emptyList()
    }

    // 切会话 / 断开连接时收起面板（数据已由 repository 清空）：不停在一个空壳面板上。
    // 用「上一次的会话 id」比较，首次组合/旋转恢复（rememberSaveable）不会误关。
    var lastPanelSessionId by remember { mutableStateOf(selectedSessionId) }
    LaunchedEffect(selectedSessionId, connection.isOnline) {
        if ((teamPanelOpen || timelinePanelOpen) &&
            (selectedSessionId != lastPanelSessionId || !connection.isOnline)
        ) {
            teamPanelOpen = false
            timelinePanelOpen = false
        }
        lastPanelSessionId = selectedSessionId
    }

    // 团队面板或侧边栏打开期间每 2s 刷新一次活动数据；关闭 / 切会话 / 未连接即停。
    // 侧边栏需要它来判断「主会话 turn 已结束、但子智能体还在跑」的会话仍应显示运行中。
    // 切会话、断开连接时的清空由 repository 负责，这里只驱动轮询。
    LaunchedEffect(teamPanelOpen, sidebarOpen, connection.isOnline, selectedSessionId) {
        if ((!teamPanelOpen && !sidebarOpen) || !connection.isOnline || selectedSessionId == null) {
            return@LaunchedEffect
        }
        while (true) {
            repository.refreshTeamActivity()
            delay(2_000)
        }
    }

    // 子智能体仍在运行的会话 id：主会话 turn 结束后侧边栏据此继续显示「运行中」。
    val runningSubagentSessionIds = remember(teamActivity) {
        teamActivity?.runningSubagentRootSessionId?.let(::setOf) ?: emptySet()
    }

    // 子智能体只读预览打开期间每 2s 刷新（失败保留旧消息，错误文案显示在预览页底部）。
    LaunchedEffect(subagentPreview?.sessionId, connection.isOnline) {
        if (subagentPreview == null || !connection.isOnline) return@LaunchedEffect
        while (true) {
            delay(2_000)
            repository.refreshSubagentPreview()
        }
    }

    // 设置页打开时让聊天内容退出无障碍树，避免读屏聚焦到被盖住的控件。
    val chatModifier = if (settingsOpen) {
        modifier.clearAndSetSemantics { }
    } else {
        modifier
    }

    // 设置页只展示本地记录过的设备；当前连接可能来自 mDNS/深链，补进列表保证可见。
    val settingsDevices = remember(knownDevices, connection.endpoint) {
        mergeSettingsDevices(knownDevices, connection)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        ChatScreenContent(
            state = ChatScreenState(
                connection = connection,
                projects = projects,
                selectedSessionId = selectedSessionId,
                selectedSession = selectedSession,
                messages = messages,
                pendingInterventions = pendingInterventions,
                running = running,
                hasOlderMessages = hasOlderMessages,
                loadingOlderMessages = loadingOlderMessages,
                modelCatalog = modelCatalog,
                permissionCatalog = permissionCatalog,
            ),
            draft = draft,
            onDraftChange = { draft = it },
            attachments = attachments,
            onPickAttachments = {
                focusManager.clearFocus()
                attachmentPicker.launch(arrayOf("*/*"))
            },
            onRemoveAttachment = { id -> attachments = attachments.filterNot { it.id == id } },
            onSend = { text, mode ->
                // 发送时快照一份附件：上传期间用户继续改动输入框也不影响这条消息。
                val pending = attachments.map { attachment ->
                    OutgoingAttachment(attachment.name, attachment.mimeType, attachment.bytes)
                }
                // 运行中选「回答完成后追加」：挂成待发送卡片，等本轮结束自动发出，不立刻发。
                val sessionId = selectedSessionId
                if (mode == SendMessageRequest.MODE_QUEUE && running && sessionId != null) {
                    repository.enqueuePendingMessage(sessionId, text, pending)
                    draft = ""
                    attachments = emptyList()
                    Toast.makeText(
                        context,
                        R.string.composer_pending_enqueued,
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    scope.launch {
                        if (repository.sendMessage(
                                text = text,
                                mode = mode,
                                attachments = pending,
                            )
                        ) {
                            draft = ""
                            attachments = emptyList()
                            Toast.makeText(
                                context,
                                if (mode == SendMessageRequest.MODE_STEER) {
                                    R.string.composer_sent_now
                                } else {
                                    R.string.composer_sent
                                },
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            },
            onSendPendingNow = { id -> scope.launch { repository.sendPendingMessageNow(id) } },
            onEditPending = { id, text ->
                // 修改：把正文搬回输入框，并移除这条待发送卡片，让用户改完重新发送/排队。
                draft = text
                repository.discardPendingMessage(id)
            },
            onDiscardPending = { id -> repository.discardPendingMessage(id) },
            onStop = { scope.launch { repository.interrupt() } },
            onLoadOlder = { repository.loadOlderMessages() },
            // 左上菜单按钮仍然打开左侧边栏；右侧「更多」菜单里的团队协作打开右侧面板。
            onOpenSidebar = {
                teamPanelOpen = false
                timelinePanelOpen = false
                sidebarOpen = true
            },
            onOpenTeamPanel = {
                focusManager.clearFocus()
                sidebarOpen = false
                timelinePanelOpen = false
                teamPanelOpen = true
            },
            teamPanelOpen = teamPanelOpen,
            onDismissTeamPanel = { teamPanelOpen = false },
            timelinePanelOpen = timelinePanelOpen,
            onOpenTimeline = {
                focusManager.clearFocus()
                sidebarOpen = false
                teamPanelOpen = false
                timelinePanelOpen = true
            },
            onDismissTimelinePanel = { timelinePanelOpen = false },
            teamActivity = teamActivity,
            teamActivityUnsupported = teamActivityUnsupported,
            runningSubagentSessionIds = runningSubagentSessionIds,
            subagentPreview = subagentPreview,
            onOpenSubagent = { agent ->
                // 没有父会话时无法寻址（repository 会忽略）：别先把面板收起来，
                // 否则用户点了会看到面板消失却什么都没发生。
                if (agent.previewAddress() != null) {
                    // 打开子代理的只读对话时收起团队面板（返回时再打开）。
                    teamPanelOpen = false
                    scope.launch { repository.openSubagentPreview(agent) }
                }
            },
            onCloseSubagentPreview = {
                repository.closeSubagentPreview()
                // 回到入口：重新打开团队面板，看到刚才是哪一份列表。
                teamPanelOpen = true
            },
            onRetrySubagentPreview = { scope.launch { repository.refreshSubagentPreview() } },
            sidebarOpen = sidebarOpen,
            onDismissSidebar = { sidebarOpen = false },
            onSelectSession = { id ->
                repository.selectSession(id)
                sidebarOpen = false
            },
            onNewSession = {
                scope.launch { repository.createSession()?.let { sidebarOpen = false } }
            },
            onNewSessionInProject = { workspaceId ->
                scope.launch {
                    repository.createSession(workspaceId = workspaceId)?.let { sidebarOpen = false }
                }
            },
            onOpenSettings = {
                focusManager.clearFocus()
                sidebarOpen = false
                pairError = null
                scannedInvite = null
                settingsOpen = true
            },
            onOpenScanner = launchScanner,
            onAllowOnce = { eventId -> scope.launch { repository.allowOnce(eventId) } },
            onReject = { eventId -> scope.launch { repository.reject(eventId) } },
            onAnswerQuestion = { eventId, answers ->
                scope.launch { repository.answerQuestion(eventId, answers) }
            },
            imageFetcher = remember(repository) { ImageFetcher { url -> repository.fetchImage(url) } },
            onSelectModel = { provider, model, effort ->
                scope.launch { repository.selectModel(provider, model, effort) }
            },
            onSelectPermission = { preset ->
                scope.launch { repository.selectPermission(preset) }
            },
            onSetTeamEnabled = { enabled -> repository.setTeamEnabled(enabled) },
            onGoalAction = { action, objective ->
                repository.updateGoal(action, objective)
            },
            bubbleEnabled = bubbleEnabled,
            onBubbleChange = { enabled ->
                if (enabled) {
                    enableBubbleAlerts()
                } else {
                    bubbleEnabled = false
                    runtime.settings.bubbleNotificationsEnabled = false
                    GatewayService.refreshNotifications(context)
                }
            },
            onRequestBubbleSettings = { enableBubbleAlerts() },
            discoveredGateways = discoveredGateways,
            onSelectGateway = { gateway ->
                gateway.baseUrl?.let { url -> runtime.connectTo(url, gateway.name) }
            },
            workStepDisplay = workStepDisplay,
            workStepCollapseTiming = workStepCollapseTiming,
            workStepFoldedReplies = workStepFoldedReplies,
            translationEnabled = translationEnabled,
            translations = translations,
            pendingMessages = pendingMessages,
            onTranslate = { message ->
                // 流式中也翻：repository 按段落去重，已写完的段落先翻，边思考边出译文。
                if (message.role == ChatRole.THINKING && message.text.isNotBlank()) {
                    scope.launch {
                        repository.translateThinking(
                            messageId = message.id,
                            text = message.text,
                            provider = translationProvider,
                            targetLanguage = translationTarget.ifBlank {
                                GatewaySettings.DEFAULT_TRANSLATION_TARGET
                            },
                            streaming = message.streaming,
                        )
                    }
                }
            },
            onRetryTranslate = { message ->
                if (message.role == ChatRole.THINKING && message.text.isNotBlank()) {
                    scope.launch {
                        repository.retryThinkingTranslation(
                            messageId = message.id,
                            text = message.text,
                            provider = translationProvider,
                            targetLanguage = translationTarget.ifBlank {
                                GatewaySettings.DEFAULT_TRANSLATION_TARGET
                            },
                            streaming = message.streaming,
                        )
                    }
                }
            },
            translationProvider = translationProvider,
            translationTarget = translationTarget,
            onTranslationEnabledChange = { enabled ->
                translationEnabled = enabled
                runtime.settings.translationEnabled = enabled
            },
            onTranslationProviderChange = { id ->
                translationProvider = id
                runtime.settings.translationProvider = id
                // 换服务后旧译文不再有效：清缓存，展开中的思考行会按新参数重翻。
                repository.clearTranslations()
            },
            onTranslationTargetChange = { language ->
                translationTarget = language
                runtime.settings.translationTarget = language
                repository.clearTranslations()
            },
            modifier = chatModifier,
        )

        // 设置页：全屏独立页面，从右侧滑入，替代原来的配对弹窗。
        AnimatedVisibility(
            visible = settingsOpen,
            enter = slideInHorizontally(animationSpec = tween(260)) { it } + fadeIn(tween(200)),
            exit = slideOutHorizontally(animationSpec = tween(220)) { it } + fadeOut(tween(160)),
        ) {
            SettingsScreen(
                connection = connection,
                devices = settingsDevices,
                discoveredGateways = discoveredGateways,
                initialUrl = scannedInvite?.baseUrl
                    ?: invite?.baseUrl
                    ?: runtime.settings.lastBaseUrl.orEmpty(),
                initialCode = scannedInvite?.code ?: invite?.code.orEmpty(),
                inviteLabel = scannedInvite?.name
                    ?: scannedInvite?.baseUrl
                    ?: invite?.name
                    ?: invite?.baseUrl,
                // 只有公网 HTTPS 邀请才谈得上「内置证书」；局域网二维码也带指纹，但走明文 HTTP。
                inviteFingerprint = (scannedInvite ?: invite)
                    ?.takeIf { it.preferPublic || it.baseUrl.startsWith("https://", ignoreCase = true) }
                    ?.fingerprint,
                busy = pairing,
                error = pairError,
                notificationsEnabled = notificationsEnabled,
                notifyApprovals = notifyApprovals,
                notifyQuestions = notifyQuestions,
                notifyCompletion = notifyCompletion,
                notificationPermissionGranted = notificationPermissionGranted,
                bubbleEnabled = bubbleEnabled,
                workStepDisplay = workStepDisplay,
                workStepCollapseTiming = workStepCollapseTiming,
                workStepFoldedReplies = workStepFoldedReplies,
                translationEnabled = translationEnabled,
                translationProvider = translationProvider,
                translationTarget = translationTarget,
                onTranslationEnabledChange = { enabled ->
                    translationEnabled = enabled
                    runtime.settings.translationEnabled = enabled
                },
                onTranslationProviderChange = { id ->
                    translationProvider = id
                    runtime.settings.translationProvider = id
                    repository.clearTranslations()
                },
                onTranslationTargetChange = { language ->
                    translationTarget = language
                    runtime.settings.translationTarget = language
                    repository.clearTranslations()
                },
                deviceName = runtime.deviceName,
                onBack = {
                    if (!pairing) {
                        settingsOpen = false
                        scannedInvite = null
                        runtime.consumeInvite()
                    }
                },
                onScan = launchScanner,
                onScanImage = launchImageScanner,
                onConnect = { url, code ->
                    pairing = true
                    pairError = null
                    scope.launch {
                        try {
                            performConnect(url, code, scannedInvite ?: invite)
                            settingsOpen = false
                            scannedInvite = null
                            runtime.consumeInvite()
                        } catch (error: Throwable) {
                            pairError = error.toUserMessage()
                        } finally {
                            pairing = false
                        }
                    }
                },
                onDisconnect = { runtime.disconnect() },
                onConnectDevice = { device ->
                    pairError = null
                    if (runtime.connectTo(device.baseUrl, device.name) == null) {
                        Toast.makeText(context, invalidUrlText, Toast.LENGTH_SHORT).show()
                    } else {
                        knownDevices = runtime.settings.recent()
                    }
                },
                onDeleteDevice = { device ->
                    runtime.forgetDevice(device.baseUrl)
                    knownDevices = runtime.settings.recent()
                },
                onSelectDiscoveredGateway = { gateway ->
                    val baseUrl = gateway.baseUrl
                    if (baseUrl == null) {
                        Toast.makeText(context, invalidUrlText, Toast.LENGTH_SHORT).show()
                    } else {
                        runtime.connectTo(baseUrl, gateway.name)
                        knownDevices = runtime.settings.recent()
                    }
                },
                onClearError = { pairError = null },
                onNotificationsChange = { enabled ->
                    if (enabled && !notificationPermissionGranted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        notificationsEnabled = enabled
                        runtime.settings.notificationsEnabled = enabled
                        GatewayService.refreshNotifications(context)
                    }
                },
                onApprovalsChange = { enabled ->
                    notifyApprovals = enabled
                    runtime.settings.notifyApprovals = enabled
                    GatewayService.refreshNotifications(context)
                },
                onQuestionsChange = { enabled ->
                    notifyQuestions = enabled
                    runtime.settings.notifyQuestions = enabled
                    GatewayService.refreshNotifications(context)
                },
                onCompletionChange = { enabled ->
                    notifyCompletion = enabled
                    runtime.settings.notifyCompletion = enabled
                    // 关掉「任务完成提醒」后，把已经挂在通知栏/气泡里的完成通知一起撤掉
                    // （服务端的 refresh 里已按开关做撤销，这里只负责触发一次）。
                    GatewayService.refreshNotifications(context)
                },
                onBubbleChange = { enabled ->
                    if (enabled) {
                        enableBubbleAlerts()
                    } else {
                        bubbleEnabled = false
                        runtime.settings.bubbleNotificationsEnabled = false
                        GatewayService.refreshNotifications(context)
                    }
                },
                onRequestBubbleSettings = { enableBubbleAlerts() },
                onWorkStepDisplayChange = { level ->
                    workStepDisplay = level
                    runtime.settings.workStepDisplay = level.name
                },
                onWorkStepCollapseTimingChange = { timing ->
                    workStepCollapseTiming = timing
                    runtime.settings.workStepCollapseTiming = timing.name
                },
                onWorkStepFoldedRepliesChange = { replies ->
                    workStepFoldedReplies = replies
                    runtime.settings.workStepFoldedReplies = replies.name
                },
                onRequestNotificationPermission = {
                    if (notificationPermissionGranted) {
                        openAppNotificationSettings(context)
                    } else {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onOpenNotificationSettings = { openAppNotificationSettings(context) },
                onOpenApprovalChannelSettings = { openApprovalChannelSettings(context) },
                onOpenTaskChannelSettings = { openTaskChannelSettings(context) },
                onOpenConversationChannelSettings = { openConversationChannelSettings(context) },
                onOpenBackgroundPopupSettings = { openBackgroundPopupSettings(context) },
                backgroundPopupSupported = isMiuiDevice(),
            )
        }

    }
}

@Composable
fun ChatScreenContent(
    state: ChatScreenState,
    draft: String,
    onDraftChange: (String) -> Unit,
    /** 输入框里待发送的附件（点「+」从系统文件选择器挑进来的本地文件）。 */
    attachments: List<ComposerAttachment> = emptyList(),
    /** 打开系统文件选择器添加附件。 */
    onPickAttachments: () -> Unit = {},
    /** 从待发送列表里移除一个附件（参数是 [ComposerAttachment.id]）。 */
    onRemoveAttachment: (String) -> Unit = {},
    /** 发送一条消息；第二个参数是发送模式：`queue`（本轮结束后追加）或 `steer`（立即引导）。 */
    onSend: (text: String, mode: String) -> Unit,
    /** 各会话的待发送消息（「任务完成后发送」）；当前会话的卡片据此渲染。 */
    pendingMessages: Map<String, List<PendingMessage>> = emptyMap(),
    /** 立即发送一条待发送消息（steer 模式）。 */
    onSendPendingNow: (id: String) -> Unit = {},
    /** 修改一条待发送消息的正文。 */
    onEditPending: (id: String, text: String) -> Unit = { _, _ -> },
    /** 删除一条待发送消息。 */
    onDiscardPending: (id: String) -> Unit = {},
    onStop: () -> Unit,
    onLoadOlder: () -> Unit = {},
    onOpenSidebar: () -> Unit,
    sidebarOpen: Boolean,
    onDismissSidebar: () -> Unit,
    /** 右侧「团队协作」面板（顶部「更多」菜单打开；左上菜单按钮仍开左侧边栏）。 */
    teamPanelOpen: Boolean = false,
    onOpenTeamPanel: () -> Unit = {},
    onDismissTeamPanel: () -> Unit = {},
    /** 右侧「时间线」看板（顶部「更多」→「时间线」打开，或点输入框进度条打开）。 */
    timelinePanelOpen: Boolean = false,
    onOpenTimeline: () -> Unit = {},
    onDismissTimelinePanel: () -> Unit = {},
    /** 团队活动数据（`GET /v1/sessions/{id}/activity`）；null 表示还没拉到，显示空态。 */
    teamActivity: TeamActivity? = null,
    /** 当前网关没有 activity 端点（旧 dsh-gateway）：面板显示降级提示。 */
    teamActivityUnsupported: Boolean = false,
    /** 子智能体仍在运行的会话 id：侧边栏对应会话按「运行中」展示。 */
    runningSubagentSessionIds: Set<String> = emptySet(),
    /** 子智能体只读预览；非空时整页盖住聊天（返回后回到团队面板）。 */
    subagentPreview: SubagentPreview? = null,
    /** 点子智能体行：打开它的只读对话。 */
    onOpenSubagent: (ActivitySubagent) -> Unit = {},
    onCloseSubagentPreview: () -> Unit = {},
    onRetrySubagentPreview: () -> Unit = {},
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenScanner: () -> Unit = {},
    onAllowOnce: (String) -> Unit,
    onReject: (String) -> Unit,
    onAnswerQuestion: (eventId: String, answers: List<QuestionAnswer>) -> Unit,
    onSelectModel: (provider: String, model: String, effort: String?) -> Unit = { _, _, _ -> },
    onSelectPermission: (preset: String) -> Unit = {},
    /** 开关「智能体团队协作」；返回是否已提交给网关（HTTP 成功后才更新本地投影）。 */
    onSetTeamEnabled: suspend (enabled: Boolean) -> Boolean = { false },
    /** 目标操作（编辑 / 暂停 / 恢复 / 删除）；返回是否已提交给网关。 */
    onGoalAction: suspend (action: GoalAction, objective: String?) -> Boolean = { _, _ -> false },
    discoveredGateways: List<DiscoveredGateway> = emptyList(),
    onSelectGateway: (DiscoveredGateway) -> Unit = {},
    onNewSessionInProject: (workspaceId: String?) -> Unit = {},
    workStepDisplay: WorkStepDisplay = WorkStepDisplay.DEFAULT,
    workStepCollapseTiming: WorkStepCollapseTiming = WorkStepCollapseTiming.DEFAULT,
    workStepFoldedReplies: WorkStepFoldedReplies = WorkStepFoldedReplies.DEFAULT,
    /** 思考链翻译开关：打开后展开的思考行显示译文/原文切换。 */
    translationEnabled: Boolean = false,
    /** 按 messageId 索引的翻译状态（repository.translations）。 */
    translations: Map<String, ThinkingTranslation> = emptyMap(),
    /** 请求翻译（展开 / 点重试）；默认空实现，旧调用方行为不变。 */
    onTranslate: (ChatMessage) -> Unit = {},
    /** 翻译失败后重试：从没译完的段落继续；默认与 [onTranslate] 相同。 */
    onRetryTranslate: (ChatMessage) -> Unit = onTranslate,
    /** 翻译服务当前值（设置页展示）。 */
    translationProvider: String = GatewaySettings.DEFAULT_TRANSLATION_PROVIDER,
    /** 目标语言；空串表示跟随应用（中文）。 */
    translationTarget: String = "",
    onTranslationEnabledChange: (Boolean) -> Unit = {},
    onTranslationProviderChange: (String) -> Unit = {},
    onTranslationTargetChange: (String) -> Unit = {},
    /** 通知气泡开关（设置页）。 */
    bubbleEnabled: Boolean = false,
    onBubbleChange: (Boolean) -> Unit = {},
    onRequestBubbleSettings: () -> Unit = {},
    /** 按需取图（图片只按链接预览，不落盘）；null 时不加载图片。 */
    imageFetcher: ImageFetcher? = null,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current

    // 画布保持中性、干净，仅用极轻的纵向渐变增加层次。
    val canvasTop = colorScheme.background
    val canvasBottom = lerpToSurface(canvasTop, colorScheme.surface, 0.4f)
    val canvas = Brush.verticalGradient(colors = listOf(canvasTop, canvasBottom))

    // 捕获聊天内容，供底部磨砂栏做背景模糊。
    val backdrop = rememberLayerBackdrop {
        drawRect(brush = canvas)
        drawContent()
    }

    // 只把「当前对话」的审批/提问弹到底部；其他对话的事件在侧边栏对应会话行上打标记。
    val sessionPending = Intervention.pendingForSession(state.pendingInterventions, state.selectedSessionId)
    val pendingSessionIds = Intervention.pendingSessionIds(state.pendingInterventions)

    BackHandler(enabled = sidebarOpen) {
        onDismissSidebar()
    }

    // 面板打开时返回键先收面板（后注册的 BackHandler 优先，二者互斥不会同时启用）。
    BackHandler(enabled = teamPanelOpen) {
        onDismissTeamPanel()
    }

    // 时间线看板打开时返回键先收面板；看板内部的详情页会再注册更靠后的 BackHandler。
    BackHandler(enabled = timelinePanelOpen) {
        onDismissTimelinePanel()
    }

    // 只读预览打开时返回键回团队面板（最后注册，优先级最高）。
    BackHandler(enabled = subagentPreview != null) {
        onCloseSubagentPreview()
    }

    // ---- 输入框的模型 / 思考强度 / 权限 -------------------------------------
    // 目录来自网关（/v1/models、/v1/permissions），当前值来自当前会话投影；
    // 没有会话或目录尚未加载时隐藏入口，避免点了没反应。
    val modelOptions = composerModelOptions(state.modelCatalog)
    val currentSelection = state.selectedSession?.projections?.values?.modelSelection?.current
        ?: state.modelCatalog.default
    val currentModel = currentSelection?.let { selection ->
        state.modelCatalog.model(selection.provider, selection.model)
    }
    val currentModelLabel = currentModel?.displayName ?: currentSelection?.model.orEmpty()
    // 时间线里「中途换模型」的通知只有 wire 引用（provider/model），显示前按目录
    // 换成人能读的名字（模型名 · 提供方）；目录里没有时原样返回引用。
    val modelNameOf: (String) -> String = remember(state.modelCatalog) {
        val catalog = state.modelCatalog
        { reference -> modelReferenceLabel(reference, catalog) }
    }
    val currentEffort = currentSelection?.reasoningEffort ?: currentModel?.defaultEffort
    val currentEffortOptions = composerEffortOptions(currentModel?.efforts.orEmpty())
    val currentEffortLabel = currentEffort?.let { id ->
        currentEffortOptions.firstOrNull { it.id == id }?.label ?: effortDisplayName(id)
    }
    val permissionOptions = composerPermissionOptions(state.permissionCatalog)
    // 权限：有会话投影用投影值；新建的空白会话没有投影时回退目录默认档（第二档），
    // 否则菜单打开后没有任何勾选、图标退化成兜底的锁。
    val currentPermission = state.selectedSession?.effectivePermissionPreset(state.permissionCatalog)
    val composerToolsReady = state.connection.phase == ConnectionPhase.CONNECTED &&
        state.selectedSession != null

    // ---- 智能体团队协作（DSH `agentTeam` 投影；只有根会话才有这个键） ------------
    val teamEnabled = state.selectedSession?.projections?.values?.agentTeam?.enabled
    // 与桌面端一致：子代理会话、或投影尚未到达（旧网关没有 agentTeam 键）时整行都不渲染，
    // 避免留下一个永远禁用的开关。
    val teamVisible = state.selectedSession?.isSubagent != true && teamEnabled != null
    // 会话运行中时 DSH 不接受改团队开关。
    val teamLocked = state.running
    // 已经跑过 turn（有 lastUsed）的会话：停用前先弹确认，说明对协作/开销的影响。
    val teamSessionStarted =
        state.selectedSession?.projections?.values?.modelSelection?.lastUsed != null
    var teamPending by remember { mutableStateOf(false) }
    var pendingTeamDisable by remember { mutableStateOf(false) }
    var teamInfoOpen by remember { mutableStateOf(false) }

    // ---- 进行中的目标（DSH `goal` 投影；只读展示 + 写操作走 repository） ----------
    // 子代理会话不展示（桌面端同样只在主会话里显示）；complete 的目标整条消失。
    val currentGoal: SessionGoal? = state.selectedSession
        ?.takeIf { !it.isSubagent }
        ?.goal
        ?.takeIf { !it.isComplete }
    // 点卡片向上弹出的操作菜单；编辑目标在托盘里原地变输入框；暂停/删除先弹确认框。
    var goalMenuOpen by rememberSaveable { mutableStateOf(false) }
    var goalEditing by rememberSaveable { mutableStateOf(false) }
    var goalDraft by rememberSaveable { mutableStateOf("") }
    var goalConfirm by remember { mutableStateOf<GoalConfirm?>(null) }
    val goalScope = rememberCoroutineScope()

    // ---- 任务清单（DSH `todos` 投影；summary:false，跟随会话时由网关补快照） ------
    val todos = state.selectedSession
        ?.takeIf { !it.isSubagent }
        ?.todos
        .orEmpty()
    // ---- 时间线（DSH `timeline` 投影；summary:false，由网关补种 + 增量推送） ------
    // 子代理会话不展示（与 goal / todos 一致）；旧网关没有该投影时为 null。
    val timeline = state.selectedSession
        ?.takeIf { !it.isSubagent }
        ?.timeline
    val timelineTree = timeline?.activeTree
    // 默认收起成一排；切换会话后回到收起态。
    var todoExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.selectedSessionId) { todoExpanded = false }
    LaunchedEffect(todos.isEmpty()) { if (todos.isEmpty()) todoExpanded = false }

    var composerMenu by remember { mutableStateOf(ComposerMenu.NONE) }
    // 顶部「更多」菜单：与输入框菜单、发送时机菜单互斥，点外部收起。
    var headerMoreOpen by rememberSaveable { mutableStateOf(false) }
    // 运行中发第二条消息时的「立即发送 / 回答完成后追加」菜单；点空白处收起。
    var sendMenuOpen by remember { mutableStateOf(false) }
    var lastComposerMenu by remember { mutableStateOf(ComposerMenu.MODEL) }
    var pendingFullAccess by remember { mutableStateOf<ComposerPermissionOption?>(null) }
    val menuVisible = composerMenu != ComposerMenu.NONE
    if (menuVisible) lastComposerMenu = composerMenu
    val shownMenu = if (menuVisible) composerMenu else lastComposerMenu

    // 选中后先让勾选/图标动画落位（约 160ms），再收起菜单；
    // 否则点一下菜单立刻消失，看不到「换到哪一档」的过渡。
    val menuScope = rememberCoroutineScope()
    fun closeMenuAfterSelection(menu: ComposerMenu) {
        menuScope.launch {
            kotlinx.coroutines.delay(160)
            if (composerMenu == menu) composerMenu = ComposerMenu.NONE
        }
    }

    /**
     * 团队开关：
     * - 开启直接下发；
     * - 关闭时如果这一轮对话已经跑过（有 lastUsed），先收起键盘/菜单并弹确认，
     *   由用户在说明影响后再决定。
     * 开关的视觉状态只由 `teamEnabled`（服务端投影 / HTTP 成功后的本地投影）决定，
     * 这里不做本地乐观切换。
     */
    fun toggleTeam(enabled: Boolean) {
        if (!enabled && teamSessionStarted) {
            focusManager.clearFocus()
            composerMenu = ComposerMenu.NONE
            pendingTeamDisable = true
            return
        }
        menuScope.launch {
            teamPending = true
            try {
                onSetTeamEnabled(enabled)
            } finally {
                teamPending = false
            }
        }
    }

    // 切换会话时收起浮层，避免在 A 会话里改到 B 会话的值。
    LaunchedEffect(state.selectedSessionId) {
        composerMenu = ComposerMenu.NONE
        pendingFullAccess = null
        sendMenuOpen = false
        // 团队相关的浮层也属于「当前会话」，切会话时一并收起，避免把 A 的确认发到 B。
        pendingTeamDisable = false
        teamInfoOpen = false
        // 目标菜单/编辑弹窗同理：切会话后操作的对象已经变了。
        goalMenuOpen = false
        goalEditing = false
        goalDraft = ""
        goalConfirm = null
    }

    // 草稿发出去（或清空）后菜单没有意义了，自动收起。
    LaunchedEffect(draft) {
        if (draft.isBlank()) sendMenuOpen = false
    }

    // 目标被清除 / 切到没有目标的会话：菜单与编辑弹窗立即收起，不停在空壳上。
    LaunchedEffect(currentGoal?.id) {
        if (currentGoal == null) {
            goalMenuOpen = false
            goalEditing = false
            goalDraft = ""
            goalConfirm = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(canvas)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
        ) {
            // 点击空白区域收起键盘并释放焦点，胶囊随之收回默认宽度。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(Unit) {
                        detectTapGestures { focusManager.clearFocus() }
                    }
            )

            MessageTimeline(
                messages = state.messages,
                workStepDisplay = workStepDisplay,
                workStepCollapseTiming = workStepCollapseTiming,
                workStepFoldedReplies = workStepFoldedReplies,
                translationEnabled = translationEnabled,
                translations = translations,
                onTranslate = onTranslate,
                onRetryTranslate = onRetryTranslate,
                running = state.running,
                hasOlder = state.hasOlderMessages,
                loadingOlder = state.loadingOlderMessages,
                onLoadOlder = onLoadOlder,
                sessionId = state.selectedSessionId,
                imageFetcher = imageFetcher,
                modelLabel = modelNameOf,
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(top = HeaderBarHeight + 12.dp),
            )

            ChatTopBar(
                state = state,
                onOpenSidebar = {
                    focusManager.clearFocus()
                    onOpenSidebar()
                },
                onNewChat = { workspaceId ->
                    focusManager.clearFocus()
                    onNewSessionInProject(workspaceId)
                },
                onOpenMore = {
                    focusManager.clearFocus()
                    // 顶部菜单和底部三块浮层互斥，避免两个卡片叠在一起。
                    sendMenuOpen = false
                    goalMenuOpen = false
                    composerMenu = ComposerMenu.NONE
                    headerMoreOpen = true
                },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp),
            )
        }

        // 发送时机菜单的点击外部收起层：放在输入区之前绘制，菜单与输入框都在它上层。
        AnimatedVisibility(
            visible = sendMenuOpen,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(100)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = null, indication = null) {
                        sendMenuOpen = false
                },
            )
        }

        // 目标操作菜单的点击外部收起层：与发送时机菜单同层，菜单/输入框都在它上层。
        AnimatedVisibility(
            visible = goalMenuOpen && currentGoal != null,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(100)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = null, indication = null) {
                        goalMenuOpen = false
                    },
            )
        }

        // 当前对话有待处理的审批/提问时，底部输入框整体换成待处理卡片（底部弹窗）。
        if (sessionPending.isEmpty()) {
            ChatComposerDock(
                backdrop = backdrop,
                value = draft,
                onValueChange = onDraftChange,
                attachments = attachments,
                onPickAttachments = onPickAttachments,
                onRemoveAttachment = onRemoveAttachment,
                onSend = { onSend(draft, SendMessageRequest.MODE_QUEUE) },
                onSendMode = { mode -> onSend(draft, mode) },
                sendMenuOpen = sendMenuOpen,
                onOpenSendMenu = {
                    goalMenuOpen = false
                    sendMenuOpen = !sendMenuOpen
                },
                onDismissSendMenu = { sendMenuOpen = false },
                timelineTree = timelineTree,
                onTimelineClick = {
                    // 进度条与底部浮层互斥；点进度条直接打开右上角「更多」里的时间线看板。
                    sendMenuOpen = false
                    goalMenuOpen = false
                    composerMenu = ComposerMenu.NONE
                    headerMoreOpen = false
                    focusManager.clearFocus()
                    onOpenTimeline()
                },
                todos = todos,
                todoExpanded = todoExpanded,
                onToggleTodo = { todoExpanded = !todoExpanded },
                goal = currentGoal,
                onGoalClick = {
                    // 三个浮层互斥：打开目标菜单前先收起其它菜单。
                    sendMenuOpen = false
                    composerMenu = ComposerMenu.NONE
                    goalMenuOpen = true
                },
                goalMenuOpen = goalMenuOpen && currentGoal != null,
                onDismissGoalMenu = { goalMenuOpen = false },
                goalEditing = goalEditing,
                goalDraft = goalDraft,
                onGoalDraftChange = { goalDraft = it },
                onGoalEdit = {
                    goalMenuOpen = false
                    goalDraft = currentGoal?.objective.orEmpty()
                    goalEditing = true
                },
                onGoalTogglePause = {
                    goalMenuOpen = false
                    if (currentGoal?.isResumable == true) {
                        // 已暂停 / 受阻：直接恢复（可逆，不需要确认）。
                        goalScope.launch { onGoalAction(GoalAction.RESUME, null) }
                    } else {
                        // 进行中：先确认，再停止自动续行。
                        goalConfirm = GoalConfirm.PAUSE
                    }
                },
                onGoalClear = {
                    goalMenuOpen = false
                    goalConfirm = GoalConfirm.CLEAR
                },
                onGoalSave = {
                    val objective = goalDraft.trim()
                    if (objective.isNotEmpty()) {
                        focusManager.clearFocus()
                        goalEditing = false
                        goalDraft = ""
                        goalScope.launch { onGoalAction(GoalAction.EDIT, objective) }
                    }
                },
                onGoalCancel = {
                    focusManager.clearFocus()
                    goalEditing = false
                    goalDraft = ""
                },
                pendingMessages = pendingMessages[state.selectedSessionId].orEmpty(),
                onSendPendingNow = onSendPendingNow,
                onEditPending = onEditPending,
                onDiscardPending = onDiscardPending,
                running = state.running,
                onStop = onStop,
                modelLabel = currentModelLabel,
                effortLabel = currentEffortLabel,
                onModelClick = if (composerToolsReady && modelOptions.isNotEmpty()) {
                    ({
                        goalMenuOpen = false
                        composerMenu = ComposerMenu.MODEL
                    })
                } else {
                    null
                },
                permissionValue = currentPermission,
                onPermissionClick = if (composerToolsReady && permissionOptions.isNotEmpty()) {
                    ({
                        goalMenuOpen = false
                        composerMenu = ComposerMenu.PERMISSION
                    })
                } else {
                    null
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        } else {
            InterventionDock(
                interventions = sessionPending,
                onAllowOnce = onAllowOnce,
                onReject = onReject,
                onAnswerQuestion = onAnswerQuestion,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // 底部安全区与键盘取并集：键盘弹出时卡片上移，收起时避开手势条。
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            )
        }

        // ---- 模型 / 思考强度 / 权限浮层 ------------------------------------
        // 点浮层以外的位置关闭；卡片贴在输入框上方并跟随键盘上移。
        AnimatedVisibility(
            visible = menuVisible,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(100)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                    ) { composerMenu = ComposerMenu.NONE },
            )
        }
        AnimatedVisibility(
            visible = menuVisible,
            enter = slideInVertically(tween(180)) { it / 8 } + fadeIn(tween(140)),
            exit = slideOutVertically(tween(140)) { it / 8 } + fadeOut(tween(100)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars.exclude(WindowInsets.ime))
                .windowInsetsPadding(WindowInsets.ime)
                // 菜单底边到输入区的距离保持不变：投影空间从外层让进内层，卡片位置不动。
                .padding(bottom = 124.dp - PopupShadowRoom),
        ) {
            // 投影空间必须留在动画层内部：淡入/上滑期间内容按边界裁剪，
            // 留白不够时 12dp 投影上下会被切成直边，也就是弹出瞬间那圈黑色截断方框。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(PopupShadowRoom),
                contentAlignment = Alignment.CenterEnd,
            ) {
                when (shownMenu) {
                    ComposerMenu.MODEL -> {
                        val selection = currentSelection
                        ComposerModelMenu(
                            currentModelLabel = currentModelLabel.ifBlank {
                                stringResource(R.string.composer_model)
                            },
                            effortOptions = currentEffortOptions,
                            currentEffort = currentEffort,
                            onSelectEffort = { effort ->
                                if (selection != null) {
                                    onSelectModel(selection.provider, selection.model, effort)
                                    closeMenuAfterSelection(ComposerMenu.MODEL)
                                }
                            },
                            onOpenModelPicker = { composerMenu = ComposerMenu.MODEL_PICKER },
                            teamVisible = teamVisible,
                            teamEnabled = teamEnabled,
                            teamLocked = teamLocked,
                            teamPending = teamPending,
                            onToggleTeam = { enabled -> toggleTeam(enabled) },
                            onShowTeamInfo = {
                                // 和「完全权限」确认一样先收键盘，弹窗才不会被输入法压住。
                                focusManager.clearFocus()
                                composerMenu = ComposerMenu.NONE
                                teamInfoOpen = true
                            },
                        )
                    }

                    ComposerMenu.MODEL_PICKER -> ComposerModelPickerMenu(
                        options = modelOptions,
                        selection = currentSelection?.let {
                            ComposerModelSelection(it.provider, it.model, it.reasoningEffort)
                        },
                        onSelect = { option ->
                            val effort = option.efforts.firstOrNull { it.id == currentEffort }?.id
                                ?: option.defaultEffort
                                ?: option.efforts.firstOrNull()?.id
                            onSelectModel(option.provider, option.model, effort)
                            closeMenuAfterSelection(ComposerMenu.MODEL_PICKER)
                        },
                    )

                    ComposerMenu.PERMISSION -> ComposerPermissionMenu(
                        options = permissionOptions,
                        currentValue = currentPermission,
                        onSelect = { option ->
                            if (option.requiresConfirmation) {
                                // 先收起键盘，让确认弹窗完整居中显示（否则会被键盘压住）。
                                focusManager.clearFocus()
                                composerMenu = ComposerMenu.NONE
                                pendingFullAccess = option
                            } else {
                                onSelectPermission(option.value)
                                closeMenuAfterSelection(ComposerMenu.PERMISSION)
                            }
                        },
                    )

                    ComposerMenu.NONE -> Unit
                }
            }
        }

        // 选择「完全权限」前的风险确认（参考图 6）。
        pendingFullAccess?.let { option ->
            FullAccessConfirmDialog(
                onDismiss = { pendingFullAccess = null },
                onConfirm = {
                    pendingFullAccess = null
                    composerMenu = ComposerMenu.NONE
                    onSelectPermission(option.value)
                },
            )
        }

        // 团队行的 ⓘ：「关于智能体团队协作」说明。
        if (teamInfoOpen) {
            ComposerTeamInfoDialog(onDismiss = { teamInfoOpen = false })
        }

        // 停用团队协作前的确认（对话已经跑过时才走这里）。
        if (pendingTeamDisable) {
            ComposerTeamDisableDialog(
                onDismiss = { pendingTeamDisable = false },
                onConfirm = {
                    pendingTeamDisable = false
                    menuScope.launch { onSetTeamEnabled(false) }
                },
            )
        }

        // 暂停 / 删除目标前的确认框（恢复可逆，不确认直接下发）。
        when (goalConfirm) {
            GoalConfirm.PAUSE -> GoalConfirmDialog(
                title = stringResource(R.string.composer_goal_pause_confirm_title),
                body = stringResource(R.string.composer_goal_pause_confirm_body),
                confirmLabel = stringResource(R.string.composer_goal_pause_confirm_action),
                onDismiss = { goalConfirm = null },
                onConfirm = {
                    goalConfirm = null
                    goalScope.launch { onGoalAction(GoalAction.PAUSE, null) }
                },
            )

            GoalConfirm.CLEAR -> GoalConfirmDialog(
                title = stringResource(R.string.composer_goal_clear_confirm_title),
                body = stringResource(R.string.composer_goal_clear_confirm_body),
                confirmLabel = stringResource(R.string.composer_goal_clear_confirm_action),
                destructive = true,
                onDismiss = { goalConfirm = null },
                onConfirm = {
                    goalConfirm = null
                    goalScope.launch { onGoalAction(GoalAction.CLEAR, null) }
                },
            )

            null -> Unit
        }

        // 「更多」菜单：画在输入区与底部浮层之上，打开时点任意位置先收起；
        // 卡片沿用输入框菜单的样式（22dp 圆角、surface、18dp 投影），贴右上角展开。
        AnimatedVisibility(
            visible = headerMoreOpen,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(100)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(interactionSource = null, indication = null) {
                        focusManager.clearFocus()
                        headerMoreOpen = false
                    },
            )
        }
        AnimatedVisibility(
            visible = headerMoreOpen,
            // 从右上角（「更多」按钮一侧）缩放展开：略微回弹的 spring + 淡入，
            // 收起时更快，避免从按钮下「啪」地弹出一整块内容。
            enter = fadeIn(tween(120)) + scaleIn(
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                initialScale = 0.9f,
                transformOrigin = TransformOrigin(1f, 0f),
            ),
            exit = fadeOut(tween(90)) + scaleOut(
                animationSpec = tween(120),
                targetScale = 0.94f,
                transformOrigin = TransformOrigin(1f, 0f),
            ),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
                // 卡片顶边位置不变：投影空间从外层让进内层。
                .padding(top = HeaderBarHeight + 12.dp + 8.dp - PopupShadowRoom),
        ) {
            Box(modifier = Modifier.padding(PopupShadowRoom)) {
                HeaderMoreMenu(
                    onOpenTeamPanel = {
                        focusManager.clearFocus()
                        headerMoreOpen = false
                        onOpenTeamPanel()
                    },
                    onOpenTimeline = {
                        focusManager.clearFocus()
                        headerMoreOpen = false
                        onOpenTimeline()
                    },
                )
            }
        }

        ModalSidebar(
            open = sidebarOpen,
            onDismiss = onDismissSidebar,
            connection = state.connection,
            projects = state.projects,
            selectedSessionId = state.selectedSessionId,
            discoveredGateways = discoveredGateways,
            onSelectGateway = onSelectGateway,
            onSelectSession = onSelectSession,
            onNewSession = onNewSession,
            onNewSessionInProject = onNewSessionInProject,
            onOpenSettings = onOpenSettings,
            onScan = onOpenScanner,
            pendingSessionIds = pendingSessionIds,
            runningSubagentSessionIds = runningSubagentSessionIds,
        )

        // 右侧团队协作面板：与左侧边栏互斥；点遮罩 / 返回键 / 关闭按钮收起。
        TeamActivityPanel(
            open = teamPanelOpen,
            activity = teamActivity,
            unsupported = teamActivityUnsupported,
            onDismiss = onDismissTeamPanel,
            onOpenSubagent = onOpenSubagent,
        )

        // 右侧时间线看板：从「更多 → 时间线」或输入框进度条打开；任务树 / 报告 / 详情都在面板内。
        TimelinePanel(
            open = timelinePanelOpen,
            timeline = timeline,
            sessionRunning = state.running,
            onDismiss = onDismissTimelinePanel,
        )

        // 子智能体只读对话页：全屏盖住聊天；主聊天的草稿/滚动/选中会话都不受影响。
        subagentPreview?.let { preview ->
            SubagentPreviewScreen(
                preview = preview,
                onBack = onCloseSubagentPreview,
                onRetry = onRetrySubagentPreview,
                workStepDisplay = workStepDisplay,
                workStepCollapseTiming = workStepCollapseTiming,
                workStepFoldedReplies = workStepFoldedReplies,
                translationEnabled = translationEnabled,
                translations = translations,
                onTranslate = onTranslate,
                onRetryTranslate = onRetryTranslate,
                imageFetcher = imageFetcher,
                modelLabel = modelNameOf,
            )
        }
    }
}

/** 顶部三段式导航条的高度：状态栏下方 12dp + 48dp，正好对应时间线的 60dp 顶部留白。 */
private val HeaderBarHeight = 48.dp

/** 「更多」菜单卡的圆角与输入框菜单保持一致（`ComposerMenuCard` 的 22dp）。 */
private val HeaderMenuShape = RoundedCornerShape(22.dp)

/**
 * 顶部三段式导航：左侧边栏入口、中间当前会话信息、右侧「新建对话」与「更多」。
 *
 * 中间只承担展示（对话标题、项目文件夹名、设备在线状态），不接点击；
 * 「新建对话」落在当前会话所属项目的文件夹里；「更多」先把团队协作收回来，
 * 后续新功能继续往这个菜单里加。
 */
@Composable
private fun ChatTopBar(
    state: ChatScreenState,
    onOpenSidebar: () -> Unit,
    onNewChat: (String?) -> Unit,
    onOpenMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentProject = remember(state.projects, state.selectedSessionId) {
        state.projects.firstOrNull { project ->
            project.sessions.any { it.id == state.selectedSessionId }
        }
    }
    // 新建会话还在等成员表追上时，分组里可能还没有它；按会话自带的 workspaceId
    // 反查一次项目，标题和「新建对话」的目标文件夹都不会短暂退回「聊天」。
    val sessionWorkspaceId = state.selectedSession?.workspaceId
    val projectByWorkspace = remember(state.projects, sessionWorkspaceId) {
        state.projects.firstOrNull { it.workspace?.key == sessionWorkspaceId }
    }
    val project = currentProject ?: projectByWorkspace
    // 新建会话要落在当前会话所在项目的文件夹：优先项目分组，其次会话自带的
    // workspaceId（成员表还没追上的窗口期），都没有时交给 repository 走默认工作区。
    val workspaceId = project?.workspace?.key ?: sessionWorkspaceId
    val sessionTitle = state.selectedSession
        ?.let { session ->
            if (session.isBlank) stringResource(R.string.new_chat) else session.displayTitle
        }
        ?: stringResource(R.string.new_chat)
    val folderName = project?.title ?: SessionProject.ORPHAN_TITLE

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SidebarMenuButton(onClick = onOpenSidebar, diameter = HeaderBarHeight)
        Spacer(Modifier.width(8.dp))
        SessionInfoCard(
            title = sessionTitle,
            folderName = folderName,
            connection = state.connection,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        ChatHeaderActions(
            onNewChat = { onNewChat(workspaceId) },
            onOpenMore = onOpenMore,
        )
    }
}

/**
 * 中间信息卡：第一行对话标题，第二行「文件夹 + 设备状态」。
 *
 * 文件夹名占满剩余宽度并按需省略，设备名定宽在右侧，保证窄屏也能同时看到三项。
 */
@Composable
private fun SessionInfoCard(
    title: String,
    folderName: String,
    connection: ConnectionState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.35f

    Row(
        modifier = modifier
            .height(HeaderBarHeight)
            .shadow(
                elevation = 8.dp,
                shape = CircleShape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = 0.14f),
            )
            .clip(CircleShape)
            .background(colorScheme.surface)
            .then(
                if (isDark) {
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                } else {
                    Modifier.border(1.dp, colorScheme.outline.copy(alpha = 0.14f), CircleShape)
                }
            )
            .padding(start = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colorScheme.onSurface,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = MiuixIcons.Regular.Folder,
                    contentDescription = null,
                    tint = colorScheme.onSurfaceVariant.copy(alpha = 0.9f),
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = folderName,
                    color = colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                DeviceStatus(connection = connection)
            }
        }
    }
}

/** 设备状态：显示器图标右下角贴一个状态点，后面跟网关自报的设备名。 */
@Composable
private fun DeviceStatus(
    connection: ConnectionState,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val dotColor = when (connection.phase) {
        ConnectionPhase.CONNECTED -> Color(0xFF34C759)
        ConnectionPhase.CONNECTING, ConnectionPhase.RECONNECTING -> Color(0xFFFF9F0A)
        ConnectionPhase.ERROR -> Color(0xFFFF3B30)
        ConnectionPhase.IDLE -> colorScheme.onSurfaceVariant
    }
    val glyphColor = colorScheme.onSurfaceVariant.copy(alpha = 0.85f)

    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(13.dp)) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val stroke = 1.dp.toPx()
                val screenBottom = size.height * 0.64f
                drawRoundRect(
                    color = glyphColor,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, screenBottom - stroke / 2f),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                    style = Stroke(width = stroke),
                )
                drawLine(
                    color = glyphColor,
                    start = Offset(size.width * 0.24f, size.height * 0.88f),
                    end = Offset(size.width * 0.76f, size.height * 0.88f),
                    strokeWidth = stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 2.dp, y = 2.dp)
                    .size(6.dp)
                    .background(colorScheme.surface, CircleShape)
                    .padding(1.dp)
                    .background(dotColor, CircleShape),
            )
        }
        Spacer(Modifier.width(3.dp))
        Text(
            text = connection.displayName,
            color = colorScheme.onSurface.copy(alpha = 0.92f),
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 78.dp),
        )
    }
}

/**
 * 右侧操作胶囊：铅笔「新建对话」+ 竖点「更多」。
 *
 * 「更多」下拉菜单先放团队协作（原先靠右上连接胶囊打开），后面继续往下加。
 */
@Composable
private fun ChatHeaderActions(
    onNewChat: () -> Unit,
    onOpenMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.35f

    Row(
        modifier = modifier
            .height(HeaderBarHeight)
            .shadow(
                elevation = 8.dp,
                shape = CircleShape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = 0.10f),
                spotColor = Color.Black.copy(alpha = 0.14f),
            )
            .clip(CircleShape)
            .background(colorScheme.surface)
            .then(
                if (isDark) {
                    Modifier.border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape)
                } else {
                    Modifier.border(1.dp, colorScheme.outline.copy(alpha = 0.14f), CircleShape)
                }
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderIconButton(
            iconVector = MiuixIcons.Regular.Edit,
            label = stringResource(R.string.header_new_chat),
            onClick = onNewChat,
            modifier = Modifier
                .width(48.dp)
                .height(HeaderBarHeight),
            iconSize = 19.dp,
        )
        HeaderIconButton(
            iconVector = MiuixIcons.Regular.More,
            label = stringResource(R.string.header_more),
            onClick = onOpenMore,
            modifier = Modifier
                .width(48.dp)
                .height(HeaderBarHeight),
            iconSize = 18.dp,
        )
    }
}

/**
 * 「更多」下拉卡片：和输入框的模型 / 权限菜单共用一套外观（22dp 圆角、surface 背景、
 * 18dp 投影、18dp 横向内边距、15sp 标题）。
 *
 * 行内只保留左侧图标 + 名称（不带说明和右侧箭头），与桌面端会话「更多」菜单一致。
 * 第一项是团队协作（原先靠右上连接胶囊打开），第二项是时间线看板。
 */
@Composable
private fun HeaderMoreMenu(
    onOpenTeamPanel: () -> Unit,
    onOpenTimeline: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme

    Surface(
        modifier = modifier
            .width(236.dp)
            .popupShadow(HeaderMenuShape),
        shape = HeaderMenuShape,
        color = colorScheme.surface,
        contentColor = colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            HeaderMenuRow(
                icon = MiuixIcons.Regular.Community,
                label = stringResource(R.string.header_more_team),
                onClick = onOpenTeamPanel,
            )
            HeaderMenuRow(
                icon = MiuixIcons.Regular.Tasks,
                label = stringResource(R.string.header_more_timeline),
                onClick = onOpenTimeline,
            )
        }
    }
}

/** 「更多」菜单里的一行：左侧 20dp 图标 + 15sp 名称。 */
@Composable
private fun HeaderMenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = label,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            color = colorScheme.onSurface,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


/** 顶部胶囊里的图标按钮：整块可点，只画图标。 */
@Composable
private fun HeaderIconButton(
    iconVector: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 19.dp,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = iconVector,
            contentDescription = null,
            tint = colorScheme.onSurface,
            modifier = Modifier.size(iconSize),
        )
    }
}

private fun lerpToSurface(start: Color, end: Color, fraction: Float): Color {
    val clamped = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * clamped,
        green = start.green + (end.green - start.green) * clamped,
        blue = start.blue + (end.blue - start.blue) * clamped,
        alpha = start.alpha + (end.alpha - start.alpha) * clamped,
    )
}

/**
 * 底部磨砂输入区：大范围包裹输入框，替代原来的投影。
 *
 * 使用 Miuix 的渐进背景模糊，模糊和半透明着色从底部向上淡出；
 * 底栏随着 IME 动画整体上移，与输入框的撑开动画共用同一份 insets。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatComposerDock(
    backdrop: LayerBackdrop,
    value: String,
    onValueChange: (String) -> Unit,
    /** 已选好、等待随下一条消息发送的附件。 */
    attachments: List<ComposerAttachment> = emptyList(),
    onPickAttachments: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onSend: () -> Unit,
    /** running 时用第二条消息引导当前回答：`queue` / `steer`。 */
    onSendMode: (String) -> Unit = { onSend() },
    sendMenuOpen: Boolean = false,
    onOpenSendMenu: () -> Unit = {},
    onDismissSendMenu: () -> Unit = {},
    /** 当前活动任务树（DSH `timeline` 投影）；null 时托盘里没有时间线进度条。 */
    timelineTree: SessionTimelineTree? = null,
    onTimelineClick: () -> Unit = {},
    /** 当前会话的任务清单（DSH `todos` 投影）；空列表时托盘里没有任务卡片。 */
    todos: List<SessionTodo> = emptyList(),
    /** 任务清单是否展开（默认收起成一排，点行切换）。 */
    todoExpanded: Boolean = false,
    onToggleTodo: () -> Unit = {},
    /** 当前会话的进行中目标（complete/子会话已由调用方过滤）；null 时托盘里没有目标卡片。 */
    goal: SessionGoal? = null,
    onGoalClick: () -> Unit = {},
    /** 目标操作菜单是否展开（点托盘卡片打开，点空白/操作后收起）。 */
    goalMenuOpen: Boolean = false,
    onDismissGoalMenu: () -> Unit = {},
    onGoalEdit: () -> Unit = {},
    onGoalTogglePause: () -> Unit = {},
    onGoalClear: () -> Unit = {},
    /** 目标内联编辑态：卡片原地变成输入框（预填当前 objective）。 */
    goalEditing: Boolean = false,
    goalDraft: String = "",
    onGoalDraftChange: (String) -> Unit = {},
    onGoalSave: () -> Unit = {},
    onGoalCancel: () -> Unit = {},
    /** 当前会话的待发送消息（任务完成后发送）；位于输入框下层。 */
    pendingMessages: List<PendingMessage> = emptyList(),
    onSendPendingNow: (String) -> Unit = {},
    onEditPending: (String, String) -> Unit = { _, _ -> },
    onDiscardPending: (String) -> Unit = {},
    running: Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    modelLabel: String = "",
    effortLabel: String? = null,
    onModelClick: (() -> Unit)? = null,
    permissionValue: String? = null,
    onPermissionClick: (() -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.35f
    val frostTint = if (isDark) {
        Color.White.copy(alpha = 0.10f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.ime)
            .progressiveTextureBlur(
                backdrop = backdrop,
                shape = RectangleShape,
                blurRadius = 30f,
                gradient = ProgressiveBlur.Bottom,
                colors = BlurDefaults.blurColors(
                    blendColors = listOf(BlendColorEntry(frostTint)),
                ),
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 键盘弹起时不再额外叠加导航栏高度，键盘收起时磨砂区延伸到屏幕底部。
                .windowInsetsPadding(
                    WindowInsets.navigationBars.exclude(WindowInsets.ime)
                )
                .padding(top = 28.dp, bottom = 14.dp)
        ) {
            // 目标操作菜单（点托盘里的卡片弹出）：与发送时机菜单同一层、都在输入框上方。
            AnimatedVisibility(
                visible = goalMenuOpen && goal != null,
                enter = fadeIn(tween(120)) + slideInVertically(tween(160)) { it / 6 },
                exit = fadeOut(tween(90)) + slideOutVertically(tween(120)) { it / 6 },
            ) {
                if (goal != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 同样给投影留空间：这两个菜单也走淡入/上滑动画。
                            .padding(PopupShadowRoom),
                        contentAlignment = Alignment.Center,
                    ) {
                        GoalActionMenu(
                            goal = goal,
                            onEdit = onGoalEdit,
                            onTogglePause = onGoalTogglePause,
                            onClear = onGoalClear,
                        )
                    }
                }
            }
            // 运行中发第二条消息前先选「立即发送 / 回答完成后追加」——两条都会被 AI 看到，
            // 区别只在时机：steer 立刻插进当前回答，queue 等这一轮跑完再发。
            AnimatedVisibility(
                visible = sendMenuOpen,
                enter = fadeIn(tween(120)) + slideInVertically(tween(160)) { it / 6 },
                exit = fadeOut(tween(90)) + slideOutVertically(tween(120)) { it / 6 },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(PopupShadowRoom),
                    contentAlignment = Alignment.Center,
                ) {
                    ComposerSendModeMenu(
                        onSendNow = {
                            onDismissSendMenu()
                            onSendMode(SendMessageRequest.MODE_STEER)
                        },
                        onSendAfter = {
                            onDismissSendMenu()
                            onSendMode(SendMessageRequest.MODE_QUEUE)
                        },
                    )
                }
            }
            // 输入框背后的通用托盘：时间线进度条 → 任务清单 → 目标卡片 → 待发送消息。
            val tray: ComposerTrayContent? = if (
                timelineTree != null || todos.isNotEmpty() || goal != null || pendingMessages.isNotEmpty()
            ) {
                {
                    if (timelineTree != null) {
                        TimelineProgressCard(
                            tree = timelineTree,
                            onClick = onTimelineClick,
                        )
                    }
                    if (todos.isNotEmpty()) {
                        TodoCard(
                            todos = todos,
                            expanded = todoExpanded,
                            onToggle = onToggleTodo,
                        )
                    }
                    if (goal != null) {
                        if (goalEditing) {
                            GoalEditCard(
                                objective = goalDraft,
                                onObjectiveChange = onGoalDraftChange,
                                onSave = onGoalSave,
                                onCancel = onGoalCancel,
                            )
                        } else {
                            GoalCard(goal = goal, onClick = onGoalClick)
                        }
                    }
                    pendingMessages.forEach { pending ->
                        PendingMessageCard(
                            pending = pending,
                            onSendNow = { onSendPendingNow(pending.id) },
                            onEdit = { onEditPending(pending.id, pending.text) },
                            onDelete = { onDiscardPending(pending.id) },
                        )
                    }
                }
            } else {
                null
            }
            ChatComposer(
                value = value,
                onValueChange = onValueChange,
                tray = tray,
                attachments = attachments,
                onPickAttachments = onPickAttachments,
                onRemoveAttachment = onRemoveAttachment,
                onSend = onSend,
                running = running,
                onStop = onStop,
                onOpenSendMenu = onOpenSendMenu,
                modelLabel = modelLabel,
                effortLabel = effortLabel,
                onModelClick = onModelClick,
                permissionValue = permissionValue,
                onPermissionClick = onPermissionClick,
            )
        }
    }
}

/**
 * 底部输入框胶囊。
 *
 * 空草稿时宽度由 IME 动画进度驱动：键盘上升时胶囊同步向两侧撑开，键盘下降时同步收窄，
 * 与系统键盘动画逐帧对齐，而不是等升降结束再跳变；有草稿时宽度直接切到对应端点，
 * 不逐帧重排文字（否则多行草稿会像打字机一样一个字一个字跳）。高度随多行输入自然增长。
 *
 * 右侧是发送/停止按钮：running 时显示停止（打断当前 turn），否则显示发送。
 * 有草稿时发送键独占底部一排，文字全部留在它上方，点选文字不会误触发送。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    expandedOverride: Boolean? = null,
    /** 输入框背后托盘里的内容；null 时托盘收回输入框背后。 */
    tray: ComposerTrayContent? = null,
    /** 已选好、等待随下一条消息发送的附件。 */
    attachments: List<ComposerAttachment> = emptyList(),
    /** 操作行左侧「+」：打开系统文件选择器。 */
    onPickAttachments: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onSend: (() -> Unit)? = null,
    running: Boolean = false,
    onStop: (() -> Unit)? = null,
    /** running 且有草稿时点发送按钮：弹出发送模式菜单。 */
    onOpenSendMenu: (() -> Unit)? = null,
    modelLabel: String = "",
    effortLabel: String? = null,
    onModelClick: (() -> Unit)? = null,
    permissionValue: String? = null,
    onPermissionClick: (() -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeAnimationTarget = WindowInsets.imeAnimationTarget

    // 键盘是否在屏幕上（收起动画一开始就会变 false，用它清焦点）。
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    var keyboardWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            keyboardWasVisible = true
            return@LaunchedEffect
        }
        if (!keyboardWasVisible) return@LaunchedEffect
        keyboardWasVisible = false
        if (!focused) return@LaunchedEffect
        // 收起动画走完时焦点还在输入框上有两种可能：
        // 1) 用户用返回键/手势收起键盘：需要清焦点，否则光标一直亮着、再点也不会弹键盘；
        // 2) 收起途中又点回输入框、键盘正要重新弹出：这时清焦点会把刚发起的弹出掐掉，
        //    键盘先弹一半又掉回去，看起来就是上下两段动画在打架（抽搐）。
        // 先等一个键盘动画周期再决定：期间键盘若重新出现，本协程会被取消，焦点保持不动。
        kotlinx.coroutines.delay(ComposerImeFocusGraceMs)
        if (shouldReleaseComposerFocus(focused, imeVisible, imeAnimationTarget.getBottom(density))) {
            focusManager.clearFocus()
        }
    }

    // 0..1 的展开进度直接取「当前键盘高度 / 键盘完全展开高度」。
    // 不用 imeAnimationSource/imeAnimationTarget 做区间映射：键盘收起动画的
    // target 会变成 0，区间退化时中间帧会被算成 0，卡片先掉下去再弹回来。
    // 这里在键盘可见期间记住完全展开高度，收起时一直用它做分母。
    var imeFullHeight by remember { mutableStateOf(0f) }
    SideEffect {
        val height = maxOf(
            imeInsets.getBottom(density),
            imeAnimationTarget.getBottom(density),
        ).toFloat()
        if (imeVisible && height > imeFullHeight) imeFullHeight = height
    }
    val imeFraction by remember(imeInsets, imeAnimationTarget, imeFullHeight, density) {
        derivedStateOf {
            val current = imeInsets.getBottom(density).toFloat()
            val target = imeAnimationTarget.getBottom(density).toFloat()
            val denominator = if (target > 0f) target else imeFullHeight
            if (denominator <= 1f) 0f else (current / denominator).coerceIn(0f, 1f)
        }
    }

    // ---- 展开进度：整个「胶囊 → 卡片」的形变共用同一个 0..1 进度 ----------
    // 有软键盘时只跟键盘高度走：键盘开始上移的同帧卡片开始形变，键盘到位同帧到 1；
    // 收起时随键盘回落同步收完（不会有回弹）。
    // 收起途中又点回输入框时，键盘回升期间进度只升不降（见 [composerMorphOnReversal]）。
    // 键盘迟迟不出现（硬件键盘/预览）才退回本地 220ms 补间，保证操作行仍可用。
    val fallbackFraction by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "composerFallback",
    )
    var fallbackActive by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused) {
            // 只有「从来没出现过软键盘」的输入环境（硬件键盘/预览）才用本地补间：
            // 等 400ms 仍没有 IME 高度才启用，避免和刚起来的键盘动画抢同一段过渡
            // （抢的结果就是先弹开、再掉回去的「回弹」）。
            kotlinx.coroutines.delay(400)
            if (imeFullHeight <= 0f) fallbackActive = true
        } else {
            fallbackActive = false
        }
    }
    // 只要键盘动画在跑，就彻底让 IME 驱动，禁止本地补间插手（否则结束时会回弹）。
    if (imeFraction > 0f && fallbackActive) {
        SideEffect { fallbackActive = false }
    }
    // 上一帧的进度：只用于判断「键盘正在回升时进度是否在倒退」，是普通字段，不参与重组。
    val lastMorph = remember { floatArrayOf(0f) }
    val previousMorph = lastMorph[0]
    val rawMorph = when {
        imeFraction > 0f -> imeFraction
        fallbackActive -> fallbackFraction
        else -> 0f
    }
    val morph = expandedOverride?.let { if (it) 1f else 0f }
        ?: composerMorphOnReversal(
            raw = rawMorph,
            previous = previousMorph,
            imeBottom = imeInsets.getBottom(density),
            imeTargetBottom = imeAnimationTarget.getBottom(density),
        )
    lastMorph[0] = morph

    val hasDraft = value.isNotEmpty()
    // 宽度始终跟 morph 逐帧同步：有无草稿都是「胶囊 → 卡片」同一条连续曲线一起变化，
    // 不再对有草稿的情况做「方向确认后直接跳到终点」的特殊处理。
    val widthMorph = morph

    // 发送键独占底部一排：有草稿时这一行常驻，文字全部留在它上方，点选文字时不会误触发送；
    // 草稿清空后行高补间回落到 0，发送键滑回空胶囊正中。
    val draftRowFraction by animateFloatAsState(
        targetValue = if (hasDraft) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "composerDraftRow",
    )
    val rowProgress = maxOf(morph, draftRowFraction)

    // 宽度、左右留白、底行高度、文字可用宽度全部由同一组成长进度驱动。
    val sideInset = ComposerSideInsetCollapsed +
        (ComposerSideInsetExpanded - ComposerSideInsetCollapsed) * widthMorph
    val horizontalStart = 20.dp + (14.dp - 20.dp) * widthMorph
    // 发送键独占一排时不再挤占文字宽度；空草稿时按钮与文字同一排，右侧要给按钮留位置。
    val textEndInset = if (hasDraft) 8.dp else 44.dp + (8.dp - 44.dp) * widthMorph
    val bottomInset = 4.dp + 2.dp * morph
    val controlsHeight = 36.dp * rowProgress

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = sideInset)
    ) {
      ComposerTrayHost(tray = tray, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(ComposerShape)
                .background(colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = colorScheme.outline.copy(alpha = 0.22f),
                    shape = ComposerShape,
                )
                .heightIn(min = ComposerHeight)
                .padding(start = horizontalStart, end = 8.dp, top = 4.dp, bottom = bottomInset),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 待发送附件条：只在有附件时出现，没选文件时输入框高度与原来完全一致。
                if (attachments.isNotEmpty()) {
                    ComposerAttachmentRail(
                        attachments = attachments,
                        onRemove = onRemoveAttachment,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 6.dp, end = 6.dp, top = 6.dp),
                    )
                }
                // 输入行始终在同一个组合位置：形变过程中不会重建 BasicTextField，焦点不丢。
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ComposerTextField(
                        value = value,
                        onValueChange = onValueChange,
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 6.dp, end = textEndInset, top = 8.dp, bottom = 8.dp),
                    )
                }

                // 底部操作行：有草稿时这一排在收起态也保留，作为发送键独占的一排；
                // 展开时高度随进度长到 36dp，左侧操作（附件/权限/模型）同步淡入。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(controlsHeight)
                        .clipToBounds(),
                ) {
                    // alpha = 0 的组件仍然能被点到：展开进度归零后直接不组合左侧操作，
                    // 否则收起态看不见的按钮会吃掉点击（也会留在无障碍树里）。
                    if (morph > 0f) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .graphicsLayer { alpha = morph }
                                .padding(end = 44.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ComposerAttachButton(onClick = onPickAttachments)
                            if (onPermissionClick != null) {
                                ComposerPermissionButton(
                                    currentValue = permissionValue,
                                    onClick = onPermissionClick,
                                )
                            } else {
                                Spacer(Modifier.width(6.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            if (onModelClick != null && modelLabel.isNotBlank()) {
                                ComposerModelChip(
                                    modelLabel = modelLabel,
                                    effortLabel = effortLabel,
                                    onClick = onModelClick,
                                )
                            }
                        }
                    }
                }
            }

            // 发送键落在底部操作行里（见 [composerActionVerticalFraction]）：
            // 有草稿时这一行常驻，发送键独站一排、文字全在它上方，点选文字不会误触发送；
            // 空草稿时随展开进度从胶囊正中滑到底部操作行。
            // 用自定义 Alignment 而不是 BottomEnd，两个状态之间连续插值不跳变。
            ComposerActionButton(
                running = running,
                // 只有附件没有文字也能发：文件本身就是这条消息的内容。
                canSend = value.isNotBlank() || attachments.isNotEmpty(),
                onSend = onSend,
                onStop = onStop,
                onOpenSendMenu = onOpenSendMenu,
                modifier = Modifier.align(
                    ComposerActionAlignment(
                        verticalFraction = composerActionVerticalFraction(rowProgress),
                    )
                ),
            )
        }
      }
    }
}

/** 输入框本体：空内容时显示占位提示。 */
@Composable
private fun ComposerTextField(
    value: String,
    onValueChange: (String) -> Unit,
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        textStyle = ComposerTextStyle.copy(color = colorScheme.onSurface),
        cursorBrush = SolidColor(colorScheme.primary),
        maxLines = 5,
        interactionSource = interactionSource,
        decorationBox = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = stringResource(R.string.composer_hint),
                        style = ComposerTextStyle.copy(color = colorScheme.onSurfaceVariant),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}

/**
 * 发送键的纵向落点：0f = 顶、0.5f = 内容区正中、1f = 底。
 *
 * Box 传给 [Alignment.align] 的 `space` 是内容区可用尺寸，`size` 是按钮自身尺寸，
 * 所以 (space.height - size.height) * fraction 就是按钮上沿的偏移。
 * 空草稿收起时内容区上下留白对称（各 4dp），0.5f 正好等于胶囊正中；
 * 展开态内容区下方多出一条操作行，1f 让它和操作行同中线；有草稿时收起也保留这条行，
 * 1f 让发送键正好落在这排里，不再和上方文字挤在同一横排。
 */
private class ComposerActionAlignment(
    private val verticalFraction: Float,
) : Alignment {
    override fun align(
        size: IntSize,
        space: IntSize,
        layoutDirection: LayoutDirection,
    ): IntOffset = IntOffset(
        x = space.width - size.width,
        y = ((space.height - size.height) * verticalFraction).roundToInt(),
    )
}

/** 胶囊右侧的发送/停止按钮：主题色 Back 图标 / 红色方块。 */
@Composable
private fun ComposerActionButton(
    running: Boolean,
    canSend: Boolean,
    onSend: (() -> Unit)?,
    onStop: (() -> Unit)?,
    onOpenSendMenu: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    // 运行中且输入框有草稿 = 要再发一条消息（先选立即/追加）；运行中且没草稿 = 停止本轮。
    val stopping = running && !canSend
    val active = running || canSend
    val background = when {
        stopping -> Color(0xFFFF3B30)
        canSend -> colorScheme.primary
        else -> colorScheme.surfaceVariant.copy(alpha = 0.8f)
    }
    val label = if (stopping) {
        stringResource(R.string.gateway_stop)
    } else {
        stringResource(R.string.gateway_send)
    }

    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(
                enabled = active,
                role = Role.Button,
                onClickLabel = label,
                onClick = {
                    when {
                        stopping -> onStop?.invoke()
                        running -> onOpenSendMenu?.invoke()
                        else -> onSend?.invoke()
                    }
                },
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (stopping) {
            Text(
                text = "■",
                color = if (active) Color.White else colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            // 发送键：Miuix 的 Back 图标（返回箭头）顺时针旋转 90° 变成向上箭头，即发送样式。
            Icon(
                imageVector = MiuixIcons.Regular.Back,
                contentDescription = null,
                tint = if (active) Color.White else colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(90f),
            )
        }
    }
}

// ---- 目录 → 输入框 UI 模型映射 -------------------------------------------

/** 把 DSH 模型目录映射成输入框菜单需要的 UI 模型（厂商名、思考强度本地化）。 */
@Composable
private fun composerModelOptions(catalog: ModelCatalog): List<ComposerModelOption> =
    catalog.groups.flatMap { group ->
        val providerLabel = when (group.id) {
            "deepseek-official" -> stringResource(R.string.composer_provider_deepseek_official)
            "deepseek-account" -> stringResource(R.string.composer_provider_deepseek_account)
            else -> group.displayName
        }
        group.models.map { model ->
            ComposerModelOption(
                provider = group.id,
                providerLabel = providerLabel,
                model = model.modelId,
                label = model.displayName,
                description = model.displayDescription,
                efforts = composerEffortOptions(model.efforts),
                defaultEffort = model.defaultEffort,
            )
        }
    }

/** 思考强度选项：已知 id 用中文（低/高/Max…），未知 id 用目录里的名字。 */
@Composable
private fun composerEffortOptions(efforts: List<ReasoningEffort>): List<ComposerEffortOption> =
    efforts.map { effort ->
        ComposerEffortOption(
            id = effort.id,
            label = effortLabel(effort),
            description = effort.description,
        )
    }

@Composable
private fun effortLabel(effort: ReasoningEffort): String = when (effort.id.lowercase()) {
    "off" -> stringResource(R.string.composer_effort_off)
    "minimal" -> stringResource(R.string.composer_effort_minimal)
    "low" -> stringResource(R.string.composer_effort_low)
    "medium" -> stringResource(R.string.composer_effort_medium)
    "high" -> stringResource(R.string.composer_effort_high)
    "max" -> stringResource(R.string.composer_effort_max)
    else -> effort.displayName
}

/** 当前强度 id 不在模型目录里时的兜底标签。 */
@Composable
private fun effortDisplayName(id: String): String = when (id.lowercase()) {
    "off" -> stringResource(R.string.composer_effort_off)
    "minimal" -> stringResource(R.string.composer_effort_minimal)
    "low" -> stringResource(R.string.composer_effort_low)
    "medium" -> stringResource(R.string.composer_effort_medium)
    "high" -> stringResource(R.string.composer_effort_high)
    "max" -> stringResource(R.string.composer_effort_max)
    else -> id
}

/** 权限档位：DSH 内置 3 档用中文，目录里的自定义档位用 host 给的标签。 */
@Composable
private fun composerPermissionOptions(catalog: PermissionCatalog): List<ComposerPermissionOption> =
    catalog.options.map { option ->
        ComposerPermissionOption(
            value = option.value,
            label = permissionLabel(option),
            description = permissionDescription(option),
        )
    }

@Composable
private fun permissionLabel(option: PermissionOption): String = when (option.value) {
    PERMISSION_READ_ONLY -> stringResource(R.string.composer_permission_read_only)
    PERMISSION_WORKSPACE_WRITE -> stringResource(R.string.composer_permission_workspace_write)
    PERMISSION_FULL_ACCESS -> stringResource(R.string.composer_permission_full_access)
    PERMISSION_AUTO, PERMISSION_AUTO_REVIEW -> stringResource(R.string.composer_permission_auto)
    else -> option.displayName
}

@Composable
private fun permissionDescription(option: PermissionOption): String? = when (option.value) {
    PERMISSION_READ_ONLY -> stringResource(R.string.composer_permission_read_only_desc)
    PERMISSION_WORKSPACE_WRITE -> stringResource(R.string.composer_permission_workspace_write_desc)
    PERMISSION_FULL_ACCESS -> stringResource(R.string.composer_permission_full_access_desc)
    PERMISSION_AUTO, PERMISSION_AUTO_REVIEW -> stringResource(R.string.composer_permission_auto_desc)
    else -> option.description
}

/** 是否 MIUI / HyperOS：「气泡通知」与「后台弹出界面」都是 MIUI 专属页面。 */
private fun isMiuiDevice(): Boolean = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

/** Android 13+ 需要 POST_NOTIFICATIONS 权限；更早版本默认允许。 */
private fun isNotificationPermissionGranted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
}


/** 设备列表：把当前连接（可能来自 mDNS / 深链）补进最近列表，避免当前设备不显示。 */
private fun mergeSettingsDevices(
    recent: List<GatewaySettings.RecentGateway>,
    connection: ConnectionState,
): List<GatewaySettings.RecentGateway> {
    val endpoint = connection.endpoint ?: return recent
    val current = GatewayEndpoint.normalizeBaseUrl(endpoint.baseUrl) ?: endpoint.baseUrl
    val exists = recent.any { device ->
        (GatewayEndpoint.normalizeBaseUrl(device.baseUrl) ?: device.baseUrl) == current
    }
    return if (exists) {
        recent
    } else {
        listOf(GatewaySettings.RecentGateway(endpoint.baseUrl, endpoint.name)) + recent
    }
}

@Preview(name = "Chat screen", showBackground = true, widthDp = 393, heightDp = 851)
@Composable
private fun ChatScreenPreview() {
    AreYouOKTheme {
        ChatScreenContent(
            state = ChatScreenState(),
            draft = "",
            onDraftChange = {},
            onSend = { _, _ -> },
            onStop = {},
            onOpenSidebar = {},
            sidebarOpen = false,
            onDismissSidebar = {},
            onSelectSession = {},
            onNewSession = {},
            onOpenSettings = {},
            onAllowOnce = {},
            onReject = {},
            onAnswerQuestion = { _, _ -> },
        )
    }
}

@Preview(name = "Composer focused", showBackground = true, widthDp = 393, heightDp = 200)
@Composable
private fun ComposerExpandedPreview() {
    AreYouOKTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.BottomCenter,
        ) {
            ChatComposer(
                value = "",
                onValueChange = {},
                expandedOverride = true,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}
