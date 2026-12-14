package com.rickeal.liquidharness.feature.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.agent.context.decideSwitch
import com.rickeal.liquidharness.core.agent.context.evaluateSwitch
import com.rickeal.liquidharness.core.data.AppContainer
import com.rickeal.liquidharness.core.data.SettingsRepository
import com.rickeal.liquidharness.core.data.contextWindowCap
import com.rickeal.liquidharness.core.design.GlassButton
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.LiquidDialog
import com.rickeal.liquidharness.core.design.LocalGlassColors

import com.rickeal.liquidharness.core.model.RemoteEndpoint
import com.rickeal.liquidharness.core.model.carriesEffort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 模型端点抽屉（W126 批B / ①，两段式）。
 *
 * **一段（端点列表）**：点击 = 切换活跃端点，**走 W7 切换守卫**（[evaluateSwitch] +
 * `container.sessionFootprint`，与设置页同一判定式）：BLOCKED 硬拦上屏原因，其余经
 * `decideSwitch` 显式二次确认，不硬绿；确认框是本组件局部 `remember`（不进任何
 * ViewModel state，与 `EndpointEditScreen` 同款纪律）。
 *
 * **二段（模型配置）**：思考强度**只读回显**（`carriesEffort()` 为 false 时置灰说明，
 * 现役全池 NONE ⇒ 常态置灰；档位编辑留设置页，如实登记为边界）+ 上下文档位（与设置页
 * `ContextWindowRows` 同一套 presets —— G6 禁 feature 互依，本文件内镜像，改须同步），
 * 点击写 `SettingsRepository.maxContextTokens`。
 *
 * @param onOpenSettings 跳设置页（端点编辑 / 思考档位的完整入口）。
 */
@Composable
fun ModelEndpointSheet(
    container: AppContainer,
    visible: Boolean,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (!visible) return
    var section by remember { mutableStateOf(SECTION_ENDPOINTS) }
    var endpoints by remember { mutableStateOf<List<RemoteEndpoint>>(emptyList()) }
    var activeId by remember { mutableStateOf<String?>(null) }
    var cap by remember { mutableStateOf(SettingsRepository.DEFAULT_MAX_CONTEXT_TOKENS) }
    var blockedReason by remember { mutableStateOf<String?>(null) }
    var pendingConfirm by remember { mutableStateOf<RemoteEndpoint?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        endpoints = container.endpoints.list()
        activeId = container.settings.activeEndpointId.first()
        cap = contextWindowCap(container)
    }

    fun pick(endpoint: RemoteEndpoint) {
        scope.launch {
            val committed = container.sessionFootprint.current()
            val verdict = evaluateSwitch(committed, endpoint, cap, 0f)
            when (decideSwitch(verdict).action) {
                // BLOCKED 硬拦：原因上屏（诊断串，与设置页同一口径）。
                com.rickeal.liquidharness.core.agent.context.SwitchAction.BLOCK ->
                    blockedReason = verdict.reason
                // 其余（含 VACUOUS）显式二次确认，确认后才切换。
                com.rickeal.liquidharness.core.agent.context.SwitchAction.CONFIRM ->
                    pendingConfirm = endpoint
            }
        }
    }

    LiquidDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.endpoint_sheet_title),
        subtitle = stringResource(
            if (section == SECTION_ENDPOINTS) R.string.endpoint_sheet_subtitle_endpoints
            else R.string.endpoint_sheet_subtitle_config,
        ),
        // 二段三按钮在窄屏会把「完成」挤成省略号（真机实摔）：统一小 padding 压总宽。
        actions = { dismiss ->
            val compact = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            if (section == SECTION_CONFIG) {
                GlassButton(
                    text = stringResource(R.string.endpoint_sheet_back),
                    onClick = { section = SECTION_ENDPOINTS },
                    material = GlassMaterial.THIN,
                    contentPadding = compact,
                )
            }
            GlassButton(
                text = stringResource(R.string.endpoint_sheet_settings),
                onClick = { dismiss(); onOpenSettings() },
                material = GlassMaterial.THIN,
                contentPadding = compact,
            )
            GlassButton(
                text = stringResource(R.string.endpoint_sheet_done),
                onClick = dismiss,
                contentPadding = compact,
            )
        },
    ) {
        if (section == SECTION_ENDPOINTS) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (endpoint in endpoints) {
                    EndpointRow(
                        endpoint = endpoint,
                        active = endpoint.id == activeId,
                        onClick = {
                            if (endpoint.id != activeId) pick(endpoint)
                        },
                    )
                }
                ConfigEntryRow(onOpen = { section = SECTION_CONFIG })
            }
            blockedReason?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalGlassColors.current.danger,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        } else {
            val active = endpoints.firstOrNull { it.id == activeId }
            ConfigSection(
                container = container,
                endpoint = active,
                cap = cap,
                onPickCap = { value ->
                    scope.launch {
                        container.settings.setMaxContextTokens(value)
                        cap = value
                    }
                },
            )
        }
    }

    // VACUOUS / 放行的二次确认：不进任何 ViewModel state（EndpointEditScreen 同款纪律）。
    pendingConfirm?.let { endpoint ->
        SwitchConfirmDialog(
            endpoint = endpoint,
            onDismiss = { pendingConfirm = null },
            onConfirm = {
                scope.launch {
                    container.settings.setActiveEndpointId(endpoint.id)
                    activeId = endpoint.id
                    blockedReason = null
                    pendingConfirm = null
                }
            },
        )
    }
}

/**
 * 切换端点的二次确认框（W126 批B）：W7 守卫的 CONFIRM 动作落点。独立成函数守 G11
 * （ModelEndpointSheet 主函数曾到 129 行）。
 */
@Composable
private fun SwitchConfirmDialog(
    endpoint: RemoteEndpoint,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    LiquidDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.endpoint_sheet_confirm_title),
        subtitle = stringResource(
            R.string.endpoint_sheet_confirm_subtitle,
            endpoint.name,
        ),
        actions = { dismiss ->
            GlassButton(
                text = stringResource(R.string.endpoint_sheet_confirm_cancel),
                onClick = dismiss,
                material = GlassMaterial.THIN,
            )
            GlassButton(
                text = stringResource(R.string.endpoint_sheet_confirm_switch),
                onClick = onConfirm,
            )
        },
    ) {}
}

/** 一段的单行端点：名称 + 选中勾；无选中态样式复用现役「已选」标出口径。 */
@Composable
private fun EndpointRow(
    endpoint: RemoteEndpoint,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalGlassColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = endpoint.name,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onGlass,
            )
            if (active) {
                Text(
                    text = stringResource(R.string.endpoint_sheet_active),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                )
            }
        }
        if (active) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = colors.accent,
            )
        }
    }
}

/** 一段底部的「模型配置」二级入口行。 */
@Composable
private fun ConfigEntryRow(onOpen: () -> Unit) {
    val colors = LocalGlassColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.endpoint_sheet_config_entry),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onGlassMuted,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = colors.onGlassMuted,
        )
    }
}

/** 二段：思考强度（只读 / 置灰）+ 上下文档位（可切换，写 DataStore）。 */
@Composable
private fun ConfigSection(
    container: AppContainer,
    endpoint: RemoteEndpoint?,
    cap: Int,
    onPickCap: (Int) -> Unit,
) {
    val colors = LocalGlassColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.endpoint_sheet_thinking_title),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onGlassMuted,
        )
        val supportsThinking = endpoint?.reasoningStyle?.carriesEffort() == true
        Text(
            text = if (supportsThinking) {
                stringResource(
                    R.string.endpoint_sheet_thinking_on,
                    endpoint?.thinkingMode?.name ?: "",
                )
            } else {
                stringResource(R.string.endpoint_sheet_thinking_off)
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (supportsThinking) colors.onGlass else colors.onGlassSubtle,
        )
        Text(
            text = stringResource(R.string.endpoint_sheet_cap_title),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onGlassMuted,
            modifier = Modifier.padding(top = 6.dp),
        )
        for (value in CAP_PRESETS) {
            val label = capLabel(value)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPickCap(value) }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onGlass,
                    modifier = Modifier.weight(1f),
                )
                if (value == cap) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = colors.accent,
                    )
                }
            }
        }
    }
}

/** `32000 -> 32K`、`1000000 -> 1M`。与设置页 windowLabel 同款（G6 镜像，改须同步）。 */
private fun capLabel(tokens: Int): String = when {
    tokens >= 1_000_000 -> (tokens / 1_000_000).toString() + "M"
    else -> (tokens / 1_000).toString() + "K"
}

/** 段位常量。 */
private const val SECTION_ENDPOINTS = 0
private const val SECTION_CONFIG = 1

/** 上下文档位 presets：与设置页 ContextWindowRows 同一套（G6 镜像，改任一侧必须同步另一侧）。 */
private val CAP_PRESETS = listOf(32_000, 128_000, 192_000, 256_000, 512_000, 1_000_000)
