package com.rickeal.liquidharness.core.overlay

import android.app.Activity
import android.view.WindowInsetsController
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.LocalDrawerRevealProgress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 抽屉开合动画时长。v3 蓝本（相册左抽屉）：0.2-0.24s 平滑 ease、无弹性过冲、背后内容静止。 */
const val LIQUID_DRAWER_ANIM_MS = 220

/** 边缘起拖的判定宽度（dp）：关闭状态下只有从屏幕左缘这么窄的带内起拖才开抽屉。 */
private val EDGE_SWIPE_WIDTH = 40.dp

/** 速度投掷系数：settle 目标 = 当前偏移 + velocity × 该系数（M3 同量级的手感）。 */
private const val VELOCITY_PROJECTION = 0.15f

/**
 * 自绘抽屉的状态（W126 批C / ③）：偏移、开合、壳层模糊进度。
 *
 * ## 为什么不用 M3 `ModalNavigationDrawer`
 *
 * M3 `rememberDrawerState` 不暴露动画 spec，0.2-0.24s 的平滑 ease 无法挂上去
 * （v3 蓝本的关键就是「无过冲的短促滑入」，M3 默认弹簧会晃）。自绘壳把锚点偏移
 * 收进本类，动画/手势/进度一处管理。
 *
 * ## 与旧壳的语义同源
 *
 * `blurProgress` 保持 AppScaffold 旧换算的语义：Closed 锚 = −宽度、Open 锚 = 0 ⇒
 * progress = 1 + offset/width，**NaN 兜 0**（旧壳 M3 锚点未初始化时 currentOffset
 * 是 NaN；本类首帧布局前 offset 也是 NaN，同一兜底路径，壳层换算零改动）。
 */
@Stable
class LiquidDrawerState {

    /** 抽屉宽度（px），由壳层按 [DRAWER_WIDTH] 回填；0 = 未测量（W128：曾误接屏幕宽）。 */
    var widthPx: Float by mutableFloatStateOf(0f)
        internal set

    /** 当前锚点偏移：−widthPx（关）… 0（开）；NaN = 未初始化（首帧布局前）。 */
    var offset: Float by mutableFloatStateOf(Float.NaN)
        private set

    private val animGen = AtomicInteger(0)

    /** 抽屉是否处于「打开」（过半即算开 —— 与 M3 的 target 锚点语义一致）。 */
    val isOpen: Boolean
        get() {
            val o = offset
            return !o.isNaN() && widthPx > 0f && o > -widthPx / 2f
        }

    /** 壳层模糊进度 0..1（NaN 兜 0 —— 与旧壳换算逐字节同语义）。 */
    val blurProgress: Float
        get() {
            val o = offset
            return if (o.isNaN() || widthPx <= 0f) 0f else (1f + o / widthPx).coerceIn(0f, 1f)
        }

    /** scrim 透明度：跟手 0..1（W128：0.32→0.24，外审「右侧几乎全灰」回调）。 */
    val scrimAlpha: Float get() = 0.24f * blurProgress

    internal fun onWidthChanged(w: Float) {
        if (w <= 0f || widthPx == w) return
        val prev = widthPx
        widthPx = w
        // 首帧初始化到关闭锚；已初始化则按宽度比例重锚（0 仍 0、-prev → -w，半开保持半开）。
        offset = when {
            offset.isNaN() -> -w
            prev > 0f -> offset * (w / prev)
            else -> offset.coerceIn(-w, 0f)
        }
    }

    /** 跟手拖拽：直接写偏移（不动画）。 */
    internal fun dragBy(dx: Float) {
        val base = if (offset.isNaN()) -widthPx else offset
        offset = (base + dx).coerceIn(-widthPx, 0f)
    }

    /** 松手 settle：按位置判定目标锚点，220ms ease 滑入/滑出（无过冲）。 */
    internal suspend fun settle(velocityPxPerS: Float) {
        val base = if (offset.isNaN()) -widthPx else offset
        val projected = base + velocityPxPerS * VELOCITY_PROJECTION
        val target = if (projected > -widthPx / 2f) 0f else -widthPx
        animateTo(target)
    }

    /** 打开（AppScaffold 的菜单键 / 边缘手势语义）。 */
    suspend fun open() = animateTo(0f)

    /** 关闭（返回键 / 点 scrim / 选中会话行）。 */
    suspend fun close() = animateTo(-widthPx)

    /**
     * 220ms ease 动画，逐帧回写 offset（壳层模糊进度 / scrim 跟随）。
     *
     * 用 `withFrameNanos` 手动循环而不是 `Animatable.animateTo`：动画期间 offset 必须
     * 每帧可读（模糊进度逐帧跟手），而当前 Compose 版本的 animateTo 不带逐帧回调；
     * [animGen] 让新动画启动时旧循环立即退出（快速连点不叠加）。
     */
    private suspend fun animateTo(target: Float) {
        val gen = animGen.incrementAndGet()
        val base = if (offset.isNaN()) -widthPx else offset
        val durationNs = LIQUID_DRAWER_ANIM_MS * 1_000_000L
        val startNs = withFrameNanos { it }
        while (true) {
            if (gen != animGen.get()) return
            val played = withFrameNanos { it } - startNs
            val t = (played.toFloat() / durationNs).coerceIn(0f, 1f)
            offset = base + (target - base) * FastOutSlowInEasing.transform(t)
            if (t >= 1f) return
        }
    }
}

/** 记忆 [LiquidDrawerState]（壳层每组合一次一个实例）。 */
@Composable
fun rememberLiquidDrawerState(): LiquidDrawerState = remember { LiquidDrawerState() }

/**
 * ③ 自绘抽屉壳：左缘抽屉 + 跟手拖拽 + 220ms 平滑 ease + scrim 随进度渐入。
 *
 * ## 结构
 *
 * 根 Box 三层：内容（`content` 槽，**静止** —— v3 蓝本里抽屉背后内容无视差不缩放）、
 * scrim（点击 = 关闭）、抽屉面板（`drawerContent` 槽，`offset` 跟手/动画）。
 * 手势挂根 Box：`detectHorizontalDragGestures` 只在横向 slop 后激活，不与内容纵向
 * 滚动冲突；关闭态只认左缘 [EDGE_SWIPE_WIDTH] 内起拖，打开态全屏可拖回。
 *
 * ## 与调用方的契约
 *
 *  - 开合统一走 [LiquidDrawerState.open]/[close]（返回键 / 菜单键由调用方持有 state 驱动）；
 *  - 模糊进度读 [LiquidDrawerState.blurProgress]（与旧壳 NaN 兜 0 同语义）；
 *  - `gesturesEnabled = false`（Rail 形态 / 非对话页）时完全不挂手势，抽屉仍可由
 *    调用方 open（保持「宽屏也照常 compose」的旧契约）。
 */
@Composable
fun LiquidDrawerShell(
    state: LiquidDrawerState,
    gesturesEnabled: Boolean,
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val edgeSwipePx = with(density) { EDGE_SWIPE_WIDTH.toPx() }
    // W128 P2-2：宽度 = 抽屉宽（DRAWER_WIDTH），不是壳层全屏根宽（曾把屏宽接成抽屉宽）。
    val drawerWidthPx = with(density) { DRAWER_WIDTH.toPx() }
    val scope = rememberCoroutineScope()

    // W131 P2：抽屉面板恒深色，浅色主题下状态栏黑图标压深底对比仅 ≈3.33:1（外审像素实测）
    // ⇒ 过半开切浅色图标、关闭恢复随主题。与 MainActivity.SyncSystemBarIcons 同一语义
    // （APPEARANCE_LIGHT_STATUS_BARS）；minSdk 31 直接用框架 API，不引 androidx.core。
    // darkTheme 进 key：深色主题下开合都保持浅色图标不抖动。
    val darkTheme = isSystemInDarkTheme()
    val view = LocalView.current
    LaunchedEffect(state.isOpen, darkTheme) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val controller = window.insetsController ?: return@LaunchedEffect
        controller.setSystemBarsAppearance(
            if (!darkTheme && !state.isOpen) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { state.onWidthChanged(drawerWidthPx) }
            .pointerInput(gesturesEnabled, state.widthPx) {
                if (!gesturesEnabled || state.widthPx <= 0f) return@pointerInput
                var dragActive = false
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        dragActive = state.isOpen || start.x < edgeSwipePx
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        if (dragActive) {
                            change.consume()
                            state.dragBy(dragAmount)
                        }
                    },
                    // 本版 API 的 onDragEnd 不带速度 ⇒ 纯位置 settle（过半即开）。
                    onDragEnd = {
                        if (dragActive) scope.launch { state.settle(0f) }
                    },
                    onDragCancel = {
                        if (dragActive) scope.launch { state.settle(0f) }
                    },
                )
            },
    ) {
        // W130 / H 线：把 blurProgress 下发给内容树（顶栏 drawerReveal 消费用）。
        // 闭包逐帧现读（draw 阶段），settle 反向动画 ⇒ 消隐自动倒放（放开即恢复）。
        CompositionLocalProvider(
            LocalDrawerRevealProgress provides remember(state) { { state.blurProgress } },
        ) {
            content()
        }
        // scrim：随进度渐入（旧壳 M3 是恒定 32% —— 渐入是 v3「平滑滑入」的一部分）。
        if (state.blurProgress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = state.scrimAlpha))
                    .pointerInput(state.widthPx) {
                        detectTapGestures { scope.launch { state.close() } }
                    },
            )
        }
        // 抽屉面板：offset 跟手/动画；未初始化（NaN）时放在屏幕外，避免首帧闪现。
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .offset { IntOffset(state.offsetX().roundToInt(), 0) },
        ) {
            drawerContent()
        }
    }
}

private fun LiquidDrawerState.offsetX(): Float = if (offset.isNaN()) -widthPx else offset
