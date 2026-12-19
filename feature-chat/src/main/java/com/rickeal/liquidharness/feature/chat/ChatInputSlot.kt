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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.design.GlassBottomBarVerticalMargin
import com.rickeal.liquidharness.core.design.LocalBottomBarOverlay
import com.rickeal.liquidharness.core.design.LocalDockProgress
import com.rickeal.liquidharness.core.design.TabDockButtonBottomMargin
import com.rickeal.liquidharness.core.design.dockBottomReservePx

/**
 * 对话页底部槽位（W100 从 `ChatScreen` 外提，守 G11）。
 *
 * W129 贴坞按钮对齐：收起态底垫 = [TabDockButtonBottomMargin] − [GlassBottomBarVerticalMargin]
 * （4dp，玻璃底边与按钮底同高）；展开态随 [LocalDockProgress] 逐帧抬到 [LocalBottomBarOverlay]
 * （84dp 让出面板带），布局阶段现读进度不重组；无坞保持 0dp，IME 可见时底垫归 0。
 * `WindowInsets.ime` 必须先取实例再在 `derivedStateOf` 里读 `getBottom`（旧仓 Wave 51 F1）。
 * W140 C：全宽守底带已移除（四处裸压文本改局部护读小底，见 ChatScreen / ChatContextMeter / ChatInputBar）；
 * IME 底垫归零逻辑不变；列水平居中（配合输入栏横屏限宽）。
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
    // W140 C：全宽守底带已移除（裸压文本改局部护读小底）。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(bottomInset)
            .navigationBarsPadding()
            .imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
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
