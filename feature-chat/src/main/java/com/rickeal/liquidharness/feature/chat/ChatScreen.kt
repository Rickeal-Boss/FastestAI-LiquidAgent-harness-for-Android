package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.agent.approval.ToolApprovalDecision
import com.rickeal.liquidharness.core.agent.skill.SkillMention
import com.rickeal.liquidharness.core.design.GlassButton
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.GlassTextField
import com.rickeal.liquidharness.core.design.GlassScaffold
import com.rickeal.liquidharness.core.design.LiquidDialog
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.model.AgentMode
import com.rickeal.liquidharness.core.chat.ChatStatus
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.chat.waitingSeconds
import kotlinx.coroutines.delay

/**
 * 对话页。
 *
 * 刻意做成**无状态 + 回调**：状态由 [ChatUiState] 传入，所有交互走回调。
 * 这样 Compose Preview 与 UI 测试都不需要 ViewModel / 网络。
 *
 * 布局沿用旧仓的骨架（[GlassScaffold]）：顶栏浮玻璃 → 消息列表 → 底部输入区，
 * 状态卡（授权 / 错误 / 终止提示）走 snackbar 槽浮在输入区上方。
 *
 * @param onNewConversation 非空才渲染「新对话」入口。null = 宿主不提供该能力
 *   （`app` 尚未接线时保持 null，顶栏只留设置键，不留一个点了没反应的图标）。
 * @param onResolveApproval 授权卡上的三个键：允许一次 / 本会话允许相同调用 / 拒绝。
 *   「本会话」= **这段对话**，不是这一次 run：会话级缓存在 ViewModel 上，跨 run 生效，
 *   只有「新对话」才清空（语义与失效点见 `ChatErrorPanel.ApprovalCard` 的 KDoc）。
 *   直接透传给 ViewModel —— 裁决的语义与回传通道都在内核侧，本屏只负责把点击送出去。
 * @param onCompressContext 手动压缩（W6）。null = 宿主不提供该能力，顶栏不渲染溢出菜单。
 *   本屏只负责「二次确认」这一步：确认对话框是压缩的**唯一**入口，因为压缩有不可忽视的
 *   代价（前缀缓存整段重建），把它做成一步到位的按钮等于把代价藏起来。
 * @param onUndoCompress 撤销压缩（清空切点）。null = 只读展示，不渲染撤销键。
 * @param onOpenSandbox 顶栏的沙箱出口（W91 用户裁决：主页放文件出口，设置入口只剩空态里的
 *   「去设置」）。null = 宿主不提供该能力，顶栏不渲染该图标。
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
    /**
     * W100/批D：提示词模板保存（空串 = 恢复默认）。
     *
     * null = 宿主不提供该能力 ⇒ 顶栏不出「对话参数」入口（不摆一个点了没反应的菜单项）。
     */
    onSaveTemplate: ((String) -> Unit)? = null,
    /** W100/批D：设置里的默认模板（参数页的编辑对象，由 AppNavHost 从 DataStore 读入）。 */
    templateDraft: String = "",
    /** W100/Q1-2：新对话默认模式（`SettingsRepository.agentMode`）与其唯一写入口。 */
    defaultMode: AgentMode = AgentMode.AGENT,
    onSetDefaultMode: ((AgentMode) -> Unit)? = null,
) {
    // 两个弹层开关都是纯 UI 状态（不进 ChatUiState）：不影响任何业务判定。
    var confirmCompress by remember { mutableStateOf(false) }
    var showParams by remember { mutableStateOf(false) }

    // W100/批D：模式与模板一起搬进二级页 ⇒ 顶栏这个入口是它们唯一的开关。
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
            )
        },
        snackbarHost = {
            ChatStatusColumn(
                state = state,
                onDismissError = onDismissError,
                onDecision = onResolveApproval,
            )
        },
    ) { _ ->
        // GlassScaffold 的 padding 只带「悬浮页签占位」；本屏没有页签，
        // 内容由 Column 的 weight 撑满，故不透传（旧仓同一处置）。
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
        )
    }

    CompressConfirmDialogHost(
        visible = confirmCompress,
        onCompressContext = onCompressContext,
        onDismiss = { confirmCompress = false },
    )

    // W100/批D：模式轴 + 提示词模板的二级页。宿主两端都给了能力才挂载。
    if (onModeChange != null && onSaveTemplate != null) {
        ChatParamsSheet(
            visible = showParams,
            mode = state.mode,
            modeEnabled = !state.isStreaming,
            onPickMode = onModeChange,
            templateDraft = templateDraft,
            onSaveTemplate = onSaveTemplate,
            defaultMode = defaultMode,
            onSetDefaultMode = onSetDefaultMode,
            onDismiss = { showParams = false },
        )
    }
}

/**
 * 压缩确认框的挂载点。抽方法只为守 G11（`ChatScreen` 加模式选择器后顶到 123 行）：
 * 「是否渲染」与「确认后清标记」都是纯 UI 逻辑，与请求组装无关。
 */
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
 * 手动压缩的二次确认框。
 *
 * ## 为什么必须有这一步，且必须写代价
 *
 * 压缩**不是**「免费的省钱操作」：它把 history 的最老一段整体拿掉 ⇒ 下一次请求的提示
 * 前缀从第一个字节起就变了 ⇒ provider 侧缓存整段重建、`cached_tokens` 归 0、账单更贵。
 * 本仓明令禁止「只说收益不说代价」的界面（`ContextCompressor` 的类头同一纪律：账单上
 * 只表现为「贵了」是最难发现的回归），所以确认文案里写死这句话。
 *
 * 第二个代价是**不可逆的信息损失**（对模型而言）：被移出 history 的气泡用户仍能展开
 * 回看，但模型再也看不到它们。撤销能把历史还原，**已经发生过的那次请求的费用不会退**。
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

/**
 * 底部输入区（W101 外提，G11 处置）：计划块 + 输入栏同处一个 bottomBar 槽。
 * 计划放在输入框上方而不是消息流里：它是常驻参照，被聊天内容顶走就失去意义。
 */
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
        )
    }
}

/**
 * 输入区上方那一行状态提示。三种状态**共用同一个渲染槽**（不新开 UI 通道）：
 * 两行状态叠在一起时，用户不知道该看哪一行，而且槽位高度会跳。
 */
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
 * 「正在等待模型响应… Ns」。秒数**在 UI 侧**每秒跳。
 *
 * 为什么不进 `ChatUiState`：那会给归约器加上时间维度（每个事件都要先算一次秒），
 * 而它现在是纯函数、事件序列可以任意重放。等待秒数是纯展示，随组合存在与消失。
 *
 * 状态离开等待态 ⇒ 本 composable 离开组合 ⇒ 协程被取消、`remember` 归零，
 * 下一轮等待从 0 重新数（不会把上一轮的秒数带过来）。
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
 * 输入区上方的「状态 → 用量 → 上下文表 → 输入栏」四段。
 *
 * 抽出来只为守 G11（单方法 ≤120 行）：加一行重试提示就把 `ChatScreen` 顶到 122 行，
 * 而「超限就拆方法」是本仓的硬纪律（不是调上限、不是加注释）。
 *
 * 顺序有语义：状态在最上（最需要被看见），用量次之，上下文表贴着输入栏。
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
    // W100/批D：模式选择器已搬进「对话参数」二级页（不再压在输入栏上方）。
    // 这里不保留只读徽标：当前模式在参数页里一眼可见，输入区再放一份等于第二个真值源。
    // 选中下拉项：只截**开头**的触发 token（面板只因开头触发符弹出，见 SkillMention.isTrigger），
    // 正文里后续出现的 @ / /（邮箱、路径）不再被误砍（外审 A3/P1-1 静默丢字修复）。
    // 逻辑在 SkillMention.applySkillPick（core-agent，JVM 可测）。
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
    )
}
