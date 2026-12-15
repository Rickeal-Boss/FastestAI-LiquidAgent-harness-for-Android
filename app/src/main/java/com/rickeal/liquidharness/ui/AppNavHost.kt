package com.rickeal.liquidharness.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.rickeal.liquidharness.R
import com.rickeal.liquidharness.core.data.AppContainer
import com.rickeal.liquidharness.core.design.liquid.backdrops.LayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.layerBackdrop
import com.rickeal.liquidharness.core.model.ChatMessage
import com.rickeal.liquidharness.core.model.RemoteEndpoint
import com.rickeal.liquidharness.feature.chat.ChatScreen
import com.rickeal.liquidharness.feature.chat.ChatViewModel
import com.rickeal.liquidharness.feature.chat.DiagnosticsRoute
import com.rickeal.liquidharness.feature.chat.ModelEndpointSheet
import com.rickeal.liquidharness.feature.chat.DiagnosticsScreen
import com.rickeal.liquidharness.feature.settings.SettingsRoute
import com.rickeal.liquidharness.feature.settings.settingsGraph
import com.rickeal.liquidharness.feature.skills.SkillRoute
import com.rickeal.liquidharness.feature.skills.skillsGraph
import com.rickeal.liquidharness.feature.tools.SandboxFilesRoute
import com.rickeal.liquidharness.feature.tools.ToolsRoute
import com.rickeal.liquidharness.feature.tools.toolsGraph

/**
 * 导航宿主：两个一级目的地（对话 / 设置）+ 设置子路由图（[settingsGraph]）。
 * 旧仓空路由整块删除 —— 指向空屏的路由比没有路由更糟（用户看到白屏而非「入口不存在」）。
 * @param recordBackdrop 非 null 时录进该 LayerBackdrop 供悬浮页签做背景模糊；竖栏传 null
 *   （录制是逐帧开销，没人消费就不挂）。
 */
@Composable
internal fun AppNavHost(
    navController: NavHostController,
    container: AppContainer,
    reduceMotion: Boolean,
    recordBackdrop: LayerBackdrop?,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appVersion = rememberAppVersion(context)
    // 会话导入一次性信箱（W6）：UI 载荷不放容器（否则 8 MiB 挂到进程结束）；提升到 NavHost 之上。
    val pendingImport = remember { mutableStateOf<List<ChatMessage>?>(null) }
    // W61/R5 恢复卡：读落盘 journal 找未结算 run（内存 buffer 重启即空）；正文不落盘，
    // 「继续」只清标记，不冒充还原（诚实四态）。
    val pendingRecovery = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { pendingRecovery.value = container.runRecovery.findUnsettled() }
    val importEnabled = remember(context) { isDebuggable(context) }

    NavHost(
        navController = navController,
        // 必须与 composable 注册的 route 同源，否则 navigateTop 的 popUpTo 静默失效
        // （见 CHAT_ROUTE 的 KDoc）。
        startDestination = CHAT_ROUTE,
        modifier = modifier
            .fillMaxSize()
            .then(
                if (recordBackdrop != null) Modifier.layerBackdrop(recordBackdrop) else Modifier,
            ),
        // 页签切换 = iOS push/pop 视差；四个方向都显式给值，不依赖 NavHost 版本默认值。
        // reduceMotion 时 tween(0) —— 近瞬时切页，保留层级变化、去掉位移。
        enterTransition = { pushEnter(reduceMotion) },
        exitTransition = { pushExit(reduceMotion) },
        popEnterTransition = { popEnter(reduceMotion) },
        popExitTransition = { popExit(reduceMotion) },
    ) {
        composable(CHAT_ROUTE) {
            ChatTiltedDestination(navController, container, reduceMotion, onOpenDrawer, pendingImport)
        }
        settingsGraph(
            navController = navController,
            container = container,
            appVersion = appVersion,
            // 工具页 / 沙箱页在 :feature-tools（W4 因 G10 行数闸门从设置模块拆出）。
            // feature ↛ feature 是 G6 硬边 ⇒ 由外壳把「跳到那一页」作为回调注入设置页。
            onOpenTools = { navController.navigate(ToolsRoute.ROUTE) },
            onOpenSandbox = { navController.navigate(SandboxFilesRoute.ROUTE) },
            // W99 诊断导出：预览页已迁 :feature-chat，设置模块仍只留一行入口 —— 与上面两个入口同一套回调注入。
            onOpenDiagnostics = { navController.navigate(DiagnosticsRoute.ROUTE) },
            onOpenSkills = { navController.navigate(SkillRoute.ROUTE) },
            // 会话导入（W6）：解析在设置页，落点是对话页的 ChatViewModel ⇒ 外壳转交；
            // 仅 debuggable 安装包注入（测试通道）。
            onImportSession = if (importEnabled) {
                { messages ->
                    pendingImport.value = messages
                    // 落到对话页本身就是「导入成功」的反馈（题面已经在屏幕上）。
                    navController.navigateTop(CHAT_ROUTE)
                }
            } else {
                null
            },
            // 自动压缩开关同理：只在 debuggable 安装包上出现（设置页按回调是否为 null 决定渲染）。
            debugTools = importEnabled,
        )
        toolsGraph(
            navController = navController,
            registryProvider = container::toolRegistryWhenReady,
            // W101/P1-1：按当前会话取沙箱根（provider 在目的地组合期求值）；旧实现传旧全局根。
            // W118：改经 awaitSettled 门闩（冷启文件页与工具页同型收口，外审 P1）。
            sandboxRoot = container::activeSandboxRootWhenReady,
            // W99：工作区完全读写开关（只免四件工作区工具的审批卡）。
            // 与 registryProvider 同一纪律：feature-tools 不依赖 core-data，外壳翻译成最小输入。
            workspaceFullAccess = container.settings.workspaceFullAccess,
            onSetWorkspaceFullAccess = { container.settings.setWorkspaceFullAccess(it) },
        )
        // 技能页（:feature-skills，W101 从设置拆出）。
        skillsGraph(
            navController = navController,
            container = container,
        )
        // W99 诊断导出页（已迁 :feature-chat）：产物目录与两个 app 内部符号仍留 :app，lambda 注入。
        composable(DiagnosticsRoute.ROUTE) {
            DiagnosticsTiltedDestination(navController, container, reduceMotion, appVersion, context)
        }
    }
    if (pendingRecovery.value != null) {
        AlertDialog(
            onDismissRequest = { pendingRecovery.value = null },
            title = { Text(stringResource(R.string.recovery_title)) },
            text = { Text(stringResource(R.string.recovery_body)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingRecovery.value?.let { container.runRecovery.continueRun(it) }
                    pendingRecovery.value = null
                }) {
                    Text(stringResource(R.string.recovery_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    container.runRecovery.discard()
                    pendingRecovery.value = null
                }) { Text(stringResource(R.string.recovery_discard)) }
            },
        )
    }
}

/**
 * 本安装包是否 debuggable。
 *
 * 用 `ApplicationInfo.FLAG_DEBUGGABLE` 而不是 `BuildConfig.DEBUG`：`:app` 的
 * `buildFeatures` 没开 `buildConfig`（AGP 8 默认关），而**库模块**的 `BuildConfig.DEBUG`
 * 反映的是库自己的变体、与安装包无关（`rememberAppVersion` 的 KDoc 已就同一件事踩过）。
 * manifest 里的 `debuggable` 标志是唯一与「装到设备上的这个包」同源的事实。
 */
@Suppress("DEPRECATION")
private fun isDebuggable(context: Context): Boolean = runCatching {
    (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
}.getOrDefault(false)

/**
 * 取应用版本名（设置页「关于」行展示用）。
 *
 * 不在 `:feature-settings` 里读 `BuildConfig.VERSION_NAME`：那是**库模块**自己的
 * BuildConfig（且 AGP 默认不生成），显示出来会是一个与安装包无关的值。
 */
@Suppress("DEPRECATION")
@Composable
private fun rememberAppVersion(context: Context): String =
    androidx.compose.runtime.remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            .getOrNull()
            .orEmpty()
    }

/* ---------------------------------------------------------------- 转场 */

private fun AnimatedContentTransitionScope<NavBackStackEntry>.pushEnter(
    reduceMotion: Boolean,
): EnterTransition {
    val dir = slideDirection(initialState.destination.route, targetState.destination.route)
    return slideInHorizontally(
        initialOffsetX = { fullWidth -> (fullWidth * PUSH_ENTER_PARALLAX).toInt() * dir },
        animationSpec = tween(
            if (reduceMotion) 0 else PUSH_SLIDE_MS,
            easing = FastOutSlowInEasing,
        ),
    ) + fadeIn(tween(if (reduceMotion) 0 else PUSH_FADE_IN_MS))
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.pushExit(
    reduceMotion: Boolean,
): ExitTransition {
    val dir = slideDirection(initialState.destination.route, targetState.destination.route)
    return slideOutHorizontally(
        targetOffsetX = { fullWidth -> (-fullWidth * PUSH_EXIT_PARALLAX).toInt() * dir },
        animationSpec = tween(
            if (reduceMotion) 0 else PUSH_SLIDE_MS,
            easing = FastOutSlowInEasing,
        ),
    ) + fadeOut(tween(if (reduceMotion) 0 else PUSH_FADE_OUT_MS))
}

/** pop 方向取反：返回时旧页从右侧让出、新页从左回来。 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnter(
    reduceMotion: Boolean,
): EnterTransition {
    val dir = -slideDirection(initialState.destination.route, targetState.destination.route)
    return slideInHorizontally(
        initialOffsetX = { fullWidth -> (fullWidth * PUSH_ENTER_PARALLAX).toInt() * dir },
        animationSpec = tween(
            if (reduceMotion) 0 else PUSH_SLIDE_MS,
            easing = FastOutSlowInEasing,
        ),
    ) + fadeIn(tween(if (reduceMotion) 0 else PUSH_FADE_IN_MS))
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit(
    reduceMotion: Boolean,
): ExitTransition {
    val dir = -slideDirection(initialState.destination.route, targetState.destination.route)
    return slideOutHorizontally(
        targetOffsetX = { fullWidth -> (-fullWidth * PUSH_EXIT_PARALLAX).toInt() * dir },
        animationSpec = tween(
            if (reduceMotion) 0 else PUSH_SLIDE_MS,
            easing = FastOutSlowInEasing,
        ),
    ) + fadeOut(tween(if (reduceMotion) 0 else PUSH_FADE_OUT_MS))
}

/* ------------------------------------------------- W129/D2 目的地（拆自 AppNavHost，守 G11） */

/**
 * 对话页目的地：3D 透视转场包装（与 slide/fade 正交，删 [TiltedPage] 即回退纯 slide）。
 *
 * 从 [AppNavHost] 抽出只为守 G11（单方法 ≤120 行）：wrapper 必须在 composable 作用域内联，
 * 但**目的地 body 本身**可外提——它同样运行在 `composable()` 的 receiver 作用域里。
 */
@Composable
private fun AnimatedContentScope.ChatTiltedDestination(
    navController: NavHostController,
    container: AppContainer,
    reduceMotion: Boolean,
    onOpenDrawer: () -> Unit,
    pendingImport: MutableState<List<ChatMessage>?>,
) {
    TiltedPage(reduceMotion) {
        ChatRoute(
            container = container,
            onOpenSettings = { navController.navigateTop(SettingsRoute.ROUTE) },
            // W91：顶栏的沙箱出口（普通路由压栈，回来时回到对话页原位）。
            onOpenSandbox = { navController.navigate(SandboxFilesRoute.ROUTE) },
            onOpenDrawer = onOpenDrawer,
            pendingImport = pendingImport,
        )
    }
}

/** 诊断导出页目的地：与 [ChatTiltedDestination] 同款 wrapper，产物/符号仍由 :app lambda 注入。 */
@Composable
private fun AnimatedContentScope.DiagnosticsTiltedDestination(
    navController: NavHostController,
    container: AppContainer,
    reduceMotion: Boolean,
    appVersion: String,
    context: android.content.Context,
) {
    TiltedPage(reduceMotion) {
        DiagnosticsScreen(
            container = container,
            appVersion = appVersion,
            isProbeLine = { com.rickeal.liquidharness.DiagnosticLogSink.isProbeLine(it) },
            onShare = { file -> com.rickeal.liquidharness.shareDiagnostics(context, file) },
            onBack = { navController.popBackStack() },
        )
    }
}
