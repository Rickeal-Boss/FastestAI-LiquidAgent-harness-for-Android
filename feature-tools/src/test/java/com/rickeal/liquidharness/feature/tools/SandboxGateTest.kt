package com.rickeal.liquidharness.feature.tools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

/**
 * W118 冷启沙箱文件页门闩判据（外审 P1 收口：W117 只修了工具页）。
 *
 * 生产接线：`AppNavHost` 的 `sandboxRoot = container::activeSandboxRootWhenReady`，
 * provider 内部 `awaitSettled()`（`ActiveSessionRegistry` 的 CompletableDeferred 门闩，
 * activate / settle 二者之一开闸）。`SandboxFilesViewModel` 在 JVM 上无法直接实例化
 *（`viewModelScope` 要 Android 主线程调度器 —— 本仓无 coroutines-test，同
 * `ContextLimitWritebackTest` 的既有裁决），故本测把「等门闩再取根」的接线契约抽成
 * 纯函数 [gatedSandboxRoot] 钉住：
 *
 *  - 门闩未开（gate 挂起）⇒ 取根回调 **0 次进入**（仿 ⑩ 式：判据必须能区分
 *    「没读到」与「读了 default」—— 前者是本修复的目标行为，后者是旧缺陷）；
 *  - 门闩开（activate）⇒ 取根回调恰 1 次、取到 resolve 的根。
 *
 * 生产同型接线在 `AppContainer.activeSandboxRootWhenReady`（先 `awaitSettled()` 再
 * `activeSandboxRoot()`）；删掉生产代码里的挂起等待 ⇒ 与本测的 [gatedSandboxRoot]
 * 形态分叉，接线走查（g5 真机正控）负责抓 —— JVM 侧钉的是契约语义本身。
 */
class SandboxGateTest {

    /**
     * 生产 `activeSandboxRootWhenReady` 的纯函数同型：先等门闩，再解析根。
     * （与 `AppContainer` 里的实现一字对应 —— `gate.await()` 后 `resolve()`。）
     */
    private suspend fun <T> gatedSandboxRoot(
        gate: CompletableDeferred<Unit>,
        resolve: () -> T,
    ): T {
        gate.await()
        return resolve()
    }

    /** 判别性负控：门闩未开时不得触 resolve（取根 0 次进入）。 */
    @Test
    fun gatedRootIsNotResolvedBeforeTheSessionGateOpens() {
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            var calls = 0
            val resolve = { calls++; File("sandbox-gated-resolved") }

            val waiter = launch {
                gatedSandboxRoot(gate, resolve)
            }
            repeat(4) { yield() }
            assertEquals(0, calls, "门闩未开时取根回调必须 0 次（不得读 default 根）")

            gate.complete(Unit)
            waiter.join()
            assertEquals(1, calls, "门闩开后取根回调必须恰 1 次")
        }
    }

    /** 正控：门闩先开 ⇒ 取根不挂起、恰 1 次、值正确。 */
    @Test
    fun rootIsResolvedImmediatelyWhenGateIsAlreadyOpen() {
        runBlocking {
            val gate = CompletableDeferred<Unit>()
            gate.complete(Unit)
            var calls = 0
            val expected = File("sandbox-open-gate")

            val root = gatedSandboxRoot(gate) { calls++; expected }

            assertEquals(1, calls, "取根回调必须恰 1 次")
            assertTrue(root === expected, "必须返回 resolve 的根（不换实例、不落兜底值）")
        }
    }
}
