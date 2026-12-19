package com.rickeal.liquidharness.feature.chat

import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.LandscapeContentMaxWidth
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * W140 A 横屏限宽判据（横屏 COMPACT 本机不可达 ⇒ JVM 判据兜底，真机档位登记「未定档」）：
 *  - 档位值钉死 [LandscapeContentMaxWidth] == 520dp（防随手漂移）；
 *  - 顶部页签条（AppScaffold）与空态卡（ChatMessageList）必须真的挂上该限宽。
 *
 * 必红形态：删 `.widthIn(max = LandscapeContentMaxWidth)` 或换成 `widthIn(max = 999.dp)`
 * ⇒ `indexOf` 取不到 / 顺序失配 ⇒ 本条 RED。
 * 判别力边界：文本形态抓不到「等价重排」（如限宽改到外层容器），视觉效果由真机横屏截图验收兜底。
 */
class ChatContentWidthTest {

    /** Gradle 单测工作目录 = 模块目录；IDE 里可能是仓库根 —— 候选按序试，全不可达则判红。 */
    private fun readSource(vararg candidates: String): String {
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
        val source = assertNotNull(file, "${candidates.joinToString(" / ")} 源码不可达——本钉子不得静默跳过")
        return source.readText()
    }

    @Test
    fun landscapeContentMaxWidthPinned() {
        // 独立常量档：候选 480/520dp，当前裁定 520dp（钉死防漂移）。
        assertEquals(520.dp, LandscapeContentMaxWidth)
    }

    @Test
    fun topTabBarAndEmptyStateUseWidthLimit() {
        val appScaffold = readSource(
            "../app/src/main/java/com/rickeal/liquidharness/ui/AppScaffold.kt",
            "app/src/main/java/com/rickeal/liquidharness/ui/AppScaffold.kt",
        )
        val alignIdx = appScaffold.indexOf(".align(Alignment.TopCenter)")
        val widthIdx = appScaffold.indexOf(".widthIn(max = LandscapeContentMaxWidth)")
        val fillIdx = appScaffold.indexOf(".fillMaxWidth()")
        assertTrue(alignIdx > 0, "Top 页签条必须 align(Alignment.TopCenter)")
        assertTrue(widthIdx > alignIdx, "页签条限宽必须写在 .align(Alignment.TopCenter) 之后")
        assertTrue(fillIdx > widthIdx, "页签条限宽必须先于 .fillMaxWidth()（否则被外层 fill 拉满）")

        val chatList = readSource(
            "src/main/java/com/rickeal/liquidharness/feature/chat/ChatMessageList.kt",
            "feature-chat/src/main/java/com/rickeal/liquidharness/feature/chat/ChatMessageList.kt",
        )
        val emptyIdx = chatList.indexOf("GlassEmptyState(")
        assertTrue(emptyIdx > 0, "GlassEmptyState 调用必须存在")
        val emptyWidthIdx = chatList.indexOf("modifier = Modifier.widthIn(max = LandscapeContentMaxWidth)")
        assertTrue(emptyWidthIdx > emptyIdx, "空态卡限宽必须作为 modifier 传给 GlassEmptyState(")
    }

    /** W140 批3（A）：输入栏限宽（ChatInputBar 顶层 Column）+ ChatInputSlot 列水平居中。 */
    @Test
    fun inputBarUsesWidthLimitAndIsCentered() {
        val inputBar = readSource(
            "src/main/java/com/rickeal/liquidharness/feature/chat/ChatInputBar.kt",
            "feature-chat/src/main/java/com/rickeal/liquidharness/feature/chat/ChatInputBar.kt",
        )
        val columnIdx = inputBar.indexOf("Column(modifier = modifier")
        val widthIdx = inputBar.indexOf("widthIn(max = LandscapeContentMaxWidth)")
        assertTrue(columnIdx > 0, "ChatInputBar 顶层 Column 必须存在")
        assertTrue(widthIdx > columnIdx, "输入栏限宽必须挂在顶层 Column 上（widthIn(max = LandscapeContentMaxWidth)）")
        val slot = readSource(
            "src/main/java/com/rickeal/liquidharness/feature/chat/ChatInputSlot.kt",
            "feature-chat/src/main/java/com/rickeal/liquidharness/feature/chat/ChatInputSlot.kt",
        )
        assertTrue(
            slot.contains("horizontalAlignment = Alignment.CenterHorizontally"),
            "ChatInputSlot 的 Column 必须水平居中（限宽后居中，竖屏 360dp < 520 不变）",
        )
    }
}
