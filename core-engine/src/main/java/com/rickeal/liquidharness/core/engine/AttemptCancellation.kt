package com.rickeal.liquidharness.core.engine

/**
 * 一次 **run** 的取消闸（跨该 run 内的所有尝试）。
 *
 * `RemoteLlmEngine.stop()` 过去只能关闭已拿到响应头的 `SseStream`；DNS / TLS /
 * 等待响应头期间 `activeStream` 仍是 null，停止按钮对在途 `Call` 无能为力。
 *
 * 本类把「创建 Call 时的 cancel 句柄」提前登记下来，并封住三个竞争窗口：
 * - stop 早于登记 ⇒ 登记时立即 cancel，不让请求真的发出去；
 * - 登记早于 stop ⇒ stop 直接 cancel 当前 Call；
 * - stop 早于 flow 开始 collect ⇒ 取消态只在 run 起点复位，不会被 `generate()` 的
 *   flow 体抹掉。这一窗口由 `RemoteLlmEngine.beginRun()` 在 run 登记点调用而封住
 *   （W78 外审 P1-3：复位原先写在 flow 体首行，「run 已登记、flow 尚未 collect」之间
 *   到达的 stop 会被抹成「没停」）。
 *
 * [resetForNewRun] **只在一次 run 开始时调用一次**（由 `RemoteLlmEngine.beginRun()`
 * 触发），**重试不复位** —— 这样 stop 能跨重试生效：stop 之后的下一次尝试在登记时
 * 直接拿到「已停止」，不会在被掐断后又被重发一次。
 *
 * 「跨重试生效」由「retry 不复位 + register 见 stopped 立即 cancel」实现，目前**无独立行为
 * 判据**：既有 W77 preheader 用例只覆盖首次尝试（W78 外审 P2 登记）。
 */
internal class AttemptCancellation {

    private val lock = Any()
    private var cancelAction: (() -> Unit)? = null
    private var stopped: Boolean = false

    /** 一次 run 开始时清掉上一次 run 的取消态与句柄。重试路径**不得**调用。 */
    fun resetForNewRun() {
        synchronized(lock) {
            stopped = false
            cancelAction = null
        }
    }

    fun register(action: () -> Unit) {
        val invokeNow = synchronized(lock) {
            if (stopped) {
                true
            } else {
                cancelAction = action
                false
            }
        }
        if (invokeNow) action()
    }

    fun cancel() {
        val action = synchronized(lock) {
            stopped = true
            cancelAction.also { cancelAction = null }
        }
        action?.invoke()
    }
}
