package com.rickeal.liquidharness.core.data

/**
 * B8：「当前会话」→ 工具表的严格解析器（canonical #4 的取用侧）。
 *
 * ## 为什么指针与建表必须拆开
 *
 * 会话切换跑在 `viewModelScope`（Main），建表却要 `mkdirs()` + `getSystemService()`（阻塞
 * IO）。切会话直接建表就是主线程 IO；把拨指针推迟到磁盘写（挂起）之后，「切完会话先开
 * 工具页」会读到上一会话的工具面 —— 这正是 B8 要堵的窗口。本类把动作拆成两半：
 *  - [activate]：一次 `@Volatile` 写，零 IO —— 会话层在**身份切换的同一单线程时刻**调用；
 *  - [current] / [forSession]：取用时才按指针解析（可能建表，调用方须在 IO 线程）。
 *
 * 严格性由此成立：拨指针与身份切换之间没有挂起点，工具页读到的 sid 永远等于已切换完成的
 * 当前身份，旧会话的表不会泄漏。sid 白名单在解析侧 fail-closed（`SessionRegistry.forSession`），
 * 指针本身不校验 —— 写坏只会在读时抛，不落目录。
 *
 * 泛型只为 JVM 判据（字符串替身）；生产装配只认 `ToolRegistry`。
 */
internal class ActiveSessionRegistry<T>(private val resolve: (sandboxId: String) -> T) {

    @Volatile private var active: String = DEFAULT_SANDBOX_ID

    /** 会话身份切换时拨指针（同步、非阻塞）。 */
    fun activate(sandboxId: String) {
        active = sandboxId
    }

    /** 带 sid 取用（run / MCP 同步路径，既有语义）：解析并顺手把指针拨到该 sid。 */
    fun forSession(sandboxId: String): T = resolve(sandboxId).also { active = sandboxId }

    /** 工具页读口：按当前指针**现取**，不缓存解析结果。 */
    fun current(): T = resolve(active)

    /** 当前会话沙箱 id（`activeSandboxRoot` 等指针读者共用）。 */
    val activeSandboxId: String get() = active

    companion object {
        /** 会话层首次拨指针前的兜底（与旧 `activeSandboxId` 初值一致）。 */
        const val DEFAULT_SANDBOX_ID: String = "default"
    }
}
