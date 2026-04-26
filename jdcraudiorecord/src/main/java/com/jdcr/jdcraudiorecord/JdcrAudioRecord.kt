package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.data.PcmFrame

interface JdcrAudioRecord {

    fun start(): Result<Boolean>

    fun stop()

    fun release()

}