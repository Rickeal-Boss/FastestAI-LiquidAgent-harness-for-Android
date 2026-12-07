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
import com.rickeal.liquidharness.core.agent.log.AgentLogStore
import com.rickeal.liquidharness.core.data.AppContainer
import com.rickeal.liquidharness.core.data.degradeTo
import com.rickeal.liquidharness.core.data.runIgnoringCancellation
import com.rickeal.liquidharness.core.model.AgentEvent
import com.rickeal.liquidharness.core.model.ChatMessage
import com.rickeal.liquidharness.core.model.ConversationIdentity
import com.rickeal.liquidharness.core.model.Role
// 别名：本类成员 newConversation()（返回 Unit）会遮蔽顶层同名函数。
import com.rickeal.liquidharness.core.model.newConversation as newConversationIdentity
import com.rickeal.liquidharness.core.model.switchConversationIdentity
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

/**
 * 端点未配置时的错误码（上屏文案由 `strings.xml` 按 key 映射，G16）。
 * W95：随状态层迁入本模块 ⇒ 由 internal 提升为模块公开（跨模块 internal 不可见）。
 */
const val NO_ENDPOINT = "no endpoint configured"

/** 前置装配失败（F-06）。固定 ASCII 码，避免把异常正文（可能含本机路径）上屏。 */
const val RUN_SETUP_FAILED = "run setup failed"

/** W100：会话身份落盘失败的固定账码（进 PROBE_FORMS 落盘；不静默丢会话）。 */
const val IDENTITY_SAVE_FAILED = "conversation_identity_save_failed"

/**
 * 对话页 ViewModel。
 *
 * 职责只有三件：**组装请求**、**跑 run**、**把事件喂给归约器**。
 * 归约本身在 [EventReducer]（纯函数），所以本类可以很短 —— 旧仓同名类 901 行，
 * 一半是归约、一半是副作用，改一处要读全文。
 *
 * ## 流式节流为什么在这里
 * 节流是调度问题（多久刷一次 UI），不是语义问题：放进归约器会让窗口大小变成硬编码、
 * 且归约器单测被迫携带时间维度。120ms 窗口（一帧 7 倍）把重组从 100 次/秒降到 8 次/秒。
 */
class ChatViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var activeRunner: AgentRunner? = null

    /** 会话身份（C2a，sandboxId 定工具根）与下一段对话默认模式（C2b 接线）。 */
    private var identity: ConversationIdentity = newConversationIdentity()
    private var defaultMode: com.rickeal.liquidharness.core.model.AgentMode =
        com.rickeal.liquidharness.core.model.AgentMode.AGENT

    /** 下一段对话的提示词模板（W100/批D）。当前会话用 `identity.promptTemplate` 的快照。 */
    private var defaultTemplate: String = ""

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

    /** 会话级审批授权（`ToolApprovalFlow` 每 run 一实例 ⇒ 缓存必须挂这里）；仅 [newConversation] 换新。 */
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
        // 顺序有意义：先恢复会话身份（首次启动即落盘），再同步 MCP —— 否则重启后
        // syncMcpTools 会用构造期的新 sid 建 registry，MCP 工具注册进「错的沙箱」，
        // 而对话侧用持久化 sid 的 registry ⇒ 工具凭空消失。
        viewModelScope.launch {
            // 顺序：先读设置，再恢复/新建身份 —— 首会话的快照必须取到当前模板，
            // 反过来（先建身份再读设置）会让首会话的 systemInstruction 恒为空串。
            defaultMode = container.settings.agentMode.first()
            defaultTemplate = container.settings.promptTemplate.first()
            val loaded = container.sessionStore.load()
            identity = loaded ?: newConversationIdentity(promptTemplate = defaultTemplate).also {
                // 首启没有旧值可回退：写失败只能留痕（不静默），内存态照常可用。
                if (!container.sessionStore.save(it)) AgentLogStore.warn(IDENTITY_SAVE_FAILED)
            }
            // MCP 工具清单同步：一次会话一次（远端 tools/list 是网络往返，每 send 等一次太慢）。
            syncMcpTools()
        }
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
     * 顺序 = 先清句柄 → 再清 state → 最后 complete：
     * - 先清句柄 ⇒ 同帧第二次点击走 [return]（幂等，且不消费下一张卡的句柄）。
     * - 清 state 必须在 complete 前：`viewModelScope` 是 `Main.immediate`，`complete()`
     *   可能同步恢复内核并发出下一张 `ApprovalRequested` ⇒ 后清会把新卡一起抹掉。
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
     * 代次门只挡 `collect` 路径；节流循环（[ensureFlushLoop]）不经代次门。复现：最后一段
     * `TextDelta` 进缓冲 → 120ms 内点「新对话」→ 状态已重置 → `flushJob` 醒来把旧残段
     * 追加进新会话，`isStreaming` 被置 true 而没有 run 会送终态 ⇒ `canSend` 恒 false。
     * 且 `cancel()` 是异步的，可能越过 `delay` 停在 `_state.update` 前 ⇒ cancel/置空/清缓冲
     * 三件一起做，再加 [flushNow] 的代次守卫兜底。
     * ## 测试覆盖
     * 本模块无 `kotlinx-coroutines-test` / Robolectric，`viewModelScope` 无法在 JVM 实例化
     * ⇒ 跨代次行为**无自动化测试**；缓冲语义由 `StreamFlushBufferTest` 覆盖（真机项见 roadmap）。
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
                mode = defaultMode,
            )
        }
        // 新对话 = 全新会话身份（conversationId + sandboxId 都要换）并落盘；
        // 分支共享沙箱走 ConversationIdentity.branch()，不在此路径。
        // 写失败 ⇒ 回退旧身份并留痕：留「内存新 sid / 磁盘旧 sid」比不换更糟 ——
        // 重启后会用磁盘旧 sid，首段沙箱文件直接失联（C2c 修复 1 的命门）。
        val previousIdentity = identity
        identity = newConversationIdentity(promptTemplate = defaultTemplate)
        viewModelScope.launch {
            // 落盘成功才换身份（失败保留旧 sid）；决策点是可 JVM 判据的纯函数。
            val saved = container.sessionStore.save(identity)
            identity = switchConversationIdentity(saved, identity, previousIdentity)
            if (saved) syncMcpTools() else AgentLogStore.warn(IDENTITY_SAVE_FAILED)
        }
    }

    /**
     * 发送。
     *
     * 「检查 canSend + 置位 isStreaming」必须是一次原子迁移：分两步时连点两次会跑起两条
     * run，第二条被 runner 互斥锁拒成 `GateRejected`。用 [MutableStateFlow.compareAndSet]
     * 合成一次 CAS：抢输的那次直接 return，连错误都不产生。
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
     * 审批句柄要先取消：内核可能正挂在 `await()` 上；`AgentRunner.cancel()` 是另一条协程里
     * 的异步动作，先取消句柄才能让回调 `finally` 立刻抹掉卡片（停止后不该还有能点的卡）。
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
    fun compressContext(focus: String = "") = ops.compressContext(focus)

    /** W100/批D：保存下一段对话的提示词模板（空串 = 恢复默认）。只写设置，不动本段快照。 */
    fun saveTemplate(template: String) {
        viewModelScope.launch {
            container.settings.setPromptTemplate(template)
            defaultTemplate = container.settings.promptTemplate.first()
        }
    }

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
                    // W100/批D：模板用**建会话时的快照**，不是实时读设置 —— system 段在 run
                    // 内必须字节稳定（改会话中途的模板会让整段前缀按全价重算）。
                    systemInstruction = identity.promptTemplate,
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
                        // 取消 / 超时时 `await` 抛 CancellationException，这条 finally 是「UI 上不留
                        // 永远点不掉的卡」的唯一保证。⚠️ 不要用 runCatching 包它：取消必须透传，否则内核
                        // 收不到停止；归属清理由 gate 判（旧票不属当前代次）。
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
                    // W9-01 命题②（W40）：autoCompact 必须在 onEvent **之后** —— 旧序先取快照
                    // 会让评估少最终回答那一轮（committedChars 偏小，临界档位漏触发）；G23 只钉唯一调用点。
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
     * `cancel()` 是异步的：被取消的协程可能已越过 `delay`、停在 `_state.update` 之前，
     * 落到已重置的 state 上就是幽灵气泡 + `isStreaming` 永久 true。代次不一致直接丢弃缓冲
     * （新代次已同步清空过）；终态 `Finished(text)` 带全文 ⇒ 用户不会看到残缺回答，
     * 优于「旧残段串进新会话且输入框卡死」。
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
