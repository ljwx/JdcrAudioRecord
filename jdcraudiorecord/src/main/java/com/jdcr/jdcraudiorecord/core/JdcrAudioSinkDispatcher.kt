package com.jdcr.jdcraudiorecord.core

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog

/** 兼容旧 Android 字节码，输出顺序和异常规则只在共享层实现。 */
internal class JdcrAudioSinkDispatcher(sinks: List<JdcrAudioSink>) {
    private val outputs = AudioOutputs(sinks) { message, error ->
        if (error == null) JdcrAudioRecordLog.i(message) else JdcrAudioRecordLog.e(message, error)
    }

    suspend fun open(info: JdcrRecordingInfo) = outputs.onOpen(info)
    suspend fun emit(frame: JdcrPcmFrame) = outputs.onPcm(frame)
    suspend fun close(cause: Throwable?) = outputs.onClose(cause)
}
