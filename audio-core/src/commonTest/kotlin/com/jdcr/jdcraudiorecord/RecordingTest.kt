package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.*
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException
import com.jdcr.jdcraudiorecord.sink.stream.JdcrPcmCallbackSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState as State
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class RecordingTest {
    private val format = JdcrPcmFormat()
    private val info = JdcrRecordingInfo(format, format, 0, 0, 0)

    @Test fun pauseResumeAndReverseClose() = runTest {
        val events = mutableListOf<String>()
        fun output(key: String) = JdcrPcmCallbackSink({ events.add("+$key") }, { events.add("-$key") }) {
            events.add(key + it.sequence)
        }
        lateinit var recording: PcmRecording
        val source = PcmSource { sink ->
            flow {
                emit(shortArrayOf(1))
                assertTrue(recording.pause())
                assertFalse(recording.pause())
                emit(shortArrayOf(2))
                assertTrue(recording.resume())
                emit(shortArrayOf(3))
            }.recordTo(info, sink)
        }
        recording = PcmRecording(source, listOf(output("A"), output("B")))
        recording.run()
        assertEquals(listOf("+A", "+B", "A0", "B0", "A2", "B2", "-B", "-A"), events)
        assertEquals(State.Stopped, recording.state.value)
        assertFailsWith<IllegalStateException> { recording.run() }
    }

    @Test fun stopWaitsForClose() = runTest {
        var closed = false
        val recording = PcmRecording(PcmSource {
            flow<ShortArray> { awaitCancellation() }.recordTo(info, it)
        }, listOf(JdcrPcmCallbackSink(onCloseCallback = { check(it == null); closed = true }) {}))
        val task = launch { recording.run() }
        recording.state.first { it is State.Recording }
        recording.stopAndAwait()
        assertTrue(closed)
        task.join()
        assertEquals(State.Stopped, recording.state.value)
    }

    @Test fun stopReportsOutputFailureAfterReleasingDevice() = runTest {
        val events = mutableListOf<String>()
        val failure = IllegalStateException("file finalization failed")
        val recording = PcmRecording(PcmSource { sink ->
            try {
                flow<ShortArray> { awaitCancellation() }.recordTo(info, sink)
            } finally {
                events += "released"
            }
        }, listOf(
            JdcrPcmCallbackSink(onCloseCallback = { events += "closed" }) {},
            JdcrPcmCallbackSink(onCloseCallback = { throw failure }) {},
        ))
        val task = async { assertFailsWith<JdcrAudioRecordException.SinkFailed> { recording.run() } }
        recording.state.first { it is State.Recording }
        recording.stopAndAwait()
        assertEquals(listOf("closed", "released"), events)
        val reported = assertIs<State.Failed>(recording.state.value).cause
        assertSame(failure, reported.cause)
        assertSame(reported, task.await())
    }

    @Test fun cancellationClosesBeforeReturning() = runTest {
        var reason: Throwable? = null
        val recording = PcmRecording(PcmSource {
            flow<ShortArray> { awaitCancellation() }.recordTo(info, it)
        }, listOf(JdcrPcmCallbackSink(onCloseCallback = { reason = it }) {}))
        val task = launch { recording.run() }
        recording.state.first { it is State.Recording }
        task.cancelAndJoin()
        assertIs<CancellationException>(reason)
    }
}
