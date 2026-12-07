package com.rickeal.liquidharness.core.data

import com.rickeal.liquidharness.core.agent.tool.ToolRegistry

/**
 * per-session 工具根缓存（canonical #4：切会话 = 换工具根）。
 *
 * ## 为什么必须缓存，不能每次 run 现造
 *
 * [ToolRegistry] 里挂着 MCP 动态注册的工具（会话首帧 `syncMcpTools` 下发）。每个 run
 * 现造一张空表等于把 MCP 工具面在每个新 run 里抹掉一次。更重要的是**同 [sandboxId] 必须是
 * 同一个实例**：分支链共享沙箱（`branch()` 沿用父 sid），工具面也就该共享 —— 否则父子
 * 两个对话对「同一批 MCP 工具」的启用态会分家。
 *
 * ## 隔离
 *
 * 不同 [sandboxId] 得到不同实例，且 [builder] 为每个 sid 建各自的文件根
 * （`sandboxes/<sid>/workspace`）—— 会话 A 的 `file_write` 永远不会落到会话 B 的目录。
 *
 * ## sid 白名单 fail-closed
 *
 * [sandboxId] 会拼进目录名，必须过 [SANDBOX_ID]：`[A-Za-z0-9_-]+`。`newId()` 产出 32 位
 * hex 必然合规；任何含 `/`、`\`、`..`、`%`、NUL 的 id 一律抛 [IllegalArgumentException]，
 * 且**在 builder 之前**抛 —— 不给「穿越到别的会话目录」留任何方言。
 *
 * ## 并发：为什么是锁而不是 `Mutex`
 *
 * [builder] 体内没有挂起点（`mkdirs()` / `getSystemService()` 都是阻塞调用），[forSession]
 * 因此**不是 suspend**。这一点由调用点钉死：`:app` 的 `container::toolRegistry` 绑定的是
 * `() -> ToolRegistry`，改成 suspend 会连带打断工具页 / 设置页的 MCP 同步。用 `synchronized`
 * 与 `Mutex` 对「无挂起点的临界区」语义等价，且不会把阻塞 IO 藏进挂起点。
 * 阻塞 IO 的责任在调用方：会话层只在 run 前置段取用（IO 段内）。
 */
class SessionRegistry(
    private val builder: (sandboxId: String) -> ToolRegistry,
) {

    /** 按插入序保留，便于诊断「这次进程里碰过哪些会话」。 */
    private val cache = LinkedHashMap<String, ToolRegistry>()

    /** @throws IllegalArgumentException sandboxId 不合白名单（fail-closed，不落目录、不调 builder）。 */
    fun forSession(sandboxId: String): ToolRegistry {
        require(SANDBOX_ID.matches(sandboxId)) { "invalid sandbox id" }
        // getOrPut 的 lambda 在锁内求值：并发首建只造一份，不存在「输家被丢弃」的重复构造。
        return synchronized(cache) { cache.getOrPut(sandboxId) { builder(sandboxId) } }
    }

    /** 已缓存的会话数（诊断与单测用）。 */
    val size: Int get() = synchronized(cache) { cache.size }

    private companion object {
        /** 与 [sandboxFilesFor] 同一白名单；两处字面量漂移会开出「校验过却被拼进别的目录」。 */
        val SANDBOX_ID = Regex("[A-Za-z0-9_-]+")
    }
}
