package com.rickeal.liquidharness.feature.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.rickeal.liquidharness.core.agent.AgentRequest
import com.rickeal.liquidharness.core.agent.AgentRunner
import com.rickeal.liquidharness.core.agent.approval.ApprovalGenerationGate
import com.rickeal.liquidharness.core.agent.approval.ToolApprovalCache
import com.rickeal.liquidharness.core.agent.approval.ToolApprovalDecision
import com.rickeal.liquidharness.core.agent.approval.ToolApprovalHandler
import com.rickeal.liquidharness.core.agent.context.shouldEvaluate
import com.rickeal.liquidharness.core.data.AppContainer
import com.rickeal.liquidharness.core.data.degradeTo
import com.rickeal.liquidharness.core.data.runIgnoringCancellation
import com.rickeal.liquidharness.core.model.AgentEvent
import com.rickeal.liquidharness.core.model.ChatMessage
import com.rickeal.liquidharness.core.model.ConversationIdentity
import com.rickeal.liquidharness.core.model.Role
// 别名：本类自己有一个 `newConversation()` 方法（重置对话，返回 Unit），
// 直接 import 顶层同名函数会被成员方法遮蔽 ⇒ 初始化式被推成 Unit。
import com.rickeal.liquidharness.core.model.newConversation as newConversationIdentity
import com.rickeal.liquidharness.core.chat.ChatBubble
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.chat.EventReducer
import com.rickeal.liquidharness.core.chat.PendingApproval
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 端点未配置时的错误码。上屏文案由 `strings.xml` 按这个 key 映射（守卫 G16）。 */
/**
 * W95：本常量随运行状态层迁入 :core-chat-state；[com.rickeal.liquidharness.feature.chat.ChatErrorPanel]
 * （:feature-chat）仍按码值分支 ⇒ 由 internal 提升为模块公开（跨 Gradle 模块 internal 不可见）。
 */
const val NO_ENDPOINT = "no endpoint configured"

/** 前置装配失败（F-06）。固定 ASCII 码，避免把异常正文（可能含本机路径）上屏。 */
const val RUN_SETUP_FAILED = "run setup failed"

/**
 * 对话页 ViewModel。
 *
 * 职责只有三件：**组装请求**、**跑 run**、**把事件喂给归约器**。
 * 归约本身在 [EventReducer]（纯函数），所以本类可以很短 —— 旧仓同名类 901 行，
 * 一半是归约、一半是副作用，改一处要读全文。
 *
 * ## 流式节流为什么在这里而不是归约器里
 *
 * 节流是**调度问题**（多久刷一次 UI），不是**语义问题**（事件意味着什么）。
 * 放进归约器会让「窗口多大」变成不可单独调整的硬编码，也会让归约器的单测必须
 * 携带时间维度。这里用 120ms 合并窗口：一帧 16.7ms 的 7 倍，肉眼无感，
 * 但把 100 tok/s 的重组次数从 100 次/秒降到 8 次/秒。
 */
class ChatViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var activeRunner: AgentRunner? = null

    /** 当前会话身份：conversationId 分历史、sandboxId 定工具根（C2a；分支沿用同一 sid）。 */
    private var identity: ConversationIdentity = newConversationIdentity()

    /** 待刷新的流式文本。只在主线程访问（`viewModelScope` 默认 Main），[StreamFlushBuffer] 自身不加锁。 */
    private val flushBuffer = StreamFlushBuffer()
    private var flushJob: Job? = null

    /**
     * run 代次与审批归属。`newConversation()` / `stop()` 之后旧 run 的迟到事件与
     * 迟到审批回调全部失效 —— 否则「新对话」清空列表后，旧回调既可能追加半截回答，
     * 也可能把一张旧审批卡写到新会话并把 `AllowForSession` 写进已清空的缓存。
     */
    private val runGate = ApprovalGenerationGate()

    /** 可被 `@`/`/` 引用的 skill 名（W16 后追加：对话框手动触发 skill）；目录只读，加载一次（加载/装饰/显示剥引导见 [ChatSkillInput]）。 */
    private val _skillNames = MutableStateFlow<List<String>>(emptyList())
    val skillNames: StateFlow<List<String>> = _skillNames.asStateFlow()
    init {
        viewModelScope.launch { _skillNames.value = ChatSkillInput.loadSkillNames(container) }
    }

    /**
     * 在途审批的等待句柄。`null` = 当前没有工具卡在审批上。与 [flushBuffer] 同款：
     * 只在主线程访问。它是 [ChatUiState.pendingApproval] 的**配对物** ——
     * 卡片能画出来 ⇔ 有一个真的在 `await()` 的句柄；两者分家就会出现「点了没反应的卡」。
     */
    private var pendingApprovalDeferred: CompletableDeferred<ToolApprovalDecision>? = null

    /**
     * 会话级审批授权（「本会话允许相同调用」）：内核 `ToolApprovalFlow` 一次 run 一个实例，
     * 缓存随实例生灭 ⇒ 不挂这里就会「文案说本会话、行为是本 run」（界面说谎）。
     * 生命周期 = 一段对话，经 `runner.run(..., approvalCache=)` 注入。
     * 作用域边界：仅 [newConversation] 换**新实例**（旧 run 已捕获旧引用，clear 挡不住迟到写回）。
     * ⚠️ 刻意不在 [stop] 清：停止 run 不是撤销授权。线程模型见 [ToolApprovalCache] 类头。
     */
    private var approvalCache = ToolApprovalCache()

    /**
     * 会话级动作（手动压缩 / 会话导入 / 端点重读 / 输入与附件）的实现。
     *
     * 单独成类只为守 G10 单文件 500 行闸门（理由与依赖注入方式见 [ConversationOps] 的类头）。
     * 它只读一次 [ChatUiState] 快照、写一次，不碰本类的 `runGate` / `flushBuffer` /
     * `pendingApprovalDeferred` —— 那三样是流式时序的核心，混进来会让「谁能改 state」
     * 变得不可枚举。
     */
    private val ops = ConversationOps(container, _state, viewModelScope)

    init {
        observeSessionFootprint(state, container, viewModelScope)
        viewModelScope.launch { refreshEndpoint() }
        // 恢复持久化会话身份（首次启动无文件 ⇒ 保留构造期 newConversation 的默认）。
        // load 在用户输入前早已完成，故 runOnce 读 identity 无可见竞态。
        viewModelScope.launch { identity = container.sessionStore.load() ?: identity }
        // MCP 工具清单同步：一次会话一次（失败不影响对话）。
        // 放在 init 而不是每次 send：远端 `tools/list` 是网络往返，每发一条消息等它一次
        // 会把「首字延迟」拖到秒级；清单在一次会话内几乎不变。
        viewModelScope.launch { syncMcpTools() }
    }

    /**
     * 把启用的 MCP server 的工具注册进注册表。
     *
     * 逐个 server 做，单个失败只影响它自己（`McpToolSources.refresh` 返回 0 并记 message）。
     * 这里**不抛异常、不上屏错误**：MCP 是可选增强，连不上时对话仍应可用；
     * 具体失败原因在设置页的 MCP 列表里显示（那是用户主动去看的地方）。
     */
    private suspend fun syncMcpTools() {
        val registry = container.toolRegistry(identity.sandboxId)
        val servers = degradeTo(emptyList()) { container.mcpServers.list() }
        for (server in servers.filter { it.enabled }) runIgnoringCancellation { container.mcpTools.refresh(server, registry) }
    }

    /**
     * 端点 / 输入 / 附件 / 错误条的写入点（W39 外提到 [ConversationOps]）：
     * 本类只留一行委托，`app` 侧的调用点与签名零改动。
     */
    suspend fun refreshEndpoint() = ops.refreshEndpoint()

    fun onInputChange(text: String) = ops.onInputChange(text)
    fun attachImage(uri: String, name: String) = ops.attachImage(uri, name)

    fun attachText(uri: String, name: String) = ops.attachText(uri, name)

    fun removeAttachment(id: String) = ops.removeAttachment(id)

    fun dismissError() = ops.dismissError()

    /** W99：会话模式切换（Ask / Plan / Agent）。实现见 [ConversationOps.setMode]。 */
    fun setMode(mode: com.rickeal.liquidharness.core.model.AgentMode) = ops.setMode(mode)

    /**
     * 把用户在审批卡上的选择送回内核。
     *
     * 三件事的顺序是**先清句柄 → 再清 state → 最后 complete**：
     * - 先清句柄 ⇒ 同一帧内的第二次点击（快速双击 / 无障碍重复触发）走 [return]，
     *   既不会二次 complete，也不会把**下一次**审批的句柄当成自己的（幂等）。
     * - **清 state 必须在 complete 之前**：`viewModelScope` 是 `Main.immediate`，
     *   `complete()` 可能**同步**恢复内核协程 —— 内核接着发下一个 `ApprovalRequested`
     *   （连续工具调用），新卡已经写进 state；此时再清就会把新卡一起抹掉，
     *   用户看到「点了一次允许，第二张卡闪一下就没了」。
     */
    fun resolveApproval(generation: Int, callId: String, decision: ToolApprovalDecision) {
        // 点击必须同时匹配代次与 callId：旧卡的迟到点击不得消费新卡的句柄。
        if (!runGate.resolveCurrent(generation, callId)) return
        val deferred = pendingApprovalDeferred ?: return
        pendingApprovalDeferred = null
        _state.update { it.copy(pendingApproval = null) }
        deferred.complete(decision)
    }

    /**
     * 开一段新对话。在途 run 先取消，迟到事件与迟到审批回调由 [runGate] 挡掉。
     *
     * ## 为什么必须连节流缓冲一起清
     *
     * 只递增代次只挡得住 `collect { event -> ... }` 这条路径 —— 节流循环
     * （[ensureFlushLoop]）跑在 `viewModelScope` 上，**不经过代次门**。复现时序：
     * 最后一个 `TextDelta` 进缓冲 → 120ms 窗口内点「新对话」→ state 已重置为空白会话
     * → `flushJob` 醒来把旧 run 的残段 append 进新会话。`appendText` 还会把
     * `isStreaming` 置 true，而当前代次已没有任何 run 会送终态事件 ⇒ `canSend` 恒 false，
     * 输入框卡死。这违反 [EventReducer] 的不变量 #1（在途文本只有一个真源）。
     *
     * 只 cancel 不 clear 也不够：`cancel()` 是**异步**的，`flushJob` 可能已经越过
     * `delay` 停在 `_state.update` 前，取消对它不再生效。所以这里 cancel、置空、
     * 清缓冲三件一起做；再加 [flushNow] 的代次守卫兜底（见其 KDoc）。
     *
     * ## 测试覆盖
     *
     * 本方法涉及的跨代次行为**未做自动化测试**：本模块测试源集没有
     * `kotlinx-coroutines-test` / Robolectric，`ChatViewModel` 依赖 `viewModelScope`
     * 无法在 JVM 上实例化。缓冲本身的分段语义由 `StreamFlushBufferTest` 覆盖，
     * 代次守卫在结构上封堵了串台路径；真机验收项见 `docs/02-roadmap.md`。
     */
    fun newConversation() {
        // 顺序有意：先让代次与审批归属失效，再拆掉刷新循环与缓冲，最后才重置 state。
        // 反过来的话，重置与清缓冲之间存在一个「空白会话 + 有残段」的窗口。
        runGate.newConversation()
        flushJob?.cancel()
        flushJob = null
        flushBuffer.clear()
        // 旧 run 的审批句柄必须一起取消：只 cancel 协程时内核可能正挂在 await 上，
        // 而重置 state 已经把卡抹掉了 —— 句柄若还活着，一次迟到的点击就会给
        // 一条已作废的 run 回传裁决（旧仓「新对话后点了允许，旧工具真的执行了」）。
        pendingApprovalDeferred?.cancel()
        pendingApprovalDeferred = null
        // 新对话 = 新会话授权边界：清旧表并换新实例。旧 run 持有旧引用，迟到回调
        // 即使绕过代次门也只会写进已清空的旧表；新会话从全新空表开始。只在
        // newConversation 做（stop 不撤销授权）。
        approvalCache.clear()
        approvalCache = ToolApprovalCache()
        val runnerToCancel = activeRunner
        // 立即开始取消，避免排队期间新 run 复用同一 runner 后被旧取消误伤。
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { runnerToCancel?.cancel() }
        _state.update {
            ChatUiState(
                endpointLabel = it.endpointLabel,
                contextLimit = it.contextLimit,
                mode = it.mode,
            )
        }
        // 新对话 = 全新会话身份（conversationId + sandboxId 都要换）并落盘；
        // 分支共享沙箱走 ConversationIdentity.branch()，不在此路径。
        identity = newConversationIdentity()
        viewModelScope.launch { container.sessionStore.save(identity) }
    }

    /**
     * 发送。
     *
     * 「检查 canSend + 置位 isStreaming」必须是**一次原子状态迁移**：分成两步
     * （读 → 判 → 写）时，连点两次发送会两条都通过检查，跑起两条 run —— 第二条被
     * `AgentRunner` 的互斥锁拒成 `GateRejected`，用户看到的是「第一条回答被一句
     * 莫名其妙的失败打断」。用 [MutableStateFlow.compareAndSet] 把判定与写入合成
     * 一次 CAS：抢输的那一次直接 return，连错误都不产生。
     */
    fun send() {
        val snapshot = _state.value
        if (!snapshot.canSend) return
        val text = snapshot.input.trim()
        val attachments = snapshot.attachments
        if (text.isEmpty() && attachments.isEmpty()) return

        // 历史取**发送前**的气泡（不含本条输入：本次输入走 AgentRequest.userInput，
        // 内核自己追加到工作副本尾部，见 AgentRequest.userInput 的 KDoc）。
        // 手动压缩的压缩区在这里生效：压缩区气泡不再进 history（气泡仍在列表里，
        // 头部头锚保序 ⇒ 前缀缓存命中延续）。
        val history = snapshot.bubbles.toHistoryMessages(snapshot.compression)

        // 发送侧装饰（/name 行首归一 + 白名单过滤，见 ChatSkillInput）：气泡与 wire 用**同一份**
        // 装饰后文本 ⇒ 跨轮请求体逐字节稳定（外审 N1），显示侧由 ChatBubble 剥引导还原原文。
        val decorated = ChatSkillInput.decorateInput(text, _skillNames.value)

        val claimed = _state.compareAndSet(
            snapshot,
            EventReducer.appendUser(snapshot, decorated, attachments).copy(isStreaming = true),
        )
        if (!claimed) return

        val generation = runGate.startRun()
        viewModelScope.launch { runOnce(decorated, attachments, history, generation) }
    }

    /**
     * 停止。先断连接（`engine.stop()`），再让协程自然收敛 —— 顺序见 `AGENTS.md` §五.5。
     *
     * 审批句柄要**先**取消：内核此刻可能正挂在 `await()` 上。`AgentRunner.cancel()` 取消
     * 子 job 也会打断 `await`，但那是另一条协程里的异步动作；先取消句柄让审批回调的
     * `finally` 立刻抹掉卡片 —— 用户点「停止」后不该还看到一张能点的卡。
     */
    fun stop() {
        pendingApprovalDeferred?.cancel()
        pendingApprovalDeferred = null
        val hadCard = runGate.stop()
        if (hadCard) _state.update { it.copy(pendingApproval = null) }
        val runnerToCancel = activeRunner
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { runnerToCancel?.cancel() }
    }

    /**
     * 手动压缩（W6）。实现与全部理由见 [ConversationOps.compressContext] ——
     * 搬出去是 G10（单文件 500 行）的处置，不是分层：它与本类的时序逻辑零耦合。
     */
    fun compressContext() = ops.compressContext()

    /** 撤销手动压缩（只清指针）。见 [ConversationOps.undoCompress]。 */
    fun undoCompress() = ops.undoCompress()

    /**
     * 会话导入（W6）。重置走 [newConversation]（它已处理取消在途 run / 清审批缓存），
     * 物化走 [toChatBubbles]。见 [ConversationOps.importConversation]。
     */
    fun importConversation(messages: List<ChatMessage>) {
        ops.importConversation(messages) { newConversation() }
    }

    private suspend fun runOnce(
        decoratedText: String,
        attachments: List<com.rickeal.liquidharness.core.model.Attachment>,
        history: List<ChatMessage>,
        generation: Int,
    ) {
        try {
            // 协程还没被调度就被「新对话 / 停止」作废：try 内退出，仍走 finally 清 streaming。
            if (!runGate.isActive(generation)) return
            // 首次挂起前捕获缓存实例：newConversation 会换新实例，本 run 只能写自己那张表。
            val runCache = approvalCache
            val endpoint = container.activeEndpoint()
            // activeEndpoint 是挂起点：恢复后可能已换代次 / 已停止。
            if (!runGate.isActive(generation)) return
            if (endpoint == null) {
                _state.update { it.copy(isStreaming = false, errorMessage = NO_ENDPOINT) }
                return
            }
            val runner = container.agentRunnerFor(endpoint, identity.sandboxId)
            activeRunner = runner
            if (!runGate.isActive(generation)) return
            // 记忆与技能段在 run 开始时**快照一次**：run 内 system 字节必须稳定
            // （00-brief A8），否则每轮都要整段重算 prompt cache。
            val promptContext = container.promptContext()
            if (!runGate.isActive(generation)) return
            runner.run(
                AgentRequest(
                    history = history,
                    // 装饰在 send() 已完成（send 存装饰版 ⇒ 历史重建与当轮 wire 一致），直接透传，不得二次装饰。
                    userInput = decoratedText,
                    userAttachments = attachments,
                    endpoint = endpoint,
                    memoryText = promptContext.memoryText.ifBlank { null },
                    skillsSection = promptContext.skillsSection,
                    mode = _state.value.mode,
                    // 全局放行开关：每次 run 读一次（不是每轮），它的语义是「这次 run 免卡」。
                    workspaceFullAccess = container.settings.workspaceFullAccess.first(),
                ),
                approval = ToolApprovalHandler { call, _ ->
                    // 代次门 + 归属登记：旧 run 在「新对话 / 停止」之后迟到的回调必须直接取消，
                    // 不得写新会话 state，也不得让内核把 AllowForSession 写进已清空的缓存。
                    if (!runGate.beginApproval(generation, call.id)) {
                        throw CancellationException("stale approval callback")
                    }
                    // 一次审批 = 一个句柄。`spec` 这里用不上：卡片只展示工具名与参数，
                    // 档位 / 风险说明由内核的 ToolApprovalFlow 判定，UI 不复述（第二个真值源）。
                    val deferred = CompletableDeferred<ToolApprovalDecision>()
                    pendingApprovalDeferred = deferred
                    _state.update {
                        it.copy(
                            pendingApproval = PendingApproval(
                                callId = call.id,
                                toolName = call.name,
                                arguments = call.argumentsJson,
                                generation = generation,
                            ),
                        )
                    }
                    try {
                        deferred.await()
                    } finally {
                        // 内核超时 / 取消时 `await` 会抛 CancellationException，这条 finally
                        // 是「UI 上不留一张永远点不掉的卡」的唯一保证。
                        // ⚠️ **不要**用 runCatching 包住 await：取消必须透传，
                        // 否则用户点停止后内核收不到取消，run 会挂到超时才结束。
                        //
                        // 归属清理由 gate 判定：旧 finally 迟到时它的票已不属于当前代次，
                        // 既不会抹掉新卡，也不会清掉新 run 的句柄。
                        if (runGate.finishApproval(generation, call.id)) {
                            if (pendingApprovalDeferred === deferred) pendingApprovalDeferred = null
                            _state.update {
                                if (it.pendingApproval?.callId == call.id) {
                                    it.copy(pendingApproval = null)
                                } else {
                                    it
                                }
                            }
                        }
                    }
                },
                // 会话级授权：跨 run 生效，[newConversation] 时换新实例（见字段 KDoc）。
                // 传本 run 启动时捕获的实例：即便中途换会话，旧 run 也只能写旧表。
                approvalCache = runCache,
            ).collect { event ->
                if (runGate.isCurrent(generation)) {
                    // 400 学到的真实窗口必须落盘，否则下一轮仍按超报值算预算（同一 400 每轮重演）。
                    // 放这里而不是 onEvent：`onEvent` 是普通函数，而写回是 suspend；
                    // 且 `endpoint` 只是 runOnce 的局部变量，onEvent 拿不到。
                    if (event is AgentEvent.Failed) {
                        ops.offerContextLimit(endpoint.id, event.contextLimitHint)
                    }
                    // W9-01 命题②（W40 落地）：autoCompact 必须在 onEvent **之后**——
                    // 旧序先取 state 快照再让 reducer 落终态气泡，评估看到的会话
                    // 少最终回答那一轮（`ChatUiState` 少最新气泡 ⇒ committedChars 偏小，
                    // 越线判断在临界档位上会漏触发）。onEvent 落完气泡再评估，
                    // 快照才是「本轮定稿后的完整会话」。G23 守卫（collect 内
                    // `.autoCompactOnSettled(` 唯一调用点）对本序仍成立。
                    onEvent(event, generation)
                    if (shouldEvaluate(event)) ops.autoCompactOnSettled()
                }
            }
        } catch (c: CancellationException) {
            // 取消必须原样透传（挂起点吞 CE 会让 Job 从 cancelled 变 completed）。
            throw c
        } catch (t: Throwable) {
            // 前置装配异常会让 isStreaming 永真；收敛 UI 并给固定 ASCII 错误码，异常正文不上屏。
            if (runGate.isCurrent(generation)) {
                _state.update { it.copy(isStreaming = false, errorMessage = RUN_SETUP_FAILED) }
            }
        } finally {
            // 终态事件到达前必须先排空缓冲，否则最后一段增量会丢（`onEvent` 里已排过一次，
            // 这里兜「收集被取消、没走到终态事件」的路径）。
            if (runGate.isCurrent(generation)) flushNow(generation)
            if (runGate.isCurrent(generation)) {
                activeRunner = null
                _state.update { it.copy(isStreaming = false) }
            }
        }
    }

    private fun onEvent(event: AgentEvent, generation: Int) {
        when (event) {
            is AgentEvent.TextDelta -> {
                flushBuffer.append(event.text)
                ensureFlushLoop(generation)
            }
            else -> {
                // 结构事件到达前必须先排空缓冲：否则 `Finished(text)` 会把气泡定稿成
                // 「服务端给的全文」，而缓冲里还没刷出去的增量会被下一条覆盖。
                flushNow(generation)
                _state.update { EventReducer.reduce(it, event) }
            }
        }
    }

    /**
     * 启动（或复用）节流循环。
     *
     * [generation] 在**启动时**捕获，循环内每轮都带着它调 [flushNow]。捕获是安全的：
     * 本方法只由 [onEvent] 调用，而 `onEvent` 的调用点已经过了代次门 —— 能走到这里的
     * 一定是当前代次。
     */
    private fun ensureFlushLoop(generation: Int) {
        if (flushJob?.isActive == true) return
        flushJob = viewModelScope.launch {
            while (isActive) {
                delay(FLUSH_INTERVAL_MS)
                if (!flushNow(generation)) break
            }
        }
    }

    /**
     * 把缓冲刷进 state。
     *
     * @param generation 调用方所属的 run 代次。
     * @return 本次是否真的刷出了内容（false 表示缓冲已空或代次已失效，循环可以退出）。
     *
     * ## 为什么要代次守卫
     *
     * 只靠 [newConversation] 里的 `cancel()` + `clear()` 仍然留了一条缝：`cancel()`
     * 是异步的，被取消的协程可能已经越过 `delay`、正停在 `_state.update` 之前；
     * 主线程上没有抢占，但「取消信号送达」与「循环体继续执行」的先后顺序不由我们决定。
     * 一旦那个 update 落到**已经重置过**的 state 上，就出现幽灵气泡 + `isStreaming`
     * 永久为 true。
     *
     * 代次不一致时**直接丢弃缓冲**：能留下内容的一定是已死代次的残段（新代次在
     * `newConversation` 里已同步清空过缓冲）。极端时序下最多丢掉新代次刚攒下的
     * 一小段增量，而终态 `Finished(text)` 会带上全文，用户不会看到残缺回答 ——
     * 这比把旧残段串进新会话（且输入框卡死）代价小得多。
     */
    private fun flushNow(generation: Int): Boolean {
        if (!runGate.isCurrent(generation)) {
            flushBuffer.clear()
            return false
        }
        val chunk = flushBuffer.drain()
        if (chunk.isEmpty()) return false
        _state.update { EventReducer.appendText(it, chunk) }
        return true
    }

    /** 手动构造工厂：本项目禁 Hilt / Koin，DI 只走 `AppContainer`。 */
    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ChatViewModel(container) as T
    }

    private companion object {
        const val FLUSH_INTERVAL_MS = 120L
    }
}
