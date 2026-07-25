package com.jdcr.jdcraudiorecord.sink.file

import android.media.MediaMuxer
import android.os.Build
import androidx.annotation.RequiresApi
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.sink.JdcrOpusCodecConfig
import java.io.File

/**
 * 把 PCM 16-bit 编码为 Opus，并封装成 Ogg 文件。
 *
 * 依赖 Android 10（API 29）及以上的系统 Opus 编码器和 Ogg 封装器，支持
 * 8/12/16/24/48 kHz 单声道或双声道 PCM。默认码率面向 16 kHz 单声道语音。
 *
 * 输出文件建议使用 `.ogg` 后缀。暂停期间没有 PCM 输入，恢复后的编码时间线会连续，
 * 不会在文件中保留静音空洞。
 */
@RequiresApi(Build.VERSION_CODES.Q)
class JdcrOpusOggFileSink(
    val outputFile: File,
    val bitRate: Int = DEFAULT_BIT_RATE,
) : JdcrAudioSink by JdcrMediaCodecFileSink(
    outputFile = outputFile,
    bitRate = bitRate,
    codecName = "Opus",
    containerName = "Ogg",
    mimeType = JdcrOpusCodecConfig.MIME_TYPE,
    muxerOutputFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG,
    minimumApi = Build.VERSION_CODES.Q,
    supportedBitRateRange = JdcrOpusCodecConfig.SUPPORTED_BIT_RATE_RANGE,
    supportedSampleRates = JdcrOpusCodecConfig.SUPPORTED_SAMPLE_RATES,
) {

    constructor(
        outputPath: String,
        bitRate: Int = DEFAULT_BIT_RATE,
    ) : this(File(outputPath), bitRate)

    companion object {
        /** 适合默认 16 kHz 单声道语音录制。 */
        const val DEFAULT_BIT_RATE = JdcrOpusCodecConfig.DEFAULT_BIT_RATE
    }
}