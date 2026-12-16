package com.rickeal.liquidharness.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rickeal.liquidharness.R
import com.rickeal.liquidharness.core.data.AppContainer
import com.rickeal.liquidharness.core.design.GlassPresetOverride
import com.rickeal.liquidharness.core.design.GlassWallpaper
import com.rickeal.liquidharness.core.design.LocalBottomBarOverlay
import com.rickeal.liquidharness.core.design.LocalDockLeadingInset
import com.rickeal.liquidharness.core.design.LocalDockProgress
import com.rickeal.liquidharness.core.design.LiquidTabDockState
import com.rickeal.liquidharness.core.design.TabDockButtonSize
import com.rickeal.liquidharness.core.design.rememberLiquidTabDockState
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalGlassConfig
import com.rickeal.liquidharness.core.design.LocalOverlayBlurState
import com.rickeal.liquidharness.core.design.LocalTopBarOverlay
import com.rickeal.liquidharness.core.design.TabBarPlacement
import com.rickeal.liquidharness.core.design.WindowSizeClass
import com.rickeal.liquidharness.core.design.overlayBackdropBlur
import com.rickeal.liquidharness.core.design.rememberOverlayBlurProgress
import com.rickeal.liquidharness.core.design.rememberWindowSizeClass
import com.rickeal.liquidharness.core.design.tabBarPlacement
import com.rickeal.liquidharness.core.design.liquid.Backdrop
import com.rickeal.liquidharness.core.design.liquid.LocalBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.LayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.rememberLayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.effects.ProgressiveVeil
import com.rickeal.liquidharness.core.design.liquid.effects.ProgressiveVeilDefaults
import com.rickeal.liquidharness.core.design.liquid.effects.VeilEdge
import com.rickeal.liquidharness.core.overlay.ConversationDrawer
import com.rickeal.liquidharness.core.overlay.GlassNavBar
import com.rickeal.liquidharness.core.overlay.GlassNavRail
import com.rickeal.liquidharness.core.overlay.LiquidDrawerShell
import com.rickeal.liquidharness.core.overlay.LiquidDrawerState
import com.rickeal.liquidharness.core.overlay.rememberLiquidDrawerState
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// 抽屉宽度（DRAWER_WIDTH）单一定义在 :core-overlay 的 ConversationDrawer.kt ——
// 抽屉本体与本文件的模糊进度换算共用同一常量（W70 迁出后同源不再靠纪律）。

/**
 * 主界面外壳：自适应一级导航 + NavHost + 抽屉 + 覆盖层背景模糊。
 *
 * 自适应策略（W89）：
 *  - [TabBarPlacement.Bottom]（竖屏手机）底部悬浮玻璃条，内容从条底下穿过；
 *  - [TabBarPlacement.Rail]（平板 / 折叠屏展开 / 桌面）左侧常驻竖栏；
 *  - [TabBarPlacement.Top]（横屏手机）**顶部横向条**，正文横向吃满。
 *
 * 三档判定收在纯函数 `WindowSizeClass.tabBarPlacement()` 里（JVM 可测），调用点
 * **不再**用 `useTwoPane` 兜底 —— 那正是横屏手机被当成平板的根因。
 *
 * 旧仓这里是 1342 行的"什么都塞进 MainShell"；本文件只负责布局骨架与返回键策略，
 * 导航注册在 [AppNavHost]、页签形态在 [GlassNavBar] / [GlassNavRail]、
 * 纯判据在 [AppNavigation]。
 */
@Composable
internal fun AppScaffold(container: AppContainer) {
    val windowSize = rememberWindowSizeClass()
    val tabPlacement = windowSize.tabBarPlacement()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val selected = routeTop(backStackEntry?.destination?.route) ?: TopDestination.CHAT
    // 用 LocalActivity 而不是 `LocalContext.current as? Activity`：后者一旦解析失败，
    // `finish()` 就变成静默什么都不做 —— 用户按返回没反应，且没有任何报错。
    val activity: Activity? = LocalActivity.current

    val drawerState = rememberLiquidDrawerState()
    val drawerScope = rememberCoroutineScope()

    val glassCfg = LocalGlassConfig.current
    // ④（W127 批2d）：页签坞三态机 + 目标态。目标态由外壳持有，LaunchedEffect 键控驱动
    // （三态机并发纪律：一次只有一个 setExpanded 在途）；返回键收坞见末尾 BackHandler。
    val dockState = rememberLiquidTabDockState()
    var dockTarget by remember { mutableStateOf(false) }
    LaunchedEffect(dockTarget) {
        dockState.setExpanded(dockTarget, glassCfg.reduceMotion)
    }
    // W130/E：页切换且坞仍收起 ⇒ Bottom 自动 blob 展开（慢速胶囊滑行被看见）。
    // 点选发生在坞展开态、走「选完即收」契约，不由此路径处理（ⓓ4 选项 c）。
    DockAutoExpandOnSwitch(selected, tabPlacement, dockTarget) { dockTarget = true }
    // 覆盖层背景深度模糊：关掉「背景模糊」总闸时整体不挂 —— 它与玻璃背景模糊是
    // 同一类开销（全屏离屏录制 + 高斯模糊）。
    val overlayBlurEnabled = glassCfg.enableBackdropBlur
    val overlayBlurState = LocalOverlayBlurState.current
    // 抽屉的模糊强度**直接由它的锚点位移换算**（W126 批C 起由 LiquidDrawerState 内置：
    // Closed 锚 = −抽屉宽度、Open 锚 = 0 ⇒ progress = 1 + offset/width，NaN 兜 0），
    // 因此拖拽中 / 开合动画中逐帧同步、完全跟手。旧壳 M3 的换算已随自绘壳内聚。
    val drawerBlurProgress: () -> Float = { drawerState.blurProgress }
    val shellBlurProgress = rememberOverlayBlurProgress(
        active = { overlayBlurState.shellActive },
        enabled = overlayBlurEnabled,
    )

    // 页签玻璃的**动态背景源**（旧仓 2026-09-26 根因修复，原样搬入）：
    // 壁纸由各 feature 屏自己的 GlassScaffold 绘制并各发一份 LocalBackdrop，而页签条是
    // NavHost 的**兄弟悬浮层** —— 它子树里的 LocalBackdrop 一直是默认 EmptyBackdrop，
    // 页签玻璃采样"空"就什么都看不出来。把 NavHost 整体录进一张 LayerBackdrop
    // （各屏壁纸 + 页面内容都在其中），页签玻璃的背景源换成它，滚动内容从页签底下
    // 穿过时磨砂与折射实时跟随。
    // 录制挂在 enableBackdropBlur（性能总闸）与「有悬浮页签条」两个条件下 ——
    // 关掉背景模糊时连录制一起停；竖栏形态没有悬浮条，录了也没人消费。
    val recordContent = glassCfg.enableBackdropBlur && tabPlacement != TabBarPlacement.Rail
    val contentBackdrop = rememberLayerBackdrop()
    val navBarBackdrop = if (recordContent) contentBackdrop else LocalBackdrop.current

    // W126 批C：M3 ModalNavigationDrawer → 自绘 LiquidDrawerShell —— 0.2-0.24s 平滑 ease
    // （v3 蓝本：背后内容静止、无弹性过冲）+ 跟手拖拽 + scrim 随进度渐入。开合状态由
    // LiquidDrawerState 持有，返回键 / 模糊进度的语义与旧壳逐字节同源。
    LiquidDrawerShell(
        state = drawerState,
        // 抽屉边缘手势只在「对话」页、且非 Rail 形态时触发：宽屏本来就没有抽屉入口
        // （竖栏就是入口），若仍允许边缘手势会在竖栏旁"擦"出一块抽屉，属无谓回归。
        // 横屏手机（Top 形态）必须保留抽屉 —— 它与平板同宽但不是平板。
        gesturesEnabled = tabPlacement != TabBarPlacement.Rail &&
            selected == TopDestination.CHAT,
        drawerContent = {
            // 宽屏也照常 compose（只是永远关着、且禁用侧滑）：壳内要 measure 它，
            // 给空内容会在取首个子项时炸。
            ConversationDrawer(
                onNewConversation = { drawerScope.launch { drawerState.close() } },
                onOpenCurrentConversation = { drawerScope.launch { drawerState.close() } },
            )
        },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 兜底壁纸：feature 屏自己的 GlassScaffold 会再铺一层（同色，覆盖即可）。
            // 外壳层必须先有底，否则 NavHost 转场的那一帧会透出纯黑。
            GlassWallpaper(modifier = Modifier.fillMaxSize())
            ShellContent(
                navController = navController,
                container = container,
                windowSize = windowSize,
                tabPlacement = tabPlacement,
                selected = selected,
                reduceMotion = glassCfg.reduceMotion,
                recordBackdrop = if (recordContent) contentBackdrop else null,
                navBarBackdrop = navBarBackdrop,
                // 抽屉入口由外壳持有（drawerState/drawerScope 在这里），ShellContent 只转发。
                onOpenDrawer = { drawerScope.launch { drawerState.open() } },
                dockState = dockState,
                dockTarget = dockTarget,
                onDockTargetChange = { dockTarget = it },
                modifier = Modifier
                    .fillMaxSize()
                    .overlayBackdropBlur(
                        // 抽屉跟手、对话框走弹簧：两者同时只可能是「抽屉开着时又弹了个对话框」。
                        // 进度只在 draw 阶段读 ⇒ 逐帧变化只失效绘制，不会重组外壳。
                        progress = { max(drawerBlurProgress(), shellBlurProgress()) },
                        radius = glassCfg.overlayBlurRadius.dp,
                        enabled = overlayBlurEnabled,
                    ),
            )
        }
    }

    DrawerBackHandler(
        drawerState = drawerState,
        drawerScope = drawerScope,
        onTwoStageBack = { twoStageBack(navController, activity) },
    )
    // ④：坞在任意非收起态时，返回键先收坞（覆盖层语义）再轮到两段式返回。
    // 注册在 DrawerBackHandler 之后（LIFO 后注册先派发）；active 是组合期读，但走
    // derivedStateOf（见 LiquidTabDockState 类 KDoc D1）⇒ 动画窗口内恒为 true、
    // 仅首末两拍失效，不逐帧重组外壳（与抽屉锚点逐帧失效的情形不同）。
    BackHandler(enabled = dockState.active) {
        dockTarget = false
    }
}

/**
 * W130/E：页切换联动坞自动展开。
 *
 * 抽成独立 composable 只为守「单方法 ≤120 行」—— [AppScaffold] 已经很挤。效应本身
 * 无独立状态：selected 由外壳派生，展开只写回 dockTarget（reduceMotion 由
 * `setExpanded` 内 snapTo 兜底）。
 */
@Composable
private fun DockAutoExpandOnSwitch(
    selected: TopDestination,
    tabPlacement: TabBarPlacement,
    dockTarget: Boolean,
    onExpand: () -> Unit,
) {
    // 真前值追踪：首拍 previous == next（冷启守卫），之后每次切换 previous 都是上一次的
    // selected —— 写回固定初值会在「切回初值页」时误判 previous == next 而漏触发。
    var previousSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        if (shouldAutoExpand(previousSelected, selected, tabPlacement, dockTarget)) {
            onExpand()
        }
        previousSelected = selected
    }
}

/**
 * 页切换是否触发坞自动 blob 展开（W130/E，纯函数，JVM 可测）。
 *
 * 只有 Bottom 形态、坞仍收起、且页签**真的切换**（首组合 previous == next 不算）
 * 才展开。点选切页发生在坞展开态（dockTarget=true）走「选完即收」契约、不由此
 * 路径处理；本判据覆盖的是系统返回 / twoStageBack 等非点选触发的换页
 * （ⓓ4 选项 c：选完即收不变，坞收起时机不经本线改动）。
 */
internal fun shouldAutoExpand(
    previous: TopDestination,
    next: TopDestination,
    placement: TabBarPlacement,
    dockTarget: Boolean,
): Boolean = placement == TabBarPlacement.Bottom && !dockTarget && previous != next

/**
 * 外壳正文：竖栏（Rail 形态）+ NavHost + 悬浮页签条。
 *
 * 拆出来只为守住「单方法 ≤120 行」—— 它没有任何独立状态，参数全部由 [AppScaffold] 传入。
 * 页签条与 NavHost 是**同一层 Box 的兄弟**（不是独立布局槽）：内容与壁纸从玻璃页签
 * 底下穿过，refraction 实时跟随（2026-09-26「Tab 悬浮叠层」需求）。
 */
@Composable
private fun ShellContent(
    navController: NavHostController,
    container: AppContainer,
    windowSize: WindowSizeClass,
    tabPlacement: TabBarPlacement,
    selected: TopDestination,
    reduceMotion: Boolean,
    recordBackdrop: LayerBackdrop?,
    navBarBackdrop: Backdrop,
    onOpenDrawer: () -> Unit,
    dockState: LiquidTabDockState,
    dockTarget: Boolean,
    onDockTargetChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // TopDestination → TabSpec 映射（W70：页签 UI 住 :core-overlay，文案/图标在壳层解析，
    // core 模块不碰 app 的 R）。
    val tabs = topDestinationTabs()
    val selectedIndex = TopDestination.entries.indexOf(selected)
    Row(modifier = modifier) {
        if (tabPlacement == TabBarPlacement.Rail) {
            GlassNavRail(
                tabs = tabs,
                selectedIndex = selectedIndex,
                onSelect = { index ->
                    val destination = TopDestination.entries[index]
                    if (destination != selected) navController.navigateTop(destination.route)
                },
                windowSize = windowSize,
                brandLabel = stringResource(R.string.nav_rail_brand),
                modifier = Modifier.fillMaxHeight(),
            )
        }
        // 悬浮页签占位：底部 84dp = 条高 64 + 上下内边距 10×2（锚定 TabDockHost 面板）；
        // 顶部 72dp = 64 + 4×2（Top 形态锚定 GlassNavBar 的 verticalPadding 4.dp）。
        CompositionLocalProvider(
            LocalBottomBarOverlay provides if (tabPlacement == TabBarPlacement.Bottom) 84.dp else 0.dp,
            LocalTopBarOverlay provides if (tabPlacement == TabBarPlacement.Top) 72.dp else 0.dp,
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // W127 批2c：输入栏左缘让位（Bottom 提供，收起让出 48dp、展开归零；Rail/Top 为 null）。
                val dockLeading: (() -> Float)? = if (tabPlacement == TabBarPlacement.Bottom) {
                    val collapsedPx = with(LocalDensity.current) { TabDockButtonSize.toPx() }
                    remember(dockState, collapsedPx) { { collapsedPx * (1f - dockState.progress) } }
                } else {
                    null
                }
                // W129：底垫随坞展开进度抬升（布局阶段现读；无坞为 null）与左缘让位同步提供。
                val dockProgress: (() -> Float)? = dockLeading?.let { { dockState.progress } }
                CompositionLocalProvider(
                    LocalDockLeadingInset provides dockLeading,
                    LocalDockProgress provides dockProgress,
                ) {
                    AppNavHost(
                        navController = navController,
                        container = container,
                        reduceMotion = reduceMotion,
                        recordBackdrop = recordBackdrop,
                        onOpenDrawer = onOpenDrawer,
                    )
                }
                if (recordBackdrop != null && tabPlacement == TabBarPlacement.Bottom && selected != TopDestination.CHAT) {
                    // W126 批D：veil 参数族随玻璃预设档乘算（与 ChatScreen 顶落点同一套因子）。
                    val veilPreset = GlassPresetOverride.preset
                    ProgressiveVeil(
                        backdrop = recordBackdrop,
                        edge = VeilEdge.Bottom,
                        tint = LocalGlassColors.current.glassTint,
                        blurMax = ProgressiveVeilDefaults.BlurMax * veilPreset.blurK,
                        tintAlpha = (ProgressiveVeilDefaults.TintAlpha * veilPreset.alphaK).coerceAtLeast(0.16f),
                        veilHeight = LocalBottomBarOverlay.current + ProgressiveVeilDefaults.VeilHeight,
                        modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                    )
                }
                val onSelectTab: (Int) -> Unit = { index ->
                    val destination = TopDestination.entries[index]
                    if (destination != selected) navController.navigateTop(destination.route)
                }
                if (tabPlacement == TabBarPlacement.Bottom) {
                    TabDockHost(
                        state = dockState,
                        tabs = tabs,
                        selectedIndex = selectedIndex,
                        onSelect = onSelectTab,
                        expanded = dockTarget,
                        onExpandedChange = onDockTargetChange,
                        panelBackdrop = navBarBackdrop,
                    )
                } else if (tabPlacement == TabBarPlacement.Top) {
                    CompositionLocalProvider(LocalBackdrop provides navBarBackdrop) {
                        GlassNavBar(
                            tabs = tabs,
                            selectedIndex = selectedIndex,
                            onSelect = onSelectTab,
                            // 横屏：状态栏仍在屏幕上沿，必须 statusBarsPadding，
                            // 否则条会被时钟 / 信号图标压住。
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .statusBarsPadding(),
                            verticalPadding = 4.dp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 抽屉的返回键（原样搬自旧仓 C-3）。
 *
 * ⚠️ **刻意单独抽成一个小 composable**：`drawerState.isOpen` 派生自锚点偏移状态，
 * 拖拽 / 开合动画期间**每帧都会变**。直接在 [AppScaffold] 里读它，失效范围就是整个
 * 外壳 —— 连带 NavHost 与整屏每帧重组。抽出来之后每帧失效的只有本函数，
 * 而它不产出任何布局节点（只注册两个回调）。
 *
 * 两个 `BackHandler` 的 `enabled` 条件相反，任一时刻只有一个生效，因此与注册顺序无关。
 * 之所以要自己接「关抽屉」，是因为 Material3 的 `ModalNavigationDrawer` **不会**处理
 * 返回键 —— 只把两段式那个改成 `enabled = !isOpen` 会让抽屉打开时的返回键落空。
 *
 * 注册位置必须在 `NavHost` **之后**（LIFO，后注册先派发）—— 所以本函数在
 * `ModalNavigationDrawer` 之后调用。
 */
@Composable
private fun DrawerBackHandler(
    drawerState: LiquidDrawerState,
    drawerScope: CoroutineScope,
    onTwoStageBack: () -> Unit,
) {
    BackHandler(enabled = drawerState.isOpen) {
        drawerScope.launch { drawerState.close() }
    }
    BackHandler(enabled = !drawerState.isOpen, onBack = onTwoStageBack)
}
