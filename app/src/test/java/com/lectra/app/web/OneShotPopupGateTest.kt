package com.lectra.app.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneShotPopupGateTest {
    @Test
    fun `not armed by default`() {
        assertFalse(OneShotPopupGate().consume(0))
    }

    @Test
    fun `armed gate allows exactly one popup`() {
        val gate = OneShotPopupGate(validityMillis = 1_000)
        gate.arm(100)
        assertTrue(gate.consume(500))
        assertFalse(gate.consume(600))
    }

    @Test
    fun `gate expires`() {
        val gate = OneShotPopupGate(validityMillis = 1_000)
        gate.arm(100)
        assertTrue(gate.isArmed(1_100))
        assertFalse(gate.consume(1_101))
    }

    @Test
    fun `disarm cancels authorization`() {
        val gate = OneShotPopupGate(validityMillis = 1_000)
        gate.arm(0)
        gate.disarm()
        assertFalse(gate.consume(1))
    }
}
