package com.jdcr.jdcrsherpa.audio

import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcrsherpa.JdcrSherpaManager

/** 把 JdcrAudioRecorder 的 PCM 输出交给 JdcrSherpaManager。录音器的生命周期仍由宿主 App 管理。 */
class JdcrSherpaAudioSink(
    private val sherpa: JdcrSherpaManager,
) : JdcrAudioSink {

    override suspend fun onOpen(info: JdcrRecordingInfo) {
        val format = info.actualFormat
        require(format.singleChannel) { "sherpa 只接受单声道 PCM" }
        require(format.sampleRate == sherpa.config.sampleRate) {
            "录音采样率 ${format.sampleRate} 与 sherpa 配置 ${sherpa.config.sampleRate} 不一致"
        }
        sherpa.initialize()
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        sherpa.acceptPcm16(frame.samples)
    }

    override suspend fun onClose(cause: Throwable?) {
        if (!sherpa.isInitialized) return
        if (cause == null) {
            sherpa.finishInput()
        } else {
            sherpa.reset()
        }
    }
}
