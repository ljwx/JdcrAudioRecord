package com.jdcr.jdcraudiorecord.sink

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 计算每个 PCM 包的 RMS，并把 dBFS 映射为 0..1。
 *
 * 回调运行在录音消费协程中；如需刷新 UI，请自行切换到主线程。
 */
class JdcrVolumeSink(
    private val minDb: Double = -50.0,
    private val onLevel: (rms: Double, normalized: Float) -> Unit,
) : JdcrAudioSink {

    init {
        require(minDb.isFinite() && minDb < 0.0) {
            "minDb 必须是小于 0 的有限值"
        }
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        val samples = frame.samples
        if (samples.isEmpty()) {
            return
        }

        var squareSum = 0.0
        for (sample in samples) {
            val value = sample.toInt()
            squareSum += value.toDouble() * value.toDouble()
        }

        val rms = sqrt(squareSum / samples.size)
        val normalized = if (rms < 1e-6) {
            0f
        } else {
            val db = 20.0 * log10(rms / PCM_16_MAX_VALUE)
            ((db - minDb) / -minDb).toFloat().coerceIn(0f, 1f)
        }

        onLevel(rms, normalized)
    }

    private companion object {
        const val PCM_16_MAX_VALUE = 32768.0
    }
}
