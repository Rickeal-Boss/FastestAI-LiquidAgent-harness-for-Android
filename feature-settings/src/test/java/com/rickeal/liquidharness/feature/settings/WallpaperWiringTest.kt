package com.rickeal.liquidharness.feature.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * W135（探路件需求①②）：自定义壁纸与设置页负载优化的**接线形态**判据。
 *
 * 两条都是「代码写对了但没接上」会静默失效的形状：
 *  - 壁纸：根组合 provide 了 LocalWallpaperImage，但外壳兜底 GlassWallpaper 不透传 ⇒
 *    转场帧露默认壁纸；设置页不挂 WallpaperRows ⇒ 无入口；
 *  - W136 P2-2：解码窗口期不置 LocalWallpaperDecoding ⇒ 「读取中」被误报成失败；
 *  - W136 P2-1：WallpaperFade 照片态整体跳过 ⇒ W131 P1/P2 防叠印/防压字回归；
 *  - W136 P2-3：O1（frozen = !isScrollInProgress）已回退（零收益 + 静止期冻旧帧），
 *    负控钉防无代际方案时悄悄接回。
 */
class WallpaperWiringTest {

    private fun readSource(vararg candidates: String): String {
        val source = candidates.map { File(it) }.firstOrNull { it.isFile }?.readText()
        assertNotNull(source, "源码不可达（已试 ${candidates.toList()}）—— 本钉子不得静默跳过")
        return source!!
    }

    private fun appSource(relative: String): String =
        readSource("../app/$relative", "app/$relative")

    private fun settingsSource(relative: String): String =
        readSource(relative, "feature-settings/$relative")

    @Test
    fun harnessAppProvidesDecodedWallpaperImage() {
        val source = appSource("src/main/java/com/rickeal/liquidharness/ui/HarnessApp.kt")
        assertTrue(source.contains("LocalWallpaperImage provides wallpaper"), "根组合必须 provide LocalWallpaperImage")
        assertTrue(source.contains("WallpaperDecoder.decode("), "壁纸必须经 WallpaperDecoder 降采样解码")
        assertTrue(source.contains("container.settings.wallpaperUri"), "壁纸 uri 单一真值源 = DataStore")
        // W136 P2-2：解码窗口期必须区分「读取中 / 失败」；W137（三席复审 U3/Q2）：
        // decoding 改组合期派生态 —— 命令式置位在 uri 写盘帧与冷启动首帧各有一帧
        // 「失败」误报（hasWallpaper=true, decoding=false, applied=false 命中 failed）。
        assertTrue(
            source.contains("LocalWallpaperDecoding provides decoding"),
            "根组合必须 provide LocalWallpaperDecoding（否则读取中误报失败）",
        )
        assertTrue(
            source.contains("val decoding = wallpaperUri.isNotBlank() && decodedUri != wallpaperUri"),
            "decoding 必须为组合期派生态（decodedUri 落后于 uri 即读取中，无帧隙）",
        )
        assertFalse(
            source.contains("wallpaperDecoding"),
            "不得回退命令式 wallpaperDecoding 置位（W137 派生形态已消一帧闪现）",
        )
    }

    @Test
    fun appScaffoldFallbackWallpaperPassesBackgroundImage() {
        val source = appSource("src/main/java/com/rickeal/liquidharness/ui/AppScaffold.kt")
        assertTrue(
            source.contains("backgroundImage = LocalWallpaperImage.current"),
            "外壳兜底 GlassWallpaper 必须透传 backgroundImage（否则转场帧露默认壁纸）",
        )
    }

    @Test
    fun settingsScreenWiresWallpaperRowsAndPhotoFade() {
        val screen = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/SettingsScreen.kt")
        assertTrue(screen.contains("WallpaperRows("), "外观组必须挂 WallpaperRows 入口")
        // W136 P2-1：照片态不再整体跳过（跳过 = W131 P1/P2 回归）⇒ 钉 plateau 常量 + 无早退。
        assertFalse(
            screen.contains("if (LocalWallpaperImage.current != null) return"),
            "WallpaperFade 不得恢复照片态整体跳过（防叠印/防压字回归）",
        )
        assertTrue(
            screen.contains("WALLPAPER_FADE_PHOTO_ALPHA"),
            "照片态渐隐必须走半透明 plateau（实底带压照片的代价由透明度换掉）",
        )
        val route = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/SettingsRoute.kt")
        assertTrue(
            route.contains("container.settings.wallpaperUri.collectAsStateWithLifecycle("),
            "SettingsRoute 必须从 DataStore 回显壁纸 uri",
        )
        assertTrue(route.contains("onPickWallpaper = viewModel::setWallpaperUri"), "选图回调必须接写盘")
        val rows = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/WallpaperRows.kt")
        assertTrue(rows.contains("takePersistableUriPermission("), "SAF 选图必须申请持久读权限")
        assertTrue(rows.contains("ActivityResultContracts.OpenDocument()"), "必须走 SAF OpenDocument（零权限弹窗）")
        assertTrue(
            rows.contains("wallpaperSubtitleRes("),
            "副标题必须走四态纯函数（W136 P2-2：读取中 ≠ 失败）",
        )
        // W137（三席复审 U4）：换图 / 恢复默认必须释放旧持久授权（系统 128/512 上限，
        // 只取不还 → 耗尽后重启静默失效且无法自愈）。
        assertTrue(
            rows.contains("releasePersistableUriPermission("),
            "旧 uri 持久授权必须释放（防授权累积耗尽）",
        )
    }

    /** W136 P2-3 负控：O1 已回退 —— 无内容代际方案不得悄悄接回 frozen（静止期冻旧帧）。 */
    @Test
    fun settingsScreenDoesNotReintroduceFrozenWithoutGenerationKey() {
        val screen = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/SettingsScreen.kt")
        assertFalse(
            screen.contains("frozen = !scrollState.isScrollInProgress"),
            "O1 已回退：frozen 接线不得在无内容代际失效方案时回归（W135 P2-A 静止期冻旧帧）",
        )
        val veil = readSource(
            "../core-design-liquid/src/main/java/com/rickeal/liquidharness/core/design/liquid/effects/ProgressiveVeil.kt",
            "core-design-liquid/src/main/java/com/rickeal/liquidharness/core/design/liquid/effects/ProgressiveVeil.kt",
        )
        assertTrue(
            veil.contains("重放帧的失效条件只有尺寸变化"),
            "ProgressiveVeil KDoc 必须如实记载 frozen 的旧帧风险（W136 订正）",
        )
    }

    /** W136 P2-2：副标题四态状态机（默认 / 读取中 / 已应用 / 失败），行为级纯函数判据。 */
    @Test
    fun wallpaperSubtitleStateMachineCoversAllFourStates() {
        assertEquals(
            R.string.settings_wallpaper_default,
            wallpaperSubtitleRes(hasWallpaper = false, decoding = false, applied = false),
            "无壁纸 ⇒ 默认文案",
        )
        assertEquals(
            R.string.settings_wallpaper_reading,
            wallpaperSubtitleRes(hasWallpaper = true, decoding = true, applied = false),
            "uri 已写盘、解码进行中 ⇒ 读取中（不得误报失败）",
        )
        assertEquals(
            R.string.settings_wallpaper_applied,
            wallpaperSubtitleRes(hasWallpaper = true, decoding = false, applied = true),
            "解码完成 ⇒ 已应用",
        )
        assertEquals(
            R.string.settings_wallpaper_failed,
            wallpaperSubtitleRes(hasWallpaper = true, decoding = false, applied = false),
            "解码结束仍无位图 ⇒ 失败",
        )
        // 读取中优先于 applied（解码新图期间不闪「已应用」）。
        assertEquals(
            R.string.settings_wallpaper_reading,
            wallpaperSubtitleRes(hasWallpaper = true, decoding = true, applied = true),
            "decoding 优先级高于 applied",
        )
    }
}
