package com.rickeal.liquidharness.core.net

import java.io.InputStream

/** 有界读取结果。[truncated] = 源中仍有未读字节。 */
data class BoundedText(val text: String, val truncated: Boolean)

/**
 * 有界 UTF-8 读取（W77，外审 F-02）。
 *
 * 错误体与 MCP 响应过去用 `readBytes()` / `body.string()` 全量入内存后再截断：
 * 恶意或异常网关返回超大 body 时，内存峰值发生在截断**之前**，截断只是事后装饰。
 * 本实现最多读 [maxBytes] + 1 字节，用多读 1 字节判断是否真的超限。
 */
object BoundedRead {

    fun utf8(input: InputStream, maxBytes: Int): BoundedText {
        require(maxBytes >= 0) { "maxBytes must be non-negative" }
        // +1 只用于探测「还有后续」，不会把整个流读进来；maxBytes 为 Int.MAX 时退回上限。
        val cap = if (maxBytes == Int.MAX_VALUE) Int.MAX_VALUE else maxBytes + 1
        var out = ByteArray(minOf(cap, 8 * 1024))
        var total = 0
        while (total < cap) {
            if (total == out.size) {
                // Long 乘 2 后夹回 Int，避免极值 maxBytes 下溢出成负数。
                val grown = minOf(cap.toLong(), out.size.toLong() * 2L).toInt()
                out = out.copyOf(grown)
            }
            val read = input.read(out, total, out.size - total)
            if (read < 0) break
            total += read
        }
        val truncated = total > maxBytes
        val visible = minOf(total, maxBytes)
        return BoundedText(String(out, 0, visible, Charsets.UTF_8), truncated)
    }
}
