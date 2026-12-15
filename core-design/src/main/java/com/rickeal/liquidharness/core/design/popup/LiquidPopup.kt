package com.rickeal.liquidharness.core.design.popup

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.rickeal.liquidharness.core.design.GlassDefaults
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.LiquidGlassSurface
import com.rickeal.liquidharness.core.design.LocalGlassConfig
import com.rickeal.liquidharness.core.design.liquid.EmptyBackdrop
import com.rickeal.liquidharness.core.design.liquid.LocalBackdrop
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
     * 起跳 / 收回的可见 scale 下限（溢出菜单接线时引入）。参考视频（v9 连拍）首帧是
     * 「触发钮大小的可见圆角块」而不是零尺寸点 —— 从 0 起跳会多出一段"从无到有"的
     * 空窗，与蓝本不符。≈ 48dp 触发钮 / ~260dp 面板宽的比值。
     */
    const val SCALE_FLOOR: Float = 0.18f

    /**
     * 面板整体不透明度：scale 从 [SCALE_FLOOR] 到 1 的线性映射。收回时「落到按钮块
     * 再淡出」—— 到达下限时面板已完全透明，与 render=false 的移除无缝衔接。
     */
    fun panelAlpha(scale: Float): Float =
        ((scale - SCALE_FLOOR) / (1f - SCALE_FLOOR)).coerceIn(0f, 1f)

    /**
     * anchor（触发点在**主窗口坐标系**的 px）→ 面板内 [TransformOrigin]。
     *
     * P1 坐标系修正：[rootOrigin] = 弹出层全屏根 Box 的 `onGloballyPositioned` 实测
     * 窗口坐标，[panelOrigin] / [panelSize] = 面板在 popup 窗口内的实测位置与尺寸。
     * 当前形态（TopStart + offset 0 + 全屏根）popup 窗口与主窗口原点重合，
     * rootOrigin 实测为 (0,0) ⇒ anchor 可直接与 panelOrigin 同系相减；若将来改为
     * 非全屏 anchor 定位，须先把 anchor 换算进 popup 坐标系（已知边界，接线时复核）。
     *
     * panelSize 为 0（首帧未布局）兜底中心；越界 clamp 到 [0,1] —— 锚点在面板外时
     * 贴边展开，与历史行为一致。
     */
    fun pivotFractionOf(
        anchor: Offset,
        rootOrigin: Offset,
        panelOrigin: Offset,
        panelSize: Offset,
    ): TransformOrigin {
        if (panelSize.x <= 0f || panelSize.y <= 0f) return TransformOrigin(0.5f, 0.5f)
        val anchorInPopup = anchor - rootOrigin
        return TransformOrigin(
            pivotFractionX = ((anchorInPopup.x - panelOrigin.x) / panelSize.x).coerceIn(0f, 1f),
            pivotFractionY = ((anchorInPopup.y - panelOrigin.y) / panelSize.y).coerceIn(0f, 1f),
        )
    }

    /**
     * 右对齐放置（溢出菜单形态，[LiquidPopup] 的 `placeAtAnchor = true`）：
     * 面板**右缘**对齐 anchor.x、**顶边** = anchor.y + gap。rootWidthPx = 弹出层
     * 全屏根的实测宽度（alignment TopEnd 的基准边在右）。
     */
    fun placementOffsetTopEnd(
        anchorX: Float,
        anchorY: Float,
        rootWidthPx: Int,
        gapPx: Float,
    ): IntOffset = IntOffset(
        x = (anchorX - rootWidthPx).roundToInt(),
        y = (anchorY + gapPx).roundToInt(),
    )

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
 *  - **独立窗口 backdrop**：Popup 跑在独立窗口里，主窗口录制的壁纸层在这里对不齐也
 *    用不上（与 `LiquidDialog` 同一结论）⇒ 内容恒被包进
 *    `LocalBackdrop provides EmptyBackdrop`，玻璃退化为 tint+rim —— 恰近参考视频
 *    的浅白半透卡片，不依赖真折射。
 *
 * @param anchor 触发点在**窗口坐标系**的 px 位置（调用方用 `onGloballyPositioned` 实测）。
 * @param focusable popup 是否抢占焦点。被替换的 M3 `DropdownMenu` 是焦点型（返回键
 *   先关菜单、TalkBack 可达）—— 溢出菜单传 `true`；非模态展示面板（skill 引用等）
 *   保持默认 `false`，不打断键盘。
 * @param placeAtAnchor 锚定放置：面板**右缘**对齐 anchor.x、**顶边** = anchor.y +
 *   [anchorGap]（alignment 强制 TopEnd）。`false` 时用 [alignment] + [popupOffset]
 *   的通用语义。首帧 rootSize 未实测时回退 popupOffset —— 此时 scale 在
 *   [LiquidPopupProgress.SCALE_FLOOR]、面板 alpha 为 0，一帧跳变不可见。
 * @param anchorGap 面板顶边与锚点的间距（placeAtAnchor 时生效），默认 6dp。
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
    focusable: Boolean = false,
    placeAtAnchor: Boolean = false,
    anchorGap: Dp = 6.dp,
    content: @Composable () -> Unit,
) {
    // render：是否仍要组合（含收回动画期间）。
    var render by remember { mutableStateOf(visible) }
    // 起跳 / 收回都落到可见下限（参考视频首帧是按钮大小的圆角块，不是零尺寸点）。
    val scaleYAnim = remember { Animatable(if (visible) 1f else LiquidPopupProgress.SCALE_FLOOR) }
    val scaleXAnim = remember { Animatable(if (visible) 1f else LiquidPopupProgress.SCALE_FLOOR) }
    val reduceMotion = LocalGlassConfig.current.reduceMotion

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
                    scaleYAnim.snapTo(LiquidPopupProgress.SCALE_FLOOR)
                    scaleXAnim.snapTo(LiquidPopupProgress.SCALE_FLOOR)
                } else {
                    coroutineScope {
                        launch {
                            scaleYAnim.animateTo(
                                LiquidPopupProgress.SCALE_FLOOR,
                                LiquidPopupProgress.dismissSpec(),
                            )
                        }
                        launch {
                            scaleXAnim.animateTo(
                                LiquidPopupProgress.SCALE_FLOOR,
                                LiquidPopupProgress.dismissSpec(),
                            )
                        }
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
        properties = PopupProperties(focusable = focusable),
    ) {
        LiquidPopupContent(
            anchor = anchor,
            onDismiss = onDismiss,
            modifier = modifier,
            alignment = alignment,
            popupOffset = popupOffset,
            panelModifier = panelModifier,
            placeAtAnchor = placeAtAnchor,
            anchorGap = anchorGap,
            scaleYAnim = scaleYAnim,
            scaleXAnim = scaleXAnim,
            content = content,
        )
    }
}

/**
 * [LiquidPopup] 的弹出层内容（外提理由：G11）。独立窗口 backdrop 修正
 * （恒 EmptyBackdrop）、全屏根实测（rootOrigin / rootSize，P1 坐标系修正 +
 * placeAtAnchor 放置基准）与 blob 面板都在这里。
 */
@Composable
private fun LiquidPopupContent(
    anchor: Offset,
    onDismiss: () -> Unit,
    modifier: Modifier,
    alignment: Alignment,
    popupOffset: IntOffset,
    panelModifier: Modifier,
    placeAtAnchor: Boolean,
    anchorGap: Dp,
    scaleYAnim: Animatable<Float, AnimationVector1D>,
    scaleXAnim: Animatable<Float, AnimationVector1D>,
    content: @Composable () -> Unit,
) {
    // P0：Popup 是独立窗口，主窗口录制的壁纸层在这里对不齐也用不上（与
    // LiquidDialog 同一结论）⇒ 恒 EmptyBackdrop，玻璃退化为 tint+rim。
    CompositionLocalProvider(LocalBackdrop provides EmptyBackdrop) {
        // 弹出层全屏根的实测窗口坐标与尺寸（P1 坐标系修正 + placeAtAnchor 放置基准）。
        var rootOrigin by remember { mutableStateOf(Offset.Zero) }
        var rootSize by remember { mutableStateOf(IntSize.Zero) }
        // 面板左上角的窗口坐标与尺寸（用于把 anchor 换算成面板内的 TransformOrigin）。
        var panelOrigin by remember { mutableStateOf(Offset.Zero) }
        var panelSize by remember { mutableStateOf(Offset.Zero) }
        // placeAtAnchor：面板右缘对齐 anchor.x、顶边 = anchor.y + gap（TopEnd 基准）。
        // 首帧 rootSize 未实测时回退 popupOffset —— 此时 scale 在 SCALE_FLOOR、面板
        // alpha 为 0，一帧跳变不可见（见 LiquidPopup KDoc）。
        val resolvedOffset: IntOffset = if (placeAtAnchor && rootSize != IntSize.Zero) {
            LiquidPopupProgress.placementOffsetTopEnd(
                anchorX = anchor.x,
                anchorY = anchor.y,
                rootWidthPx = rootSize.width,
                gapPx = with(LocalDensity.current) { anchorGap.toPx() },
            )
        } else {
            popupOffset
        }
        val resolvedAlignment = if (placeAtAnchor) Alignment.TopEnd else alignment
        // 全屏透明层：点面板外 = 收起（占住点击，防止穿透到底下内容）。
        Box(
            modifier = modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    rootOrigin = coords.positionInWindow()
                    rootSize = coords.size
                }
                .clickable(interactionSource = null, indication = null, onClick = onDismiss),
        ) {
            val origin = LiquidPopupProgress.pivotFractionOf(
                anchor = anchor,
                rootOrigin = rootOrigin,
                panelOrigin = panelOrigin,
                panelSize = panelSize,
            )
            val scale = minOf(scaleXAnim.value, scaleYAnim.value)
            Box(
                modifier = panelModifier
                    .align(resolvedAlignment)
                    .offset { resolvedOffset }
                    .onGloballyPositioned { coords ->
                        panelOrigin = coords.positionInWindow()
                        panelSize = Offset(coords.size.width.toFloat(), coords.size.height.toFloat())
                    }
                    .graphicsLayer {
                        transformOrigin = origin
                        scaleX = scaleXAnim.value
                        scaleY = scaleYAnim.value
                        // 收回「落到按钮块再淡出」：到下限时面板已全透明。
                        alpha = LiquidPopupProgress.panelAlpha(scale)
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
