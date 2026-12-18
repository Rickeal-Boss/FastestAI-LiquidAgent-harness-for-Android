package com.rickeal.liquidharness.core.overlay

import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LiquidDrawerState] 纯逻辑判据（W126 批C / ③）。
 *
 * 钉三件事：模糊进度换算与旧壳**逐字节同语义**（NaN 兜 0 / coerce 0..1）、isOpen 的
 * 过半判定、scrim 随进度渐入。拖拽手感与动画时长由真机判据负责，本类不冒充。
 */
class LiquidDrawerShellTest {

    private fun stateOf(width: Float, offset: Float): LiquidDrawerState =
        LiquidDrawerState().apply {
            onWidthChanged(width)
            dragBy(offset + width) // 从 -width 拖到目标 offset（offset+width ≥ 0 时向右拖）
        }

    @Test
    fun blurProgressIsZeroWhenUninitialized() {
        val state = LiquidDrawerState()
        // 首帧布局前：offset NaN ⇒ 兜 0（与旧壳 M3 currentOffset NaN 兜 0 同语义）。
        assertEquals(0f, state.blurProgress, 1e-6f)
        assertFalse(state.isOpen)
    }

    @Test
    fun blurProgressIsOneWhenFullyOpen() {
        val state = stateOf(width = 900f, offset = 0f)
        assertEquals(1f, state.blurProgress, 1e-6f)
        assertTrue(state.isOpen)
    }

    @Test
    fun blurProgressIsZeroWhenFullyClosed() {
        val state = stateOf(width = 900f, offset = -900f)
        assertEquals(0f, state.blurProgress, 1e-6f)
        assertFalse(state.isOpen)
    }

    @Test
    fun blurProgressFollowsOffsetLinearly() {
        val state = stateOf(width = 900f, offset = -450f)
        assertEquals(0.5f, state.blurProgress, 1e-4f)
    }

    @Test
    fun isOpenIsHalfWidthThreshold() {
        // 过半（-450 > -450 为假，-449 > -450 为真）：阈值语义 = 严格大于中点。
        assertFalse(stateOf(width = 900f, offset = -450f).isOpen)
        assertTrue(stateOf(width = 900f, offset = -449f).isOpen)
    }

    @Test
    fun scrimAlphaIsTwentyFourPercentOfProgress() {
        val open = stateOf(width = 900f, offset = 0f)
        assertEquals(0.24f, open.scrimAlpha, 1e-6f)
        val half = stateOf(width = 900f, offset = -450f)
        assertEquals(0.12f, half.scrimAlpha, 1e-4f)
    }

    @Test
    fun dragByClampsToAnchors() {
        val state = LiquidDrawerState().apply { onWidthChanged(900f) }
        // 关闭态向左拖：钳在 -width。
        state.dragBy(-500f)
        assertEquals(-900f, state.offset, 1e-6f)
        // 打开态向右拖：钳在 0。
        state.dragBy(2500f)
        assertEquals(0f, state.offset, 1e-6f)
    }

    @Test
    fun widthChangeKeepsOffsetAnchored() {
        val state = LiquidDrawerState().apply { onWidthChanged(900f) }
        assertEquals(-900f, state.offset, 1e-6f)
        // 宽度变化（旋转 / 分屏）：按比例重锚（关闭仍贴 -w，半开保持半开）。
        state.onWidthChanged(1200f)
        assertEquals(-1200f, state.offset, 1e-6f)
        state.dragBy(600f) // -1200 → -600（半开）
        assertEquals(-600f, state.offset, 1e-4f)
        state.onWidthChanged(800f)
        assertEquals(-400f, state.offset, 1e-4f)
    }

    @Test
    fun animDurationMatchesReferenceMeasurement() {
        // v3 蓝本 0.2-0.24s：220ms 落在区间内。
        assertTrue(LIQUID_DRAWER_ANIM_MS in 200..240)
    }

    @Test
    fun drawerDragStartsAtUsesDownPositionNotPostSlopPosition() {
        assertTrue(drawerDragStartsAt(0f, 120f, isOpen = false))
        assertTrue(drawerDragStartsAt(119f, 120f, isOpen = false))
        assertFalse(drawerDragStartsAt(120f, 120f, isOpen = false))
        assertFalse(drawerDragStartsAt(900f, 120f, isOpen = false))
        // 打开态：全屏任意起点可拖回。
        assertTrue(drawerDragStartsAt(900f, 120f, isOpen = true))
    }

    @Test
    fun drawerEdgeGestureUsesDownPositionAndExcludesSystemBackZone() {
        val source = listOf(
            File("src/main/java/com/rickeal/liquidharness/core/overlay/LiquidDrawerShell.kt"),
            File("core-overlay/src/main/java/com/rickeal/liquidharness/core/overlay/LiquidDrawerShell.kt"),
        ).firstOrNull { it.isFile }?.readText()
        assertNotNull("LiquidDrawerShell.kt 源码不可达——本钉子不得静默跳过", source)
        val text = source!!
        assertTrue("起拖判据必须读按下点", text.contains("drawerDragStartsAt(down.position.x, edgeSwipePx, state.isOpen)"))
        assertFalse("旧后-slop start.x 判据不得复活", text.contains("start.x < edgeSwipePx"))
        assertTrue("左缘带必须向系统申报手势排除（否则与返回手势打架）", text.contains("systemGestureExclusion()"))
        assertTrue("手势主体须 awaitFirstDown 拿按下点", text.contains("awaitFirstDown(requireUnconsumed = false)"))
    }
}
