package com.rickeal.liquidharness.core.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.liquid.interactive.InteractiveHighlight

/**
 * 悬浮玻璃顶栏（iOS 27 风格）—— **按钮拆开 v2（用户裁决）**后的分段形态：
 *
 *  - 导航图标与 actions 按钮各自是**独立圆玻璃**（[GlassIconButton] 自带
 *    ULTRA_THIN），与任何玻璃容器之间留 8dp 空隙 —— 玻璃容器不再承载按钮，
 *    「玻璃叠玻璃 → 边缘浑浊、按钮描边被容器吞掉」从结构上消失；
 *  - 只有**标题段**保留一整块玻璃条（`weight(1f)`），材质 / 折射 / 按压高光
 *    与旧整条一致；上下边缘用 `radiusFull` 圆到半高，观感仍是"浮起的一条"；
 *  - 顶栏/标题条间隙 8dp（用户裁决值），actions 按钮之间同为 8dp。
 *
 * ## 标题对齐（[titleAlignment]）
 *
 * 默认 [Alignment.Start]，与历史行为**完全一致**（签名向后兼容，旧调用点零改动）。
 * 有返回钮、左右两侧图标宽度相近的页面可传 [Alignment.CenterHorizontally]。
 *
 * **已知局限（保留，如实声明）**：标题条仍是 `weight(1f)` 可用区，其中心 =
 * 顶栏内宽 − 左槽 − 右槽的中点；两侧槽宽不等时仍偏离屏幕几何中心。拆开改变的是
 * 视觉分组（标题在自己的玻璃条内自洽），不是这个几何事实：
 *  - **ChatScreen 不居中**：右侧 actions 恒有「轮次指示器 + 溢出菜单 + 沙箱 +
 *    新对话」（生成中指示器宽度可变），左侧只有 1 个图标；两侧显著不等宽，
 *    居中会让标题被挤向左侧。
 *  - **ModelsScreen 不居中**：左槽 0dp、右侧 1 个刷新 action，可用区整体左移；
 *    保持 Start 与下方双列网格的左对齐锚点一致。
 *
 * 两处偏离均经实读调用点确认（见 `ChatScreen.kt:180`、`ModelsScreen.kt:111`）。
 *
 * @param titleAlignment 标题（含 subtitle）在标题条内的横向对齐；默认 Start。
 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    titleAlignment: Alignment.Horizontal = Alignment.Start,
) {
    val colors = LocalGlassColors.current
    val tokens = LocalGlassTokens.current
    // 标题条恒定超薄材质：它是**功能层**（控制 / 导航 / 悬浮层），见 GlassMaterial
    // 文件头 KDoc 的豁免条款 —— 功能层不按"文本量"选档。按钮玻璃由 GlassIconButton
    // 自带（ULTRA_THIN 圆玻璃），不在此处统一给。
    val material = GlassMaterial.ULTRA_THIN
    val animationScope = rememberCoroutineScope()
    // reduceMotion 必须进 remember key：只当参数传进去的话，用户在设置页翻开关时
    // 已有实例不会重建，按压/归位仍旧走弹簧（开关"不生效"）。取值本身是 CompositionLocal
    // 读取，重组时自然拿到新值。
    val reduceMotion = LocalGlassConfig.current.reduceMotion
    val interactiveHighlight = remember(animationScope, reduceMotion) {
        InteractiveHighlight(
            animationScope = animationScope,
            continuousOnVertical = true,
            reduceMotion = reduceMotion,
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .heightIn(min = tokens.topBarHeight),
            // 按钮拆开：三段之间 8dp（用户裁决值，在 ≥6dp 空隙规则之上）。
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null) {
                // 独立圆玻璃由内容自带（GlassIconButton 默认形态）；这里不再包玻璃，
                // 也不再加 end padding —— 间隙由 spacedBy 统一。
                Box { navigationIcon() }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = tokens.topBarHeight)
                    .liquidGlass(
                        material = material,
                        cornerRadius = tokens.radiusFull,
                        // 标题条仍是顶栏最宽的玻璃段：折射带给足（对齐 lens(24, 24)）。
                        refractionHeight = 24.dp,
                        refractionAmount = 24.dp,
                        // 大面积容器：色散 7 次采样扛不住，必须关。折射仍开。
                        dispersion = false,
                        // 触摸标题条时玻璃"变实"（模糊减弱 + 折射增强 + 高光变亮）。
                        pressProgress = { interactiveHighlight.pressProgress },
                        layerBlock = pressLayerBlock(
                            interactiveHighlight = interactiveHighlight,
                            maxScale = 4.dp
                        ),
                    )
                    // ⚠️ 刻意**不**挂 InteractiveHighlight 的高光修饰器，只挂 gestureModifier：
                    // 那个修饰器会在玻璃之后画一层**镜面高光**，半径 = min(w,h) * 0.9 ——
                    // 标题条是宽扁段，半径算出来会从边缘溢出去盖住标题文字（旧整条时代
                    // 的结论；拆开后条宽只小幅收窄，结论维持）。设置行同类问题见
                    // GlassSettingRow 的注释。
                    .then(interactiveHighlight.gestureModifier)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    // 占满标题条宽：titleAlignment（SettingsScreen 居中）需要剩余空间
                    // 才生效——wrap content 的 Column 里对齐参数是空操作。
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    horizontalAlignment = titleAlignment,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onGlass,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = titleAlignment.toTextAlign(),
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onGlassSubtle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = titleAlignment.toTextAlign(),
                        )
                    }
                }
            }
            if (actions != null) {
                // 按钮各自独立玻璃（思考指示器在调用点补独立胶囊）；8dp 间距与
                // 三段间隙同值。
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

/**
 * 把横向 [Alignment.Horizontal] 映射为文本对齐。二者分属布局层与文本层，
 * Compose 没有互转 API，只能显式枚举；未识别的自定义横向对齐回退到 Start
 * （与不传 [GlassTopBar.titleAlignment] 的历史行为一致）。
 */
private fun Alignment.Horizontal.toTextAlign(): TextAlign = when (this) {
    Alignment.Start -> TextAlign.Start
    Alignment.End -> TextAlign.End
    Alignment.CenterHorizontally -> TextAlign.Center
    else -> TextAlign.Start
}

/**
 * 底部玻璃栏（导航 / 输入栏容器）。
 *
 * 刻意**不接跟手手势**：底栏里通常是输入框 / 导航按钮 / 语音键，再挂一层拖拽
 * 手势会跟文本选择拖动、按钮点击抢事件。它也不该跟着手指晃 —— iOS 的底栏
 * 在有输入焦点时是稳的。折射与色散策略照大面积容器处理（关色散）。
 */
@Composable
fun GlassBottomBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val tokens = LocalGlassTokens.current
    Row(
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .heightIn(min = tokens.bottomBarHeight)
            .liquidGlass(
                material = GlassMaterial.THICK,
                cornerRadius = tokens.radiusXl,
                // 全宽大面积：关色散（7 次采样）。折射仍开，用 THICK 材质自带的 16/28。
                dispersion = false,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
