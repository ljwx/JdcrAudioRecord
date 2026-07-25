package com.jdcr.jdcraudiorecord.sink.file

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.sink.JdcrMediaCodecEncoder
import com.jdcr.jdcraudiorecord.sink.appendFailure
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

internal class JdcrMediaCodecFileSink(
    private val outputFile: File,
    bitRate: Int,
    private val codecName: String,
    private val containerName: String,
    mimeType: String,
    private val muxerOutputFormat: Int,
    minimumApi: Int? = null,
    supportedBitRateRange: IntRange? = null,
    supportedSampleRates: Set<Int>? = null,
    configureMediaFormat: MediaFormat.() -> Unit = {},
) : JdcrAudioSink {

    private var muxer: MediaMuxer? = null
    private var muxerStarted = false
    private var trackIndex = -1
    private var writtenSamples = 0L

    private val encoder = JdcrMediaCodecEncoder(
        codecName = codecName,
        mimeType = mimeType,
        bitRate = bitRate,
        minimumApi = minimumApi,
        supportedBitRateRange = supportedBitRateRange,
        supportedSampleRates = supportedSampleRates,
        configureMediaFormat = configureMediaFormat,
        output = object : JdcrMediaCodecEncoder.Output {
            override fun onFormatChanged(format: MediaFormat) {
                check(!muxerStarted) {
                    "$codecName 编码器重复返回输出格式"
                }
                val currentMuxer = checkNotNull(muxer) {
                    "$containerName 封装器尚未初始化"
                }
                trackIndex = currentMuxer.addTrack(format)
                currentMuxer.start()
                muxerStarted = true
            }

            override fun onAccessUnit(
                buffer: ByteBuffer,
                info: MediaCodec.BufferInfo,
            ) {
                check(muxerStarted && trackIndex >= 0) {
                    "$codecName 输出格式尚未就绪"
                }
                checkNotNull(muxer).writeSampleData(trackIndex, buffer, info)
                writtenSamples += 1L
            }
        },
    )

    override suspend fun onOpen(info: JdcrRecordingInfo) {
        check(!encoder.isOpen && muxer == null) {
            "$codecName File Sink 已经打开"
        }

        val parent = outputFile.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("无法创建输出目录：${parent.absolutePath}")
        }

        try {
            encoder.open(info.actualFormat)
            muxer = MediaMuxer(outputFile.absolutePath, muxerOutputFormat)
            muxerStarted = false
            trackIndex = -1
            writtenSamples = 0L
        } catch (error: Throwable) {
            runCatching { encoder.close(drainEndOfStream = false) }
                .exceptionOrNull()
                ?.let(error::addSuppressed)
            runCatching { muxer?.release() }
                .exceptionOrNull()
                ?.let(error::addSuppressed)
            resetMuxerState()
            throw error
        }
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        encoder.encode(frame)
    }

    override suspend fun onClose(cause: Throwable?) {
        if (!encoder.isOpen && muxer == null) {
            return
        }

        JdcrAudioRecordLog.i("开始关闭 $codecName/$containerName File Sink")

        val currentMuxer = muxer
        var failure: Throwable? = null
        try {
            encoder.close()
        } catch (error: Throwable) {
            failure = error
        }

        val hasOutputSamples = writtenSamples > 0L
        if (muxerStarted && currentMuxer != null) {
            if (hasOutputSamples) {
                failure = cleanup(failure) { currentMuxer.stop() }
            } else {
                runCatching { currentMuxer.stop() }
            }
        }
        if (currentMuxer != null) {
            if (hasOutputSamples) {
                failure = cleanup(failure) { currentMuxer.release() }
            } else {
                runCatching { currentMuxer.release() }
            }
        }

        resetMuxerState()
        if (!hasOutputSamples) {
            deleteInvalidOutputFile()
        }

        if (failure != null) {
            throw failure
        }

        JdcrAudioRecordLog.i(
            if (hasOutputSamples) {
                "$codecName/$containerName File Sink 已关闭：" +
                    "file=${outputFile.absolutePath}，size=${outputFile.length()}B"
            } else {
                "$codecName/$containerName File Sink 已关闭：未生成有效音频文件"
            },
        )
    }

    private fun resetMuxerState() {
        muxer = null
        muxerStarted = false
        trackIndex = -1
        writtenSamples = 0L
    }

    private fun deleteInvalidOutputFile() {
        if (outputFile.exists() && !outputFile.delete()) {
            JdcrAudioRecordLog.w(
                "无效的 $containerName 输出文件删除失败：" +
                    "file=${outputFile.absolutePath}",
            )
        }
    }

    private inline fun cleanup(
        currentFailure: Throwable?,
        block: () -> Unit,
    ): Throwable? {
        return try {
            block()
            currentFailure
        } catch (error: Throwable) {
            currentFailure.appendFailure(error)
        }
    }
}