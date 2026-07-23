package com.jdcr.jdcraudiorecord.core

import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class JdcrRecordingSession(
    private val config: JdcrAudioRecordConfig,
    sinks: List<JdcrAudioSink>,
) {
    private val stopRequested = AtomicBoolean(false)
    private val outputGate = JdcrPcmOutputGate()
    private val source = JdcrAudioRecordSource(config, stopRequested)
    private val sinkDispatcher = JdcrAudioSinkDispatcher(sinks)

    suspend fun run(onStarted: (JdcrRecordingInfo) -> Unit) {
        var terminalCause: Throwable? = null
        JdcrAudioRecordLog.i("开始录音流程")

        try {
            withContext(Dispatchers.IO) {
                val info = source.open() ?: return@withContext
                sinkDispatcher.open(info)
                if (stopRequested.get()) {
                    JdcrAudioRecordLog.i("有停止录音请求,直接结束")
                    return@withContext
                }
                onStarted(info)
                captureAndDispatch()
            }
        } catch (error: Throwable) {
            terminalCause = error
            throw error
        } finally {
            source.close()
            withContext(NonCancellable + Dispatchers.IO) {
                sinkDispatcher.close(terminalCause)
            }

            JdcrAudioRecordLog.i(
                when (terminalCause) {
                    null -> "录音会话已结束，资源清理流程已结束"
                    is CancellationException -> "录音会话已取消，资源清理流程已结束"
                    else -> "录音会话异常结束，资源清理流程已结束"
                },
            )
        }
    }

    fun pauseOutput() = outputGate.pause()

    fun resumeOutput() = outputGate.resume()

    fun requestStop() {
        source.requestStop()
    }

    private suspend fun captureAndDispatch() {
        JdcrAudioRecordLog.i("启动PCM数据采集")
        try {
            coroutineScope {
                val queue = Channel<PendingFrame>(config.queueCapacity)
                val captureJob = launch(Dispatchers.IO) {
                    while (isActive) {
                        val frame = source.readPacket() ?: break
                        if (!isActive) {
                            break
                        }

                        val outputToken = outputGate.tokenOrNull() ?: continue
                        val result = queue.trySend(PendingFrame(frame, outputToken))
                        if (result.isFailure) {
                            if (!isActive || stopRequested.get()) {
                                break
                            }
                            val message = "数据包采集队列已满,无法将数据包放入队列"
                            JdcrAudioRecordLog.w(message)
                            throw JdcrAudioRecordException.ConsumerTooSlow(
                                message,
                                config.queueCapacity
                            )
                        }
                    }
                }
                captureJob.invokeOnCompletion { cause ->
                    queue.close(cause)
                }

                try {
                    for (pending in queue) {
                        if (outputGate.accepts(pending.outputToken)) {
                            sinkDispatcher.emit(pending.frame)
                        }
                    }
                } finally {
                    JdcrAudioRecordLog.i("PCM投递循环已退出，开始停止采集任务并清理缓冲队列")
                    source.requestStop()
                    withContext(NonCancellable) {
                        captureJob.cancelAndJoin()
                    }
                    queue.cancel()
                }
            }
        } finally {
            JdcrAudioRecordLog.i("PCM采集循环已结束：共读取 ${source.packetsRead} 个PCM数据包")
        }
    }

    private data class PendingFrame(
        val frame: JdcrPcmFrame,
        val outputToken: Long,
    )

}

/** 暂停时递增代次，使队列中尚未消费的数据包立即失效。 */
internal class JdcrPcmOutputGate {
    private val generation = AtomicLong(0L)

    fun tokenOrNull(): Long? {
        val current = generation.get()
        return current.takeIf(::isEnabledGeneration)
    }

    fun accepts(token: Long): Boolean = generation.get() == token

    fun pause() {
        generation.incrementAndGet()
    }

    fun resume() {
        generation.incrementAndGet()
    }

    private fun isEnabledGeneration(value: Long): Boolean = value and 1L == 0L
}
