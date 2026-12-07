package com.rickeal.liquidharness.feature.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.GlassCard
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.model.PlanStep
import com.rickeal.liquidharness.core.model.PlanStepStatus

/**
 * 计划进度块（批 E）：贴输入区上方，展示当前会话的五格计划。
 *
 * 只展示不可编辑：真值源在工具侧（`PlanStateHolder`），UI 是 `PlanUpdated` 的单向镜像；
 * 编辑会立刻产生第二个写者（用户改了、模型没看见 ⇒ 下一次 `plan_update(index)` 改错行）。
 * 最多显示 6 条（工具上限 12）：计划块与对话争同一块垂直空间，超出显示一行「另有 N 条」。
 */
@Composable
internal fun PlanProgress(plan: List<PlanStep>, modifier: Modifier = Modifier) {
    if (plan.isEmpty()) return
    // W102：只数 DONE（见 [planDoneCount]）。SKIPPED 是「有意不做」，并进「已完成 N/M」
    // 会让「做了 2 件、跳过 1 件」被读成 3 件做完；跳过的那步在行内用「-」符号自证。
    val done = planDoneCount(plan)
    val colors = LocalGlassColors.current
    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        material = GlassMaterial.THIN,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.chat_plan_title, done, plan.size),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onGlass,
            )
            plan.take(MAX_VISIBLE).forEachIndexed { index, step ->
                PlanRow(index = index, step = step)
            }
            if (plan.size > MAX_VISIBLE) {
                Text(
                    text = stringResource(R.string.chat_plan_more, plan.size - MAX_VISIBLE),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onGlassSubtle,
                )
            }
        }
    }
}

@Composable
private fun PlanRow(index: Int, step: PlanStep) {
    val colors = LocalGlassColors.current
    val style = statusStyle(step.status)
    val statusLabel = stringResource(style.label)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // 符号对 TalkBack 无语义：整行读成「第 N 步 · 状态 · 标题」。
        modifier = Modifier.semantics {
            contentDescription = (index + 1).toString() + ". " + statusLabel + " " + step.title
        },
    ) {
        // 符号列固定宽度由内容决定（单字符），文字省略只作用在标题列。
        Text(
            text = style.symbol,
            style = MaterialTheme.typography.labelMedium,
            color = when (step.status) {
                PlanStepStatus.PENDING -> colors.onGlassSubtle
                PlanStepStatus.IN_PROGRESS -> colors.onGlass
                PlanStepStatus.DONE -> colors.onGlassMuted
                PlanStepStatus.BLOCKED -> colors.danger
                PlanStepStatus.SKIPPED -> colors.onGlassSubtle
            },
        )
        Text(
            text = (index + 1).toString() + ". " + step.title,
            style = MaterialTheme.typography.labelMedium,
            color = if (step.status == PlanStepStatus.DONE) colors.onGlassMuted else colors.onGlass,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 状态 → 符号 + 无障碍文案。五格穷尽：新增状态会让本函数编译失败（唯一的防漏机制）。 */
private data class PlanStatusStyle(val symbol: String, @StringRes val label: Int)

private fun statusStyle(status: PlanStepStatus): PlanStatusStyle = when (status) {
    PlanStepStatus.PENDING -> PlanStatusStyle("o", R.string.chat_plan_status_pending)
    PlanStepStatus.IN_PROGRESS -> PlanStatusStyle(">", R.string.chat_plan_status_in_progress)
    PlanStepStatus.DONE -> PlanStatusStyle("x", R.string.chat_plan_status_done)
    PlanStepStatus.BLOCKED -> PlanStatusStyle("!", R.string.chat_plan_status_blocked)
    PlanStepStatus.SKIPPED -> PlanStatusStyle("-", R.string.chat_plan_status_skipped)
}

/** 展示上限（见类头「为什么最多显示 6 条」）。 */
private const val MAX_VISIBLE = 6

/**
 * 「已完成 N / M」里的 N（W102）。
 *
 * 只数 [PlanStepStatus.DONE]。`SKIPPED` 是「有意不做」，不是完成（W101 曾把它并进 N：
 * 2 完成 + 1 跳过会显示 3/3，用户读成三件事都做完了）。
 *
 * 抽成顶层纯函数是为了**可判**：真机造不出 skipped（W101 已记 ⛔vacuous），
 * 内联 `count{}` 在 Compose 里无法 JVM 测试；`PlanProgressTest` 直接调本函数。
 */
internal fun planDoneCount(plan: List<PlanStep>): Int =
    plan.count { it.status == PlanStepStatus.DONE }
