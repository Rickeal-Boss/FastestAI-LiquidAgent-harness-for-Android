package com.rickeal.liquidharness.core.net

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 错误体 / MCP 响应的读取上限：限制必须在读取侧生效。 */
class BoundedReadTest {

    @Test
    fun readsAtMostTheLimitPlusOneByteToDetectOverflow() {
        val input = ByteArrayInputStream("0123456789".toByteArray())
        var bytesRead = 0
        val counting = object : java.io.InputStream() {
            override fun read(): Int = input.read().also { if (it >= 0) bytesRead += 1 }
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                input.read(b, off, len).also { if (it > 0) bytesRead += it }
        }

        val result = BoundedRead.utf8(counting, 4)

        assertEquals("0123", result.text)
        assertTrue(result.truncated)
        assertEquals(5, bytesRead)
    }

    @Test
    fun shortBodyIsNotMarkedTruncated() {
        val result = BoundedRead.utf8(ByteArrayInputStream("ok".toByteArray()), 8)
        assertEquals("ok", result.text)
        assertFalse(result.truncated)
    }
}
