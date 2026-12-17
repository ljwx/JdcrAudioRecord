package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.core.AudioOutputs
import com.jdcr.jdcraudiorecord.data.*
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException.SinkFailed
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState as State
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select

/** 采集端按顺序调用 onOpen、onPcm、onClose，退出 capture 前释放设备。 */
fun interface PcmSource {
    suspend fun capture(sink: JdcrAudioSink)
}

/** 单次录音。页面通过 state 观察，不持有平台录音器。暂停只关闭输出，设备仍在采集。 */
class PcmRecording(private val source: PcmSource, sinks: List<JdcrAudioSink>) {
    private val output = AudioOutputs(sinks)
    private val status = MutableStateFlow<State>(State.Idle)
    val state = status.asStateFlow()
    private val stopped = CompletableDeferred<Unit>()
    private val stopSignal = CompletableDeferred<Unit>()

    private val input = object : JdcrAudioSink {
        var closeFailure: Throwable? = null
            private set

        override suspend fun onOpen(info: JdcrRecordingInfo) {
            output.onOpen(info)
            status.compareAndSet(State.Starting, State.Recording(info))
        }

        override suspend fun onPcm(frame: JdcrPcmFrame) {
            if (status.value is State.Recording) output.onPcm(frame)
        }

        override suspend fun onClose(cause: Throwable?) {
            status.value = State.Stopping
            val reason = if (cause is CancellationException && stopSignal.isCompleted) null else cause
            try {
                output.onClose(reason)
            } catch (error: Throwable) {
                // 主动停止时采集端可能把收尾错误附在取消异常上，等设备释放后再交给 run。
                closeFailure = error
                throw error
            }
        }
    }

    /** 兼容原调用方，录音或收尾失败时抛出终态中的异常。 */
    suspend fun run() {
        startOnce()
        record()
    }

    /** 清理完成后返回录音结果。重复启动仍是接入错误，外部取消继续传播。 */
    suspend fun runResult(): Result<Unit> {
        startOnce()
        return try {
            record()
            Result.success(Unit)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            // 关闭失败可能只是另一异常的附加信息，不能仅检查直接原因。
            output.fatalCloseError?.let { throw it }
            if (error is SinkFailed) (error.cause as? Error)?.let { throw it }
            Result.failure(error)
        }
    }

    private fun startOnce() {
        check(status.compareAndSet(State.Idle, State.Starting)) { "录音会话只能启动一次" }
    }

    private suspend fun record() {
        try {
            coroutineScope {
                val device = async { source.capture(input) }
                select<Unit> {
                    device.onAwait { }
                    stopSignal.onAwait { device.cancelAndJoin() }
                }
            }
            input.closeFailure?.let { throw it }
            status.value = State.Stopped
        } catch (cancel: CancellationException) {
            status.value = State.Stopped
            throw cancel
        } catch (error: Throwable) {
            status.value = State.Failed(error)
            throw error
        } finally {
            stopped.complete(Unit)
        }
    }

    fun pause(): Boolean {
        val active = status.value as? State.Recording ?: return false
        return status.compareAndSet(active, State.Paused(active.info))
    }

    fun resume(): Boolean {
        val paused = status.value as? State.Paused ?: return false
        return status.compareAndSet(paused, State.Recording(paused.info))
    }

    fun stop() {
        if (status.value == State.Idle) return
        status.update {
            when (it) {
                State.Starting, is State.Recording, is State.Paused -> State.Stopping
                else -> it
            }
        }
        stopSignal.complete(Unit)
    }

    suspend fun stopAndAwait() {
        if (status.value == State.Idle) return
        stop()
        stopped.await()
    }
}
