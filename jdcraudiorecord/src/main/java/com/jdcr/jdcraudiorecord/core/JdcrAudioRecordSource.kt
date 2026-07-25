package com.jdcr.jdcraudiorecord.core

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.jdcr.jdcraudiorecord.config.AudioSourcePolicy
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.exception.JdcrAudioRecordException
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import java.util.concurrent.atomic.AtomicBoolean

internal class JdcrAudioRecordSource(
    private val config: JdcrAudioRecordConfig,
    private val stopRequested: AtomicBoolean,
) : AutoCloseable {

    private val recordLock = Any()

    private var audioRecord: AudioRecord? = null
    private var nextSequence = 0L
    private var nextFramePosition = 0L
    private val framesPerPacket = config.framesPerPacket
    private val shortsPerPacket = config.shortsPerPacket

    val packetsRead: Long
        get() = nextSequence

    fun open(): JdcrRecordingInfo? {
        val audioFormat = AudioFormat.Builder()
            .setSampleRate(config.format.sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(config.format.channelMask)
            .build()

        val minBufferSize = AudioRecord.getMinBufferSize(
            config.format.sampleRate,
            config.format.channelMask,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferSize <= 0) {
            val message = "无法获取录音格式对应最小缓冲区"
            JdcrAudioRecordLog.w(
                "$message：format=${config.format}，minBufferSizeResult=$minBufferSize",
            )
            throw JdcrAudioRecordException.FormatUnsupported(
                message = message,
                format = config.format,
                minBufferSizeResult = minBufferSize,
            )
        }

        val bufferSizeBytes = calculateBufferSize(minBufferSize)
        val candidates = config.audioSource.candidates()
        JdcrAudioRecordLog.i(
            "录音参数通过：format=${config.format}，" +
                    "frameDurationMs=${config.frameDurationMs}，" +
                    "bufferSizeBytes=$bufferSizeBytes",
        )

        var lastFailure: JdcrAudioRecordException? = null
        for (audioSource in candidates) {
            if (stopRequested.get()) {
                JdcrAudioRecordLog.i("准备创建AudioRecord,发现停止录音请求,终止流程")
                return null
            }

            JdcrAudioRecordLog.i("本次使用音频源:${audioSourceName(audioSource)}")

            try {
                val record = openSource(
                    audioSource = audioSource,
                    bufferSizeBytes = bufferSizeBytes,
                    audioFormat = audioFormat,
                )
                synchronized(recordLock) {
                    audioRecord = record
                    if (stopRequested.get()) {
                        JdcrAudioRecordLog.i("发现停止录音请求,终止流程")
                        record.stopQuietly()
                        return null
                    }
                }
                return record.toRecordingInfo(audioSource)
            } catch (error: JdcrAudioRecordException.PermissionDenied) {
                throw error
            } catch (error: JdcrAudioRecordException.SourceUnsupported) {
                lastFailure = error
            } catch (error: JdcrAudioRecordException.StartFailed) {
                lastFailure = error
            }
        }

        throw checkNotNull(lastFailure)
    }

    fun readPacket(): JdcrPcmFrame? {
        val record = synchronized(recordLock) {
            audioRecord ?: throw JdcrAudioRecordException.ReadFailed("AudioRecord未初始化")
        }
        val samples = ShortArray(shortsPerPacket)
        var offset = 0

        while (offset < samples.size) {

            val readResult = record.read(
                samples,
                offset,
                samples.size - offset,
                AudioRecord.READ_BLOCKING,
            )
            if (stopRequested.get()) {
                JdcrAudioRecordLog.i("发现停止录音请求,终止读取音频数据")
                return null
            }

            when {
                readResult > 0 -> offset += readResult
                readResult == 0 -> {
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        Thread.yield()
                    } else if (stopRequested.get()) {
                        return null
                    } else {
                        val message = "AudioRecord.read()返回0，且AudioRecord意外退出录音状态"
                        JdcrAudioRecordLog.w(message)
                        throw JdcrAudioRecordException.ReadFailed(message)
                    }
                }

                else -> {
                    val message = "AudioRecord.read()失败"
                    JdcrAudioRecordLog.w("$message：errorCode=$readResult")
                    throw JdcrAudioRecordException.ReadFailed(
                        message = message,
                        errorCode = readResult,
                    )
                }
            }
        }

        val framePosition = nextFramePosition
        return JdcrPcmFrame(
            samples = samples,
            sequence = nextSequence,
            framePosition = framePosition,
            presentationTimeUs = framePosition * 1_000_000L /
                    config.format.sampleRate,
        ).also {
            nextSequence += 1L
            nextFramePosition += framesPerPacket
        }
    }

    fun requestStop() {
        stopRequested.set(true)
        synchronized(recordLock) {
            audioRecord?.stopQuietly()
        }
    }

    override fun close() {
        stopRequested.set(true)
        synchronized(recordLock) {
            val record = audioRecord ?: return
            audioRecord = null
            record.stopQuietly()
            runCatching { record.release() }.onFailure {
                JdcrAudioRecordLog.w("释放 AudioRecord 失败", it)
            }
            JdcrAudioRecordLog.i("录音资源已释放")
        }
    }

    private fun openSource(
        audioSource: Int,
        bufferSizeBytes: Int,
        audioFormat: AudioFormat,
    ): AudioRecord {
        val record = try {
            AudioRecord.Builder()
                .setAudioSource(audioSource)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSizeBytes)
                .build()
        } catch (error: SecurityException) {
            val message = "系统AudioRecord构建失败,系统拒绝录音访问"
            JdcrAudioRecordLog.w(message, error)
            throw JdcrAudioRecordException.PermissionDenied(message, error)
        } catch (error: RuntimeException) {
            val message = "系统AudioRecord构建异常"
            JdcrAudioRecordLog.w(message, error)
            throw JdcrAudioRecordException.SourceUnsupported(message, audioSource, error)
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            val message = "系统AudioRecord状态初始化失败"
            JdcrAudioRecordLog.w(message)
            record.releaseAfterFailedStart()
            throw JdcrAudioRecordException.SourceUnsupported(message, audioSource)
        }

        try {
            record.startRecording()
        } catch (error: SecurityException) {
            record.releaseAfterFailedStart()
            val message = "系统AudioRecord启动录音失败,系统拒绝录音访问"
            JdcrAudioRecordLog.w(message, error)
            throw JdcrAudioRecordException.PermissionDenied(message, error)
        } catch (error: RuntimeException) {
            val message = "系统AudioRecord启动录音异常"
            JdcrAudioRecordLog.w(message, error)
            record.releaseAfterFailedStart()
            throw JdcrAudioRecordException.StartFailed(message, audioSource, error)
        }

        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            val message = "系统AudioRecord已启动录音,但状态不在录音中"
            JdcrAudioRecordLog.w(message)
            record.releaseAfterFailedStart()
            throw JdcrAudioRecordException.StartFailed(message, audioSource)
        }
        JdcrAudioRecordLog.i("AudioRecord录音已启动：source=${audioSourceName(audioSource)}")
        return record
    }

    private fun calculateBufferSize(minBufferSize: Int): Int {
        val scaledMinBuffer = minBufferSize.toLong() *
                config.minBufferSizeMultiplier
        val requestedSize = maxOf(
            scaledMinBuffer,
            config.bytesPerPacket.toLong(),
        )
        val alignment = config.format.bytesPerFrame.toLong()
        val alignedSize = (
                (requestedSize + alignment - 1L) / alignment
                ) * alignment

        require(alignedSize <= Int.MAX_VALUE) { "系统AudioRecord缓冲区过大：$alignedSize" }
        return alignedSize.toInt()
    }

    private fun AudioRecord.toRecordingInfo(
        audioSource: Int,
    ): JdcrRecordingInfo {
        val actualFormat = JdcrPcmFormat(
            sampleRate = sampleRate,
            singleChannel = channelCount == 1,
        )
        return JdcrRecordingInfo(
            requestedFormat = config.format,
            actualFormat = actualFormat,
            audioSource = audioSource,
            audioSessionId = audioSessionId,
            nativeBufferFrames = bufferSizeInFrames,
        )
    }

    private fun AudioRecord.stopQuietly() {
        runCatching {
            if (recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                JdcrAudioRecordLog.i("执行系统AudioRecord.stop")
                stop()
            }
        }.onFailure {
            JdcrAudioRecordLog.w("系统AudioRecord.stop失败", it)
        }
    }

    private fun AudioRecord.releaseAfterFailedStart() {
        runCatching { release() }
            .onFailure {
                JdcrAudioRecordLog.w("释放未成功启动的系统AudioRecord失败", it)
            }
    }

    private fun AudioSourcePolicy.candidates(): List<Int> = when (this) {
        is AudioSourcePolicy.Exact -> listOf(source)
        is AudioSourcePolicy.Fallback -> sources.distinct()
    }

    private fun audioSourceName(source: Int): String = when (source) {
        MediaRecorder.AudioSource.DEFAULT -> "DEFAULT($source)"
        MediaRecorder.AudioSource.MIC -> "MIC($source)"
        MediaRecorder.AudioSource.CAMCORDER -> "CAMCORDER($source)"
        MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION($source)"
        MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION($source)"
        MediaRecorder.AudioSource.UNPROCESSED -> "UNPROCESSED($source)"
        else -> source.toString()
    }
}
