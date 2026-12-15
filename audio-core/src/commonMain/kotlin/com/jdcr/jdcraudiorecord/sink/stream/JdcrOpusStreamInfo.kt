package com.jdcr.jdcraudiorecord.sink.stream

/** 本轮 Opus 流的编码参数，发送音频包前应先告知服务端。 */
data class JdcrOpusStreamInfo(
    val sampleRate: Int,
    val channelCount: Int,
    val bitRate: Int,
)
