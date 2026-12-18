package com.rickeal.liquidharness.core.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * W135（探路件需求①）：自定义壁纸解码的纯逻辑判据。
 *
 * `WallpaperDecoder.decode` 依赖 Android `ContentResolver` / `BitmapFactory`（本仓无
 * Robolectric），端到端由真机行使；本类钉「降采样策略」与「源图封顶」两条纯逻辑不变量
 * —— 它们错了会表现为 OOM 或糊化，没有编译错误。
 */
class WallpaperDecoderTest {

    @Test
    fun sampleSizeHalvesUntilLongestEdgeFitsScreen() {
        // 4000×3000 @1080 屏：4000/2=2000>1080 ⇒ sample=2；4000/4=1000≤1080 ⇒ 4。
        assertEquals(4, WallpaperDecoder.sampleSize(4000, 3000, 1080))
        // 已不大于屏幕最长边：不降采样。
        assertEquals(1, WallpaperDecoder.sampleSize(1000, 800, 1080))
        // 3000×2000 @1080：3000/2=1500>1080 ⇒ 4。
        assertEquals(4, WallpaperDecoder.sampleSize(3000, 2000, 1080))
        // 退化 maxEdge ≤0 兜 1：至少 sample=1，不除零/不死循环。
        assertEquals(1, WallpaperDecoder.sampleSize(100, 100, 0))
        // 不变量：结果恒为 2 的幂，且降采样后最长边 ≤ maxEdge（若原图已更小则保持 1）。
        for ((w, h) in listOf(4000 to 3000, 1080 to 2400, 8000 to 6000, 1920 to 1080, 400 to 300)) {
            val s = WallpaperDecoder.sampleSize(w, h, 1080)
            assertTrue(s >= 1 && (s and (s - 1)) == 0, "sample 必须是 2 的幂（$w×$h ⇒ $s）")
            assertTrue(maxOf(w, h) / s <= 1080, "降采样后最长边必须 ≤ 屏幕最长边（$w×$h ⇒ $s）")
        }
    }

    @Test
    fun sourceCapMatchesAttachmentGuard() {
        // 与 AttachmentImporter 同一条 32MB 封顶（不另立第二套口径）。
        assertEquals(AttachmentImporter.MAX_SOURCE_BYTES, WallpaperDecoder.MAX_SOURCE_BYTES)
        assertTrue(WallpaperDecoder.MAX_SOURCE_BYTES <= 64 * 1024 * 1024, "源图读取上限必须有界")
    }
}
