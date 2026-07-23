package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.sink.JdcrVolumeSink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JdcrVolumeSinkTest {

    @Test
    fun silence_mapsToZero() = runBlocking {
        var normalized = -1f
        val sink = JdcrVolumeSink { _, value -> normalized = value }

        sink.onPcm(frame(ShortArray(320)))

        assertEquals(0f, normalized)
    }

    @Test
    fun fullScaleSignal_mapsCloseToOne() = runBlocking {
        var normalized = 0f
        val sink = JdcrVolumeSink { _, value -> normalized = value }

        sink.onPcm(frame(ShortArray(320) { Short.MAX_VALUE }))

        assertTrue(normalized > 0.99f)
    }

    @Test
    fun infiniteMinimumDb_isRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            JdcrVolumeSink(Double.NEGATIVE_INFINITY) { _, _ -> }
        }
    }

    private fun frame(samples: ShortArray) = JdcrPcmFrame(
        samples = samples,
        sequence = 0L,
        framePosition = 0L,
        presentationTimeUs = 0L,
    )
}
