package com.jdcr.jdcraudiorecord

import androidx.compose.runtime.*
import androidx.compose.material3.*
import kotlinx.coroutines.*
import com.jdcr.jdcraudiorecord.config.*
import com.jdcr.jdcraudiorecord.data.*
import com.jdcr.jdcraudiorecord.sink.*
import com.jdcr.jdcraudiorecord.sink.stream.*
import com.jdcr.jdcraudiorecord.state.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow

internal fun checks(): List<DemoCase> {
    val format = JdcrPcmFormat.Speech16kMono
    val info = JdcrRecordingInfo(format, format, 0, 0, 320)
    return listOf(
        DemoCase("PCM", "声道与包长", "16 kHz 单声道 20 ms 为 640 字节，双声道加倍") {
            val mono = JdcrAudioRecordConfig(format = format)
            val stereo = mono.copy(format = format.copy(singleChannel = false))
            check(mono.bytesPerPacket == 640 && stereo.shortsPerPacket == 640)
            check(stereo.framesPerPacket == 320 && stereo.bytesPerPacket == 1280)
            check(runCatching { mono.copy(frameDurationMs = 0) }.isFailure)
            "单声道 ${mono.bytesPerPacket} B，双声道 ${stereo.bytesPerPacket} B"
        },
        DemoCase("PCM", "音量计", "静音为 0，满幅为 1") {
            val levels = mutableListOf<Float>()
            val sink = JdcrVolumeSink { _, normalized -> levels.add(normalized) }
            flowOf(ShortArray(320), ShortArray(320) { Short.MIN_VALUE }).recordTo(info, sink)
            check(levels == listOf(0f, 1f))
            levels.toString()
        },
        DemoCase("PCM", "回调顺序与时间戳", "开始、0 ms、20 ms、结束") {
            val events = mutableListOf<String>()
            val sink = JdcrPcmCallbackSink({ events.add("open") }, { check(it == null); events.add("close") }) {
                events.add(it.presentationTimeUs.toString())
            }
            flowOf(ShortArray(320), ShortArray(320)).recordTo(info, sink)
            check(events == listOf("open", "0", "20000", "close"))
            events.joinToString()
        },
        DemoCase("生命周期", "共享会话与多路输出", "暂停时跳过中间包，关闭顺序与打开相反") {
            val log = mutableListOf<String>()
            fun sink(id: String) = JdcrPcmCallbackSink({ log.add("+$id") }, { log.add("-$id") }) {
                log.add(id + it.sequence)
            }
            lateinit var session: PcmRecording
            session = PcmRecording(PcmSource { output ->
                flow {
                    emit(shortArrayOf(1))
                    check(session.pause())
                    emit(shortArrayOf(2))
                    check(session.resume())
                    emit(shortArrayOf(3))
                }.recordTo(info, output)
            }, listOf(sink("a"), sink("b")))
            val result = session.runResult()
            check(result.isSuccess) { "录音失败，${result.exceptionOrNull()?.message}" }
            session.stopAndAwait()
            check(log == listOf("+a", "+b", "a0", "b0", "a2", "b2", "-b", "-a"))
            log.joinToString()
        },
        DemoCase("生命周期", "异常清理", "PCM 消费失败后关闭一次，保留异常对象") {
            val error = IllegalStateException("样本")
            var closed = 0
            val sink = JdcrPcmCallbackSink(onCloseCallback = { check(it === error); closed++ }) { throw error }
            try { flowOf(shortArrayOf(1)).recordTo(info, sink) } catch (e: IllegalStateException) { check(e === error) }
            check(closed == 1)
            "关闭 $closed 次"
        },
        DemoCase("生命周期", "空闲与销毁", "空闲不能暂停或恢复，销毁后两种启动方式均被拒绝") {
            val recorder = JdcrAudioRecorder()
            try {
                check(!recorder.pause() && !recorder.resume())
                recorder.stop()
                recorder.stopAndAwait()
            } finally { recorder.destroyAndAwait() }
            check(recorder.start() == JdcrRecordStartResult.Rejected)
            check(recorder.startAndAwait() == JdcrRecordStartOutcome.Rejected)
            recorder.destroy()
            recorder.state.value.toString()
        }
    )
}

@Composable
internal fun DeviceActions() {
    Text("进入录音页后申请权限，测试暂停、恢复、停止和文件回放。Sherpa 页需先准备对应模型。")
}
