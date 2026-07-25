package com.jdcr.jdcraudiorecord.sink

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 统一管理 PCM 到 MediaCodec 编码数据的输入、输出和资源生命周期。 */
internal class JdcrMediaCodecEncoder(
    private val codecName: String,
    private val mimeType: String,
    private val bitRate: Int,
    private val output: Output,
    private val minimumApi: Int? = null,
    private val supportedBitRateRange: IntRange? = null,
    private val supportedSampleRates: Set<Int>? = null,
    private val configureMediaFormat: MediaFormat.() -> Unit = {},
) {

    interface Output {
        fun onFormatChanged(format: MediaFormat)

        /** [buffer] 仅在本次调用内有效，且 position/limit 已限定到当前编码数据。 */
        fun onAccessUnit(buffer: ByteBuffer, info: MediaCodec.BufferInfo)
    }

    init {
        require(bitRate > 0) { "bitRate 必须大于 0" }
        require(
            supportedBitRateRange == null || bitRate in supportedBitRateRange,
        ) {
            "$codecName bitRate 必须在 ${supportedBitRateRange?.first}.." +
                "${supportedBitRateRange?.last} 之间"
        }
    }

    val isOpen: Boolean
        get() = codec != null

    private var codec: MediaCodec? = null
    private var sampleRate = 0
    private var channelCount = 0
    private var submittedFrames = 0L
    private var outputFormatSeen = false
    private var outputFailed = false

    private val bufferInfo = MediaCodec.BufferInfo()

    fun open(format: JdcrPcmFormat) {
        check(codec == null) { "$codecName 编码器已经打开" }

        if (minimumApi != null && Build.VERSION.SDK_INT < minimumApi) {
            throw UnsupportedOperationException(
                "$codecName 编码需要 API $minimumApi 及以上，" +
                    "当前 API ${Build.VERSION.SDK_INT}",
            )
        }
        require(format.channelCount in 1..2) {
            "$codecName 编码器仅支持单声道或双声道"
        }
        require(
            supportedSampleRates == null || format.sampleRate in supportedSampleRates,
        ) {
            "$codecName 编码器不支持 ${format.sampleRate} Hz 采样率，" +
                "支持 ${supportedSampleRates?.sorted()} Hz"
        }

        val mediaFormat = MediaFormat.createAudioFormat(
            mimeType,
            format.sampleRate,
            format.channelCount,
        ).apply {
            configureMediaFormat()
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE_BYTES)
        }

        var newCodec: MediaCodec? = null
        var started = false
        try {
            newCodec = MediaCodec.createEncoderByType(mimeType)
            newCodec.configure(
                mediaFormat,
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            newCodec.start()
            started = true
        } catch (error: Throwable) {
            if (started) {
                runCatching { newCodec?.stop() }
                    .exceptionOrNull()
                    ?.let(error::addSuppressed)
            }
            runCatching { newCodec?.release() }
                .exceptionOrNull()
                ?.let(error::addSuppressed)
            throw error
        }

        codec = newCodec
        sampleRate = format.sampleRate
        channelCount = format.channelCount
        submittedFrames = 0L
        outputFormatSeen = false
        outputFailed = false
    }

    suspend fun encode(frame: JdcrPcmFrame) {
        val currentCodec = checkNotNull(codec) { "$codecName 编码器尚未打开" }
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
            check(maxShorts > 0) { "$codecName 编码器输入缓冲区过小" }

            val shortCount = minOf(frame.samples.size - offset, maxShorts)
            inputBuffer.asShortBuffer().put(frame.samples, offset, shortCount)

            val presentationTimeUs = submittedFrames * 1_000_000L / sampleRate
            currentCodec.queueInputBuffer(
                inputIndex,
                0,
                shortCount * Short.SIZE_BYTES,
                presentationTimeUs,
                0,
            )

            submittedFrames += shortCount / channelCount
            offset += shortCount
            drainOutput(currentCodec, waitForOutput = false)
        }
    }

    /** 完成剩余输出并释放编码器；输出已失败时不会再次调用输出端。 */
    fun close(drainEndOfStream: Boolean = true) {
        val currentCodec = codec ?: return
        var failure: Throwable? = null

        if (drainEndOfStream && submittedFrames > 0L && !outputFailed) {
            try {
                signalEndOfStream(currentCodec)
                drainUntilEndOfStream(currentCodec)
            } catch (error: Throwable) {
                failure = error
            }
        }

        failure = cleanup(failure) { currentCodec.stop() }
        failure = cleanup(failure) { currentCodec.release() }
        reset()

        if (failure != null) {
            throw failure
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
            val outputIndex = currentCodec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            timeoutUs = 0L

            when (outputIndex) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return false

                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    check(!outputFormatSeen) {
                        "$codecName 编码器重复返回输出格式"
                    }
                    dispatchToOutput {
                        output.onFormatChanged(currentCodec.outputFormat)
                    }
                    outputFormatSeen = true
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
                            check(outputFormatSeen) {
                                "$codecName 输出格式尚未就绪"
                            }
                            val outputBuffer = checkNotNull(
                                currentCodec.getOutputBuffer(outputIndex),
                            ) { "$codecName 编码器输出缓冲区不可用" }
                            outputBuffer.position(bufferInfo.offset)
                            outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            dispatchToOutput {
                                output.onAccessUnit(outputBuffer, bufferInfo)
                            }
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

    private inline fun dispatchToOutput(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            outputFailed = true
            throw error
        }
    }

    private fun reset() {
        codec = null
        sampleRate = 0
        channelCount = 0
        submittedFrames = 0L
        outputFormatSeen = false
        outputFailed = false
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

    private companion object {
        const val MAX_INPUT_SIZE_BYTES = 16 * 1024
        const val CODEC_TIMEOUT_US = 10_000L
        const val CODEC_STALL_TIMEOUT_NS = 2_000_000_000L
        const val EOS_TIMEOUT_NS = 2_000_000_000L
    }
}

internal object JdcrOpusCodecConfig {
    const val DEFAULT_BIT_RATE = 32_000
    const val MIME_TYPE = "audio/opus"

    val SUPPORTED_BIT_RATE_RANGE = 500..512_000
    val SUPPORTED_SAMPLE_RATES = setOf(
        8_000,
        12_000,
        16_000,
        24_000,
        48_000,
    )
}