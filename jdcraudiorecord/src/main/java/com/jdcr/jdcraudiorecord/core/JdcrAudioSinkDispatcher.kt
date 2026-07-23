package com.jdcr.jdcraudiorecord.core

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class JdcrAudioSinkDispatcher(sinks: List<JdcrAudioSink>) {
    private val sinks = sinks.toList()
    private val sinksAttached = mutableListOf<JdcrAudioSink>()

    suspend fun open(info: JdcrRecordingInfo) {
        if (sinks.isEmpty()) {
            JdcrAudioRecordLog.w("当前录音没有配置Sink，PCM数据不对外输出")
            return
        }

        JdcrAudioRecordLog.i("开始初始化录音Sink：数量=${sinks.size}")
        for (sink in sinks) {
            val name = sink.name
            sinksAttached += sink
            try {
                sink.onOpen(info)
                JdcrAudioRecordLog.i("Sink初始化完成：$name")
            } catch (error: Throwable) {
                val message = "Sink初始化失败"
                JdcrAudioRecordLog.e("$message：$name", error)
                withContext(NonCancellable) {
                    close(error)
                }
                if (error !is Exception) {
                    throw error
                }
                propagateScopeCancellation(error)
                throw JdcrAudioRecordException.SinkFailed(message, name, error)
            }
        }
    }

    suspend fun emit(frame: JdcrPcmFrame) {
        for (sink in sinksAttached) {
            try {
                sink.onPcm(frame)
            } catch (error: Exception) {
                propagateScopeCancellation(error)
                val name = sink.name
                val message = "Sink处理PCM失败"
                JdcrAudioRecordLog.e("$message：$name", error)
                throw JdcrAudioRecordException.SinkFailed(message, name, error)
            }
        }
    }

    /** 逆序清理所有已接管的 Sink；单个 Sink 清理失败不影响其余 Sink。 */
    suspend fun close(cause: Throwable?) {
        JdcrAudioRecordLog.i("触发清理录音Sink：数量=${sinksAttached.size}")

        var closeFailure: Throwable? = null
        for (sink in sinksAttached.asReversed()) {
            val name = sink.name
            try {
                sink.onClose(cause)
            } catch (error: Throwable) {
                val message = "Sink清理失败"
                JdcrAudioRecordLog.e("$message：$name", error)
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
        get() = javaClass.simpleName.ifBlank { javaClass.name }

    private suspend fun propagateScopeCancellation(error: Exception) {
        if (error is CancellationException) {
            currentCoroutineContext().ensureActive()
        }
    }
}
