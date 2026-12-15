package com.jdcr.jdcraudiorecord.data

data class JdcrPcmFrame(
    /**
     * PCM 16-bit 数据。同一数据包会依次交给多个 Sink，调用方不得修改数组内容。
     */
    val samples: ShortArray,
    /** 本次录音内从 0 开始递增的包序号。 */
    val sequence: Long,
    /** 本包第一个采样帧在整段录音中的位置。 */
    val framePosition: Long,
    /** 根据 [framePosition] 计算的媒体时间戳，不是系统时间。 */
    val presentationTimeUs: Long,
)
