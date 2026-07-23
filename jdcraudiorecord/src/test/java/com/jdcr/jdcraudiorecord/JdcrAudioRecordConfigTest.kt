package com.jdcr.jdcraudiorecord

import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JdcrAudioRecordConfigTest {

    @Test
    fun speech16kMono_createsTwentyMillisecondPacket() {
        val config = JdcrAudioRecordConfig()

        assertEquals(320, config.framesPerPacket)
        assertEquals(320, config.shortsPerPacket)
        assertEquals(640, config.bytesPerPacket)
    }

    @Test
    fun stereoPacket_countsBothChannels() {
        val config = JdcrAudioRecordConfig(
            format = JdcrPcmFormat(
                sampleRate = 48_000,
                singleChannel = false,
            ),
        )

        assertEquals(960, config.framesPerPacket)
        assertEquals(1_920, config.shortsPerPacket)
        assertEquals(3_840, config.bytesPerPacket)
    }

    @Test
    fun emptyQueue_isRejectedImmediately() {
        assertThrows(IllegalArgumentException::class.java) {
            JdcrAudioRecordConfig(queueCapacity = 0)
        }
    }
}
