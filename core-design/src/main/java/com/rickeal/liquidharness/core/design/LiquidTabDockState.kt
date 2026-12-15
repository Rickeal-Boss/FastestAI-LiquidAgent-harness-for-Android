package com.rickeal.liquidharness.core.design

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.popup.LiquidPopupProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * ④ 页签坞的三个相位（W127 批2 / B 线）。
 *
 *  - [Collapsed]：收起 —— 只有一枚悬浮单按钮（日常态）。
 *  - [Expanding]：展开中 —— 双向过渡都算（面板→收起也经此相位）。
 *  - [Expanded]：面板 —— 完整页签条在位（不自动收起，见 [LiquidTabDockState]）。
 */
enum class TabDockPhase {
    Collapsed,
    Expanding,
    Expanded,
}

/**
 * 相位推导（纯函数，JVM 可测，判据见 [LiquidTabDockStateTest]）。
 *
 * 规则：进度贴下沿且目标非展开 ⇒ 收起；进度贴上沿且目标展开 ⇒ 面板；
 * 其余一律 [TabDockPhase.Expanding]（双向过渡不经复位——展开/收起是同一条动画轴）。
 * **收起 ⇒ 面板必经 Expanding**，除非调用方一次 snap 到位（reduceMotion 直达，
 * 与 [LiquidPopupProgress] 同款无障碍纪律）。
 */
fun dockPhase(expanded: Boolean, progress: Float): TabDockPhase {
    val settled = progress.coerceIn(0f, 1f)
    return when {
        settled <= 0f && !expanded -> TabDockPhase.Collapsed
        settled >= 1f && expanded -> TabDockPhase.Expanded
        else -> TabDockPhase.Expanding
    }
}

/**
 * ④ Tab 单按钮收口的三态机（W127 批2 / B 线）。
 *
 * ## 契约（W126 交互裁决）
 *
 *  - 日常 = 单按钮；按 = 展开为页签面板（**两次点击切页**：展开一次、选页一次）。
 *  - 面板展开后**不自动收起**（无计时器）；选任一页签后收起、点面板外/滑动内容后收起
 *    （触发方在宿主 `TabDockHost`，本类只提供 [collapse] 与相位）。
 *  - 形变复用 ⑩ [LiquidPopupProgress]：展开 = 双轴不对称弹簧（纵向先行 40ms、
 *    纵向刚度更大 = 蛋形），收回 = 两轴同步 `tween(180)`（无过冲）。页签条的玻璃与
 *    内容一体，**不分层** ⇒ LiquidPopup 的 contentAlpha（内容晚于形）在本件无落点，
 *    不暴露以免造判据空转；真机逐帧判据由宿主波的 ⑩ 接线行使。
 *
 * ## 并发纪律
 *
 * [setExpanded] 幂等可重入： newExpanded 开头取消上一拍的纵向先行 Job（leadJob），
 * 防止「展开 → 立即收起」时被取消的 40ms 延迟回马一枪把横轴再推向 1。两轴
 * `Animatable` 各自也会取消在途动画（同实例 animateTo 语义）。宿主另应以
 * `LaunchedEffect(目标态)` 键控，保证一次只有一个 [setExpanded] 在途。
 *
 * ## D1（方案 B）
 *
 * 几何路径在布局/绘制阶段经 lambda 现读进度（[LocalDockLeadingInset] 的 `layout{}`、
 * 宿主的 `graphicsLayer`）⇒ 动画逐帧只失效测量/绘制。组合期读取面（宿主 `if (state.active)`、
 * `BackHandler(enabled=...)`）不直接读进度，而走 [phase]/[active] 的 `derivedStateOf`：
 * 动画窗口内 phase 恒为 Expanding、active 恒为 true ⇒ 每次动画仅首末两拍失效宿主，
 * 不逐帧重组（与 `LiquidBottomTabs` 的 `highlightIndex` 同一范式）。
 */
class LiquidTabDockState {

    /** 目标态（动画可能在途，见 [phase]）。 */
    var expanded: Boolean by mutableStateOf(false)
        private set

    private val scaleAnimY = Animatable(0f)
    private val scaleAnimX = Animatable(0f)

    /** 纵向先行 Job（取消纪律见类 KDoc）。 */
    private var leadJob: Job? = null

    /** 双轴最小值：0f = 完全收起、1f = 完全展开（越界过冲由调用方钳制）。 */
    val progress: Float get() = minOf(scaleAnimY.value, scaleAnimX.value)

    /** 双轴当前值（宿主 graphicsLayer 消费；两轴不同步窗口 = 蛋形来源）。 */
    val axisY: Float get() = scaleAnimY.value
    val axisX: Float get() = scaleAnimX.value

    /** 当前相位（派生，见 [dockPhase]；derivedStateOf ⇒ 动画窗口内恒为 Expanding，宿主仅首末两拍重组）。 */
    val phase: TabDockPhase by derivedStateOf { dockPhase(expanded, progress) }

    /** 是否占用返回键 / 点外捕获层：任何非完全收起态都算（derivedStateOf，不逐帧失效宿主）。 */
    val active: Boolean by derivedStateOf { expanded || progress > 0f }

    /**
     * 切到目标态。`reduceMotion = true` 时两轴 snap 到位（无障碍纪律：
     * 是「去掉动画」不是「放慢动画」，与 [LiquidPopupProgress] 同款）。
     */
    suspend fun setExpanded(newExpanded: Boolean, reduceMotion: Boolean) {
        expanded = newExpanded
        leadJob?.cancel()
        val target = if (newExpanded) 1f else 0f
        if (reduceMotion) {
            scaleAnimY.snapTo(target)
            scaleAnimX.snapTo(target)
            return
        }
        coroutineScope {
            if (newExpanded) {
                launch { scaleAnimY.animateTo(1f, LiquidPopupProgress.scaleYSpec()) }
                leadJob = launch {
                    delay(LiquidPopupProgress.SCALE_Y_LEAD_MS.toLong())
                    launch { scaleAnimX.animateTo(1f, LiquidPopupProgress.scaleXSpec()) }
                }
            } else {
                launch { scaleAnimY.animateTo(0f, LiquidPopupProgress.dismissSpec()) }
                launch { scaleAnimX.animateTo(0f, LiquidPopupProgress.dismissSpec()) }
            }
        }
    }

    /** 便捷方法：切到展开（等价 [setExpanded]`(true, …)`）。 */
    suspend fun expand(reduceMotion: Boolean) = setExpanded(true, reduceMotion)

    /** 便捷方法：收起（点外 / 滑动内容 / 选完页签后由宿主调用）。 */
    suspend fun collapse(reduceMotion: Boolean) = setExpanded(false, reduceMotion)
}

/** 坞按钮直径 —— 触摸目标 48dp 纪律（GlassIconButton 默认同值）。 */
val TabDockButtonSize = 48.dp

@Composable
fun rememberLiquidTabDockState(): LiquidTabDockState = remember { LiquidTabDockState() }

/**
 * 输入栏左缘让位量（④ 联动形变的下发通道）：宿主提供「当前应留 px」的闭包，
 * 收起时让出一个 [TabDockButtonSize]，展开（progress → 1f）时归零
 * （「对话框让位 → 变长」的视觉）。默认 null = 无坞（Rail 形态 / 预览 / 测试）。
 */
val LocalDockLeadingInset = compositionLocalOf<(() -> Float)?> { null }

/**
 * 把 [LocalDockLeadingInset] 施加到本节点：`layout{}` **测量阶段**现读闭包
 * （D1 方案 B —— 进度变化只失效本节点 measure，不触发调用方重组）。
 */
@Composable
fun Modifier.dockLeadingInset(): Modifier {
    val provider = LocalDockLeadingInset.current
    if (provider == null) return this
    return layout { measurable, constraints ->
        val insetPx = provider().toInt().coerceAtLeast(0)
        val available = (constraints.maxWidth - insetPx).coerceAtLeast(0)
        val placeable = measurable.measure(
            constraints.copy(minWidth = available, maxWidth = available),
        )
        layout(constraints.maxWidth, placeable.height) {
            placeable.place(insetPx, 0)
        }
    }
}
