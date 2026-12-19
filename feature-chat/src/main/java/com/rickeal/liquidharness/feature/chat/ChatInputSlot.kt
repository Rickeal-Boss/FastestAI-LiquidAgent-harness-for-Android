package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.design.GlassBottomBarVerticalMargin
import com.rickeal.liquidharness.core.design.LocalBottomBarOverlay
import com.rickeal.liquidharness.core.design.LocalDockProgress
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalWallpaperImage
import com.rickeal.liquidharness.core.design.TabDockButtonBottomMargin
import com.rickeal.liquidharness.core.design.dockBottomReservePx
import com.rickeal.liquidharness.core.design.photoInputGuard
import com.rickeal.liquidharness.core.design.wallpaperInputGuardAlpha

/**
 * 对话页底部槽位（W100 从 `ChatScreen` 外提，守 G11）。
 *
 * W129 贴坞按钮对齐：收起态底垫 = [TabDockButtonBottomMargin] − [GlassBottomBarVerticalMargin]
 * （4dp，玻璃底边与按钮底同高）；展开态随 [LocalDockProgress] 逐帧抬到 [LocalBottomBarOverlay]
 * （84dp 让出面板带），布局阶段现读进度不重组；无坞保持 0dp，IME 可见时底垫归 0。
 * `WindowInsets.ime` 必须先取实例再在 `derivedStateOf` 里读 `getBottom`（旧仓 Wave 51 F1）。
 */
@Composable
internal fun ChatInputSlot(
    state: ChatUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onPickImage: (() -> Unit)?,
    onPickText: (() -> Unit)?,
    onRemoveAttachment: ((String) -> Unit)?,
    renderMarkdown: Boolean,
    imageInputLocked: Boolean,
    skillNames: List<String>,
) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    val dockProgress = LocalDockProgress.current
    val collapsedBottom = TabDockButtonBottomMargin - GlassBottomBarVerticalMargin
    val expandedBottom = LocalBottomBarOverlay.current
    val bottomInset: Modifier = if (dockProgress == null) {
        Modifier
    } else {
        Modifier.layout { measurable, constraints ->
            val collapsedPx = with(density) { collapsedBottom.toPx() }
            val expandedPx = with(density) { expandedBottom.toPx() }
            val pad = if (imeVisible) {
                0
            } else {
                dockBottomReservePx(collapsedPx, expandedPx, dockProgress())
            }
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height + pad) {
                placeable.place(0, 0)
            }
        }
    }
    // W138（三席复审 C2）：照片态守底带 —— StatusLine / 用量 / 上下文 meter 三处文本
    // 无实底容器（裸压 scrim：浅色 edge+纯黑 subtle 3.13 / 深色 subtle 2.47，全 <4.5）；
    // 挂 wallpaperSolid 守底后 ≥4.5（浅 5.91 / 深 4.87）。默认壁纸态 alpha=0 不挂。
    // W139 P3-3：守底带改 photoInputGuard —— 顶缘 10dp 线性渐隐（W138 硬边 Δ46 台阶），
    // 带内 alpha 仍为 wallpaperInputGuardAlpha（判据按带内实色区建模）。
    val glassColors = LocalGlassColors.current
    val guardColor = glassColors.wallpaperSolid.copy(
        alpha = if (LocalWallpaperImage.current != null) wallpaperInputGuardAlpha(glassColors.isDark) else 0f,
    )
    val guardFadePx = with(density) { 10.dp.toPx() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .photoInputGuard(guardColor, guardFadePx)
            .then(bottomInset)
            .navigationBarsPadding()
            .imePadding(),
    ) {
        ChatBottomArea(
            state = state,
            onInputChange = onInputChange,
            onSend = onSend,
            onStop = onStop,
            onPickImage = onPickImage,
            onPickText = onPickText,
            onRemoveAttachment = onRemoveAttachment,
            renderMarkdown = renderMarkdown,
            imageInputLocked = imageInputLocked,
            skillNames = skillNames,
        )
    }
}
