package com.rickeal.liquidharness.core.data

import com.rickeal.liquidharness.core.agent.tool.ToolRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame

/**
 * B8 判据：工具页读到的注册表必须严格等于「当前会话」的，旧会话的不泄漏。
 *
 * 生产接线：`AppContainer.activeSession`（resolve = `SessionRegistry::forSession`）+
 * `SessionIdentityState` 在身份切换的同一单线程时刻 `container.activateSession(sid)`。
 * 接线侧在 JVM 上不可构造（`AppContainer` 要 Android `Context`），故本测直接钉
 * [ActiveSessionRegistry] 的契约 —— 接线修复行的语义就是下面的 `gate.activate(newSid)`：
 * 删掉它（或删掉 [ActiveSessionRegistry.activate] 里的赋值）⇒ 本测红。
 */
class ActiveSessionRegistryTest {

    /** 替身解析表：同 sid 恒同一实例（模拟 `SessionRegistry.forSession` 的缓存语义）。 */
    private class FakeRegistries {
        var counter = 0
        val served = mutableMapOf<String, Any>()
        val gate = ActiveSessionRegistry<Any>(resolve = { sid ->
            served.getOrPut(sid) { "registry-" + (++counter) + "@" + sid }
        })
    }

    /** 核心判据：切会话后工具页必须取到新会话的 registry，旧会话的不泄漏。 */
    @Test
    fun afterASessionSwitchTheToolsPageReadsTheNewSessionRegistry() {
        val f = FakeRegistries()
        f.gate.activate("s1")
        val oldRegistry = f.gate.current()
        assertSame(f.served["s1"], oldRegistry)

        // 会话切换：生产对应 SessionIdentityState.rotate / branch 里新增的
        // container.activateSession(identity.sandboxId) 那一行。
        f.gate.activate("s2")
        val newRegistry = f.gate.current()

        assertSame(f.served["s2"], newRegistry, "工具页必须取到新会话的 registry")
        assertNotSame(oldRegistry, newRegistry, "旧会话的 registry 不得泄漏到工具页")
        assertEquals("s2", f.gate.activeSandboxId)
    }

    /** 带 sid 取用（run / MCP 同步路径）之后，无参读口必须指向同一会话（既有语义不回退）。 */
    @Test
    fun forSessionKeepsTheNoArgReadOnTheSameSession() {
        val f = FakeRegistries()
        val viaSid = f.gate.forSession("s9")
        assertSame(f.served["s9"], viaSid)
        assertEquals("s9", f.gate.activeSandboxId)
        assertSame(viaSid, f.gate.current(), "带 sid 取用后，无参读口必须指向同一会话")
    }

    /** 读口必须**现取**：解析结果变化立即可见（不得缓存解析结果）。 */
    @Test
    fun currentResolvesFreshOnEveryRead() {
        val f = FakeRegistries()
        f.gate.activate("sa")
        val first = f.gate.current()
        assertSame(f.served["sa"], first)
        assertSame(f.served["sa"], f.gate.current())
        f.served["sa"] = "replacement"
        assertSame("replacement", f.gate.current(), "读口现取：解析表变化必须立即可见")
    }

    /** 会话层首次拨指针前必须落在 `default`（与旧 `activeSandboxId` 初值一致，行为不回退）。 */
    @Test
    fun defaultsToTheDefaultSandboxBeforeAnyActivation() {
        val resolved = mutableListOf<String>()
        val gate = ActiveSessionRegistry<String>(resolve = { resolved += it; "r" })
        gate.current()
        assertEquals(listOf("default"), resolved)
    }

    /** 解析侧组合真 [SessionRegistry]：sid 白名单在读时 fail-closed（写指针不校验、读必校验）。 */
    @Test
    fun theReadPathStaysFailClosedAgainstInvalidSandboxIds() {
        val registry = SessionRegistry(builder = { ToolRegistry() })
        val gate = ActiveSessionRegistry(registry::forSession)
        gate.activate("../evil")
        assertFailsWith<IllegalArgumentException> { gate.current() }
        gate.activate("valid-sid")
        assertNotNull(gate.current(), "合法 sid 仍正常解析")
        assertEquals(1, registry.size)
    }
}
