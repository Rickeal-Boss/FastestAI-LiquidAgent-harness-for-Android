package com.rickeal.liquidharness.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.rickeal.liquidharness.core.net.BoundedRead
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * W135（探路件需求①）：自定义壁纸解码（SAF uri → 降采样 [Bitmap]）。
 *
 * 复用 `AttachmentImporter` 的两条护栏：源图读取侧 [MAX_SOURCE_BYTES] 封顶（fail-closed，
 * 防误选超大文件 OOM）+ `inJustDecodeBounds` 量尺 + 2 的幂降采样。归一边取**屏幕物理
 * 最长边**（壁纸全屏铺满，不是附件的 1568 token 口径）。不读 EXIF；失败返回 null（
 * 调用方 fail-soft 回落默认壁纸，不静默崩溃）。
 */
object WallpaperDecoder {
    /** 源图读取上限：与附件导入同一 32MB 封顶（正常照片 2–4MB，远低于上限）。 */
    const val MAX_SOURCE_BYTES = 32 * 1024 * 1024

    /** 屏幕最长边不可用时的回退归一边（px）。 */
    const val FALLBACK_MAX_EDGE_PX = 2560

    /**
     * 2 的幂降采样：直到最长边 ≤ [maxEdgePx]。纯函数供 JVM 单测（WallpaperDecoderTest）。
     */
    internal fun sampleSize(width: Int, height: Int, maxEdgePx: Int): Int {
        if (maxEdgePx <= 0) return 1
        val edge = maxEdgePx.coerceAtLeast(1)
        var sample = 1
        val longest = maxOf(width, height)
        while (longest / sample > edge) sample *= 2
        return sample
    }

    /** 解码失败（不可读 / 非图 / 超限）返回 null —— 调用方回落默认壁纸。 */
    suspend fun decode(context: Context, uri: String, maxEdgePx: Int): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val parsed = Uri.parse(uri)
                val bounded = context.contentResolver.openInputStream(parsed)?.use { input ->
                    BoundedRead.bytes(input, MAX_SOURCE_BYTES)
                } ?: return@withContext null
                if (bounded.truncated) return@withContext null
                val bytes = bounded.data
                if (bytes.isEmpty()) return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                null
            }
        }
}
