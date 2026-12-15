package com.rickeal.liquidharness.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.rickeal.liquidharness.core.design.liquid.Backdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.LayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.layerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.rememberCombinedBackdrop
import com.rickeal.liquidharness.core.design.liquid.drawBackdrop
import com.rickeal.liquidharness.core.design.liquid.effects.blur
import com.rickeal.liquidharness.core.design.liquid.effects.lens
import com.rickeal.liquidharness.core.design.liquid.effects.vibrancy
import com.rickeal.liquidharness.core.design.liquid.highlight.Highlight
import com.rickeal.liquidharness.core.design.liquid.interactive.DampedDragAnimation
import com.rickeal.liquidharness.core.design.liquid.interactive.InteractiveHighlight
import com.rickeal.liquidharness.core.design.liquid.shapes.Capsule
import com.rickeal.liquidharness.core.design.liquid.shadow.InnerShadow
import com.rickeal.liquidharness.core.design.liquid.shadow.Shadow
import kotlinx.coroutines.CoroutineScope
import kotlin.math.roundToInt

/**
 * ⑧ 底缘 rim 柔化半径（起步值，真机批次校准）：v7 实测玻璃胶囊**底缘亮 rim 硬边**，
 * v8 目标 = 边缘渐变过渡柔和。用下偏 [InnerShadow] 压暗底缘内侧、与 0.5dp 亮边形成过渡。
 */
internal val RIM_SOFTEN_RADIUS = 8.dp

/** ⑧ 底缘 rim 柔化强度（起步值，真机批次校准）。 */
internal const val RIM_SOFTEN_ALPHA = 0.5f

/**
 * 按压高光（白色径向）：中心跟随"胶囊当前位置"而不是手指落点 —— 手指在哪不重要，
 * 玻璃胶囊滑到哪，高光就在哪。
 *
 * reduceMotion 进 remember key：翻开关时要重建实例，否则按压/归位仍旧走弹簧。
 */
@Composable
internal fun rememberTabHighlight(
    animationScope: CoroutineScope,
    reduceMotion: Boolean,
    dampedDragAnimation: DampedDragAnimation,
    tabsCount: Int,
    isLtr: Boolean,
    tabWidthState: MutableFloatState,
): InteractiveHighlight = remember(animationScope, reduceMotion) {
    InteractiveHighlight(
        animationScope = animationScope,
        reduceMotion = reduceMotion,
        position = { size, _ ->
            // 与胶囊 translationX 同一套钳制（见 CapsuleLayer 的 renderValue 注释）。
            val v = dampedDragAnimation.value.coerceIn(0f, (tabsCount - 1).toFloat())
            Offset(
                if (isLtr) {
                    (v + 0.5f) * tabWidthState.floatValue
                } else {
                    size.width - (v + 0.5f) * tabWidthState.floatValue
                },
                size.height / 2f,
            )
        },
    )
}

/**
 * 拖动期可见行高亮跟随**胶囊当前位置**（而不是 currentIndex）。
 *
 * ⚠️ **有意引入的拖动期视觉变更**（不属于"行为零变化"范畴 —— 勿误判为回归）：拖动中
 * currentIndex 要到松手才更新，可见行的选中高亮会留在旧格、而胶囊已滑到新格 ⇒ 用户报的
 * "双重叠加态"（两处高亮同时亮）。改用 highlightIndex（拖动中 = 胶囊最近格）后可见行
 * 高亮随胶囊走，松手由 currentIndex 接管。非拖动期恒等于 currentIndex ⇒ 与旧行为逐帧
 * 一致（derivedStateOf 只在 roundToInt 跨格时变化，不是每帧重组）。
 *
 * 📌 只改**显示**用的 selected；onClick / onSelected / 导航不受影响。
 * 📌 真机验收项：拖动时可见行高亮是否随胶囊走、松手是否无跳变。
 */
@Composable
internal fun rememberTabHighlightIndex(
    dampedDragAnimation: DampedDragAnimation,
    currentIndex: () -> Int,
    tabsCount: Int,
): State<Int> = remember(dampedDragAnimation) {
    derivedStateOf {
        if (dampedDragAnimation.isDragging) {
            dampedDragAnimation.value.roundToInt().coerceIn(0, tabsCount - 1)
        } else {
            currentIndex()
        }
    }
}

/**
 * 两行（可见 / 回显）共用的页签内容。⚠️ 带一个 [isEchoRow] 参数：两行对
 * [LiquidBottomTab.scaleWithPress] 的取值不同 —— 回显行**全格**参与折射缩放（整行都是
 * 折射素材，上游同款）；可见行只有「真选中格且胶囊压在其上」参与（黑色内容恒定）。
 * 颜色 / 语义的 selected 两行同源（highlightIndex / 由 tint 层染色）。
 */
@Composable
internal fun RowScope.LiquidTabRowContent(
    tabs: List<TabSpec>,
    highlightIndex: () -> Int,
    currentIndex: () -> Int,
    compactTabs: Boolean,
    isEchoRow: Boolean,
    onTabClick: (Int) -> Unit,
) {
    tabs.forEachIndexed { index, tab ->
        LiquidBottomTab(
            tab = tab,
            selected = index == highlightIndex(),
            // onSelected 在用户动作位点直发（非收集器）——见收集器处注释。
            // 点当前页签时 currentIndex 不变、onSelected 照发，由调用方的
            // "destination != selected" 守卫去重。
            onClick = { onTabClick(index) },
            showLabel = !compactTabs,
            scaleWithPress = if (isEchoRow) {
                true
            } else {
                // 注册条件 = 真选中格 **且** 胶囊压在其上（非拖动时
                // highlightIndex == currentIndex，按压选中页签即成立）；
                // 拖动经过未选中格 ⇒ 不缩放（黑色内容恒定，2026-09-26 裁定）。
                index == currentIndex() && index == highlightIndex()
            },
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 第 1 层：滑动指示面板（可见玻璃条）—— Row + Capsule + vibrancy/blur(8)/lens(24,24)。
 *
 * ⚠️ 双影注册（2026-09-26，条件已按真机裁定收紧）：可见行也消费
 * [LocalLiquidBottomTabScale] —— 但**只有「真选中格且胶囊压在其上」**以折射拷贝同一
 * compound 缩放注册（lerp(1,1.2,p) × scaleY），按压选中页签时真实内容与回显行折射拷贝
 * 逐帧对齐；拖动经过未选中格时可见行**一格都不缩放**（黑色内容恒定，2026-09-26 裁定）。
 *
 * ⑧ 底缘 rim 柔化：见 [RIM_SOFTEN_RADIUS]（起步值，真机批次校准）。
 */
@Composable
internal fun LiquidTabPanelLayer(
    tabsContent: @Composable RowScope.(Boolean) -> Unit,
    dampedDragAnimation: DampedDragAnimation,
    wallpaperBackdrop: Backdrop,
    config: GlassConfig,
    thick: GlassMaterialSpec,
    colors: GlassColorScheme,
    interactiveHighlight: InteractiveHighlight,
) {
    CompositionLocalProvider(
        LocalLiquidBottomTabScale provides { registered ->
            if (registered) {
                lerp(1f, 1.2f, dampedDragAnimation.pressProgress) *
                    dampedDragAnimation.scaleY
            } else {
                1f
            }
        }
    ) {
        Row(
            Modifier
                // 无障碍分组：TalkBack 把整行当一组页签播报，配合每个页签的 selected
                // 才有「第 N 项，已选中，共 M 项」的语义。
                .selectableGroup()
                .drawBackdrop(
                    backdrop = wallpaperBackdrop,
                    shape = { Capsule },
                    effects = {
                        if (config.enableBackdropBlur) {
                            vibrancy(saturation = TabVibrancySaturation)
                            blur(8f.dp.toPx())
                            // 导航栏比按钮大，折射带要给足（Kyant0 Tabs：24,24）。
                            lens(refractionHeight = 24f.dp.toPx(), refractionAmount = 24f.dp.toPx())
                        }
                    },
                    layerBlock = {
                        // 按压时整条面板微微放大（相对宽度归一化，避免宽屏拉过头）。
                        val progress = dampedDragAnimation.pressProgress
                        val scale = lerp(1f, 1f + 16f.dp.toPx() / size.width, progress)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = {
                        if (config.enableBackdropBlur) {
                            // 正常路径：THICK 底色纵向渐变（W125：两端补亮/暗档 ⇒ 栏内有可见梯度）。
                            val baseAlpha = thick.backgroundAlpha
                            drawRect(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.10f),
                                        colors.glassTint.copy(alpha = baseAlpha),
                                        colors.glassTintElevated
                                            .copy(alpha = (baseAlpha * 0.72f).coerceIn(0f, 1f)),
                                        Color.Black.copy(alpha = 0.06f),
                                    ),
                                    startY = 0f,
                                    endY = size.height,
                                )
                            )
                        } else {
                            // 退化路径（背景模糊关）：常驻底色，不读任何动画状态 ——
                            // 与 liquidGlass 门面「底色 + 高光」的退化承诺对齐。
                            drawRect(colors.glassTint.copy(alpha = thick.backgroundAlpha * 0.8f))
                        }
                    },
                    // ⑧ 底缘 rim 柔化（下偏内阴影压暗底缘内侧，起步值真机校准）。
                    innerShadow = {
                        InnerShadow(
                            radius = RIM_SOFTEN_RADIUS,
                            offset = DpOffset(0f.dp, RIM_SOFTEN_RADIUS),
                            alpha = RIM_SOFTEN_ALPHA,
                        )
                    },
                )
                .then(interactiveHighlight.modifier)
                .height(TabBarHeight)
                .fillMaxWidth()
                .padding(
                    // ⚠️ 纵向必须**推导**，不能写 TabPad：内容高 = TabBarHeight − 2×纵向内边距
                    // 必须恒等于 TabCapsuleHeight（第 2/3 层就是按它显式定高的）。用 * 0.5f
                    // 而非 Dp.div(Int)：Dp.times(Float) 是确定存在的运算符，编译风险为零。
                    horizontal = TabPad,
                    vertical = (TabBarHeight - TabCapsuleHeight) * 0.5f,
                ),
            verticalAlignment = Alignment.CenterVertically,
            content = { tabsContent(false) },
        )
    }
}

/**
 * 第 2 层：隐形回显行 —— 同一份页签内容再渲染一遍，`alpha(0f)` 屏幕上不可见，
 * 但被 `layerBackdrop` 录进 [tabsBackdrop]，并整体 tint 成强调色。它是第 3 层折射的
 * 素材：胶囊里看到的"发光页签"就是它。
 *
 * 回显行高光（2026-09-26 回归上游 L221）：这圈白色径向光被 layerBackdrop **录进
 * tabsBackdrop**（录制发生在 alpha(0f) 的内层，alpha 只作用于本节点合成到父级），于是
 * 胶囊折射里能看到「跟着胶囊滑动的白色光晕」。纯 drawWithContent，零指针事件。
 */
@Composable
internal fun LiquidTabEchoLayer(
    tabsContent: @Composable RowScope.(Boolean) -> Unit,
    dampedDragAnimation: DampedDragAnimation,
    wallpaperBackdrop: Backdrop,
    tabsBackdrop: LayerBackdrop,
    config: GlassConfig,
    thick: GlassMaterialSpec,
    colors: GlassColorScheme,
    interactiveHighlight: InteractiveHighlight,
) {
    CompositionLocalProvider(
        // 签名随 (Boolean) -> Float 走：回显行所有格统一按 1.2p 缩放
        //（不管 selected —— 回显行本来就是折射素材，行为逐帧不变）。
        LocalLiquidBottomTabScale provides { _ ->
            lerp(1f, 1.2f, dampedDragAnimation.pressProgress)
        }
    ) {
        Row(
            Modifier
                // 回显行不参与无障碍 / 触摸（真实交互在第 1 层与第 3 层）。
                .clearAndSetSemantics {}
                // alpha(0f) 挂在 layerBackdrop **之前**：录制时拿到的是不透明内容，
                // 上屏时整层透明 —— "屏幕上看不见、玻璃里看得见"。
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .drawBackdrop(
                    backdrop = wallpaperBackdrop,
                    shape = { Capsule },
                    effects = {
                        val progress = dampedDragAnimation.pressProgress
                        if (config.enableBackdropBlur) {
                            vibrancy(saturation = TabVibrancySaturation)
                            blur(8f.dp.toPx())
                            lens(
                                refractionHeight = 24f.dp.toPx() * progress,
                                refractionAmount = 24f.dp.toPx() * progress,
                            )
                        }
                    },
                    highlight = {
                        if (config.enableBackdropBlur) {
                            val progress = dampedDragAnimation.pressProgress
                            Highlight.Default.copy(alpha = progress)
                        } else {
                            // 退化路径：高光是门面退化承诺的一半，不能被 progress=0 关死。
                            Highlight.Default
                        }
                    },
                    onDrawSurface = {
                        if (config.enableBackdropBlur) {
                            val baseAlpha = thick.backgroundAlpha
                            drawRect(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        colors.glassTint.copy(alpha = baseAlpha),
                                        colors.glassTintElevated
                                            .copy(alpha = (baseAlpha * 0.72f).coerceIn(0f, 1f)),
                                    ),
                                    startY = 0f,
                                    endY = size.height,
                                )
                            )
                        } else {
                            // 退化路径：常驻底色，不读任何动画状态。
                            drawRect(colors.glassTint.copy(alpha = thick.backgroundAlpha * 0.8f))
                        }
                    },
                )
                .then(interactiveHighlight.modifier)
                .height(TabCapsuleHeight)
                .fillMaxWidth()
                .padding(horizontal = TabPad)
                // 整层 tint 成强调色：胶囊折射看到的"发光页签"就是这层染色的内容。
                .graphicsLayer(colorFilter = ColorFilter.tint(colors.accent)),
            verticalAlignment = Alignment.CenterVertically,
            content = { tabsContent(true) },
        )
    }
}

/**
 * 第 3 层：滑动指示胶囊 —— 高光手势 + 折射在这层；拖动手势在静态宿主
 * （[LiquidTabDragHostSurface]，坐标反馈修复）。
 *
 * - 背景 = 壁纸 + 回显行：折射同时弯折壁纸与染色的页签内容。
 - 胶囊小（1/tabsCount 宽），7 次采样扛得住 —— 色散开（Kyant0 在指示胶囊上唯一开色散）。
 * - layerBlock：按压缩放（独立欠阻尼弹簧，松手回弹）+ 速度各向异性（拖得快沿运动方向
 *   拉长、垂直压扁）。velocity 来源已改为 VelocityTracker 逐帧采样 + 独立欠阻尼速度弹簧
 *   （2026-09-26 回弹恢复），拖动中拉伸有真实来源、松手带弹性拖尾。
 * - onDrawSurface：正常路径刻意**不用** THICK 底色（面板已是 THICK，再叠会盖掉回显行的
 *   强调色、"发光"就没了）—— 只压一层薄对比色把胶囊从面板里衬出来（Kyant0 原配方）。
 *   退化路径：折射没了，"选中"信号改由**常驻底色 + accent 描边**承担（描边用
 *   drawRoundRect + Stroke，半径 = min(w,h)/2，与 Capsule.createOutline 公式一致）。
 */
@Composable
internal fun LiquidTabCapsuleLayer(
    tabsCount: Int,
    isLtr: Boolean,
    tabWidthState: MutableFloatState,
    dampedDragAnimation: DampedDragAnimation,
    wallpaperBackdrop: Backdrop,
    tabsBackdrop: LayerBackdrop,
    config: GlassConfig,
    thick: GlassMaterialSpec,
    colors: GlassColorScheme,
    interactiveHighlight: InteractiveHighlight,
) {
    Box(
        Modifier
            .padding(horizontal = TabPad)
            .graphicsLayer {
                // 渲染值钳制（2026-09-24 Wave 6）：把 value 限回页签区间再参与定位。
                // TabSwitch 改临界阻尼后弹簧本身不再过冲，这是**防御层**——将来若有人把
                // 规格改回欠阻尼，钳制保证胶囊永不画出玻璃条两端。正常路径恒等变换，零开销。
                val renderValue = dampedDragAnimation.value
                    .coerceIn(0f, (tabsCount - 1).toFloat())
                translationX =
                    if (isLtr) {
                        renderValue * tabWidthState.floatValue
                    } else {
                        size.width - (renderValue + 1f) * tabWidthState.floatValue
                    }
            }
            // ⚠️ 这里**只保留** interactiveHighlight.gestureModifier（按压高光）——拖动手势
            // 已迁到静态宿主。高光手势留在胶囊上是**有意的**：胶囊当前所在格 = 旧实现的
            // 抓取区域，保证"按当前页签才出高光"与旧行为一致。
            .then(interactiveHighlight.gestureModifier)
            .drawBackdrop(
                backdrop = rememberCombinedBackdrop(wallpaperBackdrop, tabsBackdrop),
                shape = { Capsule },
                effects = {
                    val progress = dampedDragAnimation.pressProgress
                    if (config.enableBackdropBlur) {
                        lens(
                            refractionHeight = 10f.dp.toPx() * progress,
                            refractionAmount = 14f.dp.toPx() * progress,
                            chromaticAberration = true,
                        )
                    }
                },
                highlight = {
                    if (config.enableBackdropBlur) {
                        val progress = dampedDragAnimation.pressProgress
                        Highlight.Default.copy(alpha = progress)
                    } else {
                        // 退化路径：高光常驻，不随按压（与回显行同一处理）。
                        Highlight.Default
                    }
                },
                shadow = {
                    val progress = dampedDragAnimation.pressProgress
                    Shadow(alpha = progress)
                },
                innerShadow = {
                    val progress = dampedDragAnimation.pressProgress
                    InnerShadow(radius = 8f.dp * progress, alpha = progress)
                },
                layerBlock = {
                    // 速度各向异性：拖得快沿运动方向拉长、垂直方向压扁。
                    scaleX = dampedDragAnimation.scaleX
                    scaleY = dampedDragAnimation.scaleY
                    val velocity = dampedDragAnimation.velocity / 10f
                    scaleX /= 1f - (velocity * 0.75f).coerceIn(-0.2f, 0.2f)
                    scaleY *= 1f - (velocity * 0.25f).coerceIn(-0.2f, 0.2f)
                },
                onDrawSurface = {
                    val progress = dampedDragAnimation.pressProgress
                    if (config.enableBackdropBlur) {
                        drawRect(
                            if (colors.isDark) {
                                Color.White.copy(alpha = 0.10f)
                            } else {
                                Color.Black.copy(alpha = 0.10f)
                            },
                            alpha = 1f - progress,
                        )
                        drawRect(Color.Black.copy(alpha = 0.03f * progress))
                    } else {
                        // 退化路径：常驻底色 + accent 描边（不依赖折射链，不读 pressProgress）。
                        drawRect(colors.glassTint.copy(alpha = thick.backgroundAlpha * 0.8f))
                        val capsuleRadius = minOf(size.width, size.height) / 2f
                        drawRoundRect(
                            color = colors.accent.copy(alpha = 0.35f),
                            cornerRadius = CornerRadius(capsuleRadius, capsuleRadius),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    }
                },
            )
            .height(TabCapsuleHeight)
            .fillMaxWidth(1f / tabsCount),
    )
}
