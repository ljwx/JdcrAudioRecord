@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import kotlinx.cinterop.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import platform.AVFAudio.*

/** 宿主提前取得麦克风权限并配置 AVAudioSession。取消调用协程即可停止。 */
suspend fun recordMicrophone(sink: JdcrAudioSink) {
    val engine = AVAudioEngine()
    val input = engine.inputNode
    val native = input.outputFormatForBus(0u)
    val channels = native.channelCount.toInt()
    check(channels in 1..2 && native.sampleRate > 0 && !native.isInterleaved())
    val format = JdcrPcmFormat(native.sampleRate.toInt(), channels == 1)
    val info = JdcrRecordingInfo(format, format, 0, 0, 1024)
    callbackFlow<ShortArray> {
        input.installTapOnBus(0u, 1024u, native) { buffer, _ ->
            val data = buffer?.floatChannelData
            if (data == null) {
                close(IllegalStateException("输入不是浮点 PCM"))
            } else {
                val size = buffer.frameLength.toInt() * channels
                if (size > 0) {
                    val samples = ShortArray(size) { i ->
                        val sample = data[i % channels]!![i / channels]
                        (sample * 32768).toInt().coerceIn(-32768, 32767).toShort()
                    }
                    if (trySend(samples).isFailure) close(IllegalStateException("录音消费队列已满"))
                }
            }
        }
        try {
            check(engine.startAndReturnError(null)) { "无法启动音频引擎" }
            awaitClose()
        } finally {
            input.removeTapOnBus(0u)
            engine.stop()
        }
    }.buffer(16).recordTo(info, sink)
}
