package com.jdcr.jdcrsherpa.engine

import android.content.Context
import com.jdcr.jdcrsherpa.SherpaEvent
import com.jdcr.jdcrsherpa.SherpaRecognitionResult
import com.jdcr.jdcrsherpa.config.AsrHotwords
import com.jdcr.jdcrsherpa.config.OfflineAsrEngineConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.HomophoneReplacerConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult
import com.k2fsa.sherpa.onnx.OfflineStream

internal class OfflineAsrEngine(
    context: Context,
    private val sampleRate: Int,
    featureDim: Int,
    config: OfflineAsrEngineConfig,
) : RecognitionEngine {

    private var recognizer: OfflineRecognizer?
    private var stream: OfflineStream? = null
    private val streamHotwords: String
    private val maxInputSamples = (sampleRate.toDouble() * config.maxInputSeconds).toLong()
    private var acceptedSamples = 0L

    init {
        val resolved = config.model.resolve(context)
        streamHotwords = when (val source = config.hotwords?.hotwords) {
            is AsrHotwords.Text -> source.value
            is AsrHotwords.File,
            null -> ""
        }
        val recognizerConfig = OfflineRecognizerConfig().apply {
            featConfig = FeatureConfig(
                sampleRate = sampleRate,
                featureDim = featureDim,
                dither = config.dither,
            )
            modelConfig = resolved.nativeConfig
            decodingMethod = config.decodingMethod
            maxActivePaths = config.maxActivePaths
            blankPenalty = config.blankPenalty

            config.hotwords?.let { hotwordsConfig ->
                hotwordsScore = hotwordsConfig.score
                hotwordsFile = when (val source = hotwordsConfig.hotwords) {
                    is AsrHotwords.File -> resolved.resource.path(source.path)
                    is AsrHotwords.Text -> ""
                }
            }
            config.homophoneReplacer?.let { replacer ->
                hr = HomophoneReplacerConfig(
                    dictDir = resolved.resource.directoryPath(replacer.dictionaryDirectory),
                    lexicon = resolved.resource.path(replacer.lexicon),
                    ruleFsts = replacer.ruleFsts.joinToString(",", transform = resolved.resource::path),
                )
            }
            ruleFsts = config.ruleFsts.joinToString(",", transform = resolved.resource::path)
            ruleFars = config.ruleFars.joinToString(",", transform = resolved.resource::path)
        }
        recognizer = OfflineRecognizer(
            assetManager = resolved.assetManager,
            config = recognizerConfig,
        )
        stream = createStream()
    }

    override fun acceptWaveform(samples: FloatArray): List<SherpaEvent> {
        check(samples.size <= maxInputSamples) {
            "单个 PCM 数据包超过 Offline ASR 配置的 maxInputSeconds"
        }
        val events = if (acceptedSamples > 0L && acceptedSamples + samples.size > maxInputSamples) {
            decodeAndReset()
        } else {
            emptyList()
        }
        val currentStream = stream ?: return emptyList()
        currentStream.acceptWaveform(samples, sampleRate)
        acceptedSamples += samples.size
        return events
    }

    override fun finishInput(): List<SherpaEvent> {
        if (acceptedSamples == 0L) return emptyList()
        return decodeAndReset()
    }

    private fun decodeAndReset(): List<SherpaEvent> {
        val currentRecognizer = recognizer ?: return emptyList()
        val currentStream = stream ?: return emptyList()
        val result = try {
            currentRecognizer.decode(currentStream)
            currentRecognizer.getResult(currentStream)
        } finally {
            reset()
        }
        return if (result.text.isBlank()) {
            emptyList()
        } else {
            listOf(SherpaEvent.FinalResult(result.toPublicResult()))
        }
    }

    override fun reset() {
        stream?.release()
        stream = null
        acceptedSamples = 0L
        stream = createStream()
    }

    override fun release() {
        stream?.release()
        stream = null
        recognizer?.release()
        recognizer = null
        acceptedSamples = 0L
    }

    private fun createStream(): OfflineStream? {
        val currentRecognizer = recognizer ?: return null
        return if (streamHotwords.isBlank()) {
            currentRecognizer.createStream()
        } else {
            currentRecognizer.createStream(streamHotwords)
        }
    }
}

private fun OfflineRecognizerResult.toPublicResult() = SherpaRecognitionResult(
    text = text,
    tokens = tokens.toList(),
    timestamps = timestamps.toList(),
)
