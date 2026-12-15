package com.rickeal.liquidharness.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 3D 透视转场参数族（W129 / D2）。
 *
 * 形态（探路件 v2 实证 + MIUI apk anim 佐证）：页面节点绕 X 轴 `rotationX` 起手倾斜 →
 * 归零；顶/底悬浮玻璃遮盖层在 NavHost 之外（兄弟节点）不随转，内容从遮盖层「穿出」。
 *
 * ## 与现役转场正交
 *
 * `NavHost` 的 `enterTransition`/`exitTransition`（slide 视差 + fade）**保留不动** ——
 * [TiltedPage] 是页面 content 内的 `graphicsLayer` 附加层，出问题可单独删 wrapper 回退，
 * 不动导航框架时序。`animateFloat` 是 `transition` 的伴随子动画 ⇒ 与 slide/fade 同一
 * playtime 天然同步，且支持预测性返回 seek（自驱动 `Animatable` 做不到）。
 *
 * ## 参数来源
 *
 * - [TILT_MAX_DEG] = 22f：18°~26° 区间中值起步（用户字面接受该区间），真机一档就准再微调；
 * - [TILT_MS] = 300：与现役 slide 260ms 同量级、略慢给透视留读图时间；转场用 tween
 *   不用欠阻尼 spring（CircularReveal 铁律：过冲会干扰下一动作起点）；
 * - [ORIGIN] = (0.5, 0.25)：上 1/4 锚点，翻转视点偏上（MIUI pivot 佐证），居中锚点上下
 *   对称不像「页面上扬」；
 * - [CAMERA_MULTIPLIER] = 8f × density = Compose `DefaultCameraDistance`（仓内先例
 *   `CyberJoystickSwitch.kt` 同值），真机上调候选 8~16×density。
 *
 * ## 背景采样
 *
 * `graphicsLayer { rotationX }` 是祖先层变换；`DrawBackdropNode` 录的是子树未变换绘制 ⇒
 * 玻璃/veil 采样到的是旋转前的内容（残影）。veil 在转场期间 `frozen=true` 的挂接属
 * **跨线尾项**（ChatScreen 顶落点属 B 线 / AppScaffold 底落点属 B 线），待 B 线 merge
 * 后 rebase，本文件不触碰。
 */
internal object TiltSpec {
    const val TILT_MAX_DEG: Float = 22f
    const val TILT_MS: Int = 300
    const val CAMERA_MULTIPLIER: Float = 8f
    val ORIGIN = TransformOrigin(0.5f, 0.25f)

    /**
     * `EnterExitState` 三分支映射到起手角度。reduceMotion 时全分支 0f（现役四转场同款）。
     *
     * 变异自证：把 [EnterExitState.Visible] 分支改成非 0 ⇒ 判据 `tiltAngleThreeBranchMapping` 红；
     * 把 reduceMotion 分支改成非零 ⇒ `reduceMotionZeroesAngleAndDuration` 红。
     */
    fun angleFor(state: EnterExitState, reduceMotion: Boolean): Float =
        if (reduceMotion) 0f else when (state) {
            EnterExitState.PreEnter -> TILT_MAX_DEG
            EnterExitState.Visible -> 0f
            EnterExitState.PostExit -> TILT_MAX_DEG
        }

    fun durationMs(reduceMotion: Boolean): Int = if (reduceMotion) 0 else TILT_MS
}

/**
 * 取当前页在转场 playtime 上的倾斜角（伴随子动画，与 slide/fade 同步）。
 */
@Composable
internal fun AnimatedContentScope.rememberTilt(reduceMotion: Boolean): State<Float> =
    transition.animateFloat(
        transitionSpec = { tween(durationMillis = TiltSpec.durationMs(reduceMotion), easing = FastOutSlowInEasing) },
        label = "pageTilt",
    ) { state -> TiltSpec.angleFor(state, reduceMotion) }

/**
 * 页面节点的透视转场包装。只包 NavHost**直属**目的地（CHAT / Diagnostics）；子图
 * （settings / tools / skills）目的地在 `feature-*` 模块，属跨模块尾项，不在本线改。
 *
 * 删掉本 wrapper 即回退纯 slide/fade —— 与导航框架零耦合。
 */
@Composable
internal fun AnimatedContentScope.TiltedPage(
    reduceMotion: Boolean,
    content: @Composable () -> Unit,
) {
    val tilt by rememberTilt(reduceMotion)
    Box(
        modifier = Modifier.graphicsLayer {
            rotationX = tilt
            cameraDistance = TiltSpec.CAMERA_MULTIPLIER * density
            transformOrigin = TiltSpec.ORIGIN
        },
    ) { content() }
}
