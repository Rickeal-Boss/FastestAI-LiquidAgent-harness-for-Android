package com.rickeal.liquidharness.core.engine

import kotlin.test.Test
import kotlin.test.assertEquals

/** 响应头到达前的取消闸：三个窗口各一条行为判据。 */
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
    fun resetStopsAnOldCancelFromAffectingTheNextAttempt() {
        val gate = AttemptCancellation()
        var oldCancels = 0
        var newCancels = 0
        gate.register { oldCancels += 1 }
        gate.cancel()

        gate.reset()
        gate.register { newCancels += 1 }
        gate.cancel()

        assertEquals(1, oldCancels)
        assertEquals(1, newCancels)
    }
}
