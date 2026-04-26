package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.data.PcmFrame
import com.jdcr.jdcraudiorecord.pipeline.JdcrAudioSink
import com.jdcr.jdcraudiorecord.pipeline.JdcrAudioPcmProcessor
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog

class JdcrAudioRecordHelper(
    config: JdcrAudioRecordConfig,
    private val processors: List<JdcrAudioPcmProcessor>,
    private val sinks: List<JdcrAudioSink>
) :
    JdcrAudioRecordBase(config) {

    override fun onStart() {
        super.onStart()
        JdcrAudioRecordLog.i("开启所有数据消费,数量:${sinks.size}")
        sinks.forEach { it.onOpen() }
    }

    override fun onFrame(pcmFrame: PcmFrame) {
        try {
            val after = processors.fold(pcmFrame) { acc, p -> p.process(acc) }
            sinks.forEach { it.onPcm(after) }
        } catch (e: Throwable) {
            JdcrAudioRecordLog.e("音频帧处理出现异常", e)
        }
    }

    override fun onStop() {
        super.onStop()
        JdcrAudioRecordLog.i("关闭所有数据消费,数量:${sinks.size}")
        sinks.forEach { it.onClose() }
    }

}