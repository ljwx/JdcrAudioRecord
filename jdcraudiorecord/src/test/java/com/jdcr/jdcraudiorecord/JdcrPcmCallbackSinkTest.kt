package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.stream.JdcrPcmCallbackSink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class JdcrPcmCallbackSinkTest {

    @Test
    fun callbacks_areForwardedInLifecycleOrder() = runBlocking {
        val info = recordingInfo()
        val frame = frame(sequence = 0L)
        val events = mutableListOf<String>()
        val sink = JdcrPcmCallbackSink(
            onOpenCallback = { actual ->
                assertSame(info, actual)
                events += "open"
            },
            onCloseCallback = { cause ->
                assertNull(cause)
                events += "close"
            },
            onPcmCallback = { actual ->
                assertSame(frame, actual)
                events += "pcm"
            },
        )

        sink.onOpen(info)
        sink.onPcm(frame)
        sink.onClose(null)

        assertEquals(listOf("open", "pcm", "close"), events)
    }

    private fun recordingInfo(): JdcrRecordingInfo {
        val format = JdcrPcmFormat.Speech16kMono
        return JdcrRecordingInfo(
            requestedFormat = format,
            actualFormat = format,
            audioSource = 0,
            audioSessionId = 0,
            nativeBufferFrames = format.sampleRate,
        )
    }

    private fun frame(sequence: Long) = JdcrPcmFrame(
        samples = shortArrayOf(sequence.toShort()),
        sequence = sequence,
        framePosition = sequence,
        presentationTimeUs = sequence,
    )
}
