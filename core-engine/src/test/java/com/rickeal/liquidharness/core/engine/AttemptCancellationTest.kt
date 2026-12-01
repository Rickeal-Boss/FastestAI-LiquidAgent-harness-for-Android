package com.rickeal.liquidharness.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 响应头到达前的取消闸：三个窗口各一条行为判据。
 * 第三条钉的是「复位只发生在 run 起点」—— 它是第三窗口（stop 早于 collect）的前提。
 */
class AttemptCancellationTest {

    @Test
    fun cancelAfterRegistrationInvokesTheCallCanceller() {
        val gate = AttemptCancellation()
        var cancels = 0
        gate.register { cancels += 1 }

        gate.cancel()

        assertEquals(1, cancels)
    }

    @Test
    fun registrationAfterStopCancelsImmediately() {
        val gate = AttemptCancellation()
        gate.cancel()
        var cancels = 0

        gate.register { cancels += 1 }

        assertEquals(1, cancels)
    }

    @Test
    fun resetAtRunStartStopsAnOldCancelFromAffectingTheNextRun() {
        val gate = AttemptCancellation()
        var oldCancels = 0
        var newCancels = 0
        gate.register { oldCancels += 1 }
        gate.cancel()

        gate.resetForNewRun()
        gate.register { newCancels += 1 }
        gate.cancel()

        assertEquals(1, oldCancels)
        assertEquals(1, newCancels)
    }
}
