package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.GlassIconButton
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.GlassThinkingIndicator
import com.rickeal.liquidharness.core.design.GlassTopBar
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalGlassTokens
import com.rickeal.liquidharness.core.design.liquidGlass

/**
 * 对话页顶栏：标题 + 端点副标题，右侧「轮次指示器 → 溢出菜单 → 沙箱 → 新对话」。
 *
 * 按钮拆开 v2（用户裁决）后：顶栏不再有整条容器玻璃，图标按钮各自是独立圆玻璃
 * （[GlassIconButton] 默认 ULTRA_THIN），与标题条留 8dp；轮次指示器不是按钮，
 * 补一块独立薄玻璃胶囊保持同一语言。刻意不做居中标题（右侧 actions 恒有沙箱键、
 * 生成中还有宽度可变的轮次指示器，居中会把标题挤向左侧）。
 *
 * 所有入口的共用纪律：回调为 null = 宿主不提供该能力 ⇒ 不摆一个点了没反应的图标 / 菜单项。
 *
 * @param onCompressContext 非空才渲染溢出菜单（手动压缩的唯一入口）。
 * @param compressEnabled 在途 run 时置 false：压缩会改写「本次 run 已发出的历史」，而 run
 *   手里是另一份副本 ⇒ 允许它只会造出「界面已压缩、这次请求没压」的不一致。
 * @param onBranch W110 批4：从当前对话分支（新 conversationId + 同 sandboxId）。
 */
@Composable
internal fun ChatTopBar(
    title: String,
    subtitle: String,
    isStreaming: Boolean,
    round: Int,
    maxRounds: Int,
    onNewConversation: (() -> Unit)?,
    onOpenDrawer: (() -> Unit)? = null,
    onOpenSandbox: (() -> Unit)? = null,
    onCompressContext: (() -> Unit)? = null,
    compressEnabled: Boolean = true,
    /** W100/批D：对话参数二级页入口（模式轴 + 提示词模板）。null = 宿主不提供该能力。 */
    onOpenParams: (() -> Unit)? = null,
    onBranch: (() -> Unit)? = null,
    /** W123：回到父对话（分支单向门收口）。null = 无可回退父对话 ⇒ 不渲染菜单项。 */
    onReturnToParent: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalGlassColors.current
    GlassTopBar(
        title = title,
        subtitle = subtitle,
        modifier = modifier.statusBarsPadding(),
        // 抽屉入口放在标题左侧：这是旧仓的位置，也是用户唯一能「看见」的入口
        // （只剩边缘滑手势 = 功能被藏起来）。
        navigationIcon = onOpenDrawer?.let { open ->
            {
                GlassIconButton(
                    icon = Icons.Filled.Menu,
                    contentDescription = stringResource(R.string.chat_open_drawer),
                    onClick = open,
                    contentColor = colors.onGlassMuted,
                )
            }
        },
        actions = {
            if (isStreaming && maxRounds > 0) {
                // 顶栏拆开后 actions 区没有容器玻璃：思考指示器不是按钮，补一块
                // 独立薄玻璃胶囊与按钮同语言（裸浮在内容上会与玻璃段不协调）。
                Box(
                    modifier = Modifier
                        .liquidGlass(
                            material = GlassMaterial.ULTRA_THIN,
                            capsule = true,
                            cornerRadius = LocalGlassTokens.current.radiusFull,
                            dispersion = false,
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    GlassThinkingIndicator(
                        label = stringResource(R.string.chat_round_indicator, round, maxRounds),
                    )
                }
            }
            if (onCompressContext != null || onOpenParams != null || onBranch != null ||
                onReturnToParent != null
            ) {
                ChatOverflowMenu(
                    onCompressContext = onCompressContext,
                    compressEnabled = compressEnabled,
                    onOpenParams = onOpenParams,
                    onBranch = onBranch,
                    onReturnToParent = onReturnToParent,
                )
            }
            if (onOpenSandbox != null) {
                GlassIconButton(
                    icon = Icons.Filled.FolderOpen,
                    contentDescription = stringResource(R.string.chat_sandbox),
                    onClick = onOpenSandbox,
                    contentColor = colors.onGlassMuted,
                )
            }
            if (onNewConversation != null) {
                GlassIconButton(
                    icon = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.chat_action_new_conversation),
                    onClick = onNewConversation,
                    contentColor = colors.onGlassMuted,
                )
            }
        },
    )
}

/**
 * 顶栏溢出菜单。用 Material3 `DropdownMenu` 而非自绘玻璃面板：`LiquidDialog` 是模态（带
 * scrim，会把「选一项」变「确认一次」），自绘浮层要处理定位/锚点/动画（core-design 的活）。
 * 若将来玻璃化，替换点只有本函数一处。
 */
@Composable
private fun ChatOverflowMenu(
    onCompressContext: (() -> Unit)?,
    compressEnabled: Boolean,
    onOpenParams: (() -> Unit)?,
    onBranch: (() -> Unit)? = null,
    onReturnToParent: (() -> Unit)? = null,
) {
    val colors = LocalGlassColors.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        GlassIconButton(
            icon = Icons.Filled.MoreVert,
            contentDescription = stringResource(R.string.chat_more_actions),
            onClick = { expanded = true },
            contentColor = colors.onGlassMuted,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (onCompressContext != null) {
                DropdownMenuItem(
                    enabled = compressEnabled,
                    text = {
                        Text(
                            text = stringResource(R.string.chat_action_compress),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    onClick = {
                        // 先收菜单再回调：确认对话框是模态窗口，菜单若还开着会叠在它下面。
                        expanded = false
                        onCompressContext()
                    },
                )
            }
            if (onOpenParams != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.chat_params_open),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    onClick = {
                        expanded = false
                        onOpenParams()
                    },
                )
            }
            if (onBranch != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.chat_action_branch),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    onClick = {
                        expanded = false
                        onBranch()
                    },
                )
            }
            if (onReturnToParent != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.chat_action_return_parent),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    onClick = {
                        expanded = false
                        onReturnToParent()
                    },
                )
            }
        }
    }
}
