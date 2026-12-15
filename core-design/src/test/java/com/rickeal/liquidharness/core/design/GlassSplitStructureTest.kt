package com.rickeal.liquidharness.core.design

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * 按钮拆开 v2（用户裁决）的两条**源码形态**结构判据 —— 与 G22/G23、
 * LensCanvasGuardTest 的调用点钉子同族：不是行为判据。
 *
 * 各自的必红变异：
 *  - 把按钮槽塞回标题玻璃条内（liquidGlass 回到外层 Row）⇒ topBar 用例 RED；
 *  - actions Row 移回 drawBackdrop 玻璃面板 Column 内 ⇒ dialog 用例 RED。
 *
 * 判别力边界（如实声明）：文本 / 位置形态抓不到「等价结构重排」—— 例如把 actions
 * 提取为顶层函数、或整文件重构换别名时会误红 / 漏报；语义面由 code review 与
 * 真机判据兜底（真机判据归主批：按钮与容器空隙 ≥6dp 的像素梯度行）。
 */
class GlassSplitStructureTest {

    private fun readSource(relative: String): String {
        // Gradle 单测工作目录 = 模块目录；IDE 里可能是仓库根 —— 两个候选都试
        // （同 LensCanvasGuardTest 的防 flaky 约定）。
        val candidates = listOf(File(relative), File("core-design/$relative"))
        val source = candidates.firstOrNull { it.isFile }?.readText()
        assertNotNull(
            source,
            "$relative 源码不可达（已试 ${candidates.joinToString { it.path }}）——" +
                "本钉子必须能读到源码，不得静默跳过",
        )
        return source!!
    }

    @Test
    fun topBarButtonsAreNotUnderTheTitleBarGlass() {
        val source = readSource("src/main/java/com/rickeal/liquidharness/core/design/GlassTopBar.kt")
        val outerRowStart = source.indexOf("Column(modifier = modifier.fillMaxWidth()) {")
        val navIcon = source.indexOf("if (navigationIcon != null)")
        val actions = source.indexOf("if (actions != null)")
        assertTrue(outerRowStart in 0 until navIcon, "锚点自检：外层 Row 区域必须存在")
        assertTrue(navIcon < actions, "锚点自检：标题段必须在外层 Row 与 actions 之间")
        // 三段容器（外层 Row）不得自带玻璃：玻璃只属于标题段；段间 8dp。
        val outerRegion = source.substring(outerRowStart, navIcon)
        assertTrue(
            outerRegion.contains("spacedBy(8.dp)"),
            "三段之间必须留 8dp 空隙（按钮拆开 v2 用户裁决值）",
        )
        assertTrue(
            !outerRegion.contains("liquidGlass"),
            "外层 Row 不得再挂整条 liquidGlass（按钮各自独立玻璃）；塞回玻璃条 ⇒ 本条必红",
        )
        // 标题段必须是 weight(1f) 的独立玻璃条。
        val titleRegion = source.substring(navIcon, actions)
        assertTrue(
            titleRegion.contains("weight(1f)") && titleRegion.contains("liquidGlass"),
            "标题段必须是 weight(1f) 的独立玻璃条",
        )
    }

    @Test
    fun dialogActionsRowSitsOutsideTheBackdropPanel() {
        val source = readSource("src/main/java/com/rickeal/liquidharness/core/design/LiquidDialog.kt")
        val call = source.indexOf("LiquidDialogPanel(")
        val panelDef = source.indexOf("private fun LiquidDialogPanel(")
        val backdrop = source.indexOf("drawBackdrop(")
        val actions = source.indexOf("actions { onDismiss() }")
        assertTrue(call in 0 until panelDef, "锚点自检：面板调用点必须在定义之前")
        assertTrue(backdrop > panelDef, "锚点自检：drawBackdrop 必须在玻璃面板函数内")
        assertEquals(
            1,
            source.split("drawBackdrop(").size - 1,
            "玻璃面板表面必须唯一（actions 独立区不得再画一层）",
        )
        assertTrue(
            actions in 0 until panelDef,
            "actions Row 必须在 LiquidDialog 函数体内（玻璃面板之外）；移回面板内 ⇒ 本条必红",
        )
        val gapRegion = source.substring(call, actions)
        assertTrue(
            gapRegion.contains("Spacer(Modifier.height(8.dp))"),
            "actions 与玻璃面板之间必须留 8dp（用户裁决值）",
        )
    }
}
