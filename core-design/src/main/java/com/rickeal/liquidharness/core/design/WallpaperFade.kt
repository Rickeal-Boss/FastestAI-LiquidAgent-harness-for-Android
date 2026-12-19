package com.rickeal.liquidharness.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.Dp
import com.rickeal.liquidharness.core.design.liquid.effects.VeilEdge

/**
 * 照片态渐隐 plateau alpha。W138 自 feature-settings **上收 core-design 公开单源**：
 * 对话页底部守底带（ChatInputSlot）与设置页渐隐层同族，常量分居两模块必漂移。
 * 默认壁纸态恒 1.0 实底无缝；判据钉值见 WallpaperScrimContrastTest / WallpaperWiringTest。
 */
const val WALLPAPER_FADE_PHOTO_ALPHA = 0.72f

/**
 * 照片态**对话底部守底带** alpha（W138 三席复审 C2）：底栏槽位的 StatusLine / 用量 /
 * 上下文 meter 三处文本无实底容器（裸压 scrim：浅色 edge+纯黑 subtle 3.13、深色
 * edge+纯白 subtle 2.47，全 <4.5）。取值与空态护读带同源（GLASS_EMPTY_STATE_PLATE_*）：
 * 深色 subtle 0x80 需 ≥0.74 才过 4.5:1，plateau 0.72 不够 ⇒ 守底带用 0.78/0.88
 * （守底后浅色 subtle 5.91 / 深色 subtle 4.87）。
 */
fun wallpaperInputGuardAlpha(isDark: Boolean): Float =
    if (isDark) GLASS_EMPTY_STATE_PLATE_ALPHA_DARK else GLASS_EMPTY_STATE_PLATE_ALPHA_LIGHT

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
