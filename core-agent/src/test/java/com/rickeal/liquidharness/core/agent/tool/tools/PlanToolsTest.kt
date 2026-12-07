package com.rickeal.liquidharness.core.agent.tool.tools

import com.rickeal.liquidharness.core.model.PlanStepStatus
import com.rickeal.liquidharness.core.model.ToolEffect
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 批 E 计划工具的行为判据。
 *
 * 覆盖的是**生产者**一侧（工具解析与状态机）；「事件是否发出去」由
 * `ToolCallExecutor` 侧的接线保证（`PlanEmittingTool` 标记），不在这里伪造事件通道。
 */
class PlanToolsTest {

    private fun set(holder: PlanStateHolder, steps: String) = runBlocking {
        PlanSetTool(holder).invoke("{\"steps\":" + quote(steps) + "}")
    }

    private fun update(holder: PlanStateHolder, index: Int, status: String) = runBlocking {
        PlanUpdateTool(holder).invoke("{\"index\":" + index + ",\"status\":\"" + status + "\"}")
    }

    /** JSON 字符串转义只处理本测试用到的换行与引号，避免为测试引第三方库。 */
    private fun quote(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    @Test
    fun planSetSplitsLinesAndIgnoresListMarkers() {
        val holder = PlanStateHolder()
        val result = set(holder, "1. read the file\n- patch it\n\n3) verify")

        assertTrue(result.ok)
        assertEquals(listOf("read the file", "patch it", "verify"), holder.snapshot().map { it.title })
        assertTrue(holder.snapshot().all { it.status == PlanStepStatus.PENDING })
        // 回灌文本编号从 1 起，模型据此决定 plan_update 的 index。
        assertTrue(result.output.startsWith("1. [pending] read the file"))
    }

    @Test
    fun planSetRejectsEmptyAndTooManySteps() {
        val empty = PlanStateHolder()
        assertFalse(set(empty, "  \n  ").ok)
        assertTrue(empty.snapshot().isEmpty())

        val many = PlanStateHolder()
        val result = set(many, (1..13).joinToString("\n") { "step " + it })
        assertFalse(result.ok)
        // 拒绝必须**不落状态**：半截计划比没有计划更糟（UI 会显示一份不存在的计划）。
        assertTrue(many.snapshot().isEmpty())
    }

    @Test
    fun planSetTruncatesOverlongTitle() {
        val holder = PlanStateHolder()
        assertTrue(set(holder, "x".repeat(300)).ok)
        assertEquals(120, holder.snapshot().single().title.length)
    }

    /**
     * W102：`plan_update` 改标题也必须走同一条 120 字上限。
     *
     * 此前只有 `plan_set` 截断 —— 模型可以在 `plan_update` 里塞一个上万字符的标题，
     * 工具结果与回灌文本同比例膨胀（同一份计划里一行 120、一行 10000）。
     */
    @Test
    fun planUpdateTruncatesOverlongTitleToSameCap() {
        val holder = PlanStateHolder()
        set(holder, "a")
        val longTitle = "y".repeat(500)
        val result = runBlocking {
            PlanUpdateTool(holder).invoke("{\"index\":1,\"status\":\"done\",\"title\":" + quote(longTitle) + "}")
        }
        assertTrue(result.ok)
        assertEquals(120, holder.snapshot().single().title.length)
        // 状态改动不能因为标题截断而丢失。
        assertEquals(PlanStepStatus.DONE, holder.snapshot().single().status)
    }

    @Test
    fun planUpdateMarksOneStepAndKeepsOthers() {
        val holder = PlanStateHolder()
        set(holder, "a\nb\nc")

        val result = update(holder, 2, "in_progress")

        assertTrue(result.ok)
        assertEquals(
            listOf(PlanStepStatus.PENDING, PlanStepStatus.IN_PROGRESS, PlanStepStatus.PENDING),
            holder.snapshot().map { it.status },
        )
        assertTrue(result.output.contains("2. [in_progress] b"))
    }

    /** 五格全部可解析（大小写与连字符宽容），未知值必须被拒而不是静默落成 PENDING。 */
    @Test
    fun planUpdateAcceptsFiveStatusesAndRejectsUnknown() {
        val holder = PlanStateHolder()
        set(holder, "a")
        listOf(
            "pending" to PlanStepStatus.PENDING,
            "in_progress" to PlanStepStatus.IN_PROGRESS,
            "in-progress" to PlanStepStatus.IN_PROGRESS,
            "DONE" to PlanStepStatus.DONE,
            "blocked" to PlanStepStatus.BLOCKED,
            "skipped" to PlanStepStatus.SKIPPED,
        ).forEach { (wire, expected) ->
            assertTrue(update(holder, 1, wire).ok, "status should parse: " + wire)
            assertEquals(expected, holder.snapshot().single().status)
        }
        assertFalse(update(holder, 1, "doneish").ok)
        assertEquals(PlanStepStatus.SKIPPED, holder.snapshot().single().status)
    }

    @Test
    fun planUpdateRejectsOutOfRangeIndexWithExecutableHint() {
        val holder = PlanStateHolder()
        set(holder, "a")

        val zero = update(holder, 0, "done")
        val beyond = update(holder, 9, "done")

        assertFalse(zero.ok)
        assertFalse(beyond.ok)
        assertTrue(beyond.errorMessage!!.contains("plan_set"))
    }

    /** 两个计划工具都是 WRITE（ASK 模式下不下发），且只有 plan_set 弹审批卡。 */
    @Test
    fun planToolsDeclareWriteEffectAndOnlySetRequiresConfirmation() {
        val holder = PlanStateHolder()
        val tools = planTools(holder)
        assertEquals(listOf("plan_set", "plan_update"), tools.map { it.spec.name })
        assertTrue(tools.all { it.spec.effect == ToolEffect.WRITE })
        assertTrue(tools.first { it.spec.name == "plan_set" }.spec.requiresConfirmation)
        assertFalse(tools.first { it.spec.name == "plan_update" }.spec.requiresConfirmation)
    }
}
