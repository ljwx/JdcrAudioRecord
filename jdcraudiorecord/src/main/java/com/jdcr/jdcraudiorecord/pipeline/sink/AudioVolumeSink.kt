package com.jdcr.jdcraudiorecord.pipeline.sink

import com.jdcr.jdcraudiorecord.data.PcmFrame
import com.jdcr.jdcraudiorecord.pipeline.JdcrAudioSink
import kotlin.math.log10
import kotlin.math.sqrt

class AudioVolumeSink(
    private val minDb: Double = -50.0,
    private val onLevel: (rms: Double, normalized01: Float) -> Unit,
) : JdcrAudioSink {

    override fun onPcm(frame: PcmFrame) {
        val data = frame.data
        val n = data.size
        if (n == 0) return
        var sum = 0.0
        for (i in 0 until n) {
            val s = data[i].toInt()
            sum += s * s
        }
        val rms = sqrt(sum / n)
        val norm = rmsToNormalized(rms, minDb)
        onLevel(rms, norm)
    }

    private fun rmsToNormalized(rms: Double, minDb: Double): Float {
        if (rms < 1e-6) return 0f
        val db = 20.0 * log10(rms / 32768.0)
        return ((db - minDb) / (0.0 - minDb)).toFloat().coerceIn(0f, 1f)
    }
}
