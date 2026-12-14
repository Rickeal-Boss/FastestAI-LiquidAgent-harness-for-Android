package com.rickeal.liquidharness.core.design.popup

import androidx.compose.animation.core.FastOutSlowInEasing
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LiquidPopupProgress] 表驱动判据（W126 批A / ⑩）。
 *
 * 钉的是纯函数与弹簧规格：contentAlpha 的端点 / 单调性 / smoothstep 中点、两轴弹簧
 * 的欠阻尼与刚度差（蛋形相位差的来源）、纵向先行量。绘制形态（blob 观感）由真机
 * 逐帧截图判据负责，本类不冒充。
 */
class LiquidPopupTest {

    @Test
    fun contentAlphaIsZeroBeforeLateFadeStart() {
        assertEquals(0f, LiquidPopupProgress.contentAlpha(0f), 1e-6f)
        assertEquals(0f, LiquidPopupProgress.contentAlpha(LiquidPopupProgress.CONTENT_ALPHA_START), 1e-6f)
        // 起点之前（含负值钳制）一律透明。
        assertEquals(0f, LiquidPopupProgress.contentAlpha(-0.5f), 1e-6f)
    }

    @Test
    fun contentAlphaIsOneWhenScaleSettled() {
        assertEquals(1f, LiquidPopupProgress.contentAlpha(1f), 1e-6f)
        // 越界（弹簧过冲把 scale 推过 1）钳制在 1。
        assertEquals(1f, LiquidPopupProgress.contentAlpha(1.5f), 1e-6f)
    }

    @Test
    fun contentAlphaMidpointIsSmoothstepHalf() {
        val mid = (LiquidPopupProgress.CONTENT_ALPHA_START + 1f) / 2f
        assertEquals(0.5f, LiquidPopupProgress.contentAlpha(mid), 1e-4f)
    }

    @Test
    fun contentAlphaIsMonotonicNonDecreasing() {
        var prev = LiquidPopupProgress.contentAlpha(0f)
        var steps = 0
        var t = 0.05f
        while (t <= 1f) {
            val cur = LiquidPopupProgress.contentAlpha(t)
            assertTrue("contentAlpha must be non-decreasing at t=$t", cur >= prev - 1e-6f)
            prev = cur
            t += 0.05f
            steps++
        }
        assertTrue("sampling must cover the curve", steps >= 15)
    }

    @Test
    fun scaleYSpringIsUnderdampedAndStifferThanX() {
        val y = LiquidPopupProgress.scaleYSpec()
        val x = LiquidPopupProgress.scaleXSpec()
        // 欠阻尼 = 液体过冲的来源；阻尼 1 = 临界（无过冲）。
        assertTrue("scaleY must be underdamped", y.dampingRatio < 1f)
        assertTrue("scaleX must be underdamped", x.dampingRatio < 1f)
        // 纵向刚度更大 ⇒ 先到位，与先行量共同构成蛋形窗口。
        assertTrue("scaleY stiffness must exceed scaleX", y.stiffness > x.stiffness)
        assertEquals(0.7f, y.dampingRatio, 1e-6f)
    }

    @Test
    fun scaleYLeadIsPositiveButShort() {
        assertTrue(LiquidPopupProgress.SCALE_Y_LEAD_MS > 0)
        // 蓝本全程 ≈270ms：先行量必须是「相位差」而不是「第二拍」。
        assertTrue(LiquidPopupProgress.SCALE_Y_LEAD_MS < 120)
    }

    @Test
    fun dismissSpecIsShortCriticalTween() {
        val spec = LiquidPopupProgress.dismissSpec()
        assertEquals(180, spec.durationMillis)
        // 收回无过冲：FastOutSlowIn 端点值收敛到 1 且末端斜率为 0。
        assertEquals(1f, FastOutSlowInEasing.transform(1f), 1e-6f)
        assertTrue(abs(FastOutSlowInEasing.transform(0.9f) - 1f) < 0.05f)
    }
}
