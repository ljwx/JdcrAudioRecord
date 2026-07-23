package com.jdcr.jdcraudiorecord.sink

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class JdcrMediaCodecFileSink(
    private val outputFile: File,
    private val bitRate: Int,
    private val codecName: String,
    private val containerName: String,
    private val mimeType: String,
    private val muxerOutputFormat: Int,
    private val minimumApi: Int? = null,
    private val supportedBitRateRange: IntRange? = null,
    private val supportedSampleRates: Set<Int>? = null,
    private val configureMediaFormat: MediaFormat.() -> Unit = {},
) : JdcrAudioSink {

    init {
        require(bitRate > 0) { "bitRate 必须大于 0" }
        require(
            supportedBitRateRange == null || bitRate in supportedBitRateRange,
        ) {
            "$codecName bitRate 必须在 ${supportedBitRateRange?.first}.." +
                "${supportedBitRateRange?.last} 之间"
        }
    }

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var muxerStarted = false
    private var trackIndex = -1

    private var sampleRate = 0
    private var channelCount = 0
    private var submittedFrames = 0L
    private var writtenSamples = 0L

    private val bufferInfo = MediaCodec.BufferInfo()

    override suspend fun onOpen(info: JdcrRecordingInfo) {
        check(codec == null && muxer == null) {
            "$codecName Sink 已经打开"
        }

        if (minimumApi != null && Build.VERSION.SDK_INT < minimumApi) {
            throw UnsupportedOperationException(
                "$codecName 编码和 $containerName 封装需要 API $minimumApi 及以上，" +
                    "当前 API ${Build.VERSION.SDK_INT}",
            )
        }

        val actualFormat = info.actualFormat
        require(actualFormat.channelCount in 1..2) {
            "$codecName Sink 仅支持单声道或双声道"
        }
        require(
            supportedSampleRates == null ||
                actualFormat.sampleRate in supportedSampleRates,
        ) {
            "$codecName Sink 不支持 ${actualFormat.sampleRate} Hz 采样率，" +
                "支持 ${supportedSampleRates?.sorted()} Hz"
        }

        val parent = outputFile.absoluteFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw IOException("无法创建输出目录：${parent.absolutePath}")
        }

        val mediaFormat = MediaFormat.createAudioFormat(
            mimeType,
            actualFormat.sampleRate,
            actualFormat.channelCount,
        ).apply {
            configureMediaFormat()
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE_BYTES)
        }

        var newCodec: MediaCodec? = null
        var codecStarted = false
        var newMuxer: MediaMuxer? = null

        try {
            newCodec = MediaCodec.createEncoderByType(mimeType)
            newCodec.configure(
                mediaFormat,
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            newCodec.start()
            codecStarted = true

            newMuxer = MediaMuxer(
                outputFile.absolutePath,
                muxerOutputFormat,
            )

            codec = newCodec
            muxer = newMuxer
            sampleRate = actualFormat.sampleRate
            channelCount = actualFormat.channelCount
            submittedFrames = 0L
            writtenSamples = 0L
            trackIndex = -1
            muxerStarted = false

            JdcrAudioRecordLog.i(
                "$codecName 编码器和 $containerName 封装器初始化完成：" +
                    "file=${outputFile.absolutePath}，" +
                    "sampleRate=$sampleRate，channels=$channelCount，bitRate=$bitRate",
            )
        } catch (error: Throwable) {
            if (codecStarted) {
                runCatching { newCodec?.stop() }
                    .exceptionOrNull()
                    ?.let(error::addSuppressed)
            }
            runCatching { newCodec?.release() }
                .exceptionOrNull()
                ?.let(error::addSuppressed)
            runCatching { newMuxer?.release() }
                .exceptionOrNull()
                ?.let(error::addSuppressed)
            throw error
        }
    }

    override suspend fun onPcm(frame: JdcrPcmFrame) {
        val currentCodec = checkNotNull(codec) {
            "$codecName Sink 尚未打开"
        }
        check(frame.samples.size % channelCount == 0) {
            "PCM 数据没有按声道对齐"
        }

        var offset = 0
        while (offset < frame.samples.size) {
            val inputIndex = awaitInputBuffer(currentCodec)

            val inputBuffer = checkNotNull(currentCodec.getInputBuffer(inputIndex)) {
                "$codecName 编码器输入缓冲区不可用"
            }
            inputBuffer.clear()
            inputBuffer.order(ByteOrder.LITTLE_ENDIAN)

            val maxShorts = (
                inputBuffer.capacity() / Short.SIZE_BYTES / channelCount
                ) * channelCount
            check(maxShorts > 0) {
                "$codecName 编码器输入缓冲区过小"
            }

            val shortCount = minOf(
                frame.samples.size - offset,
                maxShorts,
            )
            inputBuffer.asShortBuffer().put(
                frame.samples,
                offset,
                shortCount,
            )

            val chunkFrames = shortCount / channelCount
            val presentationTimeUs = submittedFrames * 1_000_000L / sampleRate
            currentCodec.queueInputBuffer(
                inputIndex,
                0,
                shortCount * Short.SIZE_BYTES,
                presentationTimeUs,
                0,
            )

            submittedFrames += chunkFrames
            offset += shortCount
            drainOutput(currentCodec, waitForOutput = false)
        }
    }

    private suspend fun awaitInputBuffer(currentCodec: MediaCodec): Int {
        val deadline = System.nanoTime() + CODEC_STALL_TIMEOUT_NS

        while (System.nanoTime() < deadline) {
            currentCoroutineContext().ensureActive()
            drainOutput(currentCodec, waitForOutput = false)

            val inputIndex = currentCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inputIndex >= 0) {
                return inputIndex
            }
            drainOutput(currentCodec, waitForOutput = true)
        }

        throw IllegalStateException("$codecName 编码器等待输入缓冲区超时")
    }

    override suspend fun onClose(cause: Throwable?) {
        val currentCodec = codec ?: return
        val currentMuxer = muxer

        JdcrAudioRecordLog.i(
            when (cause) {
                null -> "录音正常停止，正在结束 $codecName 编码并关闭 $containerName 文件"
                is CancellationException ->
                    "录音任务已取消，正在结束 $codecName 编码并关闭 $containerName 文件"
                else -> "录音异常结束，正在结束 $codecName 编码并关闭 $containerName 文件"
            },
        )

        var failure: Throwable? = null

        if (submittedFrames > 0L) {
            try {
                signalEndOfStream(currentCodec)
                drainUntilEndOfStream(currentCodec)
            } catch (error: Throwable) {
                failure = error
            }
        }

        val hasOutputSamples = writtenSamples > 0L

        failure = cleanup(failure) { currentCodec.stop() }
        failure = cleanup(failure) { currentCodec.release() }
        if (muxerStarted && currentMuxer != null) {
            if (hasOutputSamples) {
                failure = cleanup(failure) { currentMuxer.stop() }
            } else {
                runCatching { currentMuxer.stop() }
                    .onFailure {
                        JdcrAudioRecordLog.w(
                            "未写入 $codecName 样本，MediaMuxer 停止失败，已忽略",
                            it,
                        )
                    }
            }
        }
        if (currentMuxer != null) {
            if (hasOutputSamples) {
                failure = cleanup(failure) { currentMuxer.release() }
            } else {
                runCatching { currentMuxer.release() }
                    .onFailure {
                        JdcrAudioRecordLog.w(
                            "未写入 $codecName 样本，MediaMuxer 释放失败，已忽略",
                            it,
                        )
                    }
            }
        }

        codec = null
        muxer = null
        muxerStarted = false
        trackIndex = -1
        sampleRate = 0
        channelCount = 0
        submittedFrames = 0L
        writtenSamples = 0L

        if (!hasOutputSamples) {
            when {
                !outputFile.exists() -> JdcrAudioRecordLog.i(
                    "未写入 $codecName 样本，未生成可保留的 $containerName 文件",
                )
                outputFile.delete() -> JdcrAudioRecordLog.i(
                    "未写入 $codecName 样本，已删除输出文件：" +
                        "file=${outputFile.absolutePath}",
                )
                else -> JdcrAudioRecordLog.w(
                    "未写入 $codecName 样本，输出文件删除失败：" +
                        "file=${outputFile.absolutePath}",
                )
            }
        }

        if (failure != null) {
            JdcrAudioRecordLog.e(
                "$codecName 编码或 $containerName 文件封装收尾失败",
                failure,
            )
            throw failure
        }

        if (!hasOutputSamples) {
            return
        }

        JdcrAudioRecordLog.i(
            "$containerName 文件已保存：file=${outputFile.absolutePath}，" +
                "size=${outputFile.length()}B",
        )
    }

    private fun signalEndOfStream(currentCodec: MediaCodec) {
        val deadline = System.nanoTime() + EOS_TIMEOUT_NS

        while (System.nanoTime() < deadline) {
            val inputIndex = currentCodec.dequeueInputBuffer(CODEC_TIMEOUT_US)
            if (inputIndex >= 0) {
                val presentationTimeUs = submittedFrames * 1_000_000L / sampleRate
                currentCodec.queueInputBuffer(
                    inputIndex,
                    0,
                    0,
                    presentationTimeUs,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                return
            }
            drainOutput(currentCodec, waitForOutput = true)
        }

        throw IllegalStateException("$codecName 编码器提交结束标记超时")
    }

    private fun drainUntilEndOfStream(currentCodec: MediaCodec) {
        val deadline = System.nanoTime() + EOS_TIMEOUT_NS

        while (System.nanoTime() < deadline) {
            if (drainOutput(currentCodec, waitForOutput = true)) {
                return
            }
        }

        throw IllegalStateException("$codecName 编码器等待输出结束标记超时")
    }

    /** 返回是否已经读到 BUFFER_FLAG_END_OF_STREAM。 */
    private fun drainOutput(
        currentCodec: MediaCodec,
        waitForOutput: Boolean,
    ): Boolean {
        var timeoutUs = if (waitForOutput) CODEC_TIMEOUT_US else 0L

        while (true) {
            val outputIndex = currentCodec.dequeueOutputBuffer(
                bufferInfo,
                timeoutUs,
            )
            timeoutUs = 0L

            when (outputIndex) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return false

                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!muxerStarted) {
                        "$codecName 编码器重复返回输出格式"
                    }
                    val currentMuxer = checkNotNull(muxer) {
                        "$containerName 封装器尚未初始化"
                    }
                    trackIndex = currentMuxer.addTrack(currentCodec.outputFormat)
                    currentMuxer.start()
                    muxerStarted = true
                }

                else -> {
                    if (outputIndex < 0) {
                        return false
                    }

                    val flags = bufferInfo.flags
                    val codecConfig =
                        flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val endOfStream =
                        flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0

                    try {
                        if (bufferInfo.size > 0 && !codecConfig) {
                            check(muxerStarted && trackIndex >= 0) {
                                "$codecName 输出格式尚未就绪"
                            }
                            val outputBuffer = checkNotNull(
                                currentCodec.getOutputBuffer(outputIndex),
                            ) {
                                "$codecName 编码器输出缓冲区不可用"
                            }
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(
                                bufferInfo.offset + bufferInfo.size,
                            )
                            checkNotNull(muxer).writeSampleData(
                                trackIndex,
                                outputBuffer,
                                bufferInfo,
                            )
                            writtenSamples += 1L
                        }
                    } finally {
                        currentCodec.releaseOutputBuffer(outputIndex, false)
                    }

                    if (endOfStream) {
                        return true
                    }
                }
            }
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
            if (currentFailure == null) {
                error
            } else {
                currentFailure.apply { addSuppressed(error) }
            }
        }
    }

    private companion object {
        const val MAX_INPUT_SIZE_BYTES = 16 * 1024
        const val CODEC_TIMEOUT_US = 10_000L
        const val CODEC_STALL_TIMEOUT_NS = 2_000_000_000L
        const val EOS_TIMEOUT_NS = 2_000_000_000L
    }
}
