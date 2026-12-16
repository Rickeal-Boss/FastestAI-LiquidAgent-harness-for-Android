package com.rickeal.liquidharness.core.design

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

/**
 * W132 按钮与胶囊多色配色的**两组核心判据**（探路件 §八·1/②，v2 裁决版）：
 *
 *  1. `tintPair` 三角色 × 双主题映射精确断言（含调色板钉值）——
 *     变异 = Accent↔Warning 互换 ⇒ 本类 RED；
 *  2. **对比度复合判据**：把 WCAG 复合算式写成测试侧纯函数，复合底色引用
 *     [GlassColorScheme.wallpaperMid] 字段与生产同源填充 alpha
 *     [GLASS_TINT_FILL_ALPHA]（不抄 hex，防双源）——
 *     将来任何人改容器色值 / 填充 alpha，这里直接红。
 *
 * 复合口径与探路件 §五一致：填充 = 容器色 × 0.92 叠壁纸
 * （浅 `wallpaperMid` #F6F1E4 / 深 #1A1430，**以代码字段为准**——探路件深色
 * 复合假设值与代码实值有偏差，本判据落地时按实值重算，结论不变：全档 ≥4.5）。
 * 分段淡染（裁决 4）= accent 0.20 叠壁纸，同一复合公式核算双主题。
 */
class GlassTintPairTest {

    // ---- WCAG 2.x sRGB 相对亮度 / 对比度（公开标准公式，测试侧纯函数）----

    private fun channel(v: Float): Float =
        if (v <= 0.03928f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    private fun luminance(c: Color): Float =
        0.2126f * channel(c.red) + 0.7152f * channel(c.green) + 0.0722f * channel(c.blue)

    private fun contrast(a: Color, b: Color): Float {
        val lighter = maxOf(luminance(a), luminance(b))
        val darker = minOf(luminance(a), luminance(b))
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /** 染色玻璃复合底色：容器色 × 生产填充 alpha 叠壁纸（同源 [GLASS_TINT_FILL_ALPHA]）。 */
    private fun compositeOver(container: Color, wallpaper: Color): Color {
        val k = GLASS_TINT_FILL_ALPHA
        return Color(
            red = container.red * k + wallpaper.red * (1f - k),
            green = container.green * k + wallpaper.green * (1f - k),
            blue = container.blue * k + wallpaper.blue * (1f - k),
        )
    }

    /** 分段淡染（裁决 4）：accent 0.20 叠壁纸。 */
    private fun segmentedComposite(colors: GlassColorScheme): Color {
        val k = 0.20f
        val accent = colors.accent
        val wallpaper = colors.wallpaperMid
        return Color(
            red = accent.red * k + wallpaper.red * (1f - k),
            green = accent.green * k + wallpaper.green * (1f - k),
            blue = accent.blue * k + wallpaper.blue * (1f - k),
        )
    }

    // ---- 判据 1：tintPair 映射 + 调色板钉值 ----

    @Test
    fun tintPairMapsAllThreeRolesInLightTheme() {
        val light = lightGlassColorScheme()
        assertEquals(
            light.accentContainer to light.onAccentContainer,
            light.tintPair(GlassTint.Accent),
            "Accent → (accentContainer, onAccentContainer)",
        )
        assertEquals(
            light.warningContainer to light.onWarningContainer,
            light.tintPair(GlassTint.Warning),
            "Warning → (warningContainer, onWarningContainer)",
        )
        assertEquals(
            light.dangerContainer to light.onDangerContainer,
            light.tintPair(GlassTint.Danger),
            "Danger → (dangerContainer, onDangerContainer)",
        )
    }

    @Test
    fun tintPairMapsAllThreeRolesInDarkTheme() {
        val dark = darkGlassColorScheme()
        assertEquals(
            dark.accentContainer to dark.onAccentContainer,
            dark.tintPair(GlassTint.Accent),
            "Accent → (accentContainer, onAccentContainer)",
        )
        assertEquals(
            dark.warningContainer to dark.onWarningContainer,
            dark.tintPair(GlassTint.Warning),
            "Warning → (warningContainer, onWarningContainer)",
        )
        assertEquals(
            dark.dangerContainer to dark.onDangerContainer,
            dark.tintPair(GlassTint.Danger),
            "Danger → (dangerContainer, onDangerContainer)",
        )
    }

    @Test
    fun containerPaletteIsPinnedToAdjudicatedValues() {
        // v2 裁决版调色板（探路件 §5.1 表）：改任何一色 = 显式政策变更，
        // 须同笔重算对比度并更新本钉值 —— 防静默漂移。
        val light = lightGlassColorScheme()
        assertEquals(Color(0xFF2563EB), light.accentContainer, "浅 accentContainer")
        assertEquals(Color(0xFFFFFFFF), light.onAccentContainer, "浅 onAccentContainer（白字）")
        assertEquals(Color(0xFFD98314), light.warningContainer, "浅 warningContainer")
        assertEquals(Color(0xFF10121A), light.onWarningContainer, "浅 onWarningContainer（裁决 1 深字）")
        assertEquals(Color(0xFFC23634), light.dangerContainer, "浅 dangerContainer")
        assertEquals(Color(0xFFFFFFFF), light.onDangerContainer, "浅 onDangerContainer（白字）")
        val dark = darkGlassColorScheme()
        assertEquals(Color(0xFF6E9BFF), dark.accentContainer, "深 accentContainer")
        assertEquals(Color(0xFF0B0D12), dark.onAccentContainer, "深 onAccentContainer（墨字）")
        assertEquals(Color(0xFFEBA94A), dark.warningContainer, "深 warningContainer")
        assertEquals(Color(0xFF0B0D12), dark.onWarningContainer, "深 onWarningContainer（墨字）")
        assertEquals(Color(0xFFFF736F), dark.dangerContainer, "深 dangerContainer")
        assertEquals(Color(0xFF0B0D12), dark.onDangerContainer, "深 onDangerContainer（墨字）")
    }

    // ---- 判据 2：对比度复合（WCAG，复合底色引用 wallpaperMid 字段 + 生产填充 alpha）----

    @Test
    fun lightTintedFillCompositeContrastMeetsAa() {
        val light = lightGlassColorScheme()
        val wallpaper = light.wallpaperMid
        assertTrue(
            contrast(light.onAccentContainer, compositeOver(light.accentContainer, wallpaper)) >= 4.5f,
            "浅色染色玻璃（accentContainer × ${GLASS_TINT_FILL_ALPHA} 叠壁纸）白字须 ≥4.5",
        )
        assertTrue(
            contrast(light.onWarningContainer, compositeOver(light.warningContainer, wallpaper)) >= 4.5f,
            "浅色染色玻璃（warningContainer）深字（裁决 1）须 ≥4.5",
        )
        assertTrue(
            contrast(light.onDangerContainer, compositeOver(light.dangerContainer, wallpaper)) >= 4.5f,
            "浅色染色玻璃（dangerContainer）白字须 ≥4.5",
        )
    }

    @Test
    fun darkTintedFillCompositeContrastMeetsAa() {
        val dark = darkGlassColorScheme()
        val wallpaper = dark.wallpaperMid
        assertTrue(
            contrast(dark.onAccentContainer, compositeOver(dark.accentContainer, wallpaper)) >= 4.5f,
            "深色染色玻璃（accentContainer）墨字须 ≥4.5",
        )
        assertTrue(
            contrast(dark.onWarningContainer, compositeOver(dark.warningContainer, wallpaper)) >= 4.5f,
            "深色染色玻璃（warningContainer）墨字须 ≥4.5",
        )
        assertTrue(
            contrast(dark.onDangerContainer, compositeOver(dark.dangerContainer, wallpaper)) >= 4.5f,
            "深色染色玻璃（dangerContainer）墨字须 ≥4.5",
        )
    }

    @Test
    fun segmentedSelectedTintCompositeContrastMeetsAa() {
        // 裁决 4：分段选中胶囊淡染蓝 0.20 —— 双主题复合对比度全钉
        //（回显行本就是 accent 发光文字，淡染胶囊与蓝字同色系）。
        val light = lightGlassColorScheme()
        assertTrue(
            contrast(light.onGlass, segmentedComposite(light)) >= 4.5f,
            "浅色分段淡染（accent 0.20 叠壁纸）墨字须 ≥4.5",
        )
        val dark = darkGlassColorScheme()
        assertTrue(
            contrast(dark.onGlass, segmentedComposite(dark)) >= 4.5f,
            "深色分段淡染（accent 0.20 叠壁纸）白字须 ≥4.5",
        )
    }
}
