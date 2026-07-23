package com.jdcr.jdcraudiorecord.config

import android.media.AudioFormat

/**
 * SDK 当前统一输出 PCM 16-bit，仅允许单声道或双声道。
 */
data class JdcrPcmFormat(
    val sampleRate: Int = 16_000,
    val singleChannel: Boolean = true,
) {

    init {
        require(sampleRate > 0) {
            "采样率必须大于 0"
        }
    }

    val channelCount: Int
        get() = if (singleChannel) 1 else 2

    val bytesPerSample: Int
        get() = Short.SIZE_BYTES

    val bytesPerFrame: Int
        get() = bytesPerSample * channelCount

    val channelMask: Int
        get() = if (singleChannel) {
            AudioFormat.CHANNEL_IN_MONO
        } else {
            AudioFormat.CHANNEL_IN_STEREO
        }

    companion object {
        val Speech16kMono = JdcrPcmFormat(
            sampleRate = 16_000,
            singleChannel = true,
        )
    }
}
