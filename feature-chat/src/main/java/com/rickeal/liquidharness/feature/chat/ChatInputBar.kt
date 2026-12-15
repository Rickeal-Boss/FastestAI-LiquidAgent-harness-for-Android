package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.rickeal.liquidharness.core.agent.skill.SkillMention
import com.rickeal.liquidharness.core.design.GlassBottomBar
import com.rickeal.liquidharness.core.design.GlassDefaults
import com.rickeal.liquidharness.core.design.GlassIconButton
import com.rickeal.liquidharness.core.design.GlassImageThumb
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.LiquidGlassSurface
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalGlassTokens
import com.rickeal.liquidharness.core.design.dockLeadingInset
import com.rickeal.liquidharness.core.design.liquidGlass
import com.rickeal.liquidharness.core.model.Attachment
import com.rickeal.liquidharness.core.model.AttachmentKind
import com.rickeal.liquidharness.core.chat.ChatUiState

/**
 * 底部输入栏：THICK 浮玻璃底栏 + ULTRA_THIN 输入框 + 附件入口 + skill 引用下拉；
 * ④（W127）：左缘随页签坞联动让位（[dockLeadingInset]），Rail / 预览原样全宽。
 * @param canSend 没端点时不可发送（不能只看 `draft.isNotBlank()`）。
 */
@Composable
internal fun ChatInputBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    isStreaming: Boolean,
    canSend: Boolean,
    modifier: Modifier = Modifier,
    attachments: List<Attachment> = emptyList(),
    onPickImage: (() -> Unit)? = null,
    /** 文本 / Markdown 附件入口（SAF `text/plain` + `text/markdown`）；null = 宿主不提供。 */
    onPickText: (() -> Unit)? = null,
    onRemoveAttachment: ((String) -> Unit)? = null,
    /** W8（NEW-D）：端点未声明图片输入时为 true ⇒ 保留禁用态入口（不静默隐藏，W7 真机现状回归）。 */
    imageInputLocked: Boolean = false,
    /** W16 后用户追加：可被 `@`/`/` 引用的 skill 名；输入以触发符开头时弹引用面板。 */
    skillNames: List<String> = emptyList(),
    onPickSkill: ((String) -> Unit)? = null,
    /** W126 批B：模型端点抽屉入口（输入栏下角的模型名徽标）。null = 宿主不提供。 */
    onOpenEndpointPicker: (() -> Unit)? = null,
    /** 当前端点显示名（`ChatUiState.endpointLabel`）；null = 未配置端点。 */
    endpointLabel: String? = null,
) {
    val colors = LocalGlassColors.current
    val tokens = LocalGlassTokens.current
    // skill 下拉「已关闭」标志；draft 变化即重置（继续打字重弹、选中回填也走这条）。
    var skillMenuDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(draft) { skillMenuDismissed = false }
    // Add 按钮的弹出菜单（图片 / 文本文件两项）：点面板外或选中一项即关。
    var attachMenuExpanded by remember { mutableStateOf(false) }
    // 输入框实测高度（px）：面板贴输入框上方；初值 40dp（非 0，防首帧盖住输入框）。
    val inputMinHeightPx = with(LocalDensity.current) { 40.dp.toPx() }.toInt()
    var inputHeightPx by remember { mutableIntStateOf(inputMinHeightPx) }
    Column(modifier = modifier.fillMaxWidth()) {
        if (attachments.isNotEmpty()) {
            AttachmentStrip(
                attachments = attachments,
                onRemove = onRemoveAttachment,
            )
        }
        GlassBottomBar(modifier = Modifier.fillMaxWidth().dockLeadingInset()) {
            if (onPickImage != null || onPickText != null || imageInputLocked) {
                AttachMenu(
                    expanded = attachMenuExpanded,
                    locked = imageInputLocked,
                    onExpand = { attachMenuExpanded = true },
                    onDismiss = { attachMenuExpanded = false },
                    onPickImage = onPickImage,
                    onPickText = onPickText,
                )
            }
            Box(
                modifier = Modifier
                    .onSizeChanged { inputHeightPx = it.height }
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 6.dp)
                    .liquidGlass(
                        material = GlassMaterial.ULTRA_THIN,
                        cornerRadius = tokens.radiusMd,
                        // 输入框聚焦后逐帧重绘，色散（7 次采样）在这里最贵 —— 显式关掉，
                        // 不依赖默认值（默认值将来翻回去时这里不会跟着打开）。
                        dispersion = false,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_input_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onGlassSubtle,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onGlass),
                    cursorBrush = SolidColor(colors.accent),
                    decorationBox = { innerTextField -> innerTextField() },
                )
                if (onPickSkill != null) {
                    SkillMentionPanel(
                        draft, skillNames, skillMenuDismissed,
                        { skillMenuDismissed = true }, onPickSkill, inputHeightPx,
                    )
                }
            }
            SendButton(
                isStreaming = isStreaming,
                enabled = canSend,
                onSend = onSend,
                onStop = onStop,
            )
        }
        // W126 批B（①）：输入栏下角的模型名徽标（截图#5 形态：模型名 + 下拉箭头）。
        // 低频入口压到输入框下方一条 24dp 细带，不与发送前最需要看到的内容争视觉带。
        if (onOpenEndpointPicker != null) {
            EndpointBadge(
                label = endpointLabel,
                onClick = onOpenEndpointPicker,
            )
        }
    }
}

/** 输入栏下角的模型名徽标（W126 批B / ①）：模型名 + 下拉箭头，点击开端点抽屉。无 ripple（玻璃上贴塑料的既有口径）。 */
@Composable
private fun EndpointBadge(
    label: String?,
    onClick: () -> Unit,
) {
    val colors = LocalGlassColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // W128：随坞让位一起平移（与输入栏左缘对齐；原来停在 20dp 处错位 39dp）。
            .dockLeadingInset()
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label ?: stringResource(R.string.chat_endpoint_none),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onGlassMuted,
        )
        Icon(
            imageVector = Icons.Filled.ArrowDropDown,
            contentDescription = stringResource(R.string.chat_endpoint_picker),
            tint = colors.onGlassMuted,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** 附件「+」按钮与弹出菜单（图片/文本两项）。独立成函数守 G11；行为与拆出前逐字一致。 */
@Composable
private fun AttachMenu(
    expanded: Boolean,
    locked: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onPickImage: (() -> Unit)?,
    onPickText: (() -> Unit)?,
) {
    val colors = LocalGlassColors.current
    Box {
        GlassIconButton(
            icon = Icons.Filled.Add,
            contentDescription = stringResource(
                if (locked) R.string.chat_attach_locked else R.string.chat_action_attach,
            ),
            onClick = onExpand,
            size = 40.dp,
            iconSize = 20.dp,
            contentColor = if (locked) colors.onGlassSubtle else colors.onGlass,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
            val items = listOfNotNull(
                onPickImage?.let { R.string.chat_action_attach_image to it },
                onPickText?.let { R.string.chat_action_attach_text to it },
            )
            for ((label, pick) in items) {
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    onClick = {
                        onDismiss()
                        pick()
                    },
                )
            }
        }
    }
}

/**
 * skill 引用面板（W125）：非模态玻璃 `Popup`（focusable=false，点外收起、不抢焦点）；
 * 触发 [SkillMention.isTrigger] / query trimStart().drop(1) / take(8) / max 220dp 逐字保留。
 */
@Composable
private fun SkillMentionPanel(
    draft: String, skillNames: List<String>, dismissed: Boolean,
    onDismiss: () -> Unit, onPickSkill: (String) -> Unit, anchorHeightPx: Int,
) {
    if (!SkillMention.isTrigger(draft)) return
    val query = draft.trimStart().drop(1)
    val matched = skillNames.filter { it.contains(query, ignoreCase = true) }
    if (matched.isEmpty() || dismissed) return
    // 面板贴在输入框**上方**（BottomStart + -高度 = 面板底边对齐输入框顶边），不盖住输入框。
    Popup(
        alignment = Alignment.BottomStart,
        offset = IntOffset(0, -anchorHeightPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = false),
    ) {
        // REGULAR：介于底栏（THICK）与输入框（ULTRA_THIN）之间，面板浮在底栏之上不与底栏
        // 同档糊成一片；非胶囊 ⇒ capsule = false，圆角取 radiusLg。
        // W128：宽 264dp（280 时右缘贴屏裁角）+ 实底（退化玻璃 0.22 透字）。
        LiquidGlassSurface(
            modifier = Modifier
                .padding(bottom = 8.dp)
                .width(256.dp)
                .background(
                    LocalGlassColors.current.glassTint.copy(alpha = 0.96f),
                    RoundedCornerShape(GlassDefaults.RadiusLg),
                ),
            material = GlassMaterial.REGULAR,
            cornerRadius = GlassDefaults.RadiusLg,
            capsule = false,
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            // heightIn(max = 220.dp) 逐字保留；verticalScroll 补回 M3 菜单自带的滚动（8 项会超上限）。
            Column(modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                for (name in matched.take(8)) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalGlassColors.current.onGlass,
                        modifier = Modifier.fillMaxWidth().clickable { onPickSkill(name) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

/** 待发送附件缩略条：仅图片有缩略图；56dp 方 + 右上删除键（比输入栏矮，不顶键盘）。 */
@Composable
private fun AttachmentStrip(
    attachments: List<Attachment>,
    onRemove: ((String) -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (attachment in attachments) {
            Box(modifier = Modifier.size(56.dp)) {
                if (attachment.kind == AttachmentKind.IMAGE && attachment.localPath.isNotBlank()) {
                    GlassImageThumb(
                        uri = attachment.localPath,
                        modifier = Modifier.size(56.dp),
                        contentDescription = attachment.name,
                    )
                } else {
                    Text(
                        text = attachment.name.take(8),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalGlassColors.current.onGlassSubtle,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                if (onRemove != null) {
                    GlassIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.chat_action_remove_attachment),
                        onClick = { onRemove(attachment.id) },
                        modifier = Modifier.align(Alignment.TopEnd),
                        size = 20.dp,
                        iconSize = 12.dp,
                        contentPadding = PaddingValues(2.dp),
                    )
                }
            }
        }
    }
}

/** 发送 / 停止二合一：containerColor 非空自动关玻璃；流式中恒可点（停止随时可用）。 */
@Composable
private fun SendButton(
    isStreaming: Boolean,
    enabled: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = LocalGlassColors.current
    val active = if (isStreaming) true else enabled
    GlassIconButton(
        icon = if (isStreaming) Icons.Filled.Stop else Icons.Filled.ArrowUpward,
        contentDescription = stringResource(
            if (isStreaming) R.string.chat_action_stop else R.string.chat_action_send,
        ),
        onClick = { if (isStreaming) onStop() else onSend() },
        enabled = active,
        containerColor = if (active) colors.accent else colors.accentMuted,
        contentColor = colors.onAccent,
    )
}
