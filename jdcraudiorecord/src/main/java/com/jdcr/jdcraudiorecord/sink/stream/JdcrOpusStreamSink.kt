package com.jdcr.jdcraudiorecord.sink.stream

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import androidx.annotation.RequiresApi
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.sink.JdcrMediaCodecEncoder
import com.jdcr.jdcraudiorecord.sink.JdcrOpusCodecConfig
import com.jdcr.jdcraudiorecord.sink.appendFailure
import com.jdcr.jdcraudiorecord.sink.stream.JdcrOpusPacket
import com.jdcr.jdcraudiorecord.sink.stream.JdcrOpusStreamInfo
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import java.nio.ByteBuffer

/**
 * 把 PCM 16-bit 编码为不带容器的 Opus packet，适合交给 WebSocket 等网络层发送。
 *
 * 每次 [onPacketCallback] 都会按编码顺序收到一个完整访问单元。回调应只把 packet
 * 快速交给已建立的长连接，不要等待服务端响应。服务端必须支持原始 Opus packet 并
 * 自行约定包边界，最简单的做法是一条 WebSocket 消息发送一个包。
 *
 * 依赖 Android 10（API 29）及以上的系统 Opus 编码器，支持 8/12/16/24/48 kHz
 * 单声道或双声道 PCM。暂停期间没有 PCM 输入，恢复后的编码时间线连续。
 */
@RequiresApi(Build.VERSION_CODES.Q)
class JdcrOpusStreamSink(
    val bitRate: Int = DEFAULT_BIT_RATE,
    private val onOpenCallback: (JdcrOpusStreamInfo) -> Unit = {},
    private val onCloseCallback: (Throwable?) -> Unit = {},
    private val onPacketCallback: (JdcrOpusPacket) -> Unit,
) : JdcrAudioSink {

    private var packetSequence = 0L

    private val encoder = JdcrMediaCodecEncoder(
        codecName = "Opus",
        mimeType = JdcrOpusCodecConfig.MIME_TYPE,
        bitRate = bitRate,
        minimumApi = Build.VERSION_CODES.Q,
        supportedBitRateRange = JdcrOpusCodecConfig.SUPPORTED_BIT_RATE_RANGE,
        supportedSampleRates = JdcrOpusCodecConfig.SUPPORTED_SAMPLE_RATES,
        output = object : JdcrMediaCodecEncoder.Output {
            override fun onFormatChanged(format: MediaFormat) = Unit

            override fun onAccessUnit(
                buffer: ByteBuffer,
                info: MediaCodec.BufferInfo,
            ) {
                val data = ByteArray(info.size)
                buffer.get(data)
                onPacketCallback(
                    JdcrOpusPacket(
                        data = data,
                        sequence = packetSequence++,
                        presentationTimeUs = info.presentationTimeUs,
                    ),
                )
            }
        },
    )

    override suspend fun onOpen(info: JdcrRecordingInfo) {
        check(!encoder.isOpen) { "Opus Stream Sink 已经打开" }

        encoder.open(info.actualFormat)
        packetSequence = 0L

        val format = info.actualFormat
        onOpenCallback(
            JdcrOpusStreamInfo(
                sampleRate = format.sampleRate,
                channelCount = format.channelCount,
                bitRate = bitRate,
            ),
        )
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        encoder.encode(frame)
    }

    override suspend fun onClose(cause: Throwable?) {
        val encoderWasOpen = encoder.isOpen
        if (encoderWasOpen) {
            JdcrAudioRecordLog.i("开始关闭 Opus Stream Sink")
        }

        var failure: Throwable? = null
        try {
            encoder.close()
        } catch (error: Throwable) {
            failure = error
        }

        packetSequence = 0L

        val callbackCause = failure ?: cause
        try {
            onCloseCallback(callbackCause)
        } catch (error: Throwable) {
            failure = failure.appendFailure(error)
        }

        if (failure != null) {
            throw failure
        }

        if (encoderWasOpen) {
            JdcrAudioRecordLog.i("Opus Stream Sink 已关闭")
        }
    }

    companion object {
        /** 适合默认 16 kHz 单声道语音识别。 */
        const val DEFAULT_BIT_RATE = JdcrOpusCodecConfig.DEFAULT_BIT_RATE
    }
}
