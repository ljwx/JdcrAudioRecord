package com.jdcr.jdcraudiorecord

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import com.jdcr.jdcraudiorecord.sink.stream.JdcrOpusPacket
import com.jdcr.jdcraudiorecord.data.JdcrPcmFrame
import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo
import com.jdcr.jdcraudiorecord.sink.file.JdcrAacM4aFileSink
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.sink.file.JdcrOpusOggFileSink
import com.jdcr.jdcraudiorecord.sink.stream.JdcrOpusStreamSink
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JdcrEncodedFileSinkTest {

    @Test
    fun aacSink_writesM4aWithAacTrack() {
        verifyEncodedFile(
            extension = "m4a",
            expectedMime = "audio/mp4a-latm",
            createSink = ::JdcrAacM4aFileSink,
        )
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun opusSink_writesOggWithOpusTrack() {
        verifyEncodedFile(
            extension = "ogg",
            expectedMime = "audio/opus",
            createSink = ::JdcrOpusOggFileSink,
        )
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun opusSink_withoutPcmDeletesEmptyFile() {
        val outputFile = newOutputFile("ogg")
        try {
            val sink = JdcrOpusOggFileSink(outputFile)
            runBlocking {
                sink.onOpen(recordingInfo(JdcrPcmFormat.Speech16kMono))
                sink.onClose(null)
            }

            assertFalse(outputFile.exists())
        } finally {
            outputFile.delete()
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun opusStreamSink_canBeReusedAndEmitsOrderedPackets() {
        val format = JdcrPcmFormat.Speech16kMono
        val packetRounds = mutableListOf<MutableList<JdcrOpusPacket>>()
        val closeCauses = mutableListOf<Throwable?>()
        var openCount = 0
        val sink = JdcrOpusStreamSink(
            onOpenCallback = { streamInfo ->
                assertEquals(format.sampleRate, streamInfo.sampleRate)
                assertEquals(format.channelCount, streamInfo.channelCount)
                assertEquals(JdcrOpusStreamSink.DEFAULT_BIT_RATE, streamInfo.bitRate)
                openCount += 1
                packetRounds.add(mutableListOf())
            },
            onCloseCallback = { cause -> closeCauses += cause },
            onPacketCallback = { packet -> packetRounds.last() += packet },
        )

        runBlocking {
            repeat(2) {
                sink.onOpen(recordingInfo(format))
                try {
                    repeat(PACKET_COUNT) { sequence ->
                        sink.onPcm(sineFrame(format, sequence))
                    }
                } finally {
                    sink.onClose(null)
                }
            }
        }

        assertEquals(2, openCount)
        assertEquals(listOf<Throwable?>(null, null), closeCauses)
        assertEquals(2, packetRounds.size)
        packetRounds.forEach { packets ->
            assertTrue(packets.size > 1)
            packets.forEachIndexed { index, packet ->
                assertEquals(index.toLong(), packet.sequence)
                assertTrue(packet.data.isNotEmpty())
                if (index > 0) {
                    assertTrue(
                        packet.presentationTimeUs >=
                            packets[index - 1].presentationTimeUs,
                    )
                }
            }
            assertTrue(packets.last().presentationTimeUs > 0L)
        }
    }

    private fun verifyEncodedFile(
        extension: String,
        expectedMime: String,
        createSink: (File) -> JdcrAudioSink,
    ) {
        val outputFile = newOutputFile(extension)

        try {
            val format = JdcrPcmFormat.Speech16kMono
            val sink = createSink(outputFile)
            runBlocking {
                sink.onOpen(recordingInfo(format))
                try {
                    repeat(PACKET_COUNT) { sequence ->
                        sink.onPcm(sineFrame(format, sequence))
                    }
                } finally {
                    sink.onClose(null)
                }
            }

            assertTrue(outputFile.length() > 0L)
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(outputFile.absolutePath)
                assertEquals(1, extractor.trackCount)
                val trackFormat = extractor.getTrackFormat(0)
                assertEquals(
                    expectedMime,
                    trackFormat.getString(MediaFormat.KEY_MIME),
                )
                extractor.selectTrack(0)
                var sampleCount = 0
                var previousSampleTimeUs = -1L
                while (extractor.sampleTime >= 0L) {
                    val sampleTimeUs = extractor.sampleTime
                    assertTrue(sampleTimeUs >= previousSampleTimeUs)
                    previousSampleTimeUs = sampleTimeUs
                    sampleCount += 1
                    if (!extractor.advance()) {
                        break
                    }
                }
                assertTrue(sampleCount > 1)
                assertTrue(previousSampleTimeUs > 0L)
            } finally {
                extractor.release()
            }
        } finally {
            outputFile.delete()
        }
    }

    private fun newOutputFile(extension: String): File {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return File(
            context.cacheDir,
            "jdcr_encoded_sink_${System.nanoTime()}.$extension",
        )
    }

    private fun recordingInfo(format: JdcrPcmFormat) = JdcrRecordingInfo(
        requestedFormat = format,
        actualFormat = format,
        audioSource = 0,
        audioSessionId = 0,
        nativeBufferFrames = format.sampleRate,
    )

    private fun sineFrame(
        format: JdcrPcmFormat,
        sequence: Int,
    ): JdcrPcmFrame {
        val frameCount = format.sampleRate * FRAME_DURATION_MS / 1_000
        val firstFramePosition = sequence.toLong() * frameCount
        val samples = ShortArray(frameCount * format.channelCount) { index ->
            val framePosition = firstFramePosition + index / format.channelCount
            val angle = 2.0 * Math.PI * TONE_HZ * framePosition / format.sampleRate
            (kotlin.math.sin(angle) * Short.MAX_VALUE * 0.25).toInt().toShort()
        }
        return JdcrPcmFrame(
            samples = samples,
            sequence = sequence.toLong(),
            framePosition = firstFramePosition,
            presentationTimeUs = firstFramePosition * 1_000_000L / format.sampleRate,
        )
    }

    private companion object {
        const val FRAME_DURATION_MS = 20
        const val PACKET_COUNT = 50
        const val TONE_HZ = 440.0
    }
}
