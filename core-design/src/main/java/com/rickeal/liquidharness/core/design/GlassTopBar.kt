package com.rickeal.liquidharness.core.design

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.rickeal.liquidharness.core.design.liquid.interactive.InteractiveHighlight

/** 悬浮玻璃顶栏：导航 / 标题 / actions 三段独立（段间 8dp），标题段可关玻璃并做折叠动效。 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    titleAlignment: Alignment.Horizontal = Alignment.Start,
    /** false = 标题段不挂液体玻璃（只留文字；设置页无玻璃大标题 W128）。 */
    titleGlass: Boolean = true,
    /** 非 null = 折叠动效：0f 标题居中 → 1f 左对齐且副标题淡出（逐帧现读，无重组）。 */
    collapseProgress: (() -> Float)? = null,
    /** 非 null = 标题胶囊可点（W129 端点切换入口；按压走同一 InteractiveHighlight）。 */
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
) {
    val colors = LocalGlassColors.current
    val tokens = LocalGlassTokens.current
    val animationScope = rememberCoroutineScope()
    val reduceMotion = LocalGlassConfig.current.reduceMotion
    val interactiveHighlight = remember(animationScope, reduceMotion) {
        InteractiveHighlight(
            animationScope = animationScope,
            continuousOnVertical = true,
            reduceMotion = reduceMotion,
        )
    }
    // W130 / H 线顶栏消隐：抽屉滑出时三段错峰（导航→标题→actions）模糊淡出。
    // 段数按实际渲染计；无 provider 或进度 0 = 原样零成本（见 DrawerReveal.kt）。
    val hasNav = navigationIcon != null
    val hasActions = actions != null
    val revealCount = (if (hasNav) 1 else 0) + 1 + (if (hasActions) 1 else 0)
    val titleRevealIndex = if (hasNav) 1 else 0
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .heightIn(min = tokens.topBarHeight),
            // 按钮拆开：三段之间 8dp（用户裁决值，在 ≥6dp 空隙规则之上）。
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (navigationIcon != null) {
                // 独立圆玻璃由内容自带，间隙由 spacedBy 统一；消隐错峰第 0 段。
                Box(modifier = Modifier.drawerReveal(index = 0, count = revealCount)) { navigationIcon() }
            }
            val titleClick = if (onTitleClick == null) Modifier else Modifier.clickable(
                interactionSource = null, indication = null, onClickLabel = titleClickLabel,
                role = Role.Button, onClick = onTitleClick,
            )
            val titleSurface = if (titleGlass) {
                // 只挂 gestureModifier；clickable 必须在 gestureModifier 之前（Kyant0 原序）。
                Modifier.liquidGlass(
                    material = GlassMaterial.ULTRA_THIN,
                    cornerRadius = tokens.radiusFull,
                    refractionHeight = 24.dp,
                    refractionAmount = 24.dp,
                    dispersion = false,
                    pressProgress = { interactiveHighlight.pressProgress },
                    layerBlock = pressLayerBlock(interactiveHighlight = interactiveHighlight, maxScale = 4.dp),
                ).then(titleClick).then(interactiveHighlight.gestureModifier)
            } else {
                titleClick
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .drawerReveal(index = titleRevealIndex, count = revealCount)
                    .heightIn(min = tokens.topBarHeight)
                    .then(titleSurface)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    horizontalAlignment = if (collapseProgress == null) titleAlignment else Alignment.Start,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onGlass,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = titleAlignOf(collapseProgress, titleAlignment),
                        modifier = Modifier.collapseLineShift(collapseProgress),
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onGlassSubtle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = titleAlignOf(collapseProgress, titleAlignment),
                            modifier = Modifier
                                .collapseLineShift(collapseProgress)
                                .then(
                                    if (collapseProgress == null) Modifier else Modifier.graphicsLayer {
                                        alpha = 1f - collapseProgress().coerceIn(0f, 1f)
                                    },
                                ),
                        )
                    }
                }
            }
            if (actions != null) {
                Row(
                    modifier = Modifier.drawerReveal(index = titleRevealIndex + 1, count = revealCount),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

/**
 * 折叠标题的**逐行**偏移（W131 P2 修复）：旧实现把整列当一块居中，列宽由最宽行
 * （副标题）决定，短行（标题）被列内 `Alignment.Start` 钉在列左缘 ⇒ 0f 时标题中心
 * 361 ≠ 副标题中心 540（外审像素实测）。现在每行自己撑满可用宽、按**自身宽度**算
 * 偏移 `(maxW − w) × 0.5 × (1 − p)`：0f 行内居中 → 1f 左对齐，与 KDoc 口径一致。
 * layout 测量阶段现读闭包，无重组；null（无折叠动效）原样返回。
 */
private fun Modifier.collapseLineShift(collapse: (() -> Float)?): Modifier {
    if (collapse == null) return this
    return layout { measurable, constraints ->
        val maxW = constraints.maxWidth
        val p = collapse().coerceIn(0f, 1f)
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = maxW))
        layout(maxW, placeable.height) {
            placeable.place(((maxW - placeable.width) * 0.5f * (1f - p)).roundToInt(), 0)
        }
    }
}

/** 标题对齐：无折叠动效时按入参（Start/End/Center），有折叠动效时恒左对齐。 */
private fun titleAlignOf(collapse: (() -> Float)?, alignment: Alignment.Horizontal): TextAlign =
    if (collapse == null) alignment.toTextAlign() else TextAlign.Start

/** 横向 Alignment → TextAlign（未识别回退 Start）。 */
private fun Alignment.Horizontal.toTextAlign(): TextAlign = when (this) {
    Alignment.Start -> TextAlign.Start
    Alignment.End -> TextAlign.End
    Alignment.CenterHorizontally -> TextAlign.Center
    else -> TextAlign.Start
}

/** 底部玻璃栏外圈纵向留边（W129：ChatInputSlot 贴坞按钮底对齐需减去该值；横向 16dp 保净空）。 */
val GlassBottomBarVerticalMargin = 6.dp

/** 底部玻璃栏（导航 / 输入栏容器）：刻意不接跟手手势，大面积容器关色散。 */
@Composable
fun GlassBottomBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val tokens = LocalGlassTokens.current
    Row(
        modifier = modifier
            .padding(horizontal = 16.dp, vertical = GlassBottomBarVerticalMargin)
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
