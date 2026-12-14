package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.chat.ChatUiState
import com.rickeal.liquidharness.core.design.LocalBottomBarOverlay

/**
 * 对话页底部槽位（W100 从 `ChatScreen` 外提，守 G11：`ChatScreen()` 曾到 147 行）。
 *
 * ## 悬浮页签占位（2026-10-30 真机实测回归修复）
 *
 * `:app` 的 GlassNavBar 是 NavHost 的**兄弟悬浮层**（叠在内容之上），而 `GlassScaffold`
 * 的 `bottomBar` 槽位不做任何让位 —— 不垫 overlay，输入栏会整个压在玻璃页签底下
 * （真机现场：竖屏 uiautomator 里 EditText 节点数为 0，横屏同一屏正常）。
 *
 * 键盘弹出时页签已被 IME 完全盖住 ⇒ 不再垫 overlay，否则 `navigationBarsPadding` /
 * `imePadding` 顶上去之后又多出一份 84dp 空隙。
 * `WindowInsets.ime` 是 `@Composable @ReadOnlyComposable` 取值：必须先取出实例，
 * 再在 `derivedStateOf` 的普通 lambda 里读 `getBottom`（旧仓 Wave 51 F1）。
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
    /** W126 批B：模型端点抽屉入口。null = 宿主不提供，不渲染徽标。 */
    onOpenEndpointPicker: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 顺序不可换：先让出悬浮页签，再让出系统导航区 / 键盘。
            .padding(bottom = if (imeVisible) 0.dp else LocalBottomBarOverlay.current)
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
            onOpenEndpointPicker = onOpenEndpointPicker,
        )
    }
}
