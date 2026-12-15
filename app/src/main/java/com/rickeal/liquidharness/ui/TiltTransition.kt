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
 * 3D 透视转场参数族（W129 / D2）：页面绕 X 轴 `rotationX` 起手倾斜 22° → 0（300ms
 * tween，与 slide/fade 同一 playtime 天然同步，支持预测性返回 seek）。
 * 与现役 NavHost slide/fade 正交：删 [TiltedPage] 即回退纯 slide。
 * 背景采样见 `DrawBackdropNode`（旋转前内容 ⇒ 残影；veil frozen 挂接属跨线尾项）。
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

/** 取当前页在转场 playtime 上的倾斜角（伴随子动画）。 */
@Composable
internal fun AnimatedContentScope.rememberTilt(reduceMotion: Boolean): State<Float> =
    transition.animateFloat(
        transitionSpec = { tween(durationMillis = TiltSpec.durationMs(reduceMotion), easing = FastOutSlowInEasing) },
        label = "pageTilt",
    ) { state -> TiltSpec.angleFor(state, reduceMotion) }

/** 页面节点的透视转场包装（只包 NavHost 直属目的地；子图属跨模块尾项）。 */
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
