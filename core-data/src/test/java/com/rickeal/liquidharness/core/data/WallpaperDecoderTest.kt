package com.rickeal.liquidharness.core.data

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * W135（探路件需求①）：自定义壁纸解码的纯逻辑判据。
 *
 * `WallpaperDecoder.decode` 依赖 Android `ContentResolver` / `BitmapFactory`（本仓无
 * Robolectric），端到端由真机行使；本类钉「降采样策略」与「源图封顶」两条纯逻辑不变量
 * —— 它们错了会表现为 OOM 或糊化，没有编译错误。
 *
 * W136 P3（外审变异实测盲区 m19/m20）：现场变异「接受被截断的 >32MB 源」与「解码异常
 * 改 throw」均判绿 —— 两条 fail-soft 护栏此前无判据。行为级不可 JVM 直测 ⇒ 源码形态钉
 * （同 [WallpaperWiringTest] 口径）：删护栏 / 改抛异常必红。
 */
class WallpaperDecoderTest {

    private fun readSource(vararg candidates: String): String {
        val source = candidates.map { File(it) }.firstOrNull { it.isFile }?.readText()
        assertNotNull(source, "源码不可达（已试 ${candidates.toList()}）—— 本钉子不得静默跳过")
        return source!!
    }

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

    @Test
    fun decodeFailSoftBranchesArePinnedInSource() {
        val source = readSource(
            "src/main/java/com/rickeal/liquidharness/core/data/WallpaperDecoder.kt",
            "../core-data/src/main/java/com/rickeal/liquidharness/core/data/WallpaperDecoder.kt",
        )
        // 护栏 1：源流打不开 ⇒ null（不是抛异常）。
        assertTrue(
            source.contains("?: return@withContext null"),
            "源流不可读必须 fail-soft 返回 null",
        )
        // 护栏 2（m19）：>32MB 被截断的源必须拒绝（fail-closed），不接受部分数据。
        assertTrue(
            source.contains("if (bounded.truncated) return@withContext null"),
            "截断源必须 fail-closed 返回 null（变异「接受截断源」必红）",
        )
        // 护栏 3：空字节 ⇒ null。
        assertTrue(
            source.contains("if (bytes.isEmpty()) return@withContext null"),
            "空源必须返回 null",
        )
        // 护栏 4（m20）：其余异常统一 catch → null（fail-soft）；CancellationException 单独放行。
        assertTrue(
            Regex("""catch \(t: Throwable\) \{\s*null\s*\}""").containsMatchIn(source),
            "解码异常必须 catch → null（变异「改 throw」必红）",
        )
        assertTrue(
            source.contains("catch (c: CancellationException) {") && source.contains("throw c"),
            "取消必须透传（不能被 fail-soft 吞掉）",
        )
        // W136 P3：死常量 FALLBACK_MAX_EDGE_PX 已删 —— 不许复活（无调用点的常量是假 API）。
        assertTrue(
            !source.contains("FALLBACK_MAX_EDGE_PX"),
            "FALLBACK_MAX_EDGE_PX 死常量已删，不得复活",
        )
    }
}
