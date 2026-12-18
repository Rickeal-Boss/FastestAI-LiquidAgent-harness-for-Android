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
 *  - 全局 scrim（GlassWallpaper 照片态）：主文本 ≥4.5:1（浅色最劣 = 纯黑底 4.66、
 *    四色族最劣蓝条 5.07；深色最劣 = 纯白底 4.59）；
 *  - 卡片路径（scrim → REGULAR 玻璃填充 0.22）：主文本 ≥4.5:1（浅色纯黑底 4.79）；
 *  - 空态护读带（GlassEmptyState 照片态）：muted / subtle 文字 ≥4.5:1；
 *  - 设置页 WallpaperFade 照片态 plateau 0.72：标题联合对比 ≥4.5:1（模型 ≈13）。
 *
 * W137（三席复审 C1）：测试图族扩到纯黑/纯白 —— 原「最劣样本过线即全样本过线」只在
 * W135 四色族（L∈[0.05,0.69]）内单调。复校结论：**深色** center 0.55 对纯白仅 3.85
 * ⇒ 提到 0.60（纯白 4.59 ✓ 入组）；**浅色** center 对纯黑裸文本 0.36→2.61、0.40→3.03，
 * 提到 0.52 才 4.62 —— 但裸压 scrim 的文本经全量盘点**不存在**（对话气泡=玻璃卡、
 * 空态=护读带、顶栏=胶囊、设置=卡片+WallpaperFade，全部有实底容器），纯黑场景由
 * **卡片路径**断言覆盖（0.40+tint0.22 → 4.75 ✓）。ⓒ 挂账：未来新增裸压文本场景须
 * 先过护读评估。
 *
 * 模型口径与 LiquidDrawerShellTest 同族（sRGB → 相对亮度 → (L1+0.05)/(L2+0.05)）。
 * 测试图为 W135 真机用极端条纹图实测像素（蓝 26,58,148 / 红 170,60,44 / 绿 108,133,73 /
 * 黄 249,214,70）+ 纯黑/纯白两端。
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
    private val glassTintDark = rgb(21, 22, 28)     // glassTint dark（席2 实读）
    private val ink = rgb(16, 18, 26)        // onGlass light 0xFF10121A
    private val white = rgb(244, 245, 250)   // onGlass dark 0xFFF4F5FA
    private val pureBlack = rgb(0, 0, 0)     // W137 C1：极端档
    private val pureWhite = rgb(255, 255, 255)

    /** W137 C1：档位按纯黑/纯白极端底复校（0.50 对纯黑仅 4.33 / 0.55 对纯白仅 3.85）。 */
    @Test
    fun scrimAlphasAreThemeAwarePinnedValues() {
        assertEquals(0.52f, wallpaperScrimEdgeAlpha(isDark = false), 0f)
        assertEquals(0.40f, wallpaperScrimCenterAlpha(isDark = false), 0f)
        assertEquals(0.62f, wallpaperScrimEdgeAlpha(isDark = true), 0f)
        assertEquals(0.60f, wallpaperScrimCenterAlpha(isDark = true), 0f)
    }

    /** 全局 scrim 中段谷值：主文本（onGlass 全不透明）在极端条纹上 ≥4.5:1。
     *  浅色不含纯黑裸文本档 —— 裸压文本不存在（见类 KDoc ⓒ），纯黑走 card 路径断言；
     *  深色含纯白档（0.60 → 4.59 ✓）。 */
    @Test
    fun globalScrimKeepsPrimaryTextAboveAaOnExtremeStripes() {
        for (stripe in listOf(blue, red, green)) {
            val bg = blend(stripe, cream, wallpaperScrimCenterAlpha(isDark = false))
            assertTrue(
                contrast(ink, bg) >= 4.5f,
                "浅色蓝/红/绿条纹主文本须 ≥4.5:1（$stripe 实际 ${contrast(ink, bg)}）",
            )
        }
        for (stripe in listOf(yellow, green, cyan, pureWhite)) {
            val bg = blend(stripe, darkSolid, wallpaperScrimCenterAlpha(isDark = true))
            assertTrue(
                contrast(white, bg) >= 4.5f,
                "深色亮条纹/纯白白文本须 ≥4.5:1（$stripe 实际 ${contrast(white, bg)}）",
            )
        }
        // 负控（W137 补）：删 scrim 后浅色蓝条 1.85 < 4.5 —— 判据非恒真、修复必要。
        assertTrue(
            contrast(ink, blue) < 4.5f,
            "无 scrim 蓝条须 <4.5:1（实际 ${contrast(ink, blue)}）—— 恒真则判据失效",
        )
    }

    /** 卡片路径：scrim → REGULAR 玻璃填充（0.22）之后主文本仍 ≥4.5:1（深浅两态）。 */
    @Test
    fun cardTextStaysAboveAaAfterGlassFill() {
        for (stripe in listOf(blue, red, green, pureBlack)) {
            val bg1 = blend(stripe, cream, wallpaperScrimCenterAlpha(isDark = false))
            val bg2 = blend(bg1, glassTintLight, 0.22f)
            assertTrue(
                contrast(ink, bg2) >= 4.5f,
                "卡片主文本须 ≥4.5:1（$stripe 实际 ${contrast(ink, bg2)}）",
            )
        }
        for (stripe in listOf(yellow, green, cyan, pureWhite)) {
            val bg1 = blend(stripe, darkSolid, wallpaperScrimCenterAlpha(isDark = true))
            val bg2 = blend(bg1, glassTintDark, 0.22f)
            assertTrue(
                contrast(white, bg2) >= 4.5f,
                "深色卡片白文本须 ≥4.5:1（$stripe 实际 ${contrast(white, bg2)}）",
            )
        }
    }

    /**
     * 空态护读带：muted（0.80）与 subtle（0.70）文字在极端条纹上 ≥4.5:1。
     * alpha 常量与 GlassIndicators 同源（W137 Q1：堵「实现漂移判据不红」缝隙）。
     * 口径注明（W137 C2）：本测试刻意取**单层弱口径**（只算 plate、不含全局 scrim）——
     * 护读带是独立于全局层的第二防线，全局 scrim 降低时空态判据不随之失效是有意设计；
     * 实际渲染为双层，模型偏严 0.3~0.8（方向保守，无行为风险）。
     */
    @Test
    fun emptyStatePlateKeepsMutedAndSubtleAboveAa() {
        val bg = blend(blue, cream, GLASS_EMPTY_STATE_PLATE_ALPHA_LIGHT)
        assertTrue(
            contrast(textEff(ink, 0.80f, bg), bg) >= 4.5f,
            "浅色护读带 muted 须 ≥4.5:1（实际 ${contrast(textEff(ink, 0.80f, bg), bg)}）",
        )
        assertTrue(
            contrast(textEff(ink, 0.70f, bg), bg) >= 4.5f,
            "浅色护读带 subtle 须 ≥4.5:1（实际 ${contrast(textEff(ink, 0.70f, bg), bg)}）",
        )
        val bgd = blend(yellow, darkSolid, GLASS_EMPTY_STATE_PLATE_ALPHA_DARK)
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
     * 设置页 WallpaperFade 照片态（plateau 0.72，叠加全局 scrim 顶/底 0.52）：
     * 折叠标题联合对比 ≥4.5:1（模型 ≈13）。常量值经源码钉防漂移。
     * 判别力注明（W137 C5）：数值断言对 plateau 本身不敏感（plateau=0 时下层 scrim
     * 单独已 6.40 ≥4.5）—— plateau 的防漂移由下方 contains 源码钉承担，本断言验证
     * 「联合路径达标」这一结果状态；tint alpha 对 card 断言同理（真实判别对象是 scrim）。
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
            // W137 C8：副标题（onGlassSubtle 0.70）同带判据。
            assertTrue(
                contrast(textEff(ink, 0.70f, bg2), bg2) >= 4.5f,
                "照片态副标题联合对比须 ≥4.5:1（$stripe 实际 ${contrast(textEff(ink, 0.70f, bg2), bg2)}）",
            )
        }
    }

    /** 源码形态钉：GlassWallpaper 照片分支必须画 scrim；GlassEmptyState 必须挂护读带；
     * 文字 alpha 与 GlassColorScheme 现值耦合（W137 C4：scheme 漂移必红）。 */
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
        assertTrue(
            indicators.contains("GLASS_EMPTY_STATE_PLATE_ALPHA_LIGHT = 0.78f") &&
                indicators.contains("GLASS_EMPTY_STATE_PLATE_ALPHA_DARK = 0.88f"),
            "护读带 alpha 常量漂移必须同笔改本判据（W137 Q1）",
        )
        val scheme = designSource("GlassColorScheme.kt")
        assertTrue(
            scheme.contains("onGlassMuted = Color(0xCC10121A)") &&
                scheme.contains("onGlassSubtle = Color(0xB310121A)") &&
                scheme.contains("onGlassMuted = Color(0xB3F4F5FA)") &&
                scheme.contains("onGlassSubtle = Color(0x80F4F5FA)"),
            "onGlass 文字 alpha 与本判据模型耦合，scheme 漂移必须同笔改（W137 C4）",
        )
    }
}
