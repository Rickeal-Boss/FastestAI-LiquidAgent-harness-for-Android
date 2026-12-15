package com.rickeal.liquidharness.core.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * D1 布局级尺寸弹簧的三档规格（W127 基建批 / ⑥ 二阶段与 ④ 共用）。
 *
 * 与「视觉 scale 拉伸」的区别：本基建走 **`Modifier.layout{}` 布局级** —— measure 阶段
 * 现读 `Animatable.value`，内容随尺寸**真重排**（v6 蓝本：iOS App Store 搜索胶囊随滚动
 * 膨胀、文字随宽换行），不是 graphicsLayer 的视觉拉伸。
 *
 * 三档的对照系（全部现役实值）：
 *  - 按压回弹 `spring(ζ=0.6, 250)`（欠阻尼、回弹数拍）
 *  - `DampedDragAnimation.followValue` `spring(1f, 1000, vt=0.001)`（临界跟手、无过冲）
 *  - `LiquidMotion.TabSwitch` `spring(NoBouncy, 1000)` ≈120ms 收敛（指示器快于内容）
 *  - `LiquidPopupProgress` 纵向 `spring(ζ=0.7, 500)` / 横向 `spring(ζ=0.7, 400)`（W126 实参）
 *
 * ## 双路径分工（连续形变 vs 离散终态）
 *
 *  - **连续**（滚动/拖拽驱动的形变）：[Gesture] 跟手无过冲 —— 过冲会在方向反转时打架
 *    （`TabSwitch` KDoc 真机录屏实证漂移越界）；
 *  - **离散展开**（④ Tab 面板、抽屉两段式终态）：[Expand]（推定档）与 [ExpandAlt]
 *    （W126 LiquidPopup 实参档）**两套并存**，真机 A/B 对比录屏后裁决，不预裁
 *    （同 W127 Expand 档先例）；
 *  - **离散收起**：[Collapse] 固定时长 tween —— 收起/转场要可预测（CircularReveal 铁律：
 *    转场不用欠阻尼弹簧，过冲干扰下一动作起点），时长与 `LiquidPopup` dismiss 同源。
 */
object SizeSpring {

    /** 连续跟手档：逐字同 [DampedDragAnimation.followValue]（临界阻尼，零过冲）。 */
    val Gesture: SpringSpec<Float> = spring(
        dampingRatio = 1f,
        stiffness = 1000f,
        visibilityThreshold = 0.001f,
    )

    /**
     * 离散展开档（推定）：ζ=0.72 / stiffness=380，夹在 Snappy 与 Default 之间。
     * 真机 A/B 对比 [ExpandAlt] 后裁决（不预裁）。
     */
    val Expand: SpringSpec<Float> = spring(
        dampingRatio = 0.72f,
        stiffness = 380f,
    )

    /**
     * 离散展开档（W126 实参备选）：逐字同 `LiquidPopupProgress.scaleXSpec()`
     * （ζ=0.7 / 400；LiquidPopup 纵向为 500，横向 400 是与布局级宽度最近的一档）。
     * 真机 A/B 对比 [Expand] 后裁决（不预裁）。
     */
    val ExpandAlt: SpringSpec<Float> = spring(
        dampingRatio = 0.7f,
        stiffness = 400f,
    )

    /** 离散收起档：tween 180ms FastOutSlowIn（同 `LiquidPopupProgress.dismissSpec()`）。 */
    val Collapse: TweenSpec<Float> = tween(
        durationMillis = 180,
        easing = FastOutSlowInEasing,
    )
}

/**
 * 布局级尺寸弹簧的状态控制器：持有 [Animatable]，消费方在 **measure 阶段现读**
 * [animatable]`.value`（[springWidth] / [springHeight]）—— 零组合期重组，与
 * `CircularReveal` 的「lambda 现读、零重组」范式同构。
 *
 * settle 判据（用户字面「动画结束即 commit」）：[expandTo] / [collapseTo] 的协程在
 * 弹簧/tween 收敛后才结束 ⇒ `animatable.isRunning == false` 时 `animatable.value` 即
 * 目标值，布局宽度（`= value.toInt()`）随之 commit。不引入 velocity 阈值等中间判据。
 *
 * @param scope 调用方的组合期协程域（`rememberSpringSizeState` 注入
 *   `rememberCoroutineScope()`）；组合离域时动画随域取消。
 */
class SpringSizeState(
    private val scope: CoroutineScope,
    initial: Float,
) {
    val animatable = Animatable(initial)

    /** 连续跟手（滚动/拖拽驱动）：[SizeSpring.Gesture]，UNDISPATCHED 首帧即生效。 */
    fun follow(px: Float): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        animatable.animateTo(px, SizeSpring.Gesture)
    }

    /** 离散展开：默认 [SizeSpring.Expand]，可传 [SizeSpring.ExpandAlt] 供真机 A/B 对比。 */
    fun expandTo(px: Float, spec: AnimationSpec<Float> = SizeSpring.Expand): Job =
        scope.launch { animatable.animateTo(px, spec) }

    /** 离散收起：[SizeSpring.Collapse]（固定时长 tween，时序可预测）。 */
    fun collapseTo(px: Float): Job = scope.launch { animatable.animateTo(px, SizeSpring.Collapse) }
}

/** 组合期helper：注入 `rememberCoroutineScope()` 并 remember 状态实例。 */
@Composable
fun rememberSpringSizeState(initial: Float): SpringSizeState {
    val scope = rememberCoroutineScope()
    return remember { SpringSizeState(scope, initial) }
}

/**
 * 布局级宽度弹簧：measure 阶段现读 [state] 的动画值，把子级约束锁到该宽度 ——
 * 内容随尺寸真重排（不是视觉 scale）。宽度读数发生在 measure 内 ⇒ 每帧只失效本节点
 * 子树，不波及父级。
 *
 * ⚠️ 玻璃管线交互（消费方必读，见 `SpringSize` KDoc 与基建深挖件 §2.4）：尺寸动画期间
 * `DrawBackdropNode` 每帧重跑 `GlassLayerBudget.allows(w,h)` 与 `recordLayer` ——
 * 尺寸跨预算临界会触发降级切换（观感跳变），消费方须配合 [SizeBudgetHysteresis] 守卫。
 */
fun Modifier.springWidth(state: SpringSizeState): Modifier = layout { measurable, constraints ->
    val w = state.animatable.value.toInt().coerceAtLeast(0)
    val p = measurable.measure(constraints.copy(maxWidth = w, minWidth = w))
    layout(w, p.height) { p.place(0, 0) }
}

/** 布局级高度弹簧，语义同 [springWidth]（纵向版本，④ 抽屉两段式高度档备用）。 */
fun Modifier.springHeight(state: SpringSizeState): Modifier = layout { measurable, constraints ->
    val h = state.animatable.value.toInt().coerceAtLeast(0)
    val p = measurable.measure(constraints.copy(maxHeight = h, minHeight = h))
    layout(p.width, h) { p.place(0, 0) }
}

/**
 * 玻璃图层预算的**尺寸跨临界滞后守卫**（纯函数）。
 *
 * 为什么需要滞后：`DrawBackdropNode.measure()` 每帧跑 `GlassLayerBudget.allows(w,h)`，
 * 尺寸在临界（单边 4096px / 面积 400 万 px²）附近抖动时 `layoutLayerBlock` ↔
 * `layoutLayerBlockLean`（无 Offscreen）每帧切换 = 观感跳变；且 `recordLayer` 每帧
 * 重申请纹理（W62 黑块根因即纹理超额）。进入降级后要求尺寸**回落 10%+** 才恢复，
 * 把切换频率压到每方向一次。
 *
 * ⛔ 本波只落纯函数 + JVM 判据：生产消费点在 `core-design-liquid` 的
 * `DrawBackdropNode`（G10 余 1 封死，本波不碰）⇒ 挂接留待该模块拆分层，如实登记。
 */
object SizeBudgetHysteresis {

    /** 退出降级要求的回落幅度（相对预算上限的比例）：面积须 ≤ 上限 × (1 − 10%)。 */
    const val EXIT_MARGIN_FRACTION = 0.10f

    /** 超预算 ⇒ 进入降级（无 Offscreen 绘制）。 */
    fun enterDegraded(widthPx: Int, heightPx: Int, maxAreaPx: Long): Boolean =
        widthPx.toLong() * heightPx.toLong() > maxAreaPx

    /** 面积回落到滞后窗内 ⇒ 允许退出降级（恢复 Offscreen）。 */
    fun exitDegraded(widthPx: Int, heightPx: Int, maxAreaPx: Long): Boolean {
        val exitCeiling = maxAreaPx * (1f - EXIT_MARGIN_FRACTION)
        return widthPx.toLong() * heightPx.toLong() <= exitCeiling
    }
}
