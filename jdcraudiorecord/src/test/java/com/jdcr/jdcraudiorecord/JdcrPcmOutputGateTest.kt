package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.core.JdcrPcmOutputGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JdcrPcmOutputGateTest {

    @Test
    fun pause_invalidatesQueuedFrameAndResumeUsesNewGeneration() {
        val gate = JdcrPcmOutputGate()
        val beforePause = checkNotNull(gate.tokenOrNull())

        gate.pause()
        assertNull(gate.tokenOrNull())
        assertFalse(gate.accepts(beforePause))

        gate.resume()
        val afterResume = checkNotNull(gate.tokenOrNull())
        assertTrue(gate.accepts(afterResume))
        assertFalse(gate.accepts(beforePause))
    }
}
