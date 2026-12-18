package com.rickeal.liquidharness.core.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [DrawerReveal] 纯逻辑判据（W130 / H 线）。
 *
 * 钉四件事（探路件 §七·1）：R1 错峰映射边界（p=0 全 0 / p=1 全 1 / index 越大越滞后 /
 * 单调）、R2 样式映射边界（端点值 + 单调）、R3 零进度零成本语义（量化缓存：零半径
 * 不挂 effect、同台阶复用实例）、R4 count=1 退化恒等。
 *
 * 不冒充的部分（如实）：graphicsLayer draw 阶段行为（逐帧现读闭包、renderEffect
 * 挂载、嵌套玻璃无伪影）无 JVM 帧时钟不可测，由 merge 批真机判据 T1-T6 负责。
 */
class DrawerRevealTest {

    /** R1：错峰映射边界 —— p=0 全段 0；p=1 全段 1（末段尾窗恰好贴满 1）。 */
    @Test
    fun revealElementProgressBoundaries() {
        for (i in 0..2) {
            assertEquals("p=0 must map every segment to 0 (index=$i)", 0f, revealElementProgress(0f, i, 3), 0f)
            assertEquals("p=1 must map every segment to 1 (index=$i)", 1f, revealElementProgress(1f, i, 3), 1e-5f)
        }
        // 越界（拖拽过冲 / 负抖动）钳制到端点。
        assertEquals(0f, revealElementProgress(-0.5f, 1, 3), 0f)
        assertEquals(1f, revealElementProgress(1.5f, 2, 3), 1e-5f)
    }

    /** R1：index 越大越滞后（中段 0.5 处恰为半程）；对 reveal 单调。 */
    @Test
    fun revealElementProgressStaggerOrdering() {
        val mid = revealElementProgress(0.5f, 1, 3)
        assertEquals("middle segment sits at half progress when reveal=0.5", 0.5f, mid, 1e-5f)
        assertTrue("index 0 must lead at reveal=0.5", revealElementProgress(0.5f, 0, 3) > mid)
        assertTrue("index 2 must lag at reveal=0.5", revealElementProgress(0.5f, 2, 3) < mid)
        var prev = -1f
        var r = 0f
        while (r <= 1f) {
            val v = revealElementProgress(r, 1, 3)
            assertTrue("must be monotone in reveal at r=$r", v >= prev)
            prev = v
            r += 0.05f
        }
    }

    /** R2：样式映射边界 —— p=0 锐利原样、p=1 全隐（参数族上界）；各分量单调。 */
    @Test
    fun revealStyleOfEndpointsAndMonotone() {
        val zero = revealStyleOf(0f, maxBlurPx = 27f, driftPx = 12f)
        assertEquals(0f, zero.blurPx, 0f)
        assertEquals(1f, zero.alpha, 0f)
        assertEquals(0f, zero.driftY, 0f)
        val full = revealStyleOf(1f, maxBlurPx = 27f, driftPx = 12f)
        assertEquals(27f, full.blurPx, 0f)
        assertEquals(DRAWER_REVEAL_ALPHA_FLOOR, full.alpha, 1e-5f)
        assertEquals(12f, full.driftY, 0f)
        // 越界钳制到端点。
        assertEquals(1f, revealStyleOf(-1f, 27f, 12f).alpha, 0f)
        assertEquals(27f, revealStyleOf(2f, 27f, 12f).blurPx, 0f)
        // 单调：alpha 递减、模糊半径与下沉递增（跟手映射不做缓动）。
        var prevAlpha = 2f
        var prevBlur = -1f
        var p = 0f
        while (p <= 1f) {
            val s = revealStyleOf(p, 27f, 12f)
            assertTrue("alpha must be monotone decreasing at p=$p", s.alpha <= prevAlpha)
            assertTrue("blur must be monotone increasing at p=$p", s.blurPx >= prevBlur)
            prevAlpha = s.alpha
            prevBlur = s.blurPx
            p += 0.05f
        }
    }

    /** R3：零进度零成本 + 量化缓存语义（同台阶复用实例、亚台阶归零不挂 effect）。 */
    @Test
    fun blurCacheZeroCostAndQuantization() {
        val cache = DrawerRevealBlurCache()
        // 零 / 负半径不挂 effect（renderEffect = null 的纯函数侧形态）。
        assertNull("zero radius must not produce an effect", cache.effect(0f, stepPx = 1f))
        assertNull("negative radius must not produce an effect", cache.effect(-1f, stepPx = 1f))
        // 同一台阶级半径复用同一 RenderEffect 实例（RenderEffect 引用比较：
        // 每帧新建同值实例会触发图层重建 —— 见 DrawerReveal KDoc 性能纪律 3）。
        val a = cache.effect(6.3f, stepPx = 1f)
        val b = cache.effect(6.4f, stepPx = 1f)
        assertNotNull(a)
        assertNotNull(b)
        assertTrue("same stepped radius must reuse the same instance", a === b)
        // 不同台阶构建新实例。
        val c = cache.effect(8.6f, stepPx = 1f)
        assertTrue("a different stepped radius must build a new instance", c !== a)
        // 低于一个台阶的半径量化到 0 ⇒ 不挂 effect。
        assertNull("sub-step radius must quantify to zero (no effect)", cache.effect(0.3f, stepPx = 1f))
    }

    /** R4：count=1 退化恒等（整条统一消隐、无错峰）；count<=0 同样退化。 */
    @Test
    fun singleSegmentIsIdentity() {
        var r = 0f
        while (r <= 1f) {
            assertEquals("count=1 must be identity at r=$r", r.coerceIn(0f, 1f), revealElementProgress(r, 0, 1), 1e-5f)
            r += 0.1f
        }
        assertEquals(0.5f, revealElementProgress(0.5f, 0, 0), 1e-5f)
    }

    /**
     * R1 边界补充（W131 P3）：count ≥ 9 时 span 被 `coerceAtLeast(STAGGER)` 托底，
     * p=1 **不可能**全段 1（count=9 末段 ≈0.33、count=10 末段 = 0）—— 错峰模型在
     * 段数过多时数学上到不了满进度。本条把真实边界钉住：现役 revealCount=3 恒在
     * 安全区（p=1 全段 1），复用到更多段时须先改错峰模型（KDoc 已限定 count ≤ 8）。
     */
    @Test
    fun revealElementProgressCountNineBoundaryIsHonest() {
        // count=9：span = 1 − 0.12×8 = 0.04 → 托底 0.12；末段 p=1 = 0.04/0.12 ≈ 0.333。
        assertEquals(0.3333f, revealElementProgress(1f, 8, 9), 1e-3f)
        // count=10：末段 p=1 = (1 − 1.08)/0.12 < 0 ⇒ 钳到 0（完全消隐不到）。
        assertEquals(0f, revealElementProgress(1f, 9, 10), 0f)
        // 现役 count=3 不受影响：p=1 全段 1。
        for (i in 0..2) {
            assertEquals(1f, revealElementProgress(1f, i, 3), 1e-5f)
        }
    }

    /** W133：汇聚横移端点 + 越界钳制 + 单调（段左缘从 from 线性移到中心对齐位 target）。 */
    @Test
    fun revealConvergeXEndpointsMonotoneAndClamped() {
        val from = 100f
        val target = 480f
        assertEquals("p=0 must stay at from", from, revealConvergeX(from, target, 0f), 0f)
        assertEquals("p=1 must reach target", target, revealConvergeX(from, target, 1f), 1e-4f)
        assertEquals("p<0 must clamp to from", from, revealConvergeX(from, target, -0.5f), 0f)
        assertEquals("p>1 must clamp to target", target, revealConvergeX(from, target, 1.5f), 1e-4f)
        assertEquals("p=0.5 must be the linear midpoint", 290f, revealConvergeX(from, target, 0.5f), 1e-3f)
        var prev = Float.NEGATIVE_INFINITY
        var p = 0f
        while (p <= 1f) {
            val v = revealConvergeX(from, target, p)
            assertTrue("must be monotone increasing in p at p=$p", v >= prev)
            prev = v
            p += 0.05f
        }
    }

    /** W133：标题胶囊收窄到融合宽（p=0 原宽、p=1 56dp、单调不增；倒挂输入不得反向放大）。 */
    @Test
    fun revealConvergeWidthShrinksToMergedCapsule() {
        assertEquals("W133 融合终点宽 = 56dp", 56f, DRAWER_REVEAL_MERGE_WIDTH_DP, 0f)
        assertEquals("p=0 must keep the natural width", 800f, revealConvergeWidth(800f, 56f, 0f), 0f)
        assertEquals("p=1 must shrink to the merged capsule", 56f, revealConvergeWidth(800f, 56f, 1f), 1e-4f)
        assertEquals("p=0.5 must be the linear midpoint", 428f, revealConvergeWidth(800f, 56f, 0.5f), 1e-3f)
        // mergedWidth > fromWidth（布局异常）时目标按 ≤ 原宽收紧：不得反向放大。
        assertEquals("merged > from must not inflate the capsule", 800f, revealConvergeWidth(800f, 900f, 1f), 0f)
        // 越界进度钳到端点。
        assertEquals(800f, revealConvergeWidth(800f, 56f, -1f), 0f)
        assertEquals(56f, revealConvergeWidth(800f, 56f, 2f), 1e-4f)
        var prev = Float.MAX_VALUE
        var p = 0f
        while (p <= 1f) {
            val v = revealConvergeWidth(800f, 56f, p)
            assertTrue("must be monotone non-increasing at p=$p", v <= prev)
            prev = v
            p += 0.05f
        }
    }
}
