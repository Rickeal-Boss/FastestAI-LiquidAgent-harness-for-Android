package com.rickeal.liquidharness.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.CyberJoystickSwitch
import com.rickeal.liquidharness.core.design.GlassCard
import com.rickeal.liquidharness.core.design.GlassMaterialPreset
import com.rickeal.liquidharness.core.design.GlassPresetOverride
import com.rickeal.liquidharness.core.design.GlassSegmented
import com.rickeal.liquidharness.core.design.GlassScaffold
import com.rickeal.liquidharness.core.design.GlassSettingRow
import com.rickeal.liquidharness.core.design.GlassTopBar
import com.rickeal.liquidharness.core.design.LocalBottomBarOverlay
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalGlassConfig
import com.rickeal.liquidharness.core.design.LocalGlassTokens
import com.rickeal.liquidharness.core.design.liquid.Backdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.layerBackdrop
import com.rickeal.liquidharness.core.design.liquid.backdrops.rememberLayerBackdrop
import com.rickeal.liquidharness.core.design.liquid.effects.ProgressiveVeil
import com.rickeal.liquidharness.core.design.liquid.effects.ProgressiveVeilDefaults
import com.rickeal.liquidharness.core.design.liquid.effects.VeilEdge
import com.rickeal.liquidharness.core.model.ChatMessage

/**
 * 设置首页（一级目的地，无返回钮；页签在 `:app` 外壳）。分组只列真实能力：端点 / 能力入口 /
 * 上下文档位 / 外观预设（W126 批D）/ 关于 / 诊断。无状态：数据来自 [SettingsUiState]，动作走回调。
 * 回调 null = 本构建没有该页：不渲染行（不摆假入口）。
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    appVersion: String,
    onManageEndpoints: () -> Unit,
    modifier: Modifier = Modifier,
    onManageSkills: (() -> Unit)? = null,
    onManageMcp: (() -> Unit)? = null,
    onManageMemory: (() -> Unit)? = null,
    onManageTools: (() -> Unit)? = null,
    onManageSandbox: (() -> Unit)? = null,
    onSetContextWindow: ((Int) -> Unit)? = null,
    onImportSession: ((List<ChatMessage>) -> Unit)? = null,
    onSetCompressContext: ((Boolean) -> Unit)? = null,
    /** W8：定稿气泡 Markdown 渲染（单一真值源 = DataStore，由 SettingsRoute collect 注入）。 */
    markdownRender: Boolean = false,
    onSetMarkdownRender: ((Boolean) -> Unit)? = null,
    /** W99：诊断导出页入口（页面在 `:app`，与 onOpenTools 同一套「外壳注入回调」纪律）。 */
    onOpenDiagnostics: (() -> Unit)? = null,
    /** W99：诊断采集开关（单一真值源 = DataStore）。默认 ON。 */
    diagnosticsCapture: Boolean = true,
    onSetDiagnosticsCapture: ((Boolean) -> Unit)? = null,
    /** W126 批D：玻璃质感三预设档（通透/均衡/浓郁）。null = 宿主不提供，不渲染外观组。 */
    glassPreset: String = "",
    onSetGlassPreset: ((String) -> Unit)? = null,
) {
    val tokens = LocalGlassTokens.current
    val activeName = state.endpoints.firstOrNull { it.id == state.activeId }?.name
    // W126 批D：存储字符串 → 档位序号（非法值回落 BALANCED，与 fromStorage 同源）。
    val glassPresetIndex = GlassMaterialPreset.fromStorage(glassPreset).ordinal
    val scrollState = rememberScrollState()
    val collapsePx = with(LocalDensity.current) { 72.dp.toPx() }
    val collapse = { (scrollState.value / collapsePx).coerceIn(0f, 1f) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val veilOn = LocalGlassConfig.current.enableBackdropBlur && viewport.width.toLong() * viewport.height <= 4_000_000L
    val contentBackdrop = rememberLayerBackdrop()
    val headerHeight = tokens.topBarHeight + 12.dp

    GlassScaffold(modifier = modifier) { _ ->
        Box(modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it }) {
            Box(
                modifier = Modifier.fillMaxSize()
                    .then(if (veilOn) Modifier.layerBackdrop(contentBackdrop) else Modifier),
            ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(scrollState)
                .padding(top = headerHeight + 12.dp, start = 14.dp, end = 14.dp, bottom = 12.dp)
                // 滚动内容**之内**垫悬浮页签 + 24dp 让收起态悬浮钮（3 键导航下钮顶≈106dp > 84dp）。
                .padding(bottom = LocalBottomBarOverlay.current + 24.dp),
            verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
        ) {
            GlassCard(contentPadding = PaddingValues(14.dp)) {
                Column {
                    GroupTitle(stringResource(R.string.settings_section_endpoints))
                    GlassSettingRow(
                        title = stringResource(R.string.settings_manage_endpoints),
                        subtitle = if (activeName != null) {
                            stringResource(R.string.settings_active_endpoint, activeName)
                        } else {
                            stringResource(R.string.settings_active_endpoint_none)
                        },
                        onClick = onManageEndpoints,
                    )
                }
            }
            GlassCard(contentPadding = PaddingValues(14.dp)) {
                Column {
                    GroupTitle(stringResource(R.string.settings_section_capabilities))
                    // 回调 null = 本构建没有该页：不渲染行（不摆假入口）。
                    CapabilityRows(
                        onManageSkills = onManageSkills,
                        onManageMcp = onManageMcp,
                        onManageMemory = onManageMemory,
                        onManageTools = onManageTools,
                        onManageSandbox = onManageSandbox,
                    )
                }
            }
            ContextCard(
                current = state.maxContextTokens,
                onPick = onSetContextWindow,
            )
            // W126 批D：玻璃质感三预设档（互斥单值；写 DataStore + 进程 override 双写）。
            if (onSetGlassPreset != null) {
                AppearanceCard(
                    presetIndex = glassPresetIndex,
                    onPick = { index -> onSetGlassPreset(GlassMaterialPreset.entries[index].name) },
                )
            }
            GlassCard(contentPadding = PaddingValues(14.dp)) {
                AboutCard(appVersion)
            }
            GlassCard(contentPadding = PaddingValues(14.dp)) {
                DiagnosticsCard(
                    compressContext = state.compressContext,
                    onImportSession = onImportSession,
                    onSetCompressContext = onSetCompressContext,
                    markdownRender = markdownRender,
                    onSetMarkdownRender = onSetMarkdownRender,
                    onOpenDiagnostics = onOpenDiagnostics,
                    diagnosticsCapture = diagnosticsCapture,
                    onSetDiagnosticsCapture = onSetDiagnosticsCapture,
                )
            }
        }
            }
            SettingsHeader(
                collapse = collapse,
                backdrop = contentBackdrop,
                veilOn = veilOn,
                headerHeight = headerHeight,
                preset = GlassPresetOverride.preset,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

/**
 * W128 设置页大标题：无玻璃只留文字 + 顶部微模糊（ProgressiveVeil 录滚动内容视口；面积超
 * GlassLayerBudget 或背景模糊关闸时整组不发射）。0f 居中 → 滚动 72dp 左对齐、副标题淡出。
 */
@Composable
private fun SettingsHeader(
    collapse: () -> Float,
    backdrop: Backdrop,
    veilOn: Boolean,
    headerHeight: Dp,
    preset: GlassMaterialPreset,
    modifier: Modifier = Modifier,
) {
    ProgressiveVeil(
        backdrop = backdrop,
        edge = VeilEdge.Top,
        tint = LocalGlassColors.current.glassTint,
        blurMax = ProgressiveVeilDefaults.BlurMax * preset.blurK,
        tintAlpha = ProgressiveVeilDefaults.TintAlpha * preset.alphaK,
        veilHeight = headerHeight,
        enabled = veilOn,
        modifier = modifier.statusBarsPadding(),
    )
    GlassTopBar(
        title = stringResource(R.string.settings_title),
        subtitle = stringResource(R.string.settings_subtitle),
        modifier = modifier.fillMaxWidth().statusBarsPadding(),
        titleAlignment = Alignment.CenterHorizontally,
        titleGlass = false,
        collapseProgress = collapse,
    )
}

/** 上下文窗口档位分组。独立成函数守 G11（SettingsScreen 主函数曾到 127 行）。 */
@Composable
private fun ContextCard(
    current: Int,
    onPick: ((Int) -> Unit)?,
) {
    GlassCard(contentPadding = PaddingValues(14.dp)) {
        Column {
            GroupTitle(stringResource(R.string.settings_section_context))
            Text(
                text = stringResource(R.string.settings_context_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            ContextWindowRows(current = current, onPick = onPick)
        }
    }
}

/** 外观分组（W126 批D）：玻璃质感三预设档。独立成函数守 G11（SettingsScreen 主函数曾到 145 行）。 */@Composable
private fun AppearanceCard(
    presetIndex: Int,
    onPick: (Int) -> Unit,
) {
    GlassCard(contentPadding = PaddingValues(14.dp)) {
        Column {
            GroupTitle(stringResource(R.string.settings_section_appearance))
            Text(
                text = stringResource(R.string.settings_glass_preset_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            GlassSegmented(
                items = listOf(
                    stringResource(R.string.settings_glass_preset_translucent),
                    stringResource(R.string.settings_glass_preset_balanced),
                    stringResource(R.string.settings_glass_preset_rich),
                ),
                selectedIndex = presetIndex,
                onSelected = onPick,
            )
        }
    }
}

/** 关于分组。W99 外提只为守 G11（SettingsScreen 加两行后顶到 124 行）；语义零变更。 */
@Composable
private fun AboutCard(appVersion: String) {
    Column {
        GroupTitle(stringResource(R.string.settings_section_about))
        GlassSettingRow(
            title = stringResource(R.string.settings_about_app),
            subtitle = stringResource(R.string.settings_about_hint),
            trailing = { ValueText(stringResource(R.string.settings_app_name)) },
        )
        GlassSettingRow(
            title = stringResource(R.string.settings_about_version),
            modifier = Modifier.padding(top = 8.dp),
            trailing = { ValueText(appVersion) },
        )
    }
}

/**
 * 诊断分组：导出入口 + 采集开关（W99）+ 自动压缩（调试）+ Markdown 渲染（用户功能）
 * + 会话导入（调试）。抽方法只为守 G11；两条调试项的可见性仍按「回调非 null」判定，
 * 用户功能恒显示、不挂 debugTools。采集开关默认开。
 */
@Composable
private fun DiagnosticsCard(
    compressContext: Boolean,
    onImportSession: ((List<ChatMessage>) -> Unit)?,
    onSetCompressContext: ((Boolean) -> Unit)?,
    markdownRender: Boolean,
    onSetMarkdownRender: ((Boolean) -> Unit)?,
    onOpenDiagnostics: (() -> Unit)?,
    diagnosticsCapture: Boolean,
    onSetDiagnosticsCapture: ((Boolean) -> Unit)?,
) {
    Column {
        GroupTitle(stringResource(R.string.settings_section_diagnostics))
        // W99：诊断导出入口（页面在 :app）。回调 null = 本构建没有这一页 ⇒ 行置灰不假装可点。
        GlassSettingRow(
            title = stringResource(R.string.settings_diagnostics_log),
            subtitle = stringResource(R.string.settings_diagnostics_log_hint),
            enabled = onOpenDiagnostics != null,
            onClick = onOpenDiagnostics,
        )
        // W99：采集开关（只管落盘，默认开）。副标题写明「关闭后已写入的内容不受影响」。
        GlassSettingRow(
            title = stringResource(R.string.settings_diagnostics_capture),
            subtitle = stringResource(R.string.settings_diagnostics_capture_hint),
            modifier = Modifier.padding(top = 8.dp),
            trailing = {
                CyberJoystickSwitch(
                    checked = diagnosticsCapture,
                    onCheckedChange = onSetDiagnosticsCapture ?: {},
                )
            },
        )
        // 自动压缩开关（W6 调试项）。开关的 checked 语义与标题**同向**：
        // 标题说「自动压缩」，checked = 压缩开着。反过来的写法（标题「关闭自动压缩」+ 开关）
        // 会出现「开关打开 = 功能关闭」——界面说谎，比没有这个开关更糟。
        if (onSetCompressContext != null) {
            GlassSettingRow(
                title = stringResource(R.string.settings_debug_auto_compress),
                subtitle = stringResource(R.string.settings_debug_auto_compress_hint),
                modifier = Modifier.padding(top = 8.dp),
                trailing = {
                    CyberJoystickSwitch(
                        checked = compressContext,
                        onCheckedChange = onSetCompressContext,
                    )
                },
            )
        }
        // W8：定稿气泡 Markdown 渲染。这是**用户功能**（非调试项）⇒ 不挂 debugTools，
        // 始终显示。关闭时气泡回落纯文本（现役行为），老用户零回归。
        GlassSettingRow(
            title = stringResource(R.string.settings_markdown_render),
            subtitle = stringResource(R.string.settings_markdown_render_hint),
            modifier = Modifier.padding(top = 8.dp),
            trailing = {
                CyberJoystickSwitch(
                    checked = markdownRender,
                    onCheckedChange = onSetMarkdownRender ?: {},
                )
            },
        )
        // 会话导入（W6 调试通道）。
        if (onImportSession != null) {
            SessionImportRow(
                onImported = onImportSession,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * 能力分组里的入口行（技能 / MCP / 记忆 / 工具 / 沙箱）。
 *
 * 抽出成独立 composable 只为守 G11（单方法 ≤120 行）。用 `listOfNotNull` 而不是五段
 * `if (x != null)`：五段重复的模板行只差资源 id，`null = 本构建没有这一页` 的语义
 * 用 `listOfNotNull` 表达更短、也不可能漏判。首行不加顶距，其余行 `top = 8.dp`。
 */
@Composable
private fun CapabilityRows(
    onManageSkills: (() -> Unit)?,
    onManageMcp: (() -> Unit)?,
    onManageMemory: (() -> Unit)?,
    onManageTools: (() -> Unit)?,
    onManageSandbox: (() -> Unit)?,
) {
    val entries = listOfNotNull(
        onManageSkills?.let {
            Triple(R.string.settings_manage_skills, R.string.settings_manage_skills_hint, it)
        },
        onManageMcp?.let {
            Triple(R.string.settings_manage_mcp, R.string.settings_manage_mcp_hint, it)
        },
        onManageMemory?.let {
            Triple(R.string.settings_manage_memory, R.string.settings_manage_memory_hint, it)
        },
        onManageTools?.let {
            Triple(R.string.settings_manage_tools, R.string.settings_manage_tools_hint, it)
        },
        onManageSandbox?.let {
            Triple(R.string.settings_manage_sandbox, R.string.settings_manage_sandbox_hint, it)
        },
    )
    entries.forEachIndexed { index, (titleRes, hintRes, onClick) ->
        GlassSettingRow(
            title = stringResource(titleRes),
            subtitle = stringResource(hintRes),
            modifier = if (index == 0) Modifier else Modifier.padding(top = 8.dp),
            onClick = onClick,
        )
    }
}

@Composable
private fun GroupTitle(text: String) {
    val colors = LocalGlassColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = colors.onGlass,
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
private fun ValueText(text: String) {
    val colors = LocalGlassColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = colors.onGlassSubtle,
    )
}

/**
 * 上下文窗口档位（W4）。
 *
 * ## 为什么是六个档位而不是一个输入框
 *
 * 这个数字直接决定单次请求的**费用上限**（1M 档在 $0.15/M 的端点上约 ¥1/次）。
 * 自由输入框会让用户在不知道代价的情况下填一个七位数；六个档位把「能力 / 代价」
 * 的取舍摊开在选择面上，且每个档位都能被截图核对。
 * （W7 用户追加：192K / 256K 两档 —— 免费节点常见声明窗口落在 128K–512K 之间，
 * 原四档跨度过粗。）
 *
 * 当前档位用「已选」标出而不是高亮整行：`GlassSettingRow` 没有选中态，
 * 为一个只在此处用到的样式再加一套行样式不划算。
 */
@Composable
private fun ContextWindowRows(current: Int, onPick: ((Int) -> Unit)?) {
    val presets = listOf(32_000, 128_000, 192_000, 256_000, 512_000, 1_000_000)
    presets.forEachIndexed { index, value ->
        GlassSettingRow(
            title = windowLabel(value),
            modifier = if (index == 0) Modifier else Modifier.padding(top = 8.dp),
            subtitle = if (value == current) {
                stringResource(R.string.settings_context_current, windowLabel(value))
            } else {
                null
            },
            enabled = onPick != null,
            onClick = onPick?.let { pick -> { pick(value) } },
            trailing = if (value == current) {
                { ValueText(stringResource(R.string.settings_context_selected)) }
            } else {
                null
            },
        )
    }
}

/** `32000 -> 32K`、`1000000 -> 1M`。纯 ASCII，不做本地化（单位不随语言变）。 */
private fun windowLabel(tokens: Int): String = when {
    tokens >= 1_000_000 -> (tokens / 1_000_000).toString() + "M"
    else -> (tokens / 1_000).toString() + "K"
}
