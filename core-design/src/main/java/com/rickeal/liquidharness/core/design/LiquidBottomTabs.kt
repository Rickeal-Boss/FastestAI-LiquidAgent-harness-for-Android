package com.rickeal.liquidharness.core.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.liquid.Backdrop
import com.rickeal.liquidharness.core.design.liquid.EmptyBackdrop
import com.rickeal.liquidharness.core.design.liquid.LocalBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.LayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.rememberLayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.interactive.DampedDragAnimation
import com.rickeal.liquidharness.core.design.liquid.interactive.InteractiveHighlight
import kotlinx.coroutines.Job

/**
 * 真·LiquidBottomTabs：**选中指示胶囊随选中项横向滑动**的底部页签。
 *
 * 结构对齐 Kyant0 `catalog/components/LiquidBottomTabs`（Apache-2.0）的四层
 * （W2U-2 起按层拆分：几何常量在 `LiquidTabGeometry.kt`，拖拽宿主在
 * `LiquidTabDragHost.kt`，四层渲染在 `LiquidTabLayers.kt`）：
 *
 *  1. **滑动指示面板**（可见玻璃条）—— [LiquidTabPanelLayer]。
 *  2. **隐形回显行** —— [LiquidTabEchoLayer]，录进 [tabsBackdrop] 图层并整体
 *     tint 成强调色；它是第 3 层折射的素材。
 *  3. **滑动指示胶囊** —— [LiquidTabCapsuleLayer]；**只挂**按压高光手势，
 *     拖动手势已迁到静态宿主 [LiquidTabDragHostSurface]（坐标反馈修复）。
 *  4. **选中格图标随按压复合缩放（条件注册）** —— [LocalLiquidBottomTabScale]
 *     下发，见 `LiquidTabGeometry.kt` 的 KDoc。
 *
 * ## 与 Kyant0 原版的 API 差异（全部是等价替换，结构不变）
 *
 *  - 原版 `backdrop: Backdrop` 入参 → 读 [LocalBackdrop]（宿主提供的背景录制层；
 *    本组件不知道也不关心背景是壁纸还是页面内容），并尊重 [GlassConfig.enableBackdropBlur]
 *    （UI-07 性能开关：用户关掉背景模糊后，这里退化为底色 + 高光，与 `liquidGlass`
 *    门面行为一致）。
 *  - 原版 `content: RowScope.() -> Unit` 自由内容 → `tabs: List<TabSpec>` 强类型页签，
 *    内部生成内容（两行共用同一个 lambda，保证逐帧一致）。
 *  - 玻璃底色用 [GlassMaterial.THICK] 的 `backgroundAlpha`（0.34）—— 真机反馈
 *    "透明度不要太高"，导航栏是常驻组件，底色要压得住复杂背景。
 *
 * 拖拽状态机 / 起手门禁 / 点击观察 / 数据流（onSelected 只在用户位点发）的完整机理
 * 见 [rememberTabDragAnimation] 的 KDoc。
 */
@Composable
fun LiquidBottomTabs(
    tabs: List<TabSpec>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) {
        // 空页签：`fillMaxWidth(1f/0)` 会算出 NaN 约束，直接占位返回。
        Box(modifier = modifier)
        return
    }
    val tabsCount = tabs.size
    val safeSelectedIndex = selectedIndex.coerceIn(0, tabsCount - 1)

    val colors = LocalGlassColors.current
    val config = LocalGlassConfig.current
    // 底色材质 THICK（真机反馈「透明度不要太高」）；blur / lens 沿用 Kyant0 实测值（8 / 24,24）。
    val thick = GlassMaterials.of(GlassMaterial.THICK)

    // 全屏壁纸背景源（等价 Kyant0 的 backdrop 参数）+ 回显行录制层（tabsBackdrop）。
    val wallpaperBackdrop = if (config.enableBackdropBlur) LocalBackdrop.current else EmptyBackdrop
    val tabsBackdrop = rememberLayerBackdrop()

    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()

    // 手势回调里要读的布局量用 State 承载（不是闭包捕获 val）：分屏 / 旋转后旧闭包
    // 仍用旧宽度 → 胶囊跟手比例失真。显式 .floatValue 访问器免装箱（与 DDA 同一决定）。
    val tabWidthState = remember { mutableFloatStateOf(0f) }
    val containerWidthState = remember { mutableFloatStateOf(0f) }
    val panelOffsetPx = remember { mutableFloatStateOf(0f) }
    val panelOffset = rememberPanelOffset(panelOffsetPx, containerWidthState, density)
    // 松手回弹的在途协程（新一次拖动要先取消它，否则两路互相覆盖、面板又抖）。
    val panelReboundJob = remember { mutableStateOf<Job?>(null) }

    // 内部选中态：单击页签与拖动胶囊都只改它。同时持有 State 对象（传给拖拽宿主 /
    // 行内容）与读写点，同一状态。
    val currentIndexState = remember { mutableIntStateOf(safeSelectedIndex) }

    // ⚠️ consumeSlopPx 必须 8dp（见 rememberTabDragAnimation KDoc）——「点击选中页签没反应」的保险丝。
    val consumeSlopPx = with(density) { 8.dp.toPx() }

    // onSelected / 触感的最新引用（用户动作位点直接回调，绝不进收集器）。
    val onSelectedCallbackState = rememberUpdatedState(onSelected)
    val haptics = rememberGlassHaptics()
    val hapticsState = rememberUpdatedState(haptics)

    // holder 回填（按压高光复活）：interactiveHighlight 与 DDA 互相前向引用，
    // DDA 闭包需要驱动按压高光 ⇒ holder + SideEffect（合法性论证见 DragHost KDoc）。
    val highlightPressDriver = remember { mutableStateOf<InteractiveHighlight?>(null) }

    val dampedDragAnimation = rememberTabDragAnimation(
        animationScope = animationScope, tabsCount = tabsCount, safeSelectedIndex = safeSelectedIndex,
        consumeSlopPx = consumeSlopPx, density = density, isLtr = isLtr,
        tabWidthState = tabWidthState, containerWidthState = containerWidthState,
        panelOffset = panelOffset, panelOffsetPx = panelOffsetPx, panelReboundJob = panelReboundJob,
        currentIndex = currentIndexState, onSelectedCallback = onSelectedCallbackState,
        currentHaptics = hapticsState, highlightPressDriver = highlightPressDriver,
    )

    // 外部选中态回写 + 内部态弹簧到位（两个 LaunchedEffect，数据流机理见 DragHost）。
    TabSelectionSyncEffects(
        dampedDragAnimation = dampedDragAnimation,
        selectedIndex = selectedIndex,
        safeSelectedIndex = safeSelectedIndex,
        currentIndex = currentIndexState,
    )

    val tabsReduceMotion = LocalGlassConfig.current.reduceMotion
    val interactiveHighlight = rememberTabHighlight(
        animationScope = animationScope,
        reduceMotion = tabsReduceMotion,
        dampedDragAnimation = dampedDragAnimation,
        tabsCount = tabsCount,
        isLtr = isLtr,
        tabWidthState = tabWidthState,
    )
    // holder 回填：组合提交后把实例交给手势回调使用（必须在 interactiveHighlight
    // 声明之后，前向引用会编译红）。
    SideEffect { highlightPressDriver.value = interactiveHighlight }
    val highlightIndexState = rememberTabHighlightIndex(
        dampedDragAnimation = dampedDragAnimation,
        currentIndex = { currentIndexState.intValue },
        tabsCount = tabsCount,
    )

    // 页签点击三件套（与 onTap / onDragStopped 完全同款同序）。
    val onTabClick: (Int) -> Unit = { index ->
        currentIndexState.intValue = index
        onSelectedCallbackState.value(index)
        hapticsState.value.tick()
    }

    LiquidBottomTabsLayout(
        modifier = modifier,
        tabs = tabs,
        tabsCount = tabsCount,
        density = density,
        isLtr = isLtr,
        tabWidthState = tabWidthState,
        containerWidthState = containerWidthState,
        panelOffset = panelOffset,
        dampedDragAnimation = dampedDragAnimation,
        currentIndex = currentIndexState,
        highlightIndex = { highlightIndexState.value },
        onTabClick = onTabClick,
        wallpaperBackdrop = wallpaperBackdrop,
        tabsBackdrop = tabsBackdrop,
        config = config,
        thick = thick,
        colors = colors,
        interactiveHighlight = interactiveHighlight,
    )
}

/**
 * 壳的布局半区（W2U-2 拆分引入，守住主函数 G11 ≤120）：Box + BoxWithConstraints +
 * 格宽推导 + 内层 wrapper（只承载 panelOffset 平移）+ 三层渲染 + 静态手势宿主。
 *
 * ⚠️ 结构纪律（Wave 10 Phase 2d 坐标反馈修复的落点）：外层 Box 只承载调用方 modifier、
 * **静态**；panelOffset 平移只挂在**只包视觉三层的内层 wrapper** 一个 graphicsLayer 上；
 * 手势宿主是 BoxWithConstraints 的**另一个子节点**且必须是**最后一个兄弟**（z 序最上）
 * —— 三者分属不同节点，坐标反馈的因果链才被切断（见 [rememberTabDragAnimation] KDoc）。
 */
@Composable
private fun LiquidBottomTabsLayout(
    modifier: Modifier,
    tabs: List<TabSpec>,
    tabsCount: Int,
    density: Density,
    isLtr: Boolean,
    tabWidthState: MutableFloatState,
    containerWidthState: MutableFloatState,
    panelOffset: State<Float>,
    dampedDragAnimation: DampedDragAnimation,
    currentIndex: MutableIntState,
    highlightIndex: () -> Int,
    onTabClick: (Int) -> Unit,
    wallpaperBackdrop: Backdrop,
    tabsBackdrop: LayerBackdrop,
    config: GlassConfig,
    thick: GlassMaterialSpec,
    colors: GlassColorScheme,
    interactiveHighlight: InteractiveHighlight,
) {
    Box(modifier = modifier) {
        BoxWithConstraints(
            contentAlignment = Alignment.CenterStart,
        ) {
            // 容器左右各 TabPad 内边距（三层都带同一内衬），可用宽 = maxWidth − 2×TabPad。
            // ⚠️ 必须写成 `TabPad * 2f` 而不是字面量 `8f.dp`：这个 tabWidth 同时喂给**起手门禁**
            // 与**胶囊 translationX**，而真实格宽由 `.padding(horizontal = TabPad)` 决定 ——
            // 若这里另有一份字面量来源，改 TabPad 时两者会一起**静默漂移**且不报错。
            val tabWidth = with(density) {
                (constraints.maxWidth.toFloat() - (TabPad * 2f).toPx()) / tabsCount
            }
            // Wave4 审查（B-P0-3/P1-3）：5 项后窄容器（分屏 / 自由窗口可低至 ~206dp）单项
            // 宽度跌破 48dp 触摸标准且文字被 Clip 成半个字。先用「窄容器退化为纯图标」缓解。
            // ⚠️ 这里的 `56.dp` 是**单项最小宽度**阈值（宽度量），与 TabCapsuleHeight
            // （高度量，同为 56dp）只是**数值巧合、语义无关** —— 勿"顺手清理"合并。
            val compactTabs = with(density) { (tabWidth.toDp()) < 56.dp }
            // 带守卫的写入：值没变不触发失效，不会造成"组合期写状态"的重组循环。
            if (tabWidthState.floatValue != tabWidth) tabWidthState.floatValue = tabWidth
            val maxWidthPx = constraints.maxWidth.toFloat()
            if (containerWidthState.floatValue != maxWidthPx) containerWidthState.floatValue = maxWidthPx

            // 两行（可见 / 回显）共用同一份内容 lambda：保证可见行与回显行逐帧一致。
            val tabsContent: @Composable RowScope.(Boolean) -> Unit = { isEchoRow ->
                LiquidTabRowContent(
                    tabs = tabs,
                    highlightIndex = highlightIndex,
                    currentIndex = { currentIndex.intValue },
                    compactTabs = compactTabs,
                    isEchoRow = isEchoRow,
                    onTabClick = onTabClick,
                )
            }

            // 内层 wrapper：只承载 panelOffset 平移，把视觉三层整体平移（每帧只 1 个 layer
            // 失效）。`contentAlignment = CenterStart` **必须保留**：胶囊是
            // `fillMaxWidth(1/tabsCount) × 56dp`，不居起点会贴顶。
            Box(
                modifier = Modifier
                    .graphicsLayer { translationX = panelOffset.value }
                    .fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
            ) {
                LiquidTabPanelLayer(
                    tabsContent = tabsContent,
                    dampedDragAnimation = dampedDragAnimation,
                    wallpaperBackdrop = wallpaperBackdrop,
                    config = config,
                    thick = thick,
                    colors = colors,
                    interactiveHighlight = interactiveHighlight,
                )
                LiquidTabEchoLayer(
                    tabsContent = tabsContent,
                    dampedDragAnimation = dampedDragAnimation,
                    wallpaperBackdrop = wallpaperBackdrop,
                    tabsBackdrop = tabsBackdrop,
                    config = config,
                    thick = thick,
                    colors = colors,
                    interactiveHighlight = interactiveHighlight,
                )
                LiquidTabCapsuleLayer(
                    tabsCount = tabsCount,
                    isLtr = isLtr,
                    tabWidthState = tabWidthState,
                    dampedDragAnimation = dampedDragAnimation,
                    wallpaperBackdrop = wallpaperBackdrop,
                    tabsBackdrop = tabsBackdrop,
                    config = config,
                    thick = thick,
                    colors = colors,
                    interactiveHighlight = interactiveHighlight,
                )
            }

            // 静态手势宿主：必须是**最后一个兄弟**（z 序最上），见其 KDoc。
            LiquidTabDragHostSurface(dampedDragAnimation)
        }
    }
}
