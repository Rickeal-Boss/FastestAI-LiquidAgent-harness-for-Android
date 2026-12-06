package com.rickeal.liquidharness.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * [ConversationIdentity] 与两个工厂的行为单测。
 *
 * 判据重点是**两个 id 的语义差异**：普通新对话两个 id 都换；分支只换 conversationId、
 * sandboxId 沿用 —— 这是「分支共享沙箱」的契约，错了会让分支对话读写另一个工作区。
 */
class ConversationIdTest {

    @Test
    fun newConversationGeneratesTwoDistinctIdsAndTimestamp() {
        val id = newConversation { 1_000L }

        assertEquals(1_000L, id.createdAtMillis)
        assertTrue(id.conversationId.isNotEmpty())
        assertTrue(id.sandboxId.isNotEmpty())
        assertNotEquals(id.conversationId, id.sandboxId, "两个 id 必须不同")
    }

    @Test
    fun newConversationIdsAreShapeValid() {
        val id = newConversation { 0L }
        // newId() 产出 32 位 hex（无连字符），可直接作文件名 / 沙箱目录名。
        assertEquals(32, id.conversationId.length)
        assertEquals(32, id.sandboxId.length)
        assertTrue(id.conversationId.all { it in '0'..'9' || it in 'a'..'f' })
        assertTrue(id.sandboxId.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun branchKeepsSandboxButNewConversationId() {
        val parent = newConversation { 100L }
        val child = branch(parent) { 200L }

        // 分支：conversationId 全新、sandboxId 沿用、时间戳更新。
        assertNotEquals(parent.conversationId, child.conversationId)
        assertEquals(parent.sandboxId, child.sandboxId, "分支必须沿用父 sandboxId")
        assertEquals(200L, child.createdAtMillis)
    }

    @Test
    fun branchChainSharesSameSandbox() {
        val root = newConversation { 1L }
        val b1 = branch(root) { 2L }
        val b2 = branch(b1) { 3L }

        assertEquals(root.sandboxId, b1.sandboxId)
        assertEquals(b1.sandboxId, b2.sandboxId, "同一分支链共享 sandboxId")
        assertNotEquals(root.conversationId, b2.conversationId)
    }

    @Test
    fun twoNewConversationsHaveDifferentSandboxes() {
        val a = newConversation { 1L }
        val b = newConversation { 1L }
        assertNotEquals(a.sandboxId, b.sandboxId, "普通新对话也换新沙箱")
    }
}