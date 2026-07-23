package com.jdcr.jdcraudiorecord.sink

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo

/** 让调用方通过 lambda 快速获取 PCM 数据。 */
class JdcrPcmCallbackSink(
    private val onOpenCallback: suspend (JdcrRecordingInfo) -> Unit = {},
    private val onCloseCallback: suspend (Throwable?) -> Unit = {},
    private val onPcmCallback: suspend (JdcrPcmFrame) -> Unit,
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
