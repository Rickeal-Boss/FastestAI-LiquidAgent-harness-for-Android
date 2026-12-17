package com.rickeal.liquidharness.core.design.liquid

import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * W132 柔光波「预算按 **inflate 后**的阴影层尺寸判」回归锚（探路件 §八·2-6）：
 *
 * v1 缺陷：[ShadowNode] 只按**节点尺寸**调 [GlassLayerBudget.allows]，节点本身在预算内、
 * 外扩（`maxR×4 + offset`，halo 半径更大后外扩随之放大）后可能超 4096 / 4M——层分配
 * 失败真机整块黑。W132 起预算判 `size + pad`（inflate 后）。
 *
 * 本件钉 [GlassLayerBudget] 的纯函数边界（inflate 判定在 ShadowNode 侧，由
 * GlassGlowCallSitesTest 的源码形态判据钉「预算调用含 pad」——跨模块 internal 不可见，
 * 源码形态判据补位，见 core-design test）。
 */
class GlassLayerBudgetInflateTest {

    @Test
    fun normalButtonInflatedStaysWithinBudget() {
        // 常规按钮 48dp@3x + REGULAR halo 8dp@3x 外扩，远在预算内（正控：判据非「永远拒绝」）。
        val pad = 8f * 3f * 4f
        assertTrue(GlassLayerBudget.allows(48f * 3f + pad, 48f * 3f + pad))
    }

    @Test
    fun longBubbleNodePassesButInflatedFails() {
        // 长气泡：节点 2200×900（1.98M px²）在 4M 内；inflate（+10dp@3x×4 = +120px）
        // 后 2320×1020 ≈ 2.37M 仍在内 —— 换更极端的 2400×1500（3.6M 在内、inflate 后超）。
        val w = 2400f
        val h = 1500f
        assertTrue(w * h <= GlassLayerBudget.MAX_AREA_PX, "节点本身在预算内（正控前提）")
        val pad = 10f * 3f * 4f
        assertTrue(
            !GlassLayerBudget.allows(w + pad, h + pad),
            "inflate 后超 4M 必须拒绝（v2 缺陷回归锚）",
        )
    }

    @Test
    fun oversizedDimensionStillRejected() {
        // 单边 4096 上限不因 inflate 判定而放宽：节点 4000px 在单边内，
        // inflate（+10dp@3x×4 = +120px）后 4120 > 4096 须拒绝。
        val pad = 10f * 3f * 4f
        assertTrue(GlassLayerBudget.allows(4000f, 100f), "节点单边 <4096 在预算内")
        assertTrue(!GlassLayerBudget.allows(4000f + pad, 100f + pad), "inflate 后单边越界须拒绝")
    }
}
