package com.rickeal.liquidharness.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.rickeal.liquidharness.core.design.liquid.effects.VeilEdge

/**
 * 照片态渐隐 plateau alpha。W138 自 feature-settings **上收 core-design 公开单源**：
 * 对话页底部守底带（ChatInputSlot）与设置页渐隐层同族，常量分居两模块必漂移。
 * 默认壁纸态恒 1.0 实底无缝；判据钉值见 WallpaperScrimContrastTest / WallpaperWiringTest。
 */
const val WALLPAPER_FADE_PHOTO_ALPHA = 0.72f

/**
 * 照片态守底带 alpha（浅/深）—— W139 与空态护读带常量**解耦**（各自建模/各自钉值，
 * 报告 P3-1 的耦合面）：两者叠在不同 scrim 档位（守底带在 edge 0.52/0.62 之上，
 * 空态护读带在 center 0.46/0.60 之上），任一侧调档不再连带改另一侧判据。
 */
const val WALLPAPER_INPUT_GUARD_ALPHA_LIGHT = 0.78f
const val WALLPAPER_INPUT_GUARD_ALPHA_DARK = 0.88f

/**
 * 照片态**对话底部守底带** alpha（W138 三席复审 C2；W139 解耦为独立常量）：
 * 底栏槽位的 StatusLine / 用量 / 上下文 meter 三处文本无实底容器（裸压 scrim：浅色
 * edge+纯黑 subtle 3.13、深色 edge+纯白 subtle 2.47，全 <4.5）。同一取值兼作
 * **ULTRA_THIN 照片态护读实底**（`liquidGlass(photoGuard = true)`，W139 P2-1）：
 * 模型最劣（center 0.46/0.60 × 通透档 × 纯黑/纯白）浅 subtle 5.83 / 深 subtle 4.85 ✓。
 * 深色 subtle 0x80 在 plateau 0.72 上恰贴线 4.50（0.74 留余）—— 守底带取 0.78/0.88
 * 留余（守底后浅色 subtle 5.91 / 深色 subtle 4.87）。
 */
fun wallpaperInputGuardAlpha(isDark: Boolean): Float =
    if (isDark) WALLPAPER_INPUT_GUARD_ALPHA_DARK else WALLPAPER_INPUT_GUARD_ALPHA_LIGHT

/**
 * W139 P3-3：照片态对话守底带修饰符 —— 顶缘 [fadePx] 线性渐隐，以下实色铺满。
 * W138 守底带顶缘是硬边（真机 y≈2135 灰度 180→226 Δ46 台阶、深色 57→23 Δ34，观感
 * 「横带突然切在条纹上」）；本修饰符把顶缘换成渐隐带（不拦手势、不改带内 alpha）。
 * 守底对比判据按 [wallpaperInputGuardAlpha] 建模（带内 = 实色区）；非照片态传
 * alpha=0 的颜色即零绘制。
 */
fun Modifier.photoInputGuard(color: Color, fadePx: Float): Modifier =
    drawWithCache {
        val h = size.height
        val stop = if (h > 0f) (fadePx / h).coerceIn(0f, 1f) else 0f
        val brush = Brush.verticalGradient(
            0f to color.copy(alpha = 0f),
            stop to color,
            1f to color,
        )
        onDrawBehind { drawRect(brush) }
    }

/**
 * W131 P1/P2：壁纸同色渐隐层（W138 自 SettingsScreen 上收，签名不变、调用点零改动）。
 * 顶部 = 折叠标题区实底（滚动内容在标题下淡出，不再叠字）；底部 = 坞带实底（滚动正文
 * 进坞带前淡出，悬浮钮不再压字）。纯装饰不拦手势（无 pointerInput，触摸穿透）。
 * 颜色取 [GlassColorScheme.wallpaperSolid] 与 GlassWallpaper 单源，渐隐带与壁纸无缝。
 *
 * W136 P2-1：照片壁纸不再整体跳过 —— 照片态改用半透明 plateau（[WALLPAPER_FADE_PHOTO_ALPHA]）
 * 发射同一渐隐：实底带压照片的观感代价由透明度换掉，护读能力保留（标题联合对比 ≈13:1）。
 */
@Composable
fun WallpaperFade(
    edge: VeilEdge,
    height: Dp,
    fadeTail: Dp,
    modifier: Modifier = Modifier,
) {
    val photo = LocalWallpaperImage.current != null
    val base = LocalGlassColors.current.wallpaperSolid
    val color = if (photo) base.copy(alpha = WALLPAPER_FADE_PHOTO_ALPHA) else base
    val plateau = if (edge == VeilEdge.Top) height - fadeTail else fadeTail
    val stops = if (edge == VeilEdge.Top) {
        arrayOf(0f to color, (plateau / height) to color, 1f to color.copy(alpha = 0f))
    } else {
        arrayOf(0f to color.copy(alpha = 0f), (plateau / height) to color, 1f to color)
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(Brush.verticalGradient(*stops)),
    )
}
