package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.core.JdcrAudioSinkDispatcher
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class JdcrAudioSinkDispatcherTest {

    @Test
    fun failedOpen_closesManagedSinksOnceInReverseOrder() = runBlocking {
        val openError = IllegalStateException("打开失败")
        val closeOrder = mutableListOf<String>()
        val closeCauses = mutableListOf<Throwable?>()
        val openedSink = object : JdcrAudioSink {
            override suspend fun onPcm(frame: JdcrPcmFrame) = Unit

            override suspend fun onClose(cause: Throwable?) {
                closeOrder += "已打开Sink"
                closeCauses += cause
            }
        }
        val failedSink = object : JdcrAudioSink {
            override suspend fun onOpen(info: JdcrRecordingInfo) {
                throw openError
            }

            override suspend fun onPcm(frame: JdcrPcmFrame) = Unit

            override suspend fun onClose(cause: Throwable?) {
                closeOrder += "打开失败Sink"
                closeCauses += cause
            }
        }
        val dispatcher = JdcrAudioSinkDispatcher(listOf(openedSink, failedSink))

        val failure = try {
            dispatcher.open(recordingInfo())
            null
        } catch (error: Throwable) {
            error
        }

        assertTrue(failure is JdcrAudioRecordException.SinkFailed)
        assertEquals(listOf("打开失败Sink", "已打开Sink"), closeOrder)
        assertTrue(closeCauses.all { it === openError })

        dispatcher.close(failure)
        assertEquals(2, closeOrder.size)
    }

    @Test
    fun sinkCancellationWhileRecorderIsActive_isReportedAsSinkFailure() =
        runBlocking {
            val sink = object : JdcrAudioSink {
                override suspend fun onPcm(frame: JdcrPcmFrame) {
                    throw CancellationException("Sink 内部超时")
                }
            }
            val dispatcher = JdcrAudioSinkDispatcher(listOf(sink))
            dispatcher.open(recordingInfo())

            val failure = try {
                dispatcher.emit(pcmFrame())
                null
            } catch (error: Throwable) {
                error
            }

            assertTrue(failure is JdcrAudioRecordException.SinkFailed)
            dispatcher.close(failure)
        }

    @Test
    fun closeFailureWithoutTerminalCause_isReportedAsSinkFailure() = runBlocking {
        val closeError = IllegalStateException("关闭失败")
        val sink = object : JdcrAudioSink {
            override suspend fun onPcm(frame: JdcrPcmFrame) = Unit

            override suspend fun onClose(cause: Throwable?) {
                throw closeError
            }
        }
        val dispatcher = JdcrAudioSinkDispatcher(listOf(sink))
        dispatcher.open(recordingInfo())

        val failure = try {
            dispatcher.close(null)
            null
        } catch (error: Throwable) {
            error
        }

        assertTrue(failure is JdcrAudioRecordException.SinkFailed)
        assertSame(closeError, failure?.cause)
    }

    @Test
    fun closeThrowableWithTerminalCause_isAttachedAndRemainingSinksClose() = runBlocking {
        val terminalCause = IllegalStateException("录音失败")
        val closeError = AssertionError("关闭失败")
        var remainingSinkClosed = false
        val remainingSink = object : JdcrAudioSink {
            override suspend fun onPcm(frame: JdcrPcmFrame) = Unit

            override suspend fun onClose(cause: Throwable?) {
                remainingSinkClosed = true
            }
        }
        val failingSink = object : JdcrAudioSink {
            override suspend fun onPcm(frame: JdcrPcmFrame) = Unit

            override suspend fun onClose(cause: Throwable?) {
                throw closeError
            }
        }
        val dispatcher = JdcrAudioSinkDispatcher(
            listOf(remainingSink, failingSink),
        )
        dispatcher.open(recordingInfo())

        dispatcher.close(terminalCause)

        assertTrue(remainingSinkClosed)
        assertEquals(1, terminalCause.suppressed.size)
        val failure = terminalCause.suppressed.single()
        assertTrue(failure is JdcrAudioRecordException.SinkFailed)
        assertSame(closeError, failure.cause)
    }

    private fun recordingInfo(): JdcrRecordingInfo {
        val format = JdcrPcmFormat.Speech16kMono
        return JdcrRecordingInfo(
            requestedFormat = format,
            actualFormat = format,
            audioSource = 0,
            audioSessionId = 0,
            nativeBufferFrames = 320,
        )
    }

    private fun pcmFrame() = JdcrPcmFrame(
        samples = ShortArray(320),
        sequence = 0L,
        framePosition = 0L,
        presentationTimeUs = 0L,
    )
}
