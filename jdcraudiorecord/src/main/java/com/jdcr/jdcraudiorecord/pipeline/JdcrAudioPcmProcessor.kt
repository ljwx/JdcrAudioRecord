package com.jdcr.jdcraudiorecord.pipeline

import com.jdcr.jdcraudiorecord.data.PcmFrame

fun interface JdcrAudioPcmProcessor {
    fun process(frame: PcmFrame): PcmFrame
}
