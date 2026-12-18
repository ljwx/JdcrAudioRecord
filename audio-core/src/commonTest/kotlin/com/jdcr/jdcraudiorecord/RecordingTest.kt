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

    @Test fun simultaneousStopsShareOneFinalization() = runTest {
        var closes = 0
        val recording = PcmRecording(PcmSource {
            flow<ShortArray> { awaitCancellation() }.recordTo(info, it)
        }, listOf(JdcrPcmCallbackSink(onCloseCallback = { closes++ }) {}))
        val result = async { recording.runResult() }
        recording.state.first { it is State.Recording }
        List(2) { async { recording.stopAndAwait() } }.awaitAll()
        assertEquals(1, closes)
        assertTrue(result.await().isSuccess)
        assertEquals(State.Stopped, recording.state.value)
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

    @Test fun runResultReportsSourceFailureWithoutCancellingCaller() = runTest {
        val failure = IllegalStateException("设备不可用")
        val recording = PcmRecording(PcmSource { throw failure }, emptyList())
        val cause = recording.runResult().exceptionOrNull()
        assertEquals(failure.message, assertIs<IllegalStateException>(cause).message)
        assertSame(cause, assertIs<State.Failed>(recording.state.value).cause)
        assertTrue(isActive)
        assertFailsWith<IllegalStateException> { recording.runResult() }
    }

    @Test fun runResultReportsFinalizationFailureAfterStop() = runTest {
        var released = false
        val failure = IllegalStateException("收尾失败")
        val recording = PcmRecording(PcmSource { sink ->
            try {
                flow<ShortArray> { awaitCancellation() }.recordTo(info, sink)
            } finally {
                released = true
            }
        }, listOf(JdcrPcmCallbackSink(onCloseCallback = { throw failure }) {}))
        val task = async { recording.runResult() }
        recording.state.first { it is State.Recording }
        recording.stopAndAwait()
        assertTrue(released)
        val cause = assertIs<State.Failed>(recording.state.value).cause
        assertSame(failure, cause.cause)
        assertSame(cause, task.await().exceptionOrNull())
    }

    @Test fun runResultPreservesSuccessCancellationAndFatalErrors() = runTest {
        assertTrue(PcmRecording(PcmSource {}, emptyList()).runResult().isSuccess)
        assertFailsWith<CancellationException> {
            PcmRecording(PcmSource { throw CancellationException("cancelled") }, emptyList()).runResult()
        }
        assertFailsWith<AssertionError> {
            PcmRecording(PcmSource { throw AssertionError() }, emptyList()).runResult()
        }
    }

    @Test fun runResultPropagatesFatalCloseErrorAfterCleanup() = runTest {
        var closed = false
        val recording = PcmRecording(PcmSource { emptyFlow<ShortArray>().recordTo(info, it) }, listOf(
            JdcrPcmCallbackSink(onCloseCallback = { closed = true }) {},
            JdcrPcmCallbackSink(onCloseCallback = { throw AssertionError("fatal") }) {},
        ))
        assertFailsWith<AssertionError> { recording.runResult() }
        assertTrue(closed)
    }

    @Test fun runResultPropagatesFatalCloseInEitherOrderAfterReleasingSource() = runTest {
        for (fatalFirst in listOf(false, true)) {
            val fatal = AssertionError("fatal")
            val ordinary = IllegalStateException("close")
            val events = mutableListOf<String>()
            fun output(name: String, failure: Throwable? = null) = JdcrPcmCallbackSink(onCloseCallback = {
                events += name
                if (failure != null) throw failure
            }) {}
            val recording = PcmRecording(PcmSource { sink ->
                try {
                    emptyFlow<ShortArray>().recordTo(info, sink)
                } finally {
                    events += "released"
                }
            }, listOf(
                output("A"),
                output("B", if (fatalFirst) ordinary else fatal),
                output("C", if (fatalFirst) fatal else ordinary),
            ))
            assertSame(fatal, assertFailsWith<AssertionError> { recording.runResult() })
            assertEquals(listOf("C", "B", "A", "released"), events)
            val failure = assertIs<State.Failed>(recording.state.value).cause
            assertSame(if (fatalFirst) fatal else ordinary, failure.cause)
            assertSame(if (fatalFirst) ordinary else fatal, failure.suppressedExceptions.single().cause)
        }
    }

    @Test fun runResultPropagatesFatalCloseAfterSourceFailure() = runTest {
        val fatal = AssertionError("fatal")
        val recording = PcmRecording(PcmSource { sink ->
            flow<ShortArray> { error("read") }.recordTo(info, sink)
        }, listOf(JdcrPcmCallbackSink(onCloseCallback = { throw fatal }) {}))
        assertSame(fatal, assertFailsWith<AssertionError> { recording.runResult() })
        assertEquals("read", assertIs<State.Failed>(recording.state.value).cause.message)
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
