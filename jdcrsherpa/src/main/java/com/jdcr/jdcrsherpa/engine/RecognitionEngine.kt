package com.jdcr.jdcrsherpa.engine

import com.jdcr.jdcrsherpa.SherpaEvent

internal interface RecognitionEngine {
    fun acceptWaveform(samples: FloatArray): List<SherpaEvent>

    fun finishInput(): List<SherpaEvent>

    fun reset()

    fun release()
}
