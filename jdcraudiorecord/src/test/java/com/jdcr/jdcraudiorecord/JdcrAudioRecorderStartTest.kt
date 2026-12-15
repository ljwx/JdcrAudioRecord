package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.state.JdcrRecordStartOutcome
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartResult
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class JdcrAudioRecorderStartTest {

    @Test
    fun startAndAwaitAfterRelease_returnsRejectedWithoutChangingState() = runBlocking {
        val recorder = JdcrAudioRecorder()
        recorder.destroy()

        val outcome = recorder.startAndAwait()

        assertSame(JdcrRecordStartOutcome.Rejected, outcome)
        assertSame(JdcrRecordingState.Destroyed, recorder.state.value)
    }

    @Test
    fun startAfterRelease_returnsFailureWithoutChangingState() {
        val recorder = JdcrAudioRecorder()
        recorder.destroy()

        val result = recorder.start()

        assertSame(JdcrRecordStartResult.Rejected, result)
        assertSame(JdcrRecordingState.Destroyed, recorder.state.value)
    }

    @Test
    fun duplicateStart_returnsFailure() {
        val recorder = JdcrAudioRecorder()
        try {
            val first = recorder.start()
            val second = recorder.start()

            assertSame(JdcrRecordStartResult.Accept, first)
            assertSame(JdcrRecordStartResult.Already, second)
        } finally {
            recorder.destroy()
        }
    }

    @Test
    fun concurrentStart_acceptsExactlyOneRequest() {
        val recorder = JdcrAudioRecorder()
        val threadCount = 16
        val ready = CountDownLatch(threadCount)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(threadCount)
        val results = Collections.synchronizedList(
            mutableListOf<JdcrRecordStartResult>(),
        )

        try {
            repeat(threadCount) {
                executor.execute {
                    ready.countDown()
                    start.await()
                    results += recorder.start()
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            executor.shutdown()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))

            assertEquals(
                1,
                results.count { it === JdcrRecordStartResult.Accept },
            )
            assertEquals(
                threadCount - 1,
                results.count { result ->
                    result === JdcrRecordStartResult.Already
                },
            )
        } finally {
            start.countDown()
            executor.shutdownNow()
            recorder.destroy()
        }
    }
}
