package com.rickeal.liquidharness.core.model

import kotlinx.serialization.Serializable

/**
 * 会话身份：一次对话的稳定标识 + 它所属的沙箱。
 *
 * ## 两个 id 的语义不同（分支的关键）
 *
 * - [conversationId]：**每次新对话 / 分支都新生成** —— 对话历史按它分叉。
 * - [sandboxId]：**同一分支链共享** —— 分支出的对话仍读写同一个沙箱目录，
 *   文件工作区不因分支而分裂；只有「普通新对话」才连 sandboxId 一起换新。
 *
 * 派单卡原文：分支 = 新 conversationId + 同 sandboxId + 全新上下文。
 *
 * 纯契约：不依赖 Android、不依赖任何本仓模块（id 生成走 [newId]）。
 */
@Serializable
data class ConversationIdentity(
    val conversationId: String,
    val sandboxId: String,
    val createdAtMillis: Long,
)

/**
 * 普通新对话：conversationId 与 sandboxId **都新生成**（全新工作区）。
 *
 * [nowMillis] 可注入，便于 JVM 单测断言时间戳。
 */
fun newConversation(nowMillis: () -> Long = { System.currentTimeMillis() }): ConversationIdentity =
    ConversationIdentity(
        conversationId = newId(),
        sandboxId = newId(),
        createdAtMillis = nowMillis(),
    )

/**
 * 从 [from] 分支：新 conversationId、**沿用 from.sandboxId**、新时间戳。
 *
 * 语义 = 派单卡原文「新 conversationId + 同 sandboxId + 全新上下文」：
 * 分支对话与父对话共享沙箱文件，但对话历史独立、上下文全新。
 */
fun branch(from: ConversationIdentity, nowMillis: () -> Long = { System.currentTimeMillis() }): ConversationIdentity =
    ConversationIdentity(
        conversationId = newId(),
        sandboxId = from.sandboxId,
        createdAtMillis = nowMillis(),
    )