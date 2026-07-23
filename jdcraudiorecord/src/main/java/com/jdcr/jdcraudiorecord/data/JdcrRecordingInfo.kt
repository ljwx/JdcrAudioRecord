package com.jdcr.jdcraudiorecord.data

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat

data class JdcrRecordingInfo(
    val requestedFormat: JdcrPcmFormat,
    val actualFormat: JdcrPcmFormat,
    /** 本次实际使用的 AudioSource。 */
    val audioSource: Int,
    val audioSessionId: Int,
    /** AudioRecord 实际使用的内部缓冲区帧数。 */
    val nativeBufferFrames: Int,
)
