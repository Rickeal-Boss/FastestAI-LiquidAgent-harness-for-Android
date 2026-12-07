package com.rickeal.liquidharness.core.agent.tool.tools

import com.rickeal.liquidharness.core.agent.tool.Tool
import com.rickeal.liquidharness.core.model.PlanStep
import com.rickeal.liquidharness.core.model.PlanStepStatus
import com.rickeal.liquidharness.core.model.ToolEffect
import com.rickeal.liquidharness.core.model.ToolParameter
import com.rickeal.liquidharness.core.model.ToolParamType
import com.rickeal.liquidharness.core.model.ToolResult
import com.rickeal.liquidharness.core.model.ToolSpec

/**
 * 会话级计划状态（批 E 的生产者）。
 *
 * ## 为什么状态在工具侧而不是只在 UI state
 *
 * `plan_update(index, status)` 必须知道「当前计划长什么样」才能改其中一条，而工具调用是
 * 无状态的：状态只能挂在**生命周期比一次 run 长**的地方。天然落点是
 * `SessionRegistry` 的 per-sandbox 工具表（工具实例随表缓存）—— 同一会话跨 run 保留、
 * 换会话隔离、LRU 逐出后与工具表一起消失。UI 侧只保留一份**镜像**（`ChatUiState.plan`），
 * 由 `PlanUpdated` 事件单向刷新，不允许 UI 反写。
 *
 * 边界：进程重启后计划丢失（它是「这段任务怎么做」的临时结构，不是用户资料，不落盘）；
 * 工具表被 LRU 逐出时计划随之消失，下一条 `plan_update` 会因索引越界提示重新 `plan_set`。
 * `@Volatile`：工具在 IO 线程写、UI 在主线程读快照。
 */
class PlanStateHolder {

    @Volatile
    private var steps: List<PlanStep> = emptyList()

    fun snapshot(): List<PlanStep> = steps

    /** 全量替换：标题清空重排，状态一律 PENDING（新一轮计划的起点）。 */
    fun replace(titles: List<String>) {
        steps = titles.map { PlanStep(title = it) }
    }

    /** 单步更新。越界返回 false，由调用方回灌「先 plan_set」的可执行错误。 */
    fun update(index: Int, status: PlanStepStatus, title: String?): Boolean {
        if (index !in steps.indices) return false
        val current = steps[index]
        steps = steps.toMutableList().also {
            it[index] = current.copy(title = title ?: current.title, status = status)
        }
        return true
    }
}

/**
 * 会产出计划状态的工具标记。
 *
 * `ToolCallExecutor` 在工具**执行成功后**读 [planSnapshot] 发 `AgentEvent.PlanUpdated` ——
 * 工具自身拿不到事件通道（`Tool.invoke` 只返回 `ToolResult`），而「改完状态再发事件」
 * 必须由执行器在同一处完成，否则两个写者会让 UI 镜像与工具侧状态分家。
 */
interface PlanEmittingTool {
    fun planSnapshot(): List<PlanStep>
}

/**
 * `plan_set`：把计划整体摆出来（全量替换）。
 *
 * 参数用「一行一步」文本而不是数组：`ToolParameter` 的线上 schema 没有 `items`，
 * 发 `{"type":"array"}` 会被部分端点拒绝。审批：`plan_set` 弹卡（一次性承诺），
 * `plan_update` 不弹（见其 KDoc）。
 */
class PlanSetTool(private val holder: PlanStateHolder) : Tool, PlanEmittingTool {

    override val spec: ToolSpec = ToolSpec(
        name = "plan_set",
        description = "Publish or replace the step plan for this conversation: one step per line, max " +
            MAX_STEPS + " steps",
        parameters = listOf(
            ToolParameter(
                "steps",
                ToolParamType.STRING,
                "One step per line; leading list markers such as '1. ' or '- ' are ignored",
            ),
        ),
        category = "plan",
        effect = ToolEffect.WRITE,
        requiresConfirmation = true,
    )

    override suspend fun invoke(argumentsJson: String): ToolResult {
        val raw = stringArg(argumentsJson, "steps")
        val titles = raw.split('\n')
            .map { normalizeTitle(it) }
            .filter { it.isNotEmpty() }
        if (titles.isEmpty()) {
            return ToolResult(name = spec.name, ok = false, errorMessage = "steps is empty: give one step per line")
        }
        if (titles.size > MAX_STEPS) {
            return ToolResult(
                name = spec.name,
                ok = false,
                errorMessage = "too many steps (" + titles.size + " > " + MAX_STEPS + "): merge or drop some",
            )
        }
        holder.replace(titles)
        return ToolResult(name = spec.name, ok = true, output = renderPlan(holder.snapshot()))
    }

    override fun planSnapshot(): List<PlanStep> = holder.snapshot()

    private fun normalizeTitle(line: String): String {
        var t = line.trim()
        // 模型常带列表标记；去掉后再判空，否则「1. 」会变成一条空步骤。
        t = t.removePrefix("- ").removePrefix("* ").trim()
        t = t.replace(LEADING_NUMBER, "").trim()
        return if (t.length > MAX_TITLE_CHARS) t.substring(0, MAX_TITLE_CHARS) else t
    }

    private companion object {
        /** 12 步足够描述一次任务；上限存在是为了让「计划块」不占满对话。 */
        const val MAX_STEPS = 12
        val LEADING_NUMBER = Regex("^[0-9]{1,2}[.)]\\s+")
    }
}

/**
 * `plan_update`：单步改状态 / 改标题。
 *
 * 不弹审批卡：它只改本会话计划块的状态标记，不碰文件 / 记忆 / 剪贴板；逐步弹卡会在一次
 * 任务里堆出十几张必须点的卡（审批疲劳比不弹卡更危险）。`plan_set` 才是确认点 ——
 * 这是与审查线「两个计划工具都走审批」建议的**有意分歧**。
 */
class PlanUpdateTool(private val holder: PlanStateHolder) : Tool, PlanEmittingTool {

    override val spec: ToolSpec = ToolSpec(
        name = "plan_update",
        description = "Update one step of the current plan: set its status and optionally its title",
        parameters = listOf(
            ToolParameter("index", ToolParamType.INTEGER, "1-based step index as shown by plan_set"),
            ToolParameter(
                "status",
                ToolParamType.STRING,
                "One of: pending, in_progress, done, blocked, skipped",
                enumValues = STATUS_WIRE,
            ),
            ToolParameter("title", ToolParamType.STRING, "Optional new title for this step", required = false),
        ),
        category = "plan",
        effect = ToolEffect.WRITE,
    )

    override suspend fun invoke(argumentsJson: String): ToolResult {
        val index = intArg(argumentsJson, "index", 0) - 1
        val statusRaw = stringArg(argumentsJson, "status").trim().lowercase()
        val status = PlanStepStatus.fromWire(statusRaw)
            ?: return ToolResult(
                name = spec.name,
                ok = false,
                errorMessage = "unknown status '" + statusRaw + "': use one of " + STATUS_WIRE.joinToString(","),
            )
        val title = stringArg(argumentsJson, "title").trim().take(MAX_TITLE_CHARS).ifEmpty { null }
        if (!holder.update(index, status, title)) {
            return ToolResult(
                name = spec.name,
                ok = false,
                errorMessage = "index out of range: the plan has " + holder.snapshot().size +
                    " steps; call plan_set first or use a valid 1-based index",
            )
        }
        return ToolResult(name = spec.name, ok = true, output = renderPlan(holder.snapshot()))
    }

    override fun planSnapshot(): List<PlanStep> = holder.snapshot()

    private companion object {
        /** 与 [PlanStepStatus.wire] 同源（枚举侧定义，工具只引用，避免第二份真值）。 */
        val STATUS_WIRE: List<String> = PlanStepStatus.entries.map { it.wire }
    }
}

/**
 * 计划的可回灌文本形态：`1. [in_progress] title`。
 *
 * 纯函数、无 UI 依赖 —— 模型读它确认「我写的计划被正确记录」，UI 另有独立渲染
 * （`feature-chat/PlanProgress`）。
 */
fun renderPlan(steps: List<PlanStep>): String {
    if (steps.isEmpty()) return "plan is empty"
    return steps.mapIndexed { i, step -> (i + 1).toString() + ". [" + step.status.wire + "] " + step.title }
        .joinToString("\n")
}

/** 装配两个计划工具（同一 [PlanStateHolder] 实例；顺序固定）。 */
fun planTools(holder: PlanStateHolder): List<Tool> = listOf(
    PlanSetTool(holder),
    PlanUpdateTool(holder),
)

/**
 * 单步标题的字符上限（W102 从 [PlanSetTool] 的 companion 提到文件级）。
 *
 * `plan_set` 一直截断到 120；`plan_update` 的 `title` 此前**没有上限**——同一条计划块里的
 * 两行可能一行 120、另一行上万字符（工具结果与回灌文本同比例膨胀）。两处共用同一常量，
 * 语义与 `plan_set` 对齐：超长截断而不是拒绝（模型给长标题不是错误，是啰嗦）。
 */
private const val MAX_TITLE_CHARS = 120
