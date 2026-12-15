package com.jdcr.jdcrsherpa

import com.jdcr.jdcrsherpa.config.AsrEndpointConfig
import com.jdcr.jdcrsherpa.config.AsrHotwords
import com.jdcr.jdcrsherpa.config.AsrHotwordsConfig
import com.jdcr.jdcrsherpa.config.JdcrSherpaConfig
import com.jdcr.jdcrsherpa.config.KwsEngineConfig
import com.jdcr.jdcrsherpa.config.OfflineAsrEngineConfig
import com.jdcr.jdcrsherpa.config.OnlineAsrEngineConfig
import com.jdcr.jdcrsherpa.config.PunctuationEngineConfig
import com.jdcr.jdcrsherpa.config.SherpaKeywords
import com.jdcr.jdcrsherpa.config.SherpaModelSource
import com.jdcr.jdcrsherpa.config.SherpaOfflineModel
import com.jdcr.jdcrsherpa.config.SherpaOfflineModelFiles
import com.jdcr.jdcrsherpa.config.SherpaOnlineModel
import com.jdcr.jdcrsherpa.config.SherpaOnlineModelFiles
import com.jdcr.jdcrsherpa.config.SherpaVadModel
import com.jdcr.jdcrsherpa.config.VadEngineConfig
import com.jdcr.jdcrsherpa.engine.toNativeConfig
import com.jdcr.jdcrsherpa.engine.toSherpaSamples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SherpaConfigTest {

    @Test
    fun configRequiresAtLeastOneEngine() {
        assertThrows(IllegalArgumentException::class.java) {
            JdcrSherpaConfig()
        }
    }

    @Test
    fun modelPathsMustStayRelativeToSource() {
        assertThrows(IllegalArgumentException::class.java) {
            SherpaOnlineModel(
                source = SherpaModelSource.Assets("sherpa"),
                files = SherpaOnlineModelFiles.Transducer(encoder = "../encoder.onnx"),
            )
        }
    }

    @Test
    fun asrOnlyConfigIsValid() {
        val model = SherpaOnlineModel(
            source = SherpaModelSource.Assets("sherpa"),
            files = SherpaOnlineModelFiles.Transducer(),
        )

        val onlineAsr = OnlineAsrEngineConfig(model)
        val config = JdcrSherpaConfig(asr = onlineAsr)

        assertEquals(16_000, config.sampleRate)
        assertEquals("greedy_search", onlineAsr.decodingMethod)
    }

    @Test
    fun offlineAsrOnlyConfigIsValid() {
        val offlineAsr = OfflineAsrEngineConfig(
            model = SherpaOfflineModel(
                source = SherpaModelSource.Assets("offline-asr"),
                files = SherpaOfflineModelFiles.Paraformer("model.onnx"),
            ),
        )

        val config = JdcrSherpaConfig(asr = offlineAsr)

        assertEquals(120f, (config.asr as OfflineAsrEngineConfig).maxInputSeconds)
    }

    @Test
    fun endpointDefaultsMapToSherpaRules() {
        val native = AsrEndpointConfig().toNativeConfig()

        assertEquals(false, native.rule1.mustContainNonSilence)
        assertEquals(2.4f, native.rule1.minTrailingSilence)
        assertEquals(true, native.rule2.mustContainNonSilence)
        assertEquals(1.4f, native.rule2.minTrailingSilence)
        assertEquals(20f, native.rule3.minUtteranceLength)
    }

    @Test
    fun endpointDurationsMustBePositiveAndFinite() {
        assertThrows(IllegalArgumentException::class.java) {
            AsrEndpointConfig(speechTrailingSilenceSeconds = 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AsrEndpointConfig(maxUtteranceSeconds = Float.POSITIVE_INFINITY)
        }
    }

    @Test
    fun asrTuningConfigKeepsAppProvidedValues() {
        val model = SherpaOnlineModel(
            source = SherpaModelSource.Assets("sherpa"),
            files = SherpaOnlineModelFiles.Transducer(),
        )
        val config = OnlineAsrEngineConfig(
            model = model,
            decodingMethod = "modified_beam_search",
            maxActivePaths = 8,
            endpoint = AsrEndpointConfig(speechTrailingSilenceSeconds = 0.8f),
            hotwords = AsrHotwordsConfig(AsrHotwords.Text("hello :2.0"), score = 2f),
            blankPenalty = 0.2f,
        )

        assertEquals(8, config.maxActivePaths)
        assertEquals(0.8f, config.endpoint.speechTrailingSilenceSeconds)
        assertEquals(0.2f, config.blankPenalty)
    }

    @Test
    fun vadConfigSupportsSileroAndTenModels() {
        val source = SherpaModelSource.Assets("vad")
        val silero = VadEngineConfig(source = source)
        val ten = VadEngineConfig(source = source, model = SherpaVadModel.Ten())

        assertEquals(512, silero.model.windowSizeSamples)
        assertEquals(256, ten.model.windowSizeSamples)
    }

    @Test
    fun vadProbabilityThresholdMustStayInRange() {
        assertThrows(IllegalArgumentException::class.java) {
            SherpaVadModel.Silero(threshold = 1.1f)
        }
    }

    @Test
    fun punctuationRequiresAsr() {
        val model = SherpaOnlineModel(
            source = SherpaModelSource.Assets("sherpa"),
            files = SherpaOnlineModelFiles.Transducer(),
        )

        assertThrows(IllegalArgumentException::class.java) {
            JdcrSherpaConfig(
                keywordSpotter = KwsEngineConfig(
                    model = model,
                    keywords = SherpaKeywords.File(),
                ),
                punctuation = PunctuationEngineConfig(
                    source = SherpaModelSource.Assets("punctuation"),
                ),
            )
        }
    }

    @Test
    fun punctuationSupportsOfflineAsr() {
        val offlineAsr = OfflineAsrEngineConfig(
            model = SherpaOfflineModel(
                source = SherpaModelSource.Assets("offline-asr"),
                files = SherpaOfflineModelFiles.Paraformer(),
            ),
        )

        val config = JdcrSherpaConfig(
            asr = offlineAsr,
            punctuation = PunctuationEngineConfig(
                source = SherpaModelSource.Assets("punctuation"),
            ),
        )

        assertEquals(offlineAsr, config.asr)
    }

    @Test
    fun offlineAsrInputLimitMustBePositiveAndFinite() {
        val model = SherpaOfflineModel(
            source = SherpaModelSource.Assets("offline-asr"),
            files = SherpaOfflineModelFiles.Paraformer(),
        )

        assertThrows(IllegalArgumentException::class.java) {
            OfflineAsrEngineConfig(model = model, maxInputSeconds = 0f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineAsrEngineConfig(model = model, maxInputSeconds = Float.POSITIVE_INFINITY)
        }
    }

    @Test
    fun punctuationModelPathMustBeRelative() {
        assertThrows(IllegalArgumentException::class.java) {
            PunctuationEngineConfig(
                source = SherpaModelSource.Assets("punctuation"),
                model = "../model.int8.onnx",
            )
        }
    }

    @Test
    fun pcm16ConversionUsesSherpaRange() {
        val converted = shortArrayOf(Short.MIN_VALUE, 0, Short.MAX_VALUE).toSherpaSamples()

        assertEquals(-1f, converted[0], 0f)
        assertEquals(0f, converted[1], 0f)
        assertEquals(32767f / 32768f, converted[2], 0f)
    }

    @Test
    fun textKeywordsUseDefaultBaseFile() {
        val keywords = SherpaKeywords.Text("n ǐ h ǎo @你好")

        assertEquals("keywords.txt", keywords.baseFile)
    }

    @Test
    fun textKeywordsBaseFileMustBeRelative() {
        assertThrows(IllegalArgumentException::class.java) {
            SherpaKeywords.Text("n ǐ h ǎo @你好", "../keywords.txt")
        }
    }
}
