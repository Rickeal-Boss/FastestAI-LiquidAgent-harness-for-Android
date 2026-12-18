package com.rickeal.liquidharness.core.design

import java.io.File
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * W136 P2-1（五份外审共识 P2）：照片壁纸护读 scrim 的 WCAG 模型判据。
 *
 * 背景：W135 把「任选图片设为壁纸」做成用户可达入口后，`WallpaperFade` 照片态整体
 * 跳过 + `GlassWallpaper`「不叠 scrim」的旧假设变成可达路径 —— 极端测试图上空态文字
 * 1.72:1、卡片文字 3.07~4.11:1（四份外审独立复算互证）。本判据钉修复后的模型下限：
 *  - 全局 scrim（GlassWallpaper 照片态）：主文本 ≥4.5:1（浅色最劣蓝条 4.60）；
 *  - 卡片路径（scrim → REGULAR 玻璃填充 0.22）：主文本 ≥4.5:1；
 *  - 空态护读带（GlassEmptyState 照片态）：muted / subtle 文字 ≥4.5:1；
 *  - 设置页 WallpaperFade 照片态 plateau 0.72：标题联合对比 ≥4.5:1（实测模型 ≈13）。
 *
 * 模型口径与 LiquidDrawerShellTest 同族（sRGB → 相对亮度 → (L1+0.05)/(L2+0.05)）。
 * 测试图为 W135 真机用极端条纹图实测像素（蓝 26,58,148 / 红 170,60,44 / 绿 108,133,73 /
 * 黄 249,214,70）—— 最劣样本过线即全样本过线（同底色族单调）。
 */
class WallpaperScrimContrastTest {

    private fun srgbLin(v: Float): Float {
        val c = v / 255f
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun luminance(c: Triple<Float, Float, Float>): Float =
        0.2126f * srgbLin(c.first) + 0.7152f * srgbLin(c.second) + 0.0722f * srgbLin(c.third)

    private fun contrast(a: Triple<Float, Float, Float>, b: Triple<Float, Float, Float>): Float {
        val la = luminance(a)
        val lb = luminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun blend(top: Triple<Float, Float, Float>, over: Triple<Float, Float, Float>, alpha: Float) =
        Triple(
            top.first * (1 - alpha) + over.first * alpha,
            top.second * (1 - alpha) + over.second * alpha,
            top.third * (1 - alpha) + over.third * alpha,
        )

    private fun textEff(fg: Triple<Float, Float, Float>, alpha: Float, bg: Triple<Float, Float, Float>) =
        blend(bg, fg, alpha)

    private fun rgb(r: Int, g: Int, b: Int) = Triple(r.toFloat(), g.toFloat(), b.toFloat())

    private fun readSource(vararg candidates: String): String {
        val source = candidates.map { File(it) }.firstOrNull { it.isFile }?.readText()
        assertNotNull(source, "源码不可达（已试 ${candidates.toList()}）—— 本钉子不得静默跳过")
        return source!!
    }

    private fun designSource(relative: String): String =
        readSource("src/main/java/com/rickeal/liquidharness/core/design/$relative", relative)

    // ── 测试图实测像素（W135 真机帧）与配色单源 ──
    private val blue = rgb(26, 58, 148)
    private val red = rgb(170, 60, 44)
    private val green = rgb(108, 133, 73)
    private val yellow = rgb(249, 214, 70)
    private val cyan = rgb(30, 125, 105)
    private val cream = rgb(247, 243, 232)   // wallpaperSolid light 0xFFF6F1E4
    private val darkSolid = rgb(11, 16, 32)  // wallpaperSolid dark 0xFF0B1020
    private val glassTintLight = rgb(252, 252, 254) // glassTint light 0xFFFCFCFE
    private val ink = rgb(16, 18, 26)        // onGlass light 0xFF10121A
    private val white = rgb(244, 245, 250)   // onGlass dark 0xFFF4F5FA

    /** W135 实测：浅色最劣底 = 高饱和蓝条。 */
    @Test
    fun scrimAlphasAreThemeAwarePinnedValues() {
        assertEquals(0.50f, wallpaperScrimEdgeAlpha(isDark = false), 0f)
        assertEquals(0.36f, wallpaperScrimCenterAlpha(isDark = false), 0f)
        assertEquals(0.62f, wallpaperScrimEdgeAlpha(isDark = true), 0f)
        assertEquals(0.55f, wallpaperScrimCenterAlpha(isDark = true), 0f)
    }

    /** 全局 scrim 中段谷值：主文本（onGlass 全不透明）在极端条纹上 ≥4.5:1。 */
    @Test
    fun globalScrimKeepsPrimaryTextAboveAaOnExtremeStripes() {
        for (stripe in listOf(blue, red, green)) {
            val bg = blend(stripe, cream, wallpaperScrimCenterAlpha(isDark = false))
            assertTrue(
                contrast(ink, bg) >= 4.5f,
                "浅色蓝/红/绿条纹主文本须 ≥4.5:1（$stripe 实际 ${contrast(ink, bg)}）",
            )
        }
        for (stripe in listOf(yellow, cyan)) {
            val bg = blend(stripe, darkSolid, wallpaperScrimCenterAlpha(isDark = true))
            assertTrue(
                contrast(white, bg) >= 4.5f,
                "深色亮条纹白文本须 ≥4.5:1（$stripe 实际 ${contrast(white, bg)}）",
            )
        }
    }

    /** 卡片路径：scrim → REGULAR 玻璃填充（0.22）之后主文本仍 ≥4.5:1。 */
    @Test
    fun cardTextStaysAboveAaAfterGlassFill() {
        for (stripe in listOf(blue, red, green)) {
            val bg1 = blend(stripe, cream, wallpaperScrimCenterAlpha(isDark = false))
            val bg2 = blend(bg1, glassTintLight, 0.22f)
            assertTrue(
                contrast(ink, bg2) >= 4.5f,
                "卡片主文本须 ≥4.5:1（$stripe 实际 ${contrast(ink, bg2)}）",
            )
        }
    }

    /** 空态护读带：muted（0.80）与 subtle（0.70）文字在极端条纹上 ≥4.5:1（浅 0.78 / 深 0.88）。 */
    @Test
    fun emptyStatePlateKeepsMutedAndSubtleAboveAa() {
        val plateLight = 0.78f
        val bg = blend(blue, cream, plateLight)
        assertTrue(
            contrast(textEff(ink, 0.80f, bg), bg) >= 4.5f,
            "浅色护读带 muted 须 ≥4.5:1（实际 ${contrast(textEff(ink, 0.80f, bg), bg)}）",
        )
        assertTrue(
            contrast(textEff(ink, 0.70f, bg), bg) >= 4.5f,
            "浅色护读带 subtle 须 ≥4.5:1（实际 ${contrast(textEff(ink, 0.70f, bg), bg)}）",
        )
        val plateDark = 0.88f
        val bgd = blend(yellow, darkSolid, plateDark)
        assertTrue(
            contrast(textEff(white, 0.70f, bgd), bgd) >= 4.5f,
            "深色护读带 muted 须 ≥4.5:1（实际 ${contrast(textEff(white, 0.70f, bgd), bgd)}）",
        )
        assertTrue(
            contrast(textEff(white, 0.50f, bgd), bgd) >= 4.5f,
            "深色护读带 subtle 须 ≥4.5:1（实际 ${contrast(textEff(white, 0.50f, bgd), bgd)}）",
        )
    }

    /**
     * 设置页 WallpaperFade 照片态（plateau 0.72，叠加全局 scrim 顶/底 0.50）：
     * 折叠标题联合对比 ≥4.5:1（模型 ≈13）。常量值经源码钉防漂移。
     */
    @Test
    fun settingsTitleFadePhotoPlateauKeepsTitleReadable() {
        val screen = readSource(
            "../feature-settings/src/main/java/com/rickeal/liquidharness/feature/settings/SettingsScreen.kt",
            "feature-settings/src/main/java/com/rickeal/liquidharness/feature/settings/SettingsScreen.kt",
        )
        assertTrue(
            screen.contains("internal const val WALLPAPER_FADE_PHOTO_ALPHA = 0.72f"),
            "照片态 plateau 常量漂移必须同笔改本判据",
        )
        val photoAlpha = 0.72f
        for (stripe in listOf(blue, red, green)) {
            val bg1 = blend(stripe, cream, wallpaperScrimEdgeAlpha(isDark = false))
            val bg2 = blend(bg1, cream, photoAlpha)
            assertTrue(
                contrast(ink, bg2) >= 4.5f,
                "照片态标题联合对比须 ≥4.5:1（$stripe 实际 ${contrast(ink, bg2)}）",
            )
        }
    }

    /** 源码形态钉：GlassWallpaper 照片分支必须画 scrim；GlassEmptyState 必须挂护读带。 */
    @Test
    fun scrimWiringIsPinnedInSource() {
        val scaffold = designSource("GlassScaffold.kt")
        assertTrue(
            scaffold.contains("wallpaperScrimEdgeAlpha(isDark)") &&
                scaffold.contains("wallpaperScrimCenterAlpha(isDark)"),
            "GlassWallpaper 照片分支必须消费主题感知 scrim alpha（删 scrim 必红）",
        )
        assertTrue(
            scaffold.contains("Brush.verticalGradient"),
            "scrim 必须是垂直渐变（顶/底重、中间轻）",
        )
        val indicators = designSource("GlassIndicators.kt")
        assertTrue(
            indicators.contains("LocalWallpaperImage.current != null") &&
                indicators.contains("wallpaperSolid.copy(alpha = plateAlpha)"),
            "GlassEmptyState 照片态必须挂实底护读带（删带必红）",
        )
    }
}
