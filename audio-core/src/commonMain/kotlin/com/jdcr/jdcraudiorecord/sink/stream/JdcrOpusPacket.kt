package com.jdcr.jdcraudiorecord.sink.stream

/**
 * 一个不带 Ogg/WebM/RTP 容器的 Opus 编码包。
 *
 * [data] 已从 MediaCodec 输出缓冲区复制，回调返回后仍可安全持有。
 */
data class JdcrOpusPacket(
    val data: ByteArray,
    /** 本次 Opus 流内从 0 开始递增的包序号。 */
    val sequence: Long,
    /** 编码器生成的媒体时间戳，不是系统时间。 */
    val presentationTimeUs: Long,
)
