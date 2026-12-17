package com.jdcr.jdcraudiorecord.core

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class AudioOutputs(
    sinks: List<JdcrAudioSink>,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) : JdcrAudioSink {
    private val sinks = sinks.toList()
    private val sinksAttached = mutableListOf<JdcrAudioSink>()
    // 保留原有的异常聚合顺序，另记首个致命错误，供 runResult 在设备释放后传播。
    internal var fatalCloseError: Error? = null
        private set

    override suspend fun onOpen(info: JdcrRecordingInfo) {
        check(sinksAttached.isEmpty()) { "上一次输出尚未关闭" }
        fatalCloseError = null
        if (sinks.isEmpty()) {
            log("当前录音没有配置Sink，PCM数据不对外输出", null)
            return
        }

        log("开始初始化录音Sink：数量=${sinks.size}", null)
        for (sink in sinks) {
            val name = sink.name
            sinksAttached += sink
            try {
                sink.onOpen(info)
                log("Sink初始化完成：$name", null)
            } catch (error: Throwable) {
                val message = "Sink初始化失败"
                log("$message：$name", error)
                withContext(NonCancellable) {
                    onClose(error)
                }
                if (error !is Exception) {
                    throw error
                }
                propagateScopeCancellation(error)
                throw JdcrAudioRecordException.SinkFailed(message, name, error)
            }
        }
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        for (sink in sinksAttached) {
            try {
                sink.onPcm(frame)
            } catch (error: Exception) {
                propagateScopeCancellation(error)
                val name = sink.name
                val message = "Sink处理PCM失败"
                log("$message：$name", error)
                throw JdcrAudioRecordException.SinkFailed(message, name, error)
            }
        }
    }

    /** 逆序清理所有已接管的 Sink；单个 Sink 清理失败不影响其余 Sink。 */
    override suspend fun onClose(cause: Throwable?) {
        log("触发清理录音Sink：数量=${sinksAttached.size}", null)

        var closeFailure: Throwable? = null
        for (sink in sinksAttached.asReversed()) {
            val name = sink.name
            try {
                sink.onClose(cause)
            } catch (error: Throwable) {
                if (error is Error && fatalCloseError == null) fatalCloseError = error
                val message = "Sink清理失败"
                log("$message：$name", error)
                val wrapped = JdcrAudioRecordException.SinkFailed(message, name, error)
                val previous = closeFailure
                if (previous == null) {
                    closeFailure = wrapped
                } else {
                    previous.addSuppressed(wrapped)
                }
            }
        }
        sinksAttached.clear()

        closeFailure?.let { error ->
            if (cause == null) {
                throw error
            }
            cause.addSuppressed(error)
        }
    }

    private val JdcrAudioSink.name: String
        get() = this::class.simpleName ?: "AudioSink"

    private suspend fun propagateScopeCancellation(error: Exception) {
        if (error is CancellationException) {
            currentCoroutineContext().ensureActive()
        }
    }
}
