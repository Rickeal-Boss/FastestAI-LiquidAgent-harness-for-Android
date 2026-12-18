package com.rickeal.liquidharness.feature.settings

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * W135（探路件需求①②）：自定义壁纸与设置页负载优化的**接线形态**判据。
 *
 * 两条都是「代码写对了但没接上」会静默失效的形状：
 *  - 壁纸：根组合 provide 了 LocalWallpaperImage，但外壳兜底 GlassWallpaper 不透传 ⇒
 *    转场帧露默认壁纸；设置页不挂 WallpaperRows ⇒ 无入口；
 *  - 负载 O1：ProgressiveVeil 的 frozen 参数存在但宿主不传 ⇒ 静止帧仍逐帧重录。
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
    fun settingsScreenWiresWallpaperRowsAndFrozenVeil() {
        val screen = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/SettingsScreen.kt")
        assertTrue(screen.contains("WallpaperRows("), "外观组必须挂 WallpaperRows 入口")
        assertTrue(
            screen.contains("frozen = !scrollState.isScrollInProgress"),
            "O1：非滚动期必须传 frozen=true（静止帧缓存模糊，滚动中照常录制）",
        )
        assertTrue(screen.contains("frozen = frozen"), "SettingsHeader 必须把 frozen 透传给 ProgressiveVeil")
        val route = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/SettingsRoute.kt")
        assertTrue(
            route.contains("container.settings.wallpaperUri.collectAsStateWithLifecycle("),
            "SettingsRoute 必须从 DataStore 回显壁纸 uri",
        )
        assertTrue(route.contains("onPickWallpaper = viewModel::setWallpaperUri"), "选图回调必须接写盘")
        val rows = settingsSource("src/main/java/com/rickeal/liquidharness/feature/settings/WallpaperRows.kt")
        assertTrue(rows.contains("takePersistableUriPermission("), "SAF 选图必须申请持久读权限")
        assertTrue(rows.contains("ActivityResultContracts.OpenDocument()"), "必须走 SAF OpenDocument（零权限弹窗）")
    }
}
