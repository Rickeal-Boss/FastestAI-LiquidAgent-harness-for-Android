package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.agent.approval.ToolApprovalDecision
import com.rickeal.liquidharness.core.agent.skill.SkillMention
import com.rickeal.liquidharness.core.design.GlassButton
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.GlassPresetOverride
import com.rickeal.liquidharness.core.design.GlassTextField
import com.rickeal.liquidharness.core.design.GlassScaffold
import com.rickeal.liquidharness.core.design.LiquidDialog
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalGlassConfig
import com.rickeal.liquidharness.core.design.liquid.backdrops.layerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.rememberLayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.effects.ProgressiveVeil
import com.rickeal.liquidharness.core.design.liquid.effects.ProgressiveVeilDefaults
import com.rickeal.liquidharness.core.model.AgentMode
import com.rickeal.liquidharness.core.chat.ChatStatus
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.chat.waitingSeconds
import kotlinx.coroutines.delay

/**
 * 对话页。**无状态 + 回调**：状态由 [ChatUiState] 传入，交互走回调 ⇒ Preview 与 UI 测试
 * 都不需要 ViewModel / 网络。骨架 = [GlassScaffold]：顶栏 → 列表 → 输入区，状态卡走
 * snackbar 槽浮在输入区上方。
 *
 * @param onNewConversation 非空才渲染「新对话」入口（null = 宿主不提供，不摆点了没反应的图标）。
 * @param onResolveApproval 授权卡三个键；「本会话」= **这段对话**（跨 run，只有新对话才清空）。
 *   本屏只把点击送出去 —— 裁决语义与回传通道都在内核侧。
 * @param onCompressContext 手动压缩入口；本屏只负责「二次确认」（压缩有不可忽视的前缀代价）。
 * @param onUndoCompress 撤销压缩（清空切点）。null = 只读展示。
 * @param onOpenSandbox 顶栏沙箱出口（W91：主页放文件出口，设置入口只剩空态里的「去设置」）。
 */
@Composable
fun ChatScreen(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissError: () -> Unit,
    onResolveApproval: (Int, String, ToolApprovalDecision) -> Unit,
    modifier: Modifier = Modifier,
    onNewConversation: (() -> Unit)? = null,
    onOpenDrawer: (() -> Unit)? = null,
    onOpenSandbox: (() -> Unit)? = null,
    onPickImage: (() -> Unit)? = null,
    onPickText: (() -> Unit)? = null,
    onRemoveAttachment: ((String) -> Unit)? = null,
    onCompressContext: ((String) -> Unit)? = null,
    onUndoCompress: (() -> Unit)? = null,
    /** W8：定稿气泡 Markdown 渲染开关（由 AppNavHost 从 DataStore 读入，不进 ChatUiState）。 */
    renderMarkdown: Boolean = false,
    /** W8（NEW-D）：端点未声明图片输入 ⇒ 输入栏保留禁用态入口（点击无操作 + 无障碍原因）。 */
    imageInputLocked: Boolean = false,
    /** W16 后用户追加：可被 `@`/`/` 引用的 skill 名（AppNavHost 从 ChatViewModel.skillNames 读入）。 */
    skillNames: List<String> = emptyList(),
    /** W99：会话模式切换（Ask / Plan / Agent）。null = 宿主不提供该能力，不渲染参数入口。 */
    onModeChange: ((AgentMode) -> Unit)? = null,
    /** W100/批D：提示词模板保存（空串 = 恢复默认）。null = 宿主不提供能力，不出「对话参数」入口。 */
    onSaveTemplate: ((String) -> Unit)? = null,
    /** W100/批D：设置里的默认模板（参数页的编辑对象，由 AppNavHost 从 DataStore 读入）。 */
    templateDraft: String = "",
    /** W100/Q1-2：新对话默认模式（`SettingsRepository.agentMode`）与其唯一写入口。 */
    defaultMode: AgentMode = AgentMode.AGENT,
    onSetDefaultMode: ((AgentMode) -> Unit)? = null,
    /** W110 批4：从当前对话分支。null = 宿主不提供该能力。 */
    onBranchConversation: (() -> Unit)? = null,
    /** W123：回到父对话（单向门收口）。null = 无可回退父对话 ⇒ 不渲染菜单项。 */
    onReturnToParent: (() -> Unit)? = null,
    /** W126 批B：模型端点抽屉入口（输入栏下角徽标）。null = 宿主不提供，不渲染徽标。 */
    onOpenEndpointPicker: (() -> Unit)? = null,
) {
    // 两个弹层开关都是纯 UI 状态（不进 ChatUiState），不影响任何业务判定。
    var confirmCompress by remember { mutableStateOf(false) }
    var showParams by remember { mutableStateOf(false) }
    val openParams: (() -> Unit)? =
        if (onModeChange != null && onSaveTemplate != null) { { showParams = true } } else null
    GlassScaffold(
        modifier = modifier,
        topBar = {
            ChatTopBar(
                title = stringResource(R.string.chat_title),
                subtitle = state.endpointLabel ?: stringResource(R.string.chat_subtitle_empty),
                isStreaming = state.isStreaming,
                round = state.round,
                maxRounds = state.maxRounds,
                onNewConversation = onNewConversation,
                onOpenDrawer = onOpenDrawer,
                onOpenSandbox = onOpenSandbox,
                // 入口非空才渲染菜单项；点击只开确认框，压缩在确认之后。
                onCompressContext = onCompressContext?.let { { confirmCompress = true } },
                compressEnabled = !state.isStreaming,
                onOpenParams = openParams,
                onBranch = onBranchConversation,
                onReturnToParent = onReturnToParent,
            )
        },
        bottomBar = {
            ChatBottomSlot(
                state = state,
                onInputChange = onInputChange,
                onSend = onSend,
                onStop = onStop,
                onPickImage = onPickImage,
                onPickText = onPickText,
                onRemoveAttachment = onRemoveAttachment,
                renderMarkdown = renderMarkdown,
                imageInputLocked = imageInputLocked,
                skillNames = skillNames,
                onOpenEndpointPicker = onOpenEndpointPicker,
            )
        },
        snackbarHost = {
            ChatStatusColumn(
                state = state,
                onDismissError = onDismissError,
                onDecision = onResolveApproval,
                onStopRun = onStop, // W123/B10：审批卡「停止运行」与底栏停止同一入口（底栏键被卡盖住）
            )
        },
    ) { _ ->
        // GlassScaffold 的 padding 只带「悬浮页签占位」；本屏没有页签，
        // 内容由 Column 的 weight 撑满，故不透传（旧仓同一处置）。
        ChatVeiledMessageList(
            state = state,
            onOpenSettings = onOpenSettings,
            onUndoCompress = onUndoCompress,
            renderMarkdown = renderMarkdown,
        )
    }

    CompressConfirmDialogHost(
        visible = confirmCompress,
        onCompressContext = onCompressContext,
        onDismiss = { confirmCompress = false },
    )

    // W100/批D：模式轴 + 提示词模板的二级页（挂载抽到独立 composable，守 G11 方法体积）。
    ChatParamsSheetHost(
        visible = showParams,
        state = state,
        onModeChange = onModeChange,
        onSaveTemplate = onSaveTemplate,
        templateDraft = templateDraft,
        defaultMode = defaultMode,
        onSetDefaultMode = onSetDefaultMode,
        onDismiss = { showParams = false },
    )
}

/**
 * 消息列表 + 顶栏下缘的渐进式微模糊遮盖（W125 批2 / ⑨⑪；抽成独立 composable 守 G11 单方法 120 行）。
 *
 * 背景源必须是**消息列表自己**的 `LayerBackdrop`：`LocalBackdrop` 只录壁纸，而本仓默认壁纸是纯色
 * （`GlassWallpaper` 只画 `solidColor`），只模糊壁纸等于什么都看不见。
 *
 * 遮盖带是 Box 里的**叠加兄弟**（`align(TopCenter)`），不改布局、不把列表顶下去；状态栏 inset 已由
 * `ChatTopBar` 的 `statusBarsPadding()` 吸收 ⇒ 遮盖带起点 = 内容区顶边 = 顶栏玻璃下缘，它自己不再吃 inset。
 *
 * ## 面积守卫（W125 批2 收口，主理人裁决）
 *
 * 真正的成本不是遮盖带（≈10 万 px²）而是**内容录制层**（视口全尺寸，1080×1800 ≈ 194 万 px²、平板
 * 2560×1600 ≈ 410 万 px² 超 `GlassLayerBudget` 上限）。`layerBackdrop` 本身**没有**预算守卫，故这里
 * 把「录制层」与「遮盖带」**同门**：`veilOn` 为假时两者都不发射 ⇒ 回到批2 之前的零额外图层成本。
 * 尺寸未知（`onSizeChanged` 尚未回调）时 [veilBudgetAllows] 返回 false ⇒ 宁可不画，也不在未知尺寸下开层。
 */
@Composable
private fun ChatVeiledMessageList(
    state: ChatUiState,
    onOpenSettings: () -> Unit,
    onUndoCompress: (() -> Unit)?,
    renderMarkdown: Boolean,
) {
    val contentBackdrop = rememberLayerBackdrop()
    var contentSize by remember { mutableStateOf(IntSize.Zero) }
    // 沿用现役降级路径（设置页「背景模糊」开关），不新造 IME 专用开关；再与面积守卫同门。
    val veilOn = LocalGlassConfig.current.enableBackdropBlur && veilBudgetAllows(contentSize)
    Box(modifier = Modifier.fillMaxSize().onSizeChanged { contentSize = it }) {
        ChatMessageList(
            bubbles = state.bubbles,
            streaming = state.streaming,
            toolTraces = state.toolTraces,
            isStreaming = state.isStreaming,
            hasEndpoint = state.endpointLabel != null,
            onOpenSettings = onOpenSettings,
            compression = state.compression,
            onUndoCompress = onUndoCompress,
            renderMarkdown = renderMarkdown,
            modifier = if (veilOn) Modifier.layerBackdrop(contentBackdrop) else Modifier,
        )
        // W126 批D：veil 参数族随玻璃预设档乘算（blurK / alphaK；VeilHeight 是几何不乘）。
        // BALANCED 全 1.0 = W125 标定值零回归；档位写 GlassPresetOverride（设置页双写）。
        val veilPreset = GlassPresetOverride.preset
        ProgressiveVeil(
            modifier = Modifier.align(Alignment.TopCenter),
            backdrop = contentBackdrop,
            tint = LocalGlassColors.current.glassTint,
            blurMax = ProgressiveVeilDefaults.BlurMax * veilPreset.blurK,
            tintAlpha = ProgressiveVeilDefaults.TintAlpha * veilPreset.alphaK,
            enabled = veilOn,
        )
    }
}

/**
 * 内容录制层是否仍在玻璃图层预算内。
 *
 * **镜像自 `core-design-liquid` 的 `GlassLayerBudget`**（`MAX_DIMENSION_PX = 4096` /
 * `MAX_AREA_PX = 4_000_000L` / `allows(widthPx, heightPx)`）—— 它是 `internal object`，feature-chat
 * 调不到；而 `core-design-liquid` 只剩 4 行余量（4396/4400）故本波不在那里加 public 访问器，改在此处
 * 镜像。⚠️ 两处数值必须**手工同源**，改任一侧必须同步另一侧。
 *
 * 与 `GlassLayerBudget.allows` 的**唯一刻意偏离**：零 / 未知尺寸返回 **false**（`allows` 返回 true，
 * 为的是不让展开动画首帧闪一次降级形态）。这里必须反过来 —— 首帧尺寸未知时**宁可不画雾化带**，也不在
 * 未知尺寸下开一个可能超预算的全视口录制层。超预算同样是降级（不发射），不是崩溃。
 */
private fun veilBudgetAllows(size: IntSize): Boolean {
    if (size.width <= 0 || size.height <= 0) return false
    if (size.width > 4096 || size.height > 4096) return false
    return size.width.toLong() * size.height.toLong() <= 4_000_000L
}

/**
 * 对话参数二级页挂载点（抽方法守 G11：「宿主给没给能力」与开关映射是纯 UI 逻辑）。
 */
@Composable
private fun ChatParamsSheetHost(
    visible: Boolean,
    state: ChatUiState,
    onModeChange: ((AgentMode) -> Unit)?,
    onSaveTemplate: ((String) -> Unit)?,
    templateDraft: String,
    defaultMode: AgentMode,
    onSetDefaultMode: ((AgentMode) -> Unit)?,
    onDismiss: () -> Unit,
) {
    if (onModeChange == null || onSaveTemplate == null) return
    ChatParamsSheet(
        visible = visible,
        mode = state.mode,
        modeEnabled = !state.isStreaming,
        onPickMode = onModeChange,
        templateDraft = templateDraft,
        onSaveTemplate = onSaveTemplate,
        defaultMode = defaultMode,
        onSetDefaultMode = onSetDefaultMode,
        onDismiss = onDismiss,
    )
}

/** 压缩确认框挂载点（抽方法守 G11：「是否渲染」与「确认后清标记」是纯 UI 逻辑）。 */
@Composable
private fun CompressConfirmDialogHost(
    visible: Boolean,
    onCompressContext: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    if (!visible || onCompressContext == null) return
    CompressConfirmDialog(
        onDismiss = onDismiss,
        onConfirm = { focus ->
            onDismiss()
            onCompressContext(focus)
        },
    )
}

/**
 * 手动压缩的二次确认框。**必须写代价**：最老一段 history 被拿掉 ⇒ 下一次请求前缀从第一个
 * 字节就变 ⇒ 缓存整段重建、账单更贵；且对模型是不可逆的信息损失（撤销能还原历史，但已发生
 * 的那次请求费用不退）。本仓禁止「只说收益不说代价」的界面。
 */
@Composable
private fun CompressConfirmDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    // W100/批D：`/compact [focus]` —— 可选的压缩重点，只进尾部摘要注记，不改算法与切点。
    var focus by remember { mutableStateOf("") }
    LiquidDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.chat_compress_title),
        subtitle = stringResource(R.string.chat_compress_warning),
        actions = { dismiss ->
            GlassButton(
                text = stringResource(R.string.chat_compress_cancel),
                onClick = dismiss,
                material = GlassMaterial.THIN,
            )
            GlassButton(
                text = stringResource(R.string.chat_compress_confirm),
                onClick = {
                    dismiss()
                    onConfirm(focus)
                },
            )
        },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.chat_compress_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalGlassColors.current.onGlassSubtle,
                )
                GlassTextField(
                    value = focus,
                    onValueChange = { focus = it },
                    placeholder = stringResource(R.string.chat_compress_focus_placeholder),
                    maxLines = 2,
                )
            }
        },
    )
}

/** 底部输入区（W101 外提，G11）：计划块 + 输入栏同槽；计划常驻在输入框上方（被聊天顶走就失去意义）。 */
@Composable
private fun ChatBottomSlot(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickImage: (() -> Unit)?,
    onPickText: (() -> Unit)?,
    onRemoveAttachment: ((String) -> Unit)?,
    renderMarkdown: Boolean,
    imageInputLocked: Boolean,
    skillNames: List<String>,
    onOpenEndpointPicker: (() -> Unit)? = null,
) {
    Column {
        PlanProgress(plan = state.plan)
        ChatInputSlot(
            state = state,
            onInputChange = onInputChange,
            onSend = onSend,
            onStop = onStop,
            onPickImage = onPickImage,
            onPickText = onPickText,
            onRemoveAttachment = onRemoveAttachment,
            renderMarkdown = renderMarkdown,
            imageInputLocked = imageInputLocked,
            skillNames = skillNames,
            onOpenEndpointPicker = onOpenEndpointPicker,
        )
    }
}

/** 输入区上方那一行状态提示：三种状态共用同一渲染槽（叠两行时用户不知该看哪行，槽高也会跳）。 */
@Composable
private fun StatusLine(status: ChatStatus) {
    Text(
        text = when (status) {
            ChatStatus.RETRYING -> stringResource(R.string.chat_status_retrying)
            ChatStatus.WAITING_FIRST_BYTE -> waitingStatusText()
            ChatStatus.CANCELLED_EMPTY -> stringResource(R.string.chat_status_cancelled)
            ChatStatus.TRUNCATED -> stringResource(R.string.chat_status_truncated)
        },
        style = MaterialTheme.typography.labelSmall,
        color = LocalGlassColors.current.onGlassSubtle,
        textAlign = TextAlign.End,
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 20.dp),
    )
}

/**
 * 「正在等待模型响应… Ns」。秒数**在 UI 侧**每秒跳：不进 `ChatUiState`（会给归约器加时间
 * 维度，而它现在是纯函数、事件序列可任意重放）。离开等待态 ⇒ 组合销毁 ⇒ 归零，下一轮从 0 数。
 */
@Composable
private fun waitingStatusText(): String {
    var elapsedMillis by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(WAITING_TICK_MILLIS)
            elapsedMillis += WAITING_TICK_MILLIS
        }
    }
    return stringResource(R.string.chat_status_waiting, waitingSeconds(elapsedMillis))
}

/** 状态行每秒一跳：更快的跳动只是耗电，更慢会让「卡住」看起来像「没在计时」。 */
private const val WAITING_TICK_MILLIS = 1_000L

/**
 * 输入区上方的「状态 → 用量 → 上下文表 → 输入栏」四段（抽出来只为守 G11 单方法 ≤120 行）。
 * 顺序有语义：状态最上（最需要被看见）、用量次之、上下文表贴着输入栏。
 */
@Composable
internal fun ChatBottomArea(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickImage: (() -> Unit)?,
    onPickText: (() -> Unit)?,
    onRemoveAttachment: ((String) -> Unit)?,
    renderMarkdown: Boolean,
    imageInputLocked: Boolean,
    skillNames: List<String>,
    /** W126 批B：模型端点抽屉入口。null = 宿主不提供，不渲染徽标。 */
    onOpenEndpointPicker: (() -> Unit)? = null,
) {
    val status = state.status
    if (status != null) {
        StatusLine(status)
    }
    val usage = state.usageLabel
    if (!usage.isNullOrBlank()) {
        Text(
            text = usage,
            style = MaterialTheme.typography.labelSmall,
            color = LocalGlassColors.current.onGlassSubtle,
            textAlign = TextAlign.End,
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 20.dp),
        )
    }
    ChatContextMeter(
        usedTokens = state.contextTokens,
        limitTokens = state.contextLimit,
    )
    // 选中下拉项：只截**开头**的触发 token（面板只因开头触发符弹出，见 SkillMention.isTrigger），
    // 正文里后续的 @ / /（邮箱、路径）不被误砍（外审 A3/P1-1 静默丢字）；逻辑在 applySkillPick。
    val onPickSkill: (String) -> Unit = { name ->
        onInputChange(SkillMention.applySkillPick(state.input, name))
    }
    ChatInputBar(
        draft = state.input,
        onDraftChange = onInputChange,
        onSend = onSend,
        onStop = onStop,
        isStreaming = state.isStreaming,
        canSend = state.canSend,
        attachments = state.attachments,
        onPickImage = onPickImage,
        onPickText = onPickText,
        onRemoveAttachment = onRemoveAttachment,
        imageInputLocked = imageInputLocked,
        skillNames = skillNames,
        onPickSkill = onPickSkill,
        onOpenEndpointPicker = onOpenEndpointPicker,
        endpointLabel = state.endpointLabel,
    )
}
