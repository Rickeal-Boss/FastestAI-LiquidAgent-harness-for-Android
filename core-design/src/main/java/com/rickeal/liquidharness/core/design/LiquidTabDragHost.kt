package com.rickeal.liquidharness.core.design

import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.liquid.interactive.DampedDragAnimation
import com.rickeal.liquidharness.core.design.liquid.interactive.InteractiveHighlight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 面板拉伸偏移（px → [State]）：拖动时整条玻璃朝拖动方向最长拉 [PANEL_OFFSET_MAX_DP]，
 * 松手弹簧归零。派生自 [panelOffsetPx]（手势内同步累加的原始 px）与 [containerWidthState]
 * （容器宽度，用于归一化）。
 *
 * ## 为什么派生而不是直接平移原始 px
 *
 * 原始累加值是**像素绝对量**，直接当 translationX 会随容器宽度变化而观感漂移；
 * 先按容器宽归一化到 [-1, 1] 再过 EaseOut 曲线，位移上界恒定（≤12dp），与
 * 分屏 / 旋转后的宽度解耦。
 *
 * ## ⚠️ 两个 State 刻意声明在 BoxWithConstraints 之外
 *
 * 平移只挂到**只包视觉三层的内层 wrapper** 一个 graphicsLayer 上。原先三层各自
 * `.graphicsLayer { translationX = panelOffset.value }`、胶囊再自己 `+ panelOffset.value`
 * —— 三层平移同一个 panelOffset 等价于"整体平移"；收敛到一层语义完全一致，但每帧只有
 * 1 个 layer 失效（原先是 3 个）。平移**不再**挂在 BoxWithConstraints 上 —— 必须留在
 * 内层 wrapper，这样静态手势宿主（BoxWithConstraints 的另一个子节点）才不被平移
 * （见 [rememberTabDragAnimation] KDoc「坐标反馈」）。
 *
 * ## ⑥ 一阶段（W127）：上限 4dp → 12dp
 *
 * 用户字面「Tab 栏可横向拉伸非常小，需要更大的整体横向拉伸形变」。EaseOut 曲线
 * （`EaseOut.transform(|fraction|)`）不变，只抬位移上界。⚠️ Wave 10 的「差异口径 ≤4dp
 * 不可辨」历史注记随 ⑥ 失效 —— 录制帧随 wrapper 平移的位移量现在可达 12dp，
 * 机制结论（采样区域同源、功能无回归）不变，观感由真机批次复验。
 */
internal const val PANEL_OFFSET_MAX_DP = 12

@Composable
internal fun rememberPanelOffset(
    panelOffsetPx: MutableFloatState,
    containerWidthState: MutableFloatState,
    density: Density,
): State<Float> = remember(density) {
    derivedStateOf {
        val containerWidth = containerWidthState.floatValue
        val fraction = if (containerWidth > 0f) {
            (panelOffsetPx.floatValue / containerWidth).coerceIn(-1f, 1f)
        } else {
            0f
        }
        with(density) {
            PANEL_OFFSET_MAX_DP.dp.toPx() * sign(fraction) * EaseOut.transform(abs(fraction))
        }
    }
}

/**
 * 构造底栏页签的 [DampedDragAnimation]（拖拽状态机 + 起手门禁 + 点击观察通道）。
 * 状态全部由调用方（`LiquidBottomTabs` 壳）持有并以下参传入；本函数只负责装配与回调接线。
 *
 * ## ⚠️ 坐标反馈：手势宿主必须与"被平移的视觉节点"分离（Wave 10 Phase 2d）
 *
 * 真机回归（2026-09-25 15:01 录屏，commit `53656a5`）实测：胶囊位移对指示点位移的
 * 斜率 ≈ **0.489**（n=47）—— 手指移动 1 个 tabWidth，胶囊只走约半个。根因：
 *  - 旧实现把 `.then(dampedDragAnimation.modifier)` 与
 *    `.graphicsLayer { translationX = renderValue*tabWidth + … }` 挂在**同一个胶囊节点**上；
 *  - `PointerInputChange.position` 是**该节点的局部坐标** ⇒ 节点每帧右移 Δ胶囊，手指的
 *    局部 x 就少 Δ胶囊 ⇒ `Δ胶囊 = Δ(dragAccumPx)` ⇒ `dragAccumPx = 手指 − dragAccumPx`
 *    ⇒ 胶囊恒走手指一半（一阶反馈，斜率 0.5）；
 *  - 叠加 `snapValue` 的派发延迟 1 帧 ⇒ `v_{t+1} = v_{t-1}` 二周期振荡（中途回退/抽搐）；
 *  - 落点错误是其下游（targetValue 偏小 → roundToInt 落错页签）。
 *
 * 修复（R1）：手势宿主迁到**静态**节点（`matchParentSize()` 覆盖整条、放最上层，
 * 见 [LiquidTabDragHostSurface]），胶囊只保留视觉平移；`panelOffset` 从 BoxWithConstraints
 * 下移到只包视觉三层的内层 wrapper（仍是 1 层）。三者（静态宿主 / 被平移的 wrapper /
 * 胶囊）分属不同节点 ⇒ 坐标反馈的因果链被切断。
 *
 * ⚠️ 迁移带来的两个**必须**的配套：
 *  1. `canStartDrag` 门禁：手势区从"胶囊那一格"扩到整条底栏，必须逐轴复刻旧抓取区
 *     （**宿主矩形 ∩ 胶囊实时矩形**）。门禁读胶囊**实时** `value` 与 `panelOffset`，
 *     并判 x（左右边）**与 y**（宿主高 64dp、胶囊高 56dp 居中 ⇒ `[4dp, 60dp]`）⇒
 *     与旧实现（胶囊节点自身 bounds）**逐帧、逐轴一致，无已知偏离**；否则"按任意页签"
 *     都会触发 56→78dp 按压鼓包 + 拖动（行为变更）。
 *  2. 高光手势（`InteractiveHighlight.gestureModifier`）**留在胶囊上**、**不**放静态宿主：
 *     静态宿主无门禁，若把高光手势也放上去，高光 pressAnimatable 会在"按任意页签"时被
 *     点亮（高光画在胶囊处）—— 同样破坏「行为零变化」。
 *
 * ## 为什么 consumeSlopPx 必须 8dp
 *
 * 静态手势宿主（覆盖整条底栏）与选中页签的 `clickable` 在同一区域叠着，一次点击会
 * **同时**命中拖动手势和页签的 `clickable`。若手势一有位移就 `consume()`，真机点击的
 * 亚像素抖动就会取消 clickable 的按压 → **点击选中页签没反应**（GlassSwitch 踩过的同一口井）。
 * 越过 8dp slop 才消费，"点击"与"拖动换页"两条路径干净分开。
 * （门禁不过的按下**不消费**，非当前页签的点击照常。）
 *
 * ## ⚠️ 静态宿主独占命中 → 页签点击死亡（onTap 补救，2026-09-26）
 *
 * compose-ui 1.10.3 `InnerNodeCoordinator.hitTestChild` 的命中语义：兄弟节点按 z 序
 * **逆序**命中，顶部兄弟命中后若其 `shouldSharePointerInputWithSiblings()` 为 false
 * （默认），**下层兄弟全部不再参与命中**。手势宿主迁到 `matchParentSize` 覆盖整条的
 * **静态宿主**（z 序最顶）之后，第 1 层可见行的 clickable、胶囊上的高光手势、
 * 回显行等下层兄弟**全部收不到指针事件** —— 真机表现为"底栏页签点击失效，只能拖动
 * 换页"（拖动挂在宿主上所以幸存）。
 *
 * 补救：DDA 的 `onTap` 观察通道 —— 门禁（`canStartDrag`）不过时，手势循环改为**观察**
 * 至抬手（全程不消费事件、不触碰任何状态字段），净位移未越过 touchSlop 且事件流未断时，
 * 以**宿主局部坐标**按下点回调 onTap；这里按 `TabPad` 边界守卫 + 格宽换算出页签序号，
 * 走与 clickable **完全同款同序**的三件套（`currentIndex = index` +
 * `onSelectedCallback(index)` + `currentHaptics.tick()`）。
 *
 *  - **触达扩大申报**：onTap 命中区是整条 64dp 高的宿主（含胶囊上/下各 4dp 纵向带），
 *    比旧实现（手势挂胶囊节点、56dp 格内）略大；横向 `TabPad`（4dp）左右带**不可点**
 *    （边界守卫剔除 —— Kotlin `toInt()` 向零截断，`(-0.5).toInt() == 0`，否则左带
 *    会被静默映射到第 0 格）。
 *  - **双发去重**：onTap 与"外部回显 → 收集器"可能双发 onSelected —— 由调用方的
 *    `destination != selected` 守卫去重（与页签 clickable 路径同一条链），本组件不重复
 *    设防（GlassSegmented 侧的既有口径：重复调用幂等，收集器照发）。
 *  - **按压高光复活**：胶囊上的 gestureModifier 同样被宿主挡死，按压白色径向高光改由
 *    onDragStarted / onDragStopped 经 `highlightPressDriver` 驱动（见该处 KDoc）。
 *
 * ## 页签切换的数据流（2026-09-24 Wave 6b 重构：**onSelected 只在用户位点发**）
 *
 *  - 单击页签 → `currentIndex = index` + **直接** `onSelected(index)`
 *  - 拖动胶囊 → `onDragStopped` 里 `currentIndex = targetIndex` + **直接** `onSelected(index)`
 *  - 外部 [selectedIndex] 变化（导航返回等）→ LaunchedEffect 写回 currentIndex
 *    （**拖拽进行中跳过**——见壳内该处门禁注释）→ 收集器把胶囊动画过去
 *  - 收集器只负责动画、**不发 onSelected**：外部回显写也会触达收集器，若在那里
 *    回调再走 navigateTop → selectedIndex 回压 → 再写 currentIndex，反馈环闭合
 *    后任何一次回显都能自激振荡（真机录屏实证的"胶囊两端逐帧横跳"）
 *
 *  拖拽期锚点是 receiver 的实时 `value`（非 currentIndex）——按住动画中的胶囊
 *  不会瞬移；底栏无纵向滚动父级，让位锁关闭（`canYieldToParent = false`）。
 *
 * ## 回调逐条（函数体内不注释，机理沉淀在此）
 *
 *  - **canStartDrag**：宿主矩形 ∩ 胶囊实时矩形 —— x 轴「胶囊左缘（含 panelOffset）
 *    … 左缘 + 格宽」+ y 轴「宿主 64dp ∩ 胶囊 56dp 居中 ⇒ [4dp, 60dp]」，与旧实现
 *    逐帧、逐轴一致；布局量未就绪（≤0）时不起手。
 *  - **onTap**：边界守卫必须保留 —— Kotlin `toInt()` 向零截断（`(-0.5).toInt() == 0`），
 *    不先剔除左 pad 带会被静默映射到第 0 格（右带同理）；横向 pad 带**不可点**是
 *    申报过的语义。
 *  - **onDragStarted**：取消在途回弹（避免与拖动同时写 panelOffsetPx）；锚点用
 *    receiver 实时 `value`（不能用 currentIndex —— 点击动画中按住胶囊时两者可能差
 *    半个屏）；点亮按压高光（手势源被宿主独占命中后的驱动路径）。
 *  - **onDragStopped**：四舍五入到最近页签 + 收内部态 + 直发 onSelected（只在用户
 *    完成动作的位点，绝不进收集器）+ `finishedNormally` 才 tick（onDragStopped 在
 *    finally 里执行，协程取消路径也会走到，那不是用户提交）+ 面板拉伸弹回（**单个**
 *    协程，非每帧 —— 每帧 launch 会丢帧抽搐）+ 高光归位（防御性）。
 *  - **onDrag**：panelOffsetPx **同步累加**（当帧完成，无在途协程读旧值）；胶囊位置
 *    手势内累积 → 绝对映射；值没变不重复下发（掐掉亚像素抖动的无意义协程启动）。
 */
@Composable
internal fun rememberTabDragAnimation(
    animationScope: CoroutineScope,
    tabsCount: Int,
    safeSelectedIndex: Int,
    consumeSlopPx: Float,
    density: Density,
    isLtr: Boolean,
    tabWidthState: MutableFloatState,
    containerWidthState: MutableFloatState,
    panelOffset: State<Float>,
    panelOffsetPx: MutableFloatState,
    panelReboundJob: MutableState<Job?>,
    currentIndex: MutableIntState,
    onSelectedCallback: State<(Int) -> Unit>,
    currentHaptics: State<GlassHaptics>,
    highlightPressDriver: MutableState<InteractiveHighlight?>,
): DampedDragAnimation {
    var dragAccumPx by remember { mutableFloatStateOf(0f) }
    var dragStartValue by remember { mutableFloatStateOf(0f) }
    return remember(animationScope) {
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = safeSelectedIndex.toFloat(),
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = TabPressedHeight.value / TabCapsuleHeight.value,
            consumeSlopPx = consumeSlopPx,
            canYieldToParent = false,
            canStartDrag = { pos ->
                val tabWidth = tabWidthState.floatValue
                val width = containerWidthState.floatValue
                if (tabWidth <= 0f || width <= 0f) return@DampedDragAnimation false
                val padPx = with(density) { TabPad.toPx() }
                val v = value.coerceIn(0f, (tabsCount - 1).toFloat())
                val left = if (isLtr) {
                    padPx + panelOffset.value + v * tabWidth
                } else {
                    width - padPx - (v + 1) * tabWidth + panelOffset.value
                }
                val hostH = with(density) { TabBarHeight.toPx() }
                val capsuleH = with(density) { TabCapsuleHeight.toPx() }
                val top = (hostH - capsuleH) / 2f
                val bottom = (hostH + capsuleH) / 2f
                pos.x >= left && pos.x <= left + tabWidth &&
                    pos.y >= top && pos.y <= bottom
            },
            onTap = { pos ->
                val tabWidth = tabWidthState.floatValue
                val width = containerWidthState.floatValue
                if (tabWidth <= 0f || width <= 0f) return@DampedDragAnimation
                val padPx = with(density) { TabPad.toPx() }
                if (pos.x < padPx || pos.x > width - padPx) return@DampedDragAnimation
                val index = (if (isLtr) {
                    (pos.x - padPx) / tabWidth
                } else {
                    (width - padPx - pos.x) / tabWidth
                }).toInt().coerceIn(0, tabsCount - 1)
                currentIndex.intValue = index
                onSelectedCallback.value(index)
                currentHaptics.value.tick()
            },
            onDragStarted = {
                panelReboundJob.value?.cancel()
                panelReboundJob.value = null
                dragAccumPx = 0f
                dragStartValue = this.value
                highlightPressDriver.value?.setPressed(true)
            },
            onDragStopped = {
                val targetIndex = targetValue.roundToInt().coerceIn(0, tabsCount - 1)
                currentIndex.intValue = targetIndex
                animateToValue(targetIndex.toFloat())
                onSelectedCallback.value(targetIndex)
                if (finishedNormally) currentHaptics.value.tick()
                val start = panelOffsetPx.floatValue
                if (start != 0f) {
                    panelReboundJob.value?.cancel()
                    panelReboundJob.value = animationScope.launch {
                        animate(
                            initialValue = start,
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = 1f,
                                stiffness = 300f,
                                visibilityThreshold = 0.5f,
                            ),
                        ) { value, _ -> panelOffsetPx.floatValue = value }
                    }
                }
                highlightPressDriver.value?.setPressed(false)
            },
            onDrag = { _, dragAmount ->
                panelOffsetPx.floatValue += dragAmount.x
                dragAccumPx += dragAmount.x
                val tabWidth = tabWidthState.floatValue
                if (tabWidth > 0f) {
                    val raw = dragStartValue + dragAccumPx / tabWidth * if (isLtr) 1f else -1f
                    val coerced = raw.coerceIn(0f, (tabsCount - 1).toFloat())
                    if (coerced != targetValue) followValue(coerced)
                }
            },
        )
    }
}

/**
 * 静态手势宿主（Wave 10 Phase 2d）：覆盖整条底栏的**静态**（不随 panelOffset / 胶囊
 * 平移）节点，承载拖动手势（`dampedDragAnimation.modifier`）。
 *
 *  - 它与被平移的视觉三层**不是同一个节点** ⇒ `PointerInputChange.position` 是宿主
 *    局部坐标、不随胶囊移动 ⇒ 消除"胶囊走手指一半"的坐标反馈
 *   （真机实测斜率 0.489 → 修复后应 ≈1.0，n=47）；
 *  - `canStartDrag` 门禁（见 [rememberTabDragAnimation]）逐轴复刻旧实现"只有按在胶囊
 *   **实时矩形**内才起手"，保证"按非当前页签不鼓包、点击照常"。
 *
 * ⚠️ 必须是 BoxWithConstraints 的**最后一个兄弟**（z 序最上）：手势宿主在最上层才能
 * 稳定接管整条底栏的按下。它不绘制任何内容 ⇒ 对视觉零影响；不设语义 ⇒ 不影响 TalkBack。
 * ⚠️ 刻意**不**在这层挂 `interactiveHighlight.gestureModifier`：那会让高光
 * pressAnimatable 在"按任意页签"时被点亮（高光画在胶囊处），而旧实现只有按在
 * 胶囊格才亮 —— 会破坏「行为零变化」。高光手势保留在胶囊上（Layers 文件第 3 层）。
 */
@Composable
internal fun BoxScope.LiquidTabDragHostSurface(dampedDragAnimation: DampedDragAnimation) {
    Box(
        Modifier
            .matchParentSize()
            .then(dampedDragAnimation.modifier)
    )
}

/**
 * 页签选中态的双向同步（两个 LaunchedEffect，从壳迁入——它们属于拖拽状态机的
 * 数据流，见 [rememberTabDragAnimation] KDoc「数据流」）：
 *
 *  - 外部 [selectedIndex] 变化（导航返回 / 程序化切换）→ 写回内部态。
 *    2026-09-24 Wave 6b 门禁：**拖拽进行中绝不回写**。拖拽期手势是胶囊位置的唯一
 *    事实来源；导航回压此刻写 currentIndex 会经收集器触发旧页签动画，与手势逐帧
 *    互搏 —— 真机录屏实证的"胶囊两端自激振荡"。拖拽结束后 onDragStopped 提交
 *    用户的选择，这里错过的回写由那次提交覆盖。
 *  - 内部态变化 → 弹簧动画到位。drop(1)：初始组合不回调。onSelected **不在收集器
 *    里发**（反馈环自激振荡）—— 用户动作的两个位点直接回调，环被切断。
 *    key 只留 dampedDragAnimation：调用方的 lambda 字面量每次重组都是新实例，
 *    currentIndex 用 State 传入让闭包始终读最新值。
 */
@Composable
internal fun TabSelectionSyncEffects(
    dampedDragAnimation: DampedDragAnimation,
    selectedIndex: Int,
    safeSelectedIndex: Int,
    currentIndex: MutableIntState,
) {
    LaunchedEffect(selectedIndex) {
        if (!dampedDragAnimation.isDragging) currentIndex.intValue = safeSelectedIndex
    }
    LaunchedEffect(dampedDragAnimation) {
        snapshotFlow { currentIndex.intValue }
            .drop(1)
            .collectLatest { index ->
                // 点击切换（及外部选中态回流）走 TabSwitch 规格 —— 2026-09-24
                // 真机修正后与上游一致（临界阻尼快弹簧，≈120ms 收敛，无过冲）。
                dampedDragAnimation.animateToValue(
                    index.toFloat(),
                    LiquidMotion.floatSpring(LiquidMotion.TabSwitch),
                )
            }
    }
}
