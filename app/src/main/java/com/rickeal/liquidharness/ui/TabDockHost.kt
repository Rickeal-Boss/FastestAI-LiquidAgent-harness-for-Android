package com.rickeal.liquidharness.ui

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.R
import com.rickeal.liquidharness.core.design.GlassIconButton
import com.rickeal.liquidharness.core.design.LiquidBottomTabs
import com.rickeal.liquidharness.core.design.LiquidTabDockState
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.TabDockPhase
import com.rickeal.liquidharness.core.design.TabSpec
import com.rickeal.liquidharness.core.design.liquid.Backdrop
import com.rickeal.liquidharness.core.design.liquid.LocalBackdrop

/**
 * ④ 页签坞壳层浮层（W127 批2d / B 线）。
 *
 * 替换竖屏（Bottom 形态）的常驻 `GlassNavBar`：**日常 = 一枚悬浮单按钮**
 * （[GlassIconButton]，住页签悬浮区左下）；按 = 自按钮方向以 ⑩ blob 形变展开
 * 完整页签条（[LiquidBottomTabs] 现役四层结构，背景源走 `panelBackdrop` 与旧条同源）。
 *
 * ## 交互契约（W126 用户字面裁决，三态机 [LiquidTabDockState] 承载）
 *
 *  - 切页 = 两次点击：第一次展开面板、第二次选页签；**选完即收**。
 *  - 面板展开后**不自动收起**（无计时器）。
 *  - 点内容区 / 滑动对话框（任意拖拽）⇒ 自动收（[DockCaptureLayer]，仅非收起态在场）。
 *
 * ## 形变（⑩ 接线）
 *
 * blob = [com.rickeal.liquidharness.core.design.popup.LiquidPopupProgress] 双轴不对称
 * 弹簧（纵向先行 40ms = 蛋形；收回两轴同步 tween180 无过冲）——与 `LiquidPopup`
 * 同规格、**同窗口 overlay**（不经 Popup 窗口，故无 backdrop / 焦点缺口）。
 * 面板自按钮侧（`TransformOrigin(0f, 1f)` 左下）生长，按钮同步淡出 ⇒ 视觉上
 * 按钮被面板吸收（「位移弹簧」以 pivot 吸收实现，真机波再定按钮→原 Tab 位的
 * 位移形变）。
 *
 * @param expanded 目标态（由外壳 [AppScaffold] 持有并经 `LaunchedEffect` 驱动
 *   [LiquidTabDockState]；本组件只发 [onExpandedChange]，不直写三态机）。
 * @param panelBackdrop 页签条的背景采样源（与旧 `GlassNavBar` 同一个 `navBarBackdrop`）。
 */
@Composable
internal fun TabDockHost(
    state: LiquidTabDockState,
    tabs: List<TabSpec>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    panelBackdrop: Backdrop,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        // 点外 / 滑动捕获（仅非收起态；菜单式语义：一指下去先收面板，第二指才滚内容）。
        if (state.active) {
            DockCaptureLayer(onCollapse = { if (expanded) onExpandedChange(false) })
        }
        // 展开面板：LiquidBottomTabs 自带四层玻璃，blob 只包 graphicsLayer（不再叠玻璃）。
        if (state.active) {
            CompositionLocalProvider(LocalBackdrop provides panelBackdrop) {
                LiquidBottomTabs(
                    tabs = tabs,
                    selectedIndex = selectedIndex,
                    onSelected = { index ->
                        onSelect(index)
                        onExpandedChange(false) // 选完即收（两次点击切页契约）
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 1f) // 左下 = 按钮位
                            scaleY = state.axisY
                            scaleX = state.axisX
                            alpha = state.progress
                        },
                )
            }
        }
        // 收起态单按钮：面板完全展开（Expanded）时退场，淡出由 1 - progress 驱动。
        if (state.phase != TabDockPhase.Expanded) {
            val icon = tabs.getOrNull(selectedIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)))
            if (icon != null) {
                GlassIconButton(
                    icon = icon.icon,
                    contentDescription = stringResource(R.string.tab_dock_switch),
                    onClick = { onExpandedChange(!expanded) },
                    contentColor = LocalGlassColors.current.onGlassMuted,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 14.dp, bottom = 10.dp)
                        .graphicsLayer { alpha = (1f - state.progress) },
                )
            }
        }
    }
}

/**
 * 点外捕获层（与 `LiquidPopup` 全屏透明层同一手法）：tap 或任意拖拽 ⇒ 收起。
 *
 * 拖拽触发 = 「滑动对话框看上下文则自动收」的落点：覆盖层在场时第一指先收面板，
 * 内容滚动从第二指开始。z 序在面板之下（先声明先绘制），面板自身区域不归它管。
 */
@Composable
private fun DockCaptureLayer(onCollapse: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onCollapse() })
            }
            .pointerInput(Unit) {
                detectDragGestures { _, _ -> onCollapse() }
            },
    )
}
