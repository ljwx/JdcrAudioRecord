package com.jdcr.jdcraudiorecord.config

import android.media.MediaRecorder

data class JdcrAudioRecordConfig(
    val format: JdcrPcmFormat = JdcrPcmFormat.Speech16kMono,
    val audioSource: AudioSourcePolicy = AudioSourcePolicy.Exact(
        MediaRecorder.AudioSource.VOICE_RECOGNITION,
    ),
    /** 每个 PCM 数据包包含多少毫秒音频。 */
    val frameDurationMs: Int = 20,
    /** AudioRecord 内部缓冲区相对系统最小值的倍数。 */
    val minBufferSizeMultiplier: Int = 2,
    /** 采集线程与 Sink 消费线程之间最多缓存多少个 PCM 数据包。 */
    val queueCapacity: Int = 16,
) {

    init {
        require(frameDurationMs > 0) {
            "frameDurationMs 必须大于 0"
        }
        require(minBufferSizeMultiplier >= 1) {
            "minBufferSizeMultiplier 必须大于等于 1"
        }
        require(queueCapacity >= 1) {
            "queueCapacity 必须大于等于 1"
        }

        val frames = format.sampleRate.toLong() * frameDurationMs / 1_000L
        require(frames in 1..Int.MAX_VALUE.toLong()) {
            "输出时长和采样率的组合无效"
        }

        require(frames * format.bytesPerFrame <= Int.MAX_VALUE) {
            "单个 PCM 包过大"
        }
    }

    val framesPerPacket: Int
        get() = (format.sampleRate.toLong() * frameDurationMs / 1_000L).toInt()

    val shortsPerPacket: Int
        get() = framesPerPacket * format.channelCount

    val bytesPerPacket: Int
        get() = framesPerPacket * format.bytesPerFrame
}
