package com.jdcr.jdcraudiorecord.pipeline.sink

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.data.PcmFrame
import com.jdcr.jdcraudiorecord.pipeline.JdcrAudioSink
import java.nio.ByteOrder

private const val MIME_AAC = "audio/mp4a-latm"

class AacM4aFileSink(
    private val outputPath: String,
    config: JdcrAudioRecordConfig,
    private val bitRate: Int = 128_000,
) : JdcrAudioSink {

    private val sampleRate = config.sampleRate
    private val channelCount = if (config.channelConfig ==
        android.media.AudioFormat.CHANNEL_IN_MONO
    ) 1 else 2

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var inputPtsUs = 0L

    override fun onOpen() {
        val format =
            MediaFormat.createAudioFormat(MIME_AAC, sampleRate, channelCount).apply {
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
            }
        val c = MediaCodec.createEncoderByType(MIME_AAC)
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start()
        codec = c
        muxer = MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        inputPtsUs = 0L
        trackIndex = -1
        muxerStarted = false
    }

    override fun onPcm(frame: PcmFrame) {
        val c = codec ?: return
        val pcm = frame.data
        val length = pcm.size
        var offset = 0
        var remaining = length
        while (remaining > 0) {
            val inIndex = c.dequeueInputBuffer(10_000)
            if (inIndex < 0) {
                drainOutput(endOfStream = false)
                continue
            }
            val inBuf = c.getInputBuffer(inIndex)!!
            inBuf.clear()
            inBuf.order(ByteOrder.LITTLE_ENDIAN)
            val maxShorts = inBuf.capacity() / 2
            val n = remaining.coerceAtMost(maxShorts)
            inBuf.asShortBuffer().put(pcm, offset, n)
            val bytes = n * 2
            val pts = inputPtsUs
            val frameSamples = n / channelCount
            inputPtsUs += 1_000_000L * frameSamples / sampleRate
            c.queueInputBuffer(inIndex, 0, bytes, pts, 0)
            offset += n
            remaining -= n
            drainOutput(endOfStream = false)
        }
    }

    override fun onClose() {
        val c = codec ?: return
        // 发送 EOS，多次尝试以应对瞬时队列满
        var sent = false
        repeat(50) {
            if (sent) return@repeat
            val inIndex = c.dequeueInputBuffer(10_000)
            if (inIndex >= 0) {
                c.queueInputBuffer(
                    inIndex,
                    0,
                    0,
                    inputPtsUs,
                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                )
                sent = true
            } else {
                drainOutput(endOfStream = false)
            }
        }
        drainOutputAllRemaining()
        runCatching { c.stop() }
        c.release()
        codec = null
        val m = muxer
        if (m != null) {
            runCatching { if (muxerStarted) m.stop() }
            m.release()
        }
        muxer = null
        muxerStarted = false
    }

    private fun drainOutput(endOfStream: Boolean) {
        val c = codec ?: return
        val m = muxer
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIndex = c.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (m == null) return
                    val fmt = c.outputFormat
                    trackIndex = m.addTrack(fmt)
                    m.start()
                    muxerStarted = true
                }

                outIndex >= 0 -> {
                    val outBuf = c.getOutputBuffer(outIndex)!!
                    if (muxerStarted && m != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        m.writeSampleData(trackIndex, outBuf, info)
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    c.releaseOutputBuffer(outIndex, false)
                    if (eos) return
                }
            }
        }
    }

    private fun drainOutputAllRemaining() {
        val c = codec ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIndex = c.dequeueOutputBuffer(info, 10_000)
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> { /* 继续等 */
                }

                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val m = muxer ?: return
                    trackIndex = m.addTrack(c.outputFormat)
                    m.start()
                    muxerStarted = true
                }

                outIndex >= 0 -> {
                    val m = muxer
                    val outBuf = c.getOutputBuffer(outIndex)!!
                    if (muxerStarted && m != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        m.writeSampleData(trackIndex, outBuf, info)
                    }
                    val eos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    c.releaseOutputBuffer(outIndex, false)
                    if (eos) return
                }

                else -> return
            }
        }
    }
}
