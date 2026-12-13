package com.rickeal.liquidharness.feature.chat

import com.rickeal.liquidharness.core.agent.approval.ApprovalGenerationGate
import com.rickeal.liquidharness.core.chat.ChatUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 分支与「回到父对话」的编排（W123，从 `ChatViewModel` 外提）。
 *
 * 为什么外提：`ChatViewModel` 499/500 顶格（G10 单文件闸门），分支/回退与发送/审批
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
 */
internal class BranchReturnOps(
    private val state: MutableStateFlow<ChatUiState>,
    private val session: SessionIdentityState,
    private val ops: ConversationOps,
    private val scope: CoroutineScope,
    private val runGate: ApprovalGenerationGate,
    private val resetForNewContext: () -> Unit,
    private val onIdentitySaveFailed: () -> Unit,
) {

    private val parentContext = ParentContext()

    /** UI 渲染开关：有可回退父对话才出菜单项（null = 宿主不提供，见 ChatTopBar 纪律）。 */
    val canReturnToParent: StateFlow<Boolean> get() = parentContext.canReturn

    /** 从当前对话分支（W110 批4 语义不变；W123 起分支前暂存父对话）。 */
    fun branch() {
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
            if (session.branch(onIdentitySaveFailed)) {
                ops.syncMcpTools(session.identity.sandboxId)
                // 共享沙箱 ⇒ 共享计划：分支后立刻把工具侧真值刷进镜像（否则 UI 像「计划丢了」）。
                // W111：isCurrent 代次门（isActive 含 accepting，分支态恒假会误杀刷新）防连点串台。
                ops.syncPlanMirror(session.identity.sandboxId) { runGate.isCurrent(generation) }
            } else {
                // 落盘失败 = 仍停在父对话，链接无意义（回退会「回到自己」），切断。
                parentContext.clear()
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
        val stashed = parentContext.peek() ?: return
        resetForNewContext()
        val generation = runGate.currentGeneration()
        scope.launch {
            if (session.restoreParent(stashed.identity, onIdentitySaveFailed)) {
                parentContext.clear()
                ops.syncMcpTools(session.identity.sandboxId)
                ops.syncPlanMirror(session.identity.sandboxId) { runGate.isCurrent(generation) }
                state.update {
                    it.copy(
                        bubbles = stashed.bubbles,
                        compression = stashed.compression,
                        mode = stashed.mode,
                    )
                }
            }
        }
    }
}
