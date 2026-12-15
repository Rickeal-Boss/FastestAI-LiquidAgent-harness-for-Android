package com.rickeal.liquidharness.core.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * vibrancy 的饱和度系数（页签域）。
 * 与 `LiquidGlassModifier` 的同名常量同一取值：Kyant0 默认 1.5，但我们的壁纸是
 * 浅色渐变 + 光斑（不是照片），1.5 会把浅色推成荧光色。降到 1.22 —— 提鲜但不失真。
 *
 * ⚠️ 刻意**改名** `TabVibrancySaturation` 而非沿用 `VibrancySaturation`：
 * `LiquidGlassModifier.kt:47` 的 KDoc 明言「同包再声明一份 internal 同名常量会直接
 * 编译冲突」（该文件持 private 版）。拆分后页签两处（面板/回显）消费同一份，
 * internal + 改名 = 单一来源且不撞名。两处取值须保持同源（1.22f）。
 */
internal const val TabVibrancySaturation = 1.22f

/**
 * 页签几何的**单一来源**（Wave 10 Phase 2d 纠正轮）。
 *
 * ⚠️ 前三个量在**布局**（玻璃条 / 回显行 / 胶囊的 `.height()`、`.padding()`）与
 * **起手门禁**（`canStartDrag` 的 x / y 判据）两处使用。若各写一份字面量，改一处忘
 * 另一处会让门禁**静默错位**（不报错、行为错）—— 必须共用这里的常量。
 *  · [TabBarHeight]：玻璃条（第 1 层）高，也是**静态手势宿主的纵向范围**。
 *  · [TabCapsuleHeight]：胶囊（第 3 层）高，也是回显行（第 2 层）高。
 *  · [TabPad]：左右内边距 —— 胶囊格相对容器左右各内缩这么多，也是
 *    `tabWidth` 计算里那个"两侧共 2×"的来源。
 *  · [TabPressedHeight]：胶囊按下时的高度；`pressedScale` 由它与 [TabCapsuleHeight]
 *    求比值 —— 改胶囊高时按压比例自动跟随，不留"分母与胶囊高脱钩"的第二份来源。
 *
 * W2U-2 拆分：常量从 LiquidBottomTabs.kt 迁入本文件（几何单一来源随件走），
 * 可见性 private → internal（拖拽宿主 / 四层渲染两处消费）。
 */
internal val TabBarHeight = 64.dp
internal val TabCapsuleHeight = 56.dp
internal val TabPad = 4.dp

/** 胶囊按下时的高度 —— Kyant0 BottomTabs 实测值（56dp → 78dp）。 */
internal val TabPressedHeight = 78.dp

/**
 * 单个页签的声明式描述。图标 + 文本，由调用方（app 模块）从自己的导航模型映射而来
 * （`:core-design` 不依赖任何导航库，见架构 §1.4）。
 */
@Immutable
data class TabSpec(
    val label: String,
    val icon: ImageVector,
)

/**
 * 页签内容的按压缩放下发通道，由主组件按 [DampedDragAnimation.pressProgress] 驱动。
 *
 * 入参是该页签**是否参与注册缩放**（scaleWithPress；2026-09-26 二次收紧：从
 * "是否处于选中/高亮格"改为"真选中格且胶囊压在其上"——回显行调用点恒传 true，
 * 可见行只有选中格在胶囊下时为 true）。
 *
 * ## 注册原理（为什么可见行选中格也要缩放）
 *
 * 按压态的折射采样存在**复合放大**：回显行（第 2 层）按 `lerp(1f, 1.2f, p)` 缩放，
 * 胶囊（第 3 层）layerBlock 的 scaleY = `1 + (78/56 − 1)·p = 1 + 0.3929p`，
 * 两者相乘 = 折射采样复合放大（p=0.4 时 ≈1.25x）。胶囊表面极透
 *（onDrawSurface 只压白 0.10 / 黑 0.03 的薄对比色），第 1 层可见行的真实内容会从
 * 胶囊下透出 ⇒ 同一个选中图标出现"折射拷贝大、真实内容小"两份（真机报告的双影）。
 * 让可见行**选中格**（仅当胶囊压在其上）以同一 compound
 *（`lerp(1f, 1.2f, p) × scaleY`）缩放注册，两份拷贝逐帧对齐，双影消失。
 *
 *  - **其余格恒 1f（2026-09-26 真机裁定）**：拖动经过未选中格时可见行**不缩放**
 *    ——黑色图标/文字永远保持相同的大小与位置；折射蓝拷贝与真实内容的瞬时错位
 *    是上游同款观感（上游可见行从不缩放），不是缺陷。此前"selected = highlightIndex"
 *    的宽条件会让拖动经过的深色格被 compound 放大 ~1.25x（真机录屏 22:55 实锤）。
 *  - **p→1 裁剪边界残余错位（申报）**：两行的 `.clip(Capsule)` 都在 graphicsLayer
 *    **之前** ⇒ 缩放被未缩放的胶囊边界裁剪；可见格是 56dp 边界，折射拷贝等效
 *    ~78dp 边界，p→1 时两份内容在边界处有残余错位（按压鼓包最大时刻）。
 *  - 可见行刻意**不含** velocity 各向异性项（那是胶囊 layerBlock 里额外的乘除）：
 *    双影只在按压（含点住）时可见，拖动期注册无意义。
 */
internal val LocalLiquidBottomTabScale = LocalPressScaleRegistration
