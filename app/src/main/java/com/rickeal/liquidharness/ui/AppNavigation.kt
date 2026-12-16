package com.rickeal.liquidharness.ui

import android.app.Activity
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.rickeal.liquidharness.R
import com.rickeal.liquidharness.core.design.TabBarPlacement
import com.rickeal.liquidharness.core.design.TabSpec
import com.rickeal.liquidharness.feature.settings.SettingsRoute

/** 对话页路由（定义在 :app 以决定 startDestination；与 composable 注册同源，否则 popUpTo 静默失效）。 */
internal const val CHAT_ROUTE = "chat"

/** 一级目的地枚举（页签条 / 竖栏 / 选中态 / 滑动方向全部由此派生）；文案资源化。 */
internal enum class TopDestination(
    @StringRes val labelRes: Int,
    val route: String,
) {
    CHAT(R.string.tab_chat, CHAT_ROUTE),
    SETTINGS(R.string.tab_settings, SettingsRoute.ROUTE),
}

/** 对话页签图标（自绘，零新增依赖；material-icons-extended 在 :app 未声明）。 */
private val ChatTabIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ChatBubble",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(20f, 2f)
            horizontalLineTo(4f)
            curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f)
            verticalLineTo(22f)
            lineTo(6f, 18f)
            horizontalLineTo(20f)
            curveTo(21.1f, 18f, 22f, 17.1f, 22f, 16f)
            verticalLineTo(4f)
            curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f)
            close()
        }
    }.build()
}

/** 一级目的地 → 图标。枚举加项时这里的 `when` 不穷尽会**编译失败**（天然守卫）。 */
internal fun iconOf(destination: TopDestination): ImageVector = when (destination) {
    TopDestination.CHAT -> ChatTabIcon
    TopDestination.SETTINGS -> Icons.Filled.Settings
}

/** TopDestination → [TabSpec]（文案/图标在壳层解析；core-overlay 不认识 app R）。 */
@Composable
internal fun topDestinationTabs(): List<TabSpec> = TopDestination.entries.map { destination ->
    TabSpec(label = stringResource(destination.labelRes), icon = iconOf(destination))
}

/** route → 一级目的地的最长前缀匹配（子路由自然继承所属页签）。 */
internal fun routeTop(route: String?): TopDestination? {
    if (route == null) return null
    return TopDestination.entries
        .filter {
            route == it.route ||
                route.startsWith("${it.route}?") ||
                route.startsWith("${it.route}/")
        }
        .maxByOrNull { it.route.length }
}

/** 一级目的地在一级导航里的序号；未知 route 归 0（对话）。 */
internal fun topIndex(route: String?): Int =
    routeTop(route)?.let { TopDestination.entries.indexOf(it) } ?: 0

/**
 * 页签切换的滑动方向：+1 = 新页从右入（序号增大），-1 = 从左入。
 * 子路由按其所属一级目的地计（见 [routeTop]），因此「进入设置子页」也天然从右侧滑入。
 */
internal fun slideDirection(initialRoute: String?, targetRoute: String?): Int =
    if (topIndex(targetRoute) >= topIndex(initialRoute)) 1 else -1

/** 当前 route 是否指向对话页（保留 `?` 前缀判据）。 */
internal fun isChatRoute(route: String): Boolean =
    route == CHAT_ROUTE || route.startsWith("$CHAT_ROUTE?")

/**
 * 顶层页签跳转：必须 `popUpTo` 到起始目的地（否则回退栈无限增长且每次切页重建 ViewModel）。
 */
internal fun NavHostController.navigateTop(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) {
            saveState = true
            inclusive = false
        }
        launchSingleTop = true
        restoreState = true
    }
}

/** 返回键兜底收敛的 pop 次数上限（固定上限，不押在 Navigation 内部实现上）。 */
internal const val MAX_BACK_STACK_DRAIN = 12

/**
 * 系统返回键：两段式（先回对话页，再一次退出应用）。W127 从 AppScaffold 外提至本文件
 * （与 isChatRoute / navigateTop 同源；行为逐字节保留，log tag 随迁 AppNavigation）。
 */
internal fun twoStageBack(navController: NavHostController, activity: Activity?) {
    val route = navController.currentBackStackEntry?.destination?.route
    if (route != null && isChatRoute(route) && navController.previousBackStackEntry == null) {
        // 第二步：已经在对话页，且栈里只剩它 → 退出应用。
        // 显式判空而不是 `activity?.finish()`：解析不到 Activity 时什么都不做
        // 会让用户「按返回没反应」且无迹可寻，这条日志就是唯一的线索。
        if (activity != null) {
            activity.finish()
        } else {
            Log.w(TAG, "back exit failed: LocalActivity is null, cannot call finish()")
        }
        return
    }
    // 第一步：无论当前在哪个页签、哪个子页，一律先回到对话页。
    navController.navigateTop(CHAT_ROUTE)
    // 兜底收敛：navigateTop 依赖 graph.startDestinationId 命中对话页，一旦将来被改坏，
    // popUpTo 会静默失败、栈继续增长。这里强制 pop 到只剩栈底，让「再按一次就退出」
    // 不依赖 popUpTo 是否生效。
    for (i in 0 until MAX_BACK_STACK_DRAIN) {
        if (navController.previousBackStackEntry == null) break
        if (!navController.popBackStack()) break
    }
    if (navController.previousBackStackEntry != null) {
        Log.w(
            TAG,
            "back-stack drain failed after $MAX_BACK_STACK_DRAIN pops; " +
                "check that startDestination and the composable route are the same string",
        )
    }
}

/** 本文件诊断日志的 tag（twoStageBack 两处兜底警告）。 */
private const val TAG = "AppNavigation"

/**
 * 顶层页签切换的 1:1 整页平移参数（W130）：入/退场各整页宽（1.0），slide 400ms FastOutSlowIn。
 *
 * **W130 反转（留证，见 `_w130-page-slide-probe` 探路件 §三·2）**：旧 260ms 视差
 * （入场 32% / 退场 14%）+ 交叉淡入与指示胶囊 TabSwitch（≈120ms）同量级快放完，
 * 「自动切换与翻页一样快」⇒ Liquid 玻璃来不及被看见。既已改平移滑动，胶囊同步改
 * 慢速规格（[com.rickeal.liquidharness.core.design.LiquidMotion.TabGlide] ≈320ms），
 * 两轴同窗慢放；淡入淡出全去 —— 1:1 平移两页始终无缝拼接，交叉淡入只会糊掉接缝。
 * reduceMotion 仍走 tween(0)（tween 可 seek，支持预测性返回；勿换 spring）。
 */
internal const val PUSH_ENTER_PARALLAX = 1.0f
internal const val PUSH_EXIT_PARALLAX = 1.0f
internal const val PUSH_SLIDE_MS = 400

/**
 * 页切换是否触发坞自动 blob 展开（W130/E R3，纯函数，JVM 可测 —— DockAutoExpandTest）。
 *
 * 只有 Bottom 形态、坞仍收起、且页签**真的切换**（首组合 previous == next 不算）
 * 才展开。点选切页发生在坞展开态（dockTarget=true）走「选完即收」契约、不由此
 * 路径处理；本判据覆盖的是系统返回 / twoStageBack 等非点选触发的换页
 * （ⓓ4 选项 c：选完即收不变，坞收起时机不经本线改动）。
 *
 * 与 [twoStageBack] 同源同居：两者都是「非点选换页」的语义（返回键 / 系统手势）。
 */
internal fun shouldAutoExpand(
    previous: TopDestination,
    next: TopDestination,
    placement: TabBarPlacement,
    dockTarget: Boolean,
): Boolean = placement == TabBarPlacement.Bottom && !dockTarget && previous != next

/**
 * W130/E R3：页切换联动坞自动展开（效应壳）。
 *
 * 无独立状态：selected 由外壳派生，展开只写回 dockTarget（reduceMotion 由
 * `setExpanded` 内 snapTo 兜底）。真前值追踪：首拍 previous == next（冷启守卫），
 * 之后每次切换 previous 都是上一次的 selected —— 写回固定初值会在「切回初值页」
 * 时误判 previous == next 而漏触发。
 *
 * 落在本文件（而非 AppScaffold.kt）只为守 app 单文件 350 行门（G10）：AppScaffold
 * 基线已 338/350；纯判据效应与一级导航语义同源，见 [shouldAutoExpand]。
 */
@Composable
internal fun DockAutoExpandOnSwitch(
    selected: TopDestination,
    tabPlacement: TabBarPlacement,
    dockTarget: Boolean,
    onExpand: () -> Unit,
) {
    var previousSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        if (shouldAutoExpand(previousSelected, selected, tabPlacement, dockTarget)) {
            onExpand()
        }
        previousSelected = selected
    }
}
