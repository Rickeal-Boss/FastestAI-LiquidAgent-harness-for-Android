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
import com.rickeal.liquidharness.core.design.LocalWallpaperImage
import com.rickeal.liquidharness.core.design.OverlayBlurState
import kotlin.math.max

/**
 * 应用导航壳入口：外壳之上、主题之内下发覆盖层模糊登记表（抽屉 / 对话框共用同一实例，
 * 消费者 draw 期读配色 ⇒ 留在主题内）。
 * W135：DataStore uri → [WallpaperDecoder] 降采样解码 → [LocalWallpaperImage]；空 uri
 * 或解码失败 = null（fail-soft 回落默认壁纸）。
 */
@Composable
fun HarnessApp(container: AppContainer) {
    val overlayBlurState = remember { OverlayBlurState() }
    val wallpaperUri by container.settings.wallpaperUri.collectAsStateWithLifecycle("")
    var wallpaper by remember { mutableStateOf<ImageBitmap?>(null) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val cfg = LocalConfiguration.current
    val maxEdgePx = with(density) { max(cfg.screenWidthDp, cfg.screenHeightDp).dp.toPx() }.toInt()
    LaunchedEffect(wallpaperUri, maxEdgePx) {
        wallpaper = if (wallpaperUri.isBlank()) {
            null
        } else {
            WallpaperDecoder.decode(context, wallpaperUri, maxEdgePx)?.asImageBitmap()
        }
    }
    CompositionLocalProvider(
        LocalOverlayBlurState provides overlayBlurState,
        LocalWallpaperImage provides wallpaper,
    ) {
        AppScaffold(container)
    }
}
