package com.jdcr.jdcraudiorecord.sink.stream

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink

/**
 * 让调用方通过 lambda 获取 PCM 数据。
 *
 * 回调直接运行在录音消费协程中，应只把数据快速交给已建立的长连接或其他消费端，
 * 不要在回调中等待服务端响应。
 */
class JdcrPcmCallbackSink(
    private val onOpenCallback: (JdcrRecordingInfo) -> Unit = {},
    private val onCloseCallback: (Throwable?) -> Unit = {},
    private val onPcmCallback: (JdcrPcmFrame) -> Unit,
) : JdcrAudioSink {

    override suspend fun onOpen(info: JdcrRecordingInfo) {
        onOpenCallback(info)
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        onPcmCallback(frame)
    }

    override suspend fun onClose(cause: Throwable?) {
        onCloseCallback(cause)
    }
}
