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
 * 悬浮玻璃顶栏 —— 按钮拆开 v2（用户裁决）：导航图标 / 标题条 / actions 三段独立，
 * 段间 8dp 空隙；只有标题段保留整块玻璃条（weight(1f)）。按钮各自自带圆玻璃。
 * [titleAlignment] 默认 Start（向后兼容）；标题条中心 = 可用区中心（两侧槽宽不等时
 * 仍偏离屏幕几何中心，已知局限）。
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
    // 标题条恒定超薄材质（功能层豁免）；按钮玻璃由 GlassIconButton 自带。
    val material = GlassMaterial.ULTRA_THIN
    val animationScope = rememberCoroutineScope()
    // reduceMotion 必须进 remember key（翻开关时才重建实例）。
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
                // 独立圆玻璃由内容自带，间隙由 spacedBy 统一。
                Box { navigationIcon() }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = tokens.topBarHeight)
                    .liquidGlass(
                        material = material,
                        cornerRadius = tokens.radiusFull,
                        refractionHeight = 24.dp,
                        refractionAmount = 24.dp,
                        dispersion = false,
                        pressProgress = { interactiveHighlight.pressProgress },
                        layerBlock = pressLayerBlock(
                            interactiveHighlight = interactiveHighlight,
                            maxScale = 4.dp
                        ),
                    )
                    // 只挂 gestureModifier：高光修饰器半径 = min(w,h)*0.9 会溢出宽扁条。
                    .then(interactiveHighlight.gestureModifier)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    // 占满标题条宽，titleAlignment 才生效。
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

/** 横向 Alignment → TextAlign（未识别回退 Start）。 */
private fun Alignment.Horizontal.toTextAlign(): TextAlign = when (this) {
    Alignment.Start -> TextAlign.Start
    Alignment.End -> TextAlign.End
    Alignment.CenterHorizontally -> TextAlign.Center
    else -> TextAlign.Start
}

/** 底部玻璃栏（导航 / 输入栏容器）：刻意不接跟手手势，大面积容器关色散。 */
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
