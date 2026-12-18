package com.rickeal.liquidharness.feature.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.rickeal.liquidharness.core.design.GlassSettingRow
import com.rickeal.liquidharness.core.design.LocalWallpaperImage

/**
 * W135（探路件需求①）：外观组「自定义壁纸」两行 —— 选图（SAF OpenDocument 选 image 类
 * MIME + takePersistableUriPermission）+ 恢复默认（仅已设置时显示）。
 *
 * 单一真值源 = DataStore（[wallpaperUri] 由 SettingsRoute collect 注入）；应用态由
 * [LocalWallpaperImage] 派生：非空 uri 且已解码 = 已应用，非空 uri 但当前为 null =
 * 解码失败 / 读取中（行内副标题如实提示，不静默）。
 */
@Composable
internal fun WallpaperRows(
    wallpaperUri: String,
    onPickWallpaper: (String) -> Unit,
    onClearWallpaper: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 持久读权限（重启后仍可读）；个别 provider 不支持持久授权时降级为当次可读。
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        onPickWallpaper(uri.toString())
    }
    val hasWallpaper = wallpaperUri.isNotBlank()
    val applied = LocalWallpaperImage.current != null
    val subtitle = when {
        !hasWallpaper -> stringResource(R.string.settings_wallpaper_default)
        applied -> stringResource(R.string.settings_wallpaper_applied)
        else -> stringResource(R.string.settings_wallpaper_failed)
    }
    Column(modifier = modifier) {
        GlassSettingRow(
            title = stringResource(R.string.settings_wallpaper_title),
            subtitle = subtitle,
            onClick = { launcher.launch(arrayOf("image/*")) },
        )
        if (hasWallpaper) {
            GlassSettingRow(
                title = stringResource(R.string.settings_wallpaper_reset),
                modifier = Modifier.padding(top = 8.dp),
                onClick = onClearWallpaper,
            )
        }
    }
}
