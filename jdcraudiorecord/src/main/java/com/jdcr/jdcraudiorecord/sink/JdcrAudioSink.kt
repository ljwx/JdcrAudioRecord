package com.jdcr.jdcraudiorecord.sink

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo

/**
 * PCM 消费端。同一数据包会按配置顺序依次交给所有 Sink。
 *
 * 方法运行在录音消费协程中，耗时过长会触发采集队列保护。
 * 同一个 Sink 实例可能经历多轮录音，每轮都必须能够重新打开。
 * 每次 [onOpen] 调用都会对应一次 [onClose]；[onOpen] 抛出异常时，[onClose] 会收到
 * 该异常，并负责清理尚未完整打开的资源。
 */
interface JdcrAudioSink {

    suspend fun onOpen(info: JdcrRecordingInfo) = Unit

    suspend fun onPcm(frame: JdcrPcmFrame)

    suspend fun onClose(cause: Throwable?) = Unit
}

internal fun Throwable?.appendFailure(error: Throwable): Throwable {
    if (this == null) {
        return error
    }
    if (this !== error) {
        addSuppressed(error)
    }
    return this
}
