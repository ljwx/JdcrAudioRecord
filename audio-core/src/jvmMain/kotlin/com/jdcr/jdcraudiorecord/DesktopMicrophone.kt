package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import javax.sound.sampled.*

suspend fun recordMicrophone(sink: JdcrAudioSink, format: JdcrPcmFormat = JdcrPcmFormat.Speech16kMono) =
    withContext(Dispatchers.IO) {
        val native = AudioFormat(format.sampleRate.toFloat(), 16, format.channelCount, true, false)
        AudioSystem.getTargetDataLine(native).use { line ->
            line.open(native)
            val info = JdcrRecordingInfo(format, format, 0, 0, line.bufferSize / format.bytesPerFrame)
            flow {
                val bytes = ByteArray((format.sampleRate / 50).coerceAtLeast(1) * format.bytesPerFrame)
                line.start()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = minOf(line.available(), bytes.size)
                    if (count < format.bytesPerFrame) {
                        delay(5)
                        continue
                    }
                    val n = line.read(bytes, 0, count - count % format.bytesPerFrame)
                    if (n <= 0) break
                    emit(ShortArray(n / 2) { i ->
                        ((bytes[2 * i].toInt() and 255) or (bytes[2 * i + 1].toInt() shl 8)).toShort()
                    })
                }
            }.recordTo(info, sink)
        }
    }
