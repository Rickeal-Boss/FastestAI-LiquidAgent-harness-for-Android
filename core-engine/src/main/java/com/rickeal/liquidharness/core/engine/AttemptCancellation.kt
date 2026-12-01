package com.rickeal.liquidharness.core.engine

/**
 * 一次网络尝试的取消闸。
 *
 * `RemoteLlmEngine.stop()` 过去只能关闭已拿到响应头的 `SseStream`；DNS / TLS /
 * 等待响应头期间 `activeStream` 仍是 null，停止按钮对在途 `Call` 无能为力。
 *
 * 本类把「创建 Call 时的 cancel 句柄」提前登记下来，并封住两个竞争窗口：
 * - stop 先发生、登记后发生 ⇒ 登记时立即 cancel，不让请求真的发出去；
 * - 登记先发生、stop 后发生 ⇒ stop 直接 cancel 当前 Call。
 *
 * 每次尝试开头 [reset]，使上一 attempt 的旧句柄不会误伤新 attempt。
 */
internal class AttemptCancellation {

    private val lock = Any()
    private var cancelAction: (() -> Unit)? = null
    private var stopped: Boolean = false

    fun reset() {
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
