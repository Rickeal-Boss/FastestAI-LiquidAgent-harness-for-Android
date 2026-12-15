package com.rickeal.liquidharness.core.design

import kotlin.test.Test
import kotlin.test.assertEquals

/** W129：输入栏底垫随坞展开进度插值（收起贴按钮底 → 展开让出面板）。 */
class DockInsetTest {

    @Test
    fun collapsedEqualsAlignWithButtonBottom() {
        // 3x 密度：4dp = 12px 收起底垫；84dp = 252px 展开底垫。
        assertEquals(12, dockBottomReservePx(collapsedPx = 12f, expandedPx = 252f, progress = 0f))
    }

    @Test
    fun expandedEqualsReservePanelBand() {
        assertEquals(252, dockBottomReservePx(collapsedPx = 12f, expandedPx = 252f, progress = 1f))
        // 中点线性插值：12 + (252-12)*0.5 = 132。
        assertEquals(132, dockBottomReservePx(collapsedPx = 12f, expandedPx = 252f, progress = 0.5f))
    }

    @Test
    fun progressClampedAndNeverNegative() {
        assertEquals(252, dockBottomReservePx(12f, 252f, 1.4f))
        assertEquals(12, dockBottomReservePx(12f, 252f, -0.3f))
        // 退化输入（展开底垫反而更小）仍不得给出负底垫。
        assertEquals(0, dockBottomReservePx(12f, -50f, 1f))
    }
}
