package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.core.JdcrPcmOutputGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JdcrPcmOutputGateTest {

    @Test
    fun pause_invalidatesQueuedFrameAndResumeUsesNewGeneration() {
        val gate = JdcrPcmOutputGate()
        val beforePause = gate.token()

        gate.pause()
        assertFalse(gate.accepts(gate.token()))
        assertFalse(gate.accepts(beforePause))

        gate.resume()
        val afterResume = gate.token()
        assertTrue(gate.accepts(afterResume))
        assertFalse(gate.accepts(beforePause))
    }
}
