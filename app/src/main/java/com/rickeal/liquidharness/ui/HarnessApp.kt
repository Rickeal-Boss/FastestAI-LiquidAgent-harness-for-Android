package com.rickeal.liquidharness.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rickeal.liquidharness.core.data.AppContainer
import com.rickeal.liquidharness.core.data.WallpaperDecoder
import com.rickeal.liquidharness.core.design.LocalOverlayBlurState
import com.rickeal.liquidharness.core.design.LocalWallpaperDecoding
import com.rickeal.liquidharness.core.design.LocalWallpaperImage
import com.rickeal.liquidharness.core.design.OverlayBlurState
import kotlin.math.max

/** 应用导航壳：主题内下发覆盖层模糊登记表（抽屉/对话框共用，draw 期读配色）。W135：
 * DataStore uri → [WallpaperDecoder] 解码 → [LocalWallpaperImage]（空 uri/失败 = null，
 * fail-soft 回落默认）。W136 P2-2：解码窗口期置 [LocalWallpaperDecoding] = true ——
 * 消费方据此区分「读取中 / 失败」，不再把未就绪误报成失败。 */
@Composable
fun HarnessApp(container: AppContainer) {
    val overlayBlurState = remember { OverlayBlurState() }
    val wallpaperUri by container.settings.wallpaperUri.collectAsStateWithLifecycle("")
    var wallpaper by remember { mutableStateOf<ImageBitmap?>(null) }
    var wallpaperDecoding by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val cfg = LocalConfiguration.current
    val maxEdgePx = with(density) { max(cfg.screenWidthDp, cfg.screenHeightDp).dp.toPx() }.toInt()
    LaunchedEffect(wallpaperUri, maxEdgePx) {
        wallpaperDecoding = wallpaperUri.isNotBlank()
        wallpaper = if (wallpaperUri.isBlank()) null
        else WallpaperDecoder.decode(context, wallpaperUri, maxEdgePx)?.asImageBitmap()
        wallpaperDecoding = false
    }
    CompositionLocalProvider(
        LocalOverlayBlurState provides overlayBlurState,
        LocalWallpaperImage provides wallpaper,
        LocalWallpaperDecoding provides wallpaperDecoding,
    ) {
        AppScaffold(container)
    }
}
