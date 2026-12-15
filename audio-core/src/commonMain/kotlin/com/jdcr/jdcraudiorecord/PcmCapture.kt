package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.*
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow

/** 每次录音创建一个时间轴，按采样帧而非回调到达时间计时。 */
class PcmTimeline(private val format: JdcrPcmFormat) {
    var packets: Long = 0
        private set
    private var position = 0L

    fun next(samples: ShortArray): JdcrPcmFrame {
        require(samples.isNotEmpty() && samples.size % format.channelCount == 0)
        val frame = JdcrPcmFrame(samples, packets++, position, position * 1_000_000L / format.sampleRate)
        position += samples.size / format.channelCount
        return frame
    }
}

/** 顺序消费 PCM，保证部分打开、失败和取消时均回收输出。 */
suspend fun Flow<ShortArray>.recordTo(info: JdcrRecordingInfo, sink: JdcrAudioSink) {
    val timeline = PcmTimeline(info.actualFormat)
    var failure: Throwable? = null
    try {
        sink.onOpen(info)
        collect { sink.onPcm(timeline.next(it)) }
    } catch (error: Throwable) {
        failure = error
        throw error
    } finally {
        withContext(NonCancellable) {
            try {
                sink.onClose(failure)
            } catch (closing: Throwable) {
                if (failure == null) throw closing
                failure.addSuppressed(closing)
            }
        }
    }
}
