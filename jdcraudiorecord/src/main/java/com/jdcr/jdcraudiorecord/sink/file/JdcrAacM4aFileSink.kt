package com.jdcr.jdcraudiorecord.sink.file

import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.sink.file.JdcrMediaCodecFileSink
import java.io.File

/**
 * 把 PCM 16-bit 编码为 AAC-LC，并封装成 M4A 文件。
 *
 * 暂停期间没有 PCM 输入，恢复后的编码时间线会连续，不会在文件中保留静音空洞。
 */
class JdcrAacM4aFileSink(
    val outputFile: File,
    val bitRate: Int = DEFAULT_BIT_RATE,
) : JdcrAudioSink by JdcrMediaCodecFileSink(
    outputFile = outputFile,
    bitRate = bitRate,
    codecName = "AAC",
    containerName = "M4A",
    mimeType = MIME_AAC,
    muxerOutputFormat = MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
    configureMediaFormat = {
        setInteger(
            MediaFormat.KEY_AAC_PROFILE,
            MediaCodecInfo.CodecProfileLevel.AACObjectLC,
        )
    },
) {

    constructor(
        outputPath: String,
        bitRate: Int = DEFAULT_BIT_RATE,
    ) : this(File(outputPath), bitRate)

    companion object {
        const val DEFAULT_BIT_RATE = 64_000

        private const val MIME_AAC = "audio/mp4a-latm"
    }
}