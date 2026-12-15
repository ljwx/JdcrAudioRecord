package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.stream.JdcrPcmCallbackSink
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class TimelineTest {
    @Test fun stereo() {
        val timeline = PcmTimeline(JdcrPcmFormat(16000, false))
        assertFailsWith<IllegalArgumentException> { timeline.next(ShortArray(1)) }
        assertEquals(0, timeline.next(ShortArray(640)).sequence)
        assertEquals(20000, timeline.next(ShortArray(2)).presentationTimeUs)
        assertEquals(2, timeline.packets)
    }

    @Test fun cleanup() = runTest {
        val format = JdcrPcmFormat()
        val info = JdcrRecordingInfo(format, format, 0, 0, 0)
        val failure = IllegalStateException("open")
        var closed = false
        val sink = JdcrPcmCallbackSink({ throw failure }, { closed = it === failure }) { error("unexpected") }
        assertSame(failure, assertFails { flowOf(shortArrayOf(1)).recordTo(info, sink) })
        assertTrue(closed)
    }
}
