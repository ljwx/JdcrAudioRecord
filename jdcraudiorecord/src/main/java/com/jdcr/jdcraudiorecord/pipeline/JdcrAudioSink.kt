package com.jdcr.jdcraudiorecord.pipeline

import com.jdcr.jdcraudiorecord.data.PcmFrame

/**
 * 多路输出（像 Timber 种多棵树）：同一帧 [PcmFrame] 会依次分发给所有 Sink。
 * 在 [onOpen] 里做初始化，在 [onClose] 里做 flush / 关文件，避免在构造里就创建 AudioRecord/Codec。
 */
interface JdcrAudioSink {
    fun onOpen() {}
    fun onPcm(frame: PcmFrame)
    fun onClose() {}
}
