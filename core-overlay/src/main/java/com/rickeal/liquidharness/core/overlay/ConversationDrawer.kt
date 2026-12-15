package com.rickeal.liquidharness.core.overlay

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.GlassButton
import com.rickeal.liquidharness.core.design.GlassMaterial
import com.rickeal.liquidharness.core.design.LiquidGlassSurface
import com.rickeal.liquidharness.core.design.LocalGlassColors
import com.rickeal.liquidharness.core.design.LocalGlassConfig
import com.rickeal.liquidharness.core.design.asOverlayColors

/**
 * 抽屉宽度。与 M3 `ModalDrawerSheet` 的默认最大宽度（360dp）同量级，取 300dp 留出内容余量。
 *
 * ⚠️ **不要"顺手优化"成 `fillMaxWidth()`**：`ModalNavigationDrawer` 的抽屉槽位外层是
 * `fillMaxSize` 的 Box，内容自己撑满宽度会让抽屉**占满整屏**（遮罩退化成一层色，
 * 看不出"抽屉浮在内容之上"）。
 *
 * `public` 而非 `internal`（W70 随抽屉迁入 :core-overlay）：`:app` 的 AppScaffold 用它
 * 把抽屉的锚点位移换算成「背景模糊强度」进度（Closed 锚 = −宽度、Open 锚 = 0
 * ⇒ progress = 1 + offset/宽度）。**两处必须同源** —— 宽度一改，模糊进度会立刻错位
 * （糊满一半就不再加深）。单一定义在本文件（抽屉本体与壳层模糊进度共同引用它），
 * 结构上不再可能分叉 —— 这就是同源的最终形态。
 */
val DRAWER_WIDTH: Dp = 300.dp

/**
 * 抽屉里的一条会话。
 *
 * ⚠️ **W3 待接线**：本仓 W1/W2 没有会话持久化（roadmap 明确 W3 才做），所以这里的
 * 数据源是一个**明确标注的内存列表**，当前只有「本次运行的一条对话」。
 * 不要在这里伪造历史记录、也不要接一个假的时间戳 —— 做不到的事不在 UI 上承诺。
 * W3 落地时把 [inMemoryEntries] 换成 `ConversationRepository.metas` 的
 * `collectAsState()`，[DrawerEntry] 换成真实的 `ConversationMeta` 即可，
 * 布局与交互无需改动。
 */
private data class DrawerEntry(
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
)

/**
 * 内存数据源（W3 待接线）。
 *
 * 只有一条：当前这次运行正在进行的对话。它**不是**历史记录 —— 重启应用即消失。
 * 空态分支仍然保留（[inMemoryEntries] 为空时渲染 [R.string.drawer_empty_title]），
 * 这样 W3 换成真实数据源后「一条都没有」的路径已经被验证过。
 */
private val inMemoryEntries = listOf(
    DrawerEntry(
        titleRes = R.string.drawer_current_conversation,
        subtitleRes = R.string.drawer_current_subtitle,
    ),
)

/**
 * 左侧会话抽屉（原样搬自旧仓 ConversationDrawer，数据源按本仓现状降级）。
 *
 * 参照 WorkBuddy 的「云端▾ + 新建任务 + 任务列表」结构，但按本仓的真实能力降级，
 * 不照抄：
 *  - 「云端▾」：端侧应用没有可切换的云端工作区 → 做成**静态说明头**，不做假下拉；
 *  - 「新建任务」：本仓是「新建对话」。当前没有多会话，点击的语义就是「关抽屉、
 *    回到当前这条对话」—— 所以它和点会话行走同一个回调，不编造一个"新建"的假动作；
 *  - 「空间(N)」：无云端空间概念，本仓也没有沙箱目录 → **整块删除**，不摆一个点不动的入口。
 *
 * 抽屉本体走液态玻璃（[LiquidGlassSurface]，header / 列表两段，「新建会话」按钮
 * 独立胶囊夹在两段之间 —— 按钮拆开 v2 用户裁决），内容全部由调用方注入的回调驱动 ——
 * 这里不认识导航、不认识 AppContainer，方便单独审视。
 *
 * W70 迁入 :core-overlay：`internal` 改 `public`（跨模块），文案走本模块自己的 R；
 * 行为与布局一字未动。
 */
@Composable
fun ConversationDrawer(
    onNewConversation: () -> Unit,
    onOpenCurrentConversation: () -> Unit,
) {
    // 覆盖层根取色：本组件整块就是覆盖层面板 —— 表面恒深色（THICK 玻璃 + 内 scrim +
    // 平台 dim），深色 onGlass 在其上对比度不足。只换 onGlass 三件套：scrim 的
    // glassShadow、accent 不被 copy 触碰。嵌套组件在自身组合期读 LocalGlassColors，
    // 由下面的 CompositionLocalProvider 继承。
    val colors = LocalGlassColors.current.asOverlayColors()

    // 按钮拆开 v2（用户裁决）：抽屉玻璃收窄为 header / 列表两段，「新建会话」是
    // 独立胶囊（header 下方），与两段玻璃各留 8dp —— 玻璃容器不再承载按钮。
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(DRAWER_WIDTH)
            // 吃掉抽屉内**空白区**的点击：玻璃面没传 onClick ⇒ 没有 pointerInput 节点，
            // 点击会穿透到壳层遮罩上，而遮罩的 onClick 就是「关抽屉」⇒ 空白处点一下
            // 会误关。空 onClick 只为占住这个节点；子项（会话行 / 按钮）先命中，不受影响。
            .clickable(
                interactionSource = null,
                indication = null,
                onClick = {},
            ),
    ) {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            material = GlassMaterial.THICK,
            // 贴左缘、通顶的抽屉：直角，不做胶囊（两段同形态）。
            cornerRadius = 0.dp,
            contentPadding = PaddingValues(0.dp),
            // 覆盖层面板：柔化白描边与高光，消除深色面板上的"白框"隔开感。
            overlayPanel = true,
        ) {
            // 覆盖层 scrim：alpha 由 GlassConfig.overlayOpacity 驱动（每段各一份）。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        colors.glassShadow.copy(alpha = LocalGlassConfig.current.overlayOpacity),
                    ),
            )
            DrawerHeader(colors = colors)
        }
        Spacer(Modifier.height(8.dp))
        DrawerNewConversationButton(onNewConversation = onNewConversation, colors = colors)
        Spacer(Modifier.height(8.dp))
        LiquidGlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            material = GlassMaterial.THICK,
            cornerRadius = 0.dp,
            contentPadding = PaddingValues(0.dp),
            overlayPanel = true,
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        colors.glassShadow.copy(alpha = LocalGlassConfig.current.overlayOpacity),
                    ),
            )
            CompositionLocalProvider(LocalGlassColors provides colors.asOverlayColors()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Text(
                        text = stringResource(R.string.drawer_section_conversations),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onGlassMuted,
                        modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 4.dp),
                    )
                    if (inMemoryEntries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.drawer_empty_title),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onGlassSubtle,
                            modifier = Modifier.padding(start = 20.dp, top = 8.dp),
                        )
                        Spacer(Modifier.weight(1f))
                    } else {
                        LazyColumn(modifier = Modifier.weight(1f)) {
                            items(inMemoryEntries) { entry ->
                                DrawerEntryRow(
                                    entry = entry,
                                    onClick = onOpenCurrentConversation,
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.drawer_persistence_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onGlassSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

/**
 * 「新建会话」独立胶囊（按钮拆开 v2 用户裁决位置：header 下方，与两段玻璃各留 8dp）。
 *
 * 独立成函数的理由：① G11；② GlassButton 内部自读 LocalGlassColors（主窗口深字族），
 * 按钮移出原整块 provider 后需在深色抽屉面板上单独补白族 —— DrawerHeader 走参数色、
 * 列表段有自己的 provider，均不受影响。
 */
@Composable
private fun DrawerNewConversationButton(
    onNewConversation: () -> Unit,
    colors: com.rickeal.liquidharness.core.design.GlassColorScheme,
) {
    CompositionLocalProvider(LocalGlassColors provides colors.asOverlayColors()) {
        GlassButton(
            text = stringResource(R.string.drawer_new_conversation),
            onClick = onNewConversation,
            icon = {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    tint = colors.onGlass,
                    modifier = Modifier.size(18.dp),
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun DrawerHeader(colors: com.rickeal.liquidharness.core.design.GlassColorScheme) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 14.dp),
    ) {
        Text(
            text = stringResource(R.string.drawer_title),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onGlass,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.drawer_subtitle),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onGlassSubtle,
        )
    }
}

/**
 * 单个会话行：标题 + 一行诚实副标题。
 *
 * 与页签项同一口径：**不给 ripple**（`indication = null`）—— 抽屉本身就是一块玻璃，
 * 再叠材质涟漪就是「玻璃上贴塑料」。点选后抽屉立即关闭，这本身就是反馈。
 */
@Composable
private fun DrawerEntryRow(
    entry: DrawerEntry,
    onClick: () -> Unit,
) {
    val colors = LocalGlassColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(entry.titleRes),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onGlass,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(entry.subtitleRes),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onGlassSubtle,
            )
        }
    }
}
