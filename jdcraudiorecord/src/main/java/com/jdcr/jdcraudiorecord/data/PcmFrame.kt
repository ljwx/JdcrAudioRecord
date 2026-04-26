package com.jdcr.jdcraudiorecord.data

data class PcmFrame(
    val data: ShortArray,
    val sampleRate: Int,
    val channelCount: Int,
)