package com.rickeal.liquidharness.feature.chat

import com.rickeal.liquidharness.core.agent.approval.ApprovalGenerationGate
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.model.ConversationIdentity
import com.rickeal.liquidharness.core.model.PlanStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 编排层的两个窄端口（W124 外审 P2-3）：把 `SessionIdentityState` / `ConversationOps` 的具体
 * 依赖收窄成 suspend 方法，JVM 测试用替身即可驱动整条 branch / return 编排 —— 这两个具体类
 * 依赖 `AppContainer`（Android Context / Keystore / 文件目录），测试里造不出来，正是 W123
 * 「只有 ParentContext 纯状态机 7 条、编排层零判据」的根因。
 *
 * 端口方法签名与生产类逐字一致 ⇒ `ChatViewModel` 构造点传具体实例即可，零适配层。
 */
internal interface BranchSessionPort {
    val identity: ConversationIdentity

    suspend fun branch(onSaveFailed: () -> Unit): Boolean

    suspend fun restoreParent(parent: ConversationIdentity, onSaveFailed: () -> Unit): Boolean
}

internal interface BranchOpsPort {
    suspend fun syncMcpTools(sandboxId: String)

    suspend fun syncPlanMirror(sandboxId: String, isActive: () -> Boolean = { true }): List<PlanStep>?
}

/**
 * 分支与「回到父对话」的编排（W123，从 `ChatViewModel` 外提；W124 外审修复）。
 *
 * 为什么外提：`ChatViewModel` 500/500 顶格（G10 单文件闸门），分支/回退与发送/审批
 * 时序零耦合 —— 与 [ConversationOps] 同一条拆分纪律（拆文件、不调上限）。
 * 依赖显式注入（state / session / ops / scope / runGate / reset 回调），不持有 ViewModel。
 *
 * ## 分支单向门的收口语义
 *
 * W110 批4 落地分支时登记「单向门」（无会话列表，回不到父对话）。本类补**单层回退**：
 * 分支前暂存父对话（[ParentContext.stash]），溢出菜单「回到父对话」恢复身份 + 气泡 +
 * 压缩指针 + 模式。**不是会话列表**：单层、内存态（进程死亡即失）、回退后分支上下文
 * 不保留 —— 与 W125 UI 大改波（会话列表）不冲突，也不预支其范围。
 *
 * ## 与既有纪律的衔接
 *
 * - 分支 / 回退都复用 [resetForNewContext]（代次失效、拆节流、取消审批句柄与在途
 *   run —— 少任何一件都会留下串台路径，见 `ChatViewModel.resetForNewContext` 类头）；
 * - 身份切换走 `SessionIdentityState` 的 TOCTOU 纪律（落盘成功才切内存态）；
 * - 计划镜像：分支链共享沙箱 ⇒ 回退后同刻 `syncPlanMirror`（UI 不出现「计划凭空消失」）。
 *
 * ## W124 三处修复（外审功能项）
 *
 * 1. **P1-1 落盘失败丢父现场**：`resetForNewContext()` 已清空 state 的气泡/压缩/模式，
 *    失败时若只清链接，父对话唯一一份快照就没了。失败分支用 snapshot 恢复父现场，
 *    再清链接（身份仍是父，链接指向自己已无意义）。
 * 2. **P2-1 成功块无代次门 + 清链接早于 UI 恢复**：成功块入口先 `isCurrent(generation)`
 *    丢迟到完成；恢复 UI 在前、清链接在后（同刻收敛），中间两处 sync 不再能让
 *    「快照已销毁、气泡未回」的窗口出现。
 * 3. **P2-2 连点覆盖父快照**：`stash()` 同步置 `canReturn=true` 而 `session.branch()`
 *    异步落盘 —— 第二次 branch 抓到的是 reset 后的空快照。加 [switching] 互斥门，
 *    切换在途的重复调用直接早退，不碰父快照。
 */
internal class BranchReturnOps(
    private val state: MutableStateFlow<ChatUiState>,
    private val session: BranchSessionPort,
    private val ops: BranchOpsPort,
    private val scope: CoroutineScope,
    private val runGate: ApprovalGenerationGate,
    private val resetForNewContext: () -> Unit,
    private val onIdentitySaveFailed: () -> Unit,
) {

    private val parentContext = ParentContext()

    /** P2-2 互斥门：只在主线程开关（branch / returnToParent 都是 UI 入口），无需锁。 */
    private val switching = AtomicBoolean(false)

    /** UI 渲染开关：有可回退父对话才出菜单项（null = 宿主不提供，见 ChatTopBar 纪律）。 */
    val canReturnToParent: StateFlow<Boolean> get() = parentContext.canReturn

    /** 从当前对话分支（W110 批4 语义不变；W123 起分支前暂存父对话）。 */
    fun branch() {
        // P2-2：切换在途时重复调用会让第二次 stash 抓到 reset 后的空白快照 ⇒ 覆盖真父。
        if (!switching.compareAndSet(false, true)) return
        val snapshot = state.value
        parentContext.stash(
            identity = session.identity,
            bubbles = snapshot.bubbles,
            compression = snapshot.compression,
            mode = snapshot.mode,
        )
        resetForNewContext()
        val generation = runGate.currentGeneration()
        scope.launch {
            try {
                if (session.branch(onIdentitySaveFailed)) {
                    ops.syncMcpTools(session.identity.sandboxId)
                    // 共享沙箱 ⇒ 共享计划：分支后立刻把工具侧真值刷进镜像（否则 UI 像「计划丢了」）。
                    // W111：isCurrent 代次门（isActive 含 accepting，分支态恒假会误杀刷新）防连点串台。
                    ops.syncPlanMirror(session.identity.sandboxId) { runGate.isCurrent(generation) }
                } else {
                    // P1-1：落盘失败 = 身份仍是父（switchConversationIdentity 保留旧身份），
                    // 但上面 resetForNewContext 已清空 UI。用分支前快照恢复父现场，否则父气泡
                    // 永久丢失；链接指向自己已无意义，恢复后再切断。迟到完成（代次已变）不写回。
                    if (runGate.isCurrent(generation)) {
                        state.update {
                            it.copy(
                                bubbles = snapshot.bubbles,
                                compression = snapshot.compression,
                                mode = snapshot.mode,
                            )
                        }
                    }
                    parentContext.clear()
                }
            } finally {
                switching.set(false)
            }
        }
    }

    /** 普通新对话（换沙箱）切断父链接：跨沙箱回退不提供。 */
    fun clearParentLink() = parentContext.clear()

    /**
     * 回到父对话。`peek` 而非 take：**回退成功才切断**，落盘失败保留链接可重试。
     * 回退后分支上下文不保留（一次性语义，见类头）。
     */
    fun returnToParent() {
        if (!switching.compareAndSet(false, true)) return
        val stashed = parentContext.peek()
        if (stashed == null) {
            switching.set(false)
            return
        }
        resetForNewContext()
        val generation = runGate.currentGeneration()
        scope.launch {
            try {
                if (session.restoreParent(stashed.identity, onIdentitySaveFailed)) {
                    // P2-1：入口代次门 —— 落盘 / sync 都是挂起点，窗口内用户开新对话或分支后
                    // 这次完成已过期，必须整块丢弃；否则父气泡会写进新会话上下文（串台）。
                    if (!runGate.isCurrent(generation)) return@launch
                    // 顺序有意：先恢复 UI（缩短空白窗），再清链接 —— 「快照销毁」与「UI 恢复」
                    // 同刻收敛；中间两处 sync 抛异常也不会留下「快照已丢、气泡未回」。
                    state.update {
                        it.copy(
                            bubbles = stashed.bubbles,
                            compression = stashed.compression,
                            mode = stashed.mode,
                        )
                    }
                    parentContext.clear()
                    ops.syncMcpTools(session.identity.sandboxId)
                    ops.syncPlanMirror(session.identity.sandboxId) { runGate.isCurrent(generation) }
                }
                // 落盘失败：保留链接（peek 不消耗）⇒ 用户可再点一次重试。
            } finally {
                switching.set(false)
            }
        }
    }
}
