package com.rickeal.liquidharness.core.agent.loop

import com.rickeal.liquidharness.core.agent.AgentRequest
import com.rickeal.liquidharness.core.agent.engine.LlmEngine
import com.rickeal.liquidharness.core.agent.log.AgentLogStore
import com.rickeal.liquidharness.core.agent.policy.AgentPolicy
import com.rickeal.liquidharness.core.agent.tool.ToolRegistry
import com.rickeal.liquidharness.core.model.AgentEvent
import com.rickeal.liquidharness.core.model.ChatMessage
import com.rickeal.liquidharness.core.model.EngineCapabilities
import com.rickeal.liquidharness.core.model.EngineErrorKind
import com.rickeal.liquidharness.core.model.FinishReason
import com.rickeal.liquidharness.core.model.GenerationEvent
import com.rickeal.liquidharness.core.model.GenerationRequest
import com.rickeal.liquidharness.core.model.RemoteEndpoint
import com.rickeal.liquidharness.core.model.Role
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W9-08：内核级 400 `CONTEXT_OVERFLOW` 自愈。
 *
 * 四条判据各钉一条边界：
 *  - A1 未吐正文 + 可压缩 ⇒ 强制压缩一次后重发，成功即正常返回（用户看不到失败）；
 *  - A2 压缩一条都丢不掉 ⇒ **不重发**（无意义重发必再 400），直接失败；
 *  - A3 已吐正文 ⇒ 叠加禁令优先，不重发；
 *  - A4 连续两次 400 ⇒ 自愈每 run 只许一次，第二次落成失败（不许无限重发）。
 *
 * 用 `FakeEngine` 脚本化事件序列；`ContextBudget(summarizerFactory = null)` 关掉 L2 摘要
 * —— 摘要会额外调一次引擎，把 `generateCount` 与「请求条数」的判据污染成两件事。
 */
class GenerationRoundOverflowRecoveryTest {

    /** 记录每次请求的引擎（`FakeEngine` 只留最后一次，A1 要比两次的字符量）。 */
    private class RecordingEngine(scripts: List<List<GenerationEvent>>) : LlmEngine {
        private val delegate = FakeEngine(scripts = scripts)

        val requests = mutableListOf<GenerationRequest>()
        val generateCount: Int get() = delegate.generateCount

        override val endpointId: String get() = delegate.endpointId

        override suspend fun capabilities(): EngineCapabilities = delegate.capabilities()

        override fun generate(request: GenerationRequest): Flow<GenerationEvent> {
            requests += request
            return delegate.generate(request)
        }

        override suspend fun stop() = delegate.stop()
    }

    /** provider 判定的语义超窗：`retryable = false`（引擎侧已明写不重试）。 */
    private fun overflow() = GenerationEvent.Failed(
        kind = EngineErrorKind.CONTEXT_OVERFLOW,
        message = "maximum context length exceeded",
        retryable = false,
        evidenceTag = "frame:context_length_exceeded",
    )

    /** 12 条 × 5k 字符 ≈ 15k token：低于软预算 20 928（首轮不预压缩），高于强制目标。 */
    private fun longHistory(): List<ChatMessage> = (0 until 12).map { index ->
        ChatMessage(
            role = if (index % 2 == 0) Role.USER else Role.MODEL,
            text = "m" + index + " " + "x".repeat(5_000),
        )
    }

    /** 6 条 × 4k 字符 ≈ 6k token：**远低于**软预算 20 928（W5-02 形态：估算不超、实际超）。 */
    private fun shortHistory(): List<ChatMessage> = (0 until 6).map { index ->
        ChatMessage(
            role = if (index % 2 == 0) Role.USER else Role.MODEL,
            text = "s" + index + " " + "x".repeat(4_000),
        )
    }

    private fun context(
        engine: LlmEngine,
        events: MutableList<AgentEvent>,
        history: List<ChatMessage> = emptyList(),
        userInput: String = "hello",
    ): TurnContext {
        val request = AgentRequest(
            endpoint = RemoteEndpoint(id = "ep-1", name = "fake"),
            history = history,
            userInput = userInput,
        )
        return TurnContext(
            request = request,
            policy = AgentPolicy(),
            engine = engine,
            tools = ToolRegistry(),
            state = RunState.forRequest(request),
            emit = { events += it },
        )
    }

    private fun round(): GenerationRound =
        GenerationRound(backoff = {}, budget = ContextBudget(summarizerFactory = null))

    private fun requestChars(request: GenerationRequest): Int =
        request.messages.sumOf { it.text.length }

    @Test
    fun overflowWithoutOutputCompressesAndResendsOnce() {
        AgentLogStore.clear()
        val events = mutableListOf<AgentEvent>()
        val engine = RecordingEngine(
            listOf(listOf(overflow()), FakeEngine.textOnly("ok"))
        )
        val ctx = context(engine, events, history = longHistory())

        val outcome = runBlocking { round().run(ctx, "sys") }

        assertEquals(RoundOutcome.TextOnly(FinishReason.STOP), outcome)
        assertEquals("自愈必须恰好重发一次", 2, engine.generateCount)
        assertEquals(2, engine.requests.size)
        val first = requestChars(engine.requests[0])
        val second = requestChars(engine.requests[1])
        assertTrue("第二次请求必须明显更小: $first -> $second", second < first * 3 / 4)
        assertTrue(
            "重发前必须 emit Retrying: $events",
            events.any { it is AgentEvent.Retrying && it.reason == "context overflow: compressed" },
        )
        assertTrue("自愈成功不得对用户可见失败", events.none { it is AgentEvent.Failed })
        assertTrue(
            "强制压缩必须留下可机读账行",
            AgentLogStore.recent().any {
                it.level == AgentLogStore.Level.WARN && it.message.contains("overflow_forced_compress")
            },
        )
    }

    @Test
    fun uncompressibleHistoryIsNotResent() {
        AgentLogStore.clear()
        val events = mutableListOf<AgentEvent>()
        val engine = RecordingEngine(
            listOf(listOf(overflow()), FakeEngine.textOnly("must not be used"))
        )
        // 单条不可切的 USER 消息：压缩器连「保留最新一条」都装不下 ⇒ 无损放弃。
        val ctx = context(
            engine,
            events,
            history = listOf(ChatMessage(role = Role.USER, text = "y".repeat(70_000))),
            userInput = "",
        )

        val outcome = runBlocking { round().run(ctx, "sys") }

        assertEquals(RoundOutcome.Terminated, outcome)
        assertEquals("压缩无收益时不许重发", 1, engine.generateCount)
        assertEquals(1, events.filterIsInstance<AgentEvent.Failed>().size)
        assertTrue("不重发就不得有 Retrying", events.none { it is AgentEvent.Retrying })
        assertTrue(
            "独立摘要必须可机读（不与 engine:give-up 混淆）",
            AgentLogStore.recent().any {
                it.message.contains("run failed: context overflow not compressible")
            },
        )
    }

    @Test
    fun overflowAfterPartialOutputIsNotRetried() {
        AgentLogStore.clear()
        val events = mutableListOf<AgentEvent>()
        val engine = RecordingEngine(
            listOf(
                listOf(GenerationEvent.TextDelta("partial"), overflow()),
                FakeEngine.textOnly("must not be used"),
            )
        )
        val ctx = context(engine, events, history = longHistory())

        val outcome = runBlocking { round().run(ctx, "sys") }

        assertEquals(RoundOutcome.Terminated, outcome)
        assertEquals("已吐正文 ⇒ 叠加禁令优先，不重发", 1, engine.generateCount)
        assertEquals(1, events.filterIsInstance<AgentEvent.Failed>().size)
        assertTrue(events.none { it is AgentEvent.Retrying })
    }

    @Test
    fun overflowFarBelowBudgetStillCompressesAndResends() {
        AgentLogStore.clear()
        val events = mutableListOf<AgentEvent>()
        val engine = RecordingEngine(
            listOf(listOf(overflow()), FakeEngine.textOnly("ok"))
        )
        val ctx = context(engine, events, history = shortHistory())

        val outcome = runBlocking { round().run(ctx, "sys") }

        assertEquals(RoundOutcome.TextOnly(FinishReason.STOP), outcome)
        assertEquals(2, engine.generateCount)
        val first = requestChars(engine.requests[0])
        val second = requestChars(engine.requests[1])
        assertTrue("估算远低于软预算时也必须丢得掉: $first -> $second", second < first)
        assertTrue(events.none { it is AgentEvent.Failed })
    }

    @Test
    fun secondOverflowFailsInsteadOfLooping() {
        AgentLogStore.clear()
        val events = mutableListOf<AgentEvent>()
        val engine = RecordingEngine(
            listOf(listOf(overflow()), listOf(overflow()), FakeEngine.textOnly("must not be used"))
        )
        val ctx = context(engine, events, history = longHistory())

        val outcome = runBlocking { round().run(ctx, "sys") }

        assertEquals(RoundOutcome.Terminated, outcome)
        assertEquals("自愈只许一次：第二次 400 必须落成失败", 2, engine.generateCount)
        assertEquals(1, events.filterIsInstance<AgentEvent.Failed>().size)
        assertEquals(1, events.filterIsInstance<AgentEvent.Retrying>().size)
    }
}
