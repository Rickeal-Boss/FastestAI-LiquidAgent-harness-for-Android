package com.rickeal.liquidharness.core.design.popup

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.rickeal.liquidharness.core.design.GlassDefaults
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.LiquidGlassSurface
import com.rickeal.liquidharness.core.design.LocalGlassConfig
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * blob 弹出的内容淡入映射与弹簧规格（W126 批A / ⑩）。
 *
 * v1 蓝本（MIUI 相册筛选菜单，8 帧 @30fps ≈ 0.27s）：触发点圆点 → 纵向拉长蛋形 →
 * 圆角面板，内容延迟淡入。「蛋形」来自**两轴弹簧不同步**（纵向先行 40ms、纵向刚度
 * 更大），「圆点感」来自 scale 很小时 `radiusLg` 圆角在视觉上退化为半圆 —— 两者都
 * 由 [LiquidPopup] 的双 `Animatable` 直接驱动，这里只沉淀可判据化的纯函数与常量。
 */
object LiquidPopupProgress {

    /** 纵向先行量（ms）：两轴的相位差就是「纵向蛋形」的来源，0 = 无 blob 感。 */
    const val SCALE_Y_LEAD_MS: Int = 40

    /** 内容 late-fade 起点：两轴最小 scale 达到该值后才开始渐显（形没定内容先现 = 穿帮）。 */
    const val CONTENT_ALPHA_START: Float = 0.35f

    /**
     * 内容 alpha：两轴最小 scale 从 [CONTENT_ALPHA_START] 到 1f 的 smoothstep。
     * 端点斜率为 0 ⇒ 内容出现时没有速度突变；表驱动判据见 LiquidPopupTest。
     */
    fun contentAlpha(scale: Float): Float {
        val t = ((scale - CONTENT_ALPHA_START) / (1f - CONTENT_ALPHA_START)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 纵向弹簧：刚度更大 + 欠阻尼 ⇒ 先到位且过冲更明显（液体「窜出去再落位」）。 */
    fun scaleYSpec() = spring<Float>(dampingRatio = 0.7f, stiffness = 500f)

    /** 横向弹簧：稍软一档，追赶纵向形成蛋形窗口。 */
    fun scaleXSpec() = spring<Float>(dampingRatio = 0.7f, stiffness = 400f)

    /** 收回：两轴同步临界Tween —— 收回不要过冲（往回弹像「吐出来」，观感差）。 */
    fun dismissSpec() = tween<Float>(durationMillis = 180, easing = FastOutSlowInEasing)
}

/**
 * ⑩ LiquidPopup：从触发锚点以 blob 形变展开的玻璃弹出面板。
 *
 * ## 形态（v1 蓝本的映射）
 *
 * 面板从 [anchor]（窗口坐标 px）以 `TransformOrigin` 锚点做**不对称双轴弹簧 scale**：
 * 纵向先行（[LiquidPopupProgress.SCALE_Y_LEAD_MS]）且刚度更大，横向追赶，欠阻尼过冲
 * 即液体感；内容按两轴最小 scale 经 [LiquidPopupProgress.contentAlpha] 延迟淡入。
 * 圆角不做独立动画 —— scale 很小时 `radiusLg` 在视觉上自动退化为圆，与蓝本一致。
 *
 * ## 降级与纪律
 *
 *  - `LocalGlassConfig.reduceMotion` = true 时跳过动画直接到位（无障碍）。
 *  - 点面板外空白 = [onDismiss]（全屏透明层占住点击，与 ConversationDrawer 空白占位同一手法）。
 *  - 本组件是**叠加层，不改调用方布局**；面板最终位置由 [alignment] + [popupOffset] 决定
 *    （与 `Popup` 同语义）。锚点相对面板的位置由 `onGloballyPositioned` 实测，首帧用
 *    面板中心兜底 —— scale 很小时原点误差不可见。
 *  - 关闭流程：调用方把 [visible] 置 false → 本组件播收回动画 → 动画结束才停止组合。
 *    所以调用方必须保持本组件持续组合（不要在外面套 `if (visible)` 短路），直到收回完成。
 *
 * @param anchor 触发点在**窗口坐标系**的 px 位置（调用方用 `onGloballyPositioned` 实测）。
 */
@Composable
fun LiquidPopup(
    visible: Boolean,
    anchor: Offset,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.BottomStart,
    popupOffset: IntOffset = IntOffset.Zero,
    panelModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // render：是否仍要组合（含收回动画期间）。
    var render by remember { mutableStateOf(visible) }
    val scaleYAnim = remember { Animatable(if (visible) 1f else 0f) }
    val scaleXAnim = remember { Animatable(if (visible) 1f else 0f) }
    val reduceMotion = LocalGlassConfig.current.reduceMotion
    // 面板左上角的窗口坐标与尺寸（用于把 anchor 换算成面板内的 TransformOrigin）。
    var panelOrigin by remember { mutableStateOf(Offset.Zero) }
    var panelSize by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(visible) {
        when {
            visible -> {
                render = true
                if (reduceMotion) {
                    scaleYAnim.snapTo(1f)
                    scaleXAnim.snapTo(1f)
                } else {
                    coroutineScope {
                        launch { scaleYAnim.animateTo(1f, LiquidPopupProgress.scaleYSpec()) }
                        // 纵向先行：横向晚 [SCALE_Y_LEAD_MS] 启动，追赶窗口内两轴不同步 = 蛋形。
                        delay(LiquidPopupProgress.SCALE_Y_LEAD_MS.toLong())
                        launch { scaleXAnim.animateTo(1f, LiquidPopupProgress.scaleXSpec()) }
                    }
                }
            }
            render -> {
                if (reduceMotion) {
                    scaleYAnim.snapTo(0f)
                    scaleXAnim.snapTo(0f)
                } else {
                    coroutineScope {
                        launch { scaleYAnim.animateTo(0f, LiquidPopupProgress.dismissSpec()) }
                        launch { scaleXAnim.animateTo(0f, LiquidPopupProgress.dismissSpec()) }
                    }
                }
                render = false
            }
        }
    }
    if (!render) return

    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset.Zero,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        // 全屏透明层：点面板外 = 收起（占住点击，防止穿透到底下内容）。
        Box(
            modifier = modifier
                .fillMaxSize()
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        ) {
            val origin = if (panelSize == Offset.Zero) {
                TransformOrigin(0.5f, 0.5f)
            } else {
                TransformOrigin(
                    pivotFractionX = ((anchor.x - panelOrigin.x) / panelSize.x).coerceIn(0f, 1f),
                    pivotFractionY = ((anchor.y - panelOrigin.y) / panelSize.y).coerceIn(0f, 1f),
                )
            }
            val scale = minOf(scaleXAnim.value, scaleYAnim.value)
            Box(
                modifier = panelModifier
                    .align(alignment)
                    .offset { popupOffset }
                    .onGloballyPositioned { coords ->
                        panelOrigin = coords.positionInWindow()
                        panelSize = Offset(coords.size.width.toFloat(), coords.size.height.toFloat())
                    }
                    .graphicsLayer {
                        transformOrigin = origin
                        scaleX = scaleXAnim.value
                        scaleY = scaleYAnim.value
                        // 收回末期整体淡出，避免 scale→0 时残影突兀消失。
                        alpha = scale.coerceIn(0f, 1f)
                    },
            ) {
                LiquidGlassSurface(
                    modifier = Modifier,
                    material = GlassMaterial.REGULAR,
                    cornerRadius = GlassDefaults.RadiusLg,
                    capsule = false,
                ) {
                    Box(
                        modifier = Modifier.graphicsLayer {
                            alpha = LiquidPopupProgress.contentAlpha(scale)
                        },
                    ) {
                        content()
                    }
                }
            }
        }
    }
}
