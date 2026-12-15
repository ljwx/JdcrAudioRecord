package com.jdcr.jdcrsherpa.engine

import android.content.Context
import com.jdcr.jdcrsherpa.SherpaEvent
import com.jdcr.jdcrsherpa.SherpaRecognitionResult
import com.jdcr.jdcrsherpa.config.AsrEndpointConfig
import com.jdcr.jdcrsherpa.config.AsrHotwords
import com.jdcr.jdcrsherpa.config.OnlineAsrEngineConfig
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.HomophoneReplacerConfig
import com.k2fsa.sherpa.onnx.OnlineCtcFstDecoderConfig
import com.k2fsa.sherpa.onnx.OnlineLMConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizerResult
import com.k2fsa.sherpa.onnx.OnlineStream

internal class AsrEngine(
    context: Context,
    private val sampleRate: Int,
    featureDim: Int,
    config: OnlineAsrEngineConfig,
) : RecognitionEngine {

    private var recognizer: OnlineRecognizer?
    private var stream: OnlineStream?
    private var lastPartialText = ""

    init {
        val resolved = config.model.resolve(context)
        val streamHotwords = when (val source = config.hotwords?.hotwords) {
            is AsrHotwords.Text -> source.value
            is AsrHotwords.File,
            null -> ""
        }
        val recognizerConfig = OnlineRecognizerConfig().apply {
            featConfig = FeatureConfig(
                sampleRate = sampleRate,
                featureDim = featureDim,
                dither = config.dither,
            )
            modelConfig = resolved.nativeConfig
            decodingMethod = config.decodingMethod
            maxActivePaths = config.maxActivePaths
            enableEndpoint = config.enableEndpoint
            endpointConfig = config.endpoint.toNativeConfig()
            blankPenalty = config.blankPenalty

            config.hotwords?.let { hotwordsConfig ->
                hotwordsScore = hotwordsConfig.score
                hotwordsFile = when (val source = hotwordsConfig.hotwords) {
                    is AsrHotwords.File -> resolved.resource.path(source.path)
                    is AsrHotwords.Text -> ""
                }
            }
            config.languageModel?.let { languageModel ->
                lmConfig = OnlineLMConfig(
                    model = resolved.resource.path(languageModel.model),
                    scale = languageModel.scale,
                )
            }
            config.ctcFstDecoder?.let { decoder ->
                ctcFstDecoderConfig = OnlineCtcFstDecoderConfig(
                    graph = resolved.resource.path(decoder.graph),
                    maxActive = decoder.maxActive,
                )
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
        recognizer = OnlineRecognizer(
            assetManager = resolved.assetManager,
            config = recognizerConfig,
        )
        stream = recognizer?.createStream(streamHotwords)
    }

    override fun acceptWaveform(samples: FloatArray): List<SherpaEvent> {
        val currentStream = stream ?: return emptyList()
        val currentRecognizer = recognizer ?: return emptyList()

        currentStream.acceptWaveform(samples, sampleRate)
        while (currentRecognizer.isReady(currentStream)) {
            currentRecognizer.decode(currentStream)
        }

        val result = currentRecognizer.getResult(currentStream)
        if (currentRecognizer.isEndpoint(currentStream)) {
            reset()
            return if (result.text.isBlank()) {
                emptyList()
            } else {
                listOf(SherpaEvent.FinalResult(result.toPublicResult()))
            }
        }

        if (result.text.isBlank() || result.text == lastPartialText) return emptyList()
        lastPartialText = result.text
        return listOf(SherpaEvent.PartialResult(result.toPublicResult()))
    }

    override fun finishInput(): List<SherpaEvent> {
        val currentStream = stream ?: return emptyList()
        val currentRecognizer = recognizer ?: return emptyList()

        currentStream.inputFinished()
        while (currentRecognizer.isReady(currentStream)) {
            currentRecognizer.decode(currentStream)
        }
        val result = currentRecognizer.getResult(currentStream)
        reset()
        return if (result.text.isBlank()) {
            emptyList()
        } else {
            listOf(SherpaEvent.FinalResult(result.toPublicResult()))
        }
    }

    override fun reset() {
        stream?.let { recognizer?.reset(it) }
        lastPartialText = ""
    }

    override fun release() {
        stream?.release()
        stream = null
        recognizer?.release()
        recognizer = null
        lastPartialText = ""
    }
}

internal fun AsrEndpointConfig.toNativeConfig() = EndpointConfig(
    rule1 = EndpointRule(
        mustContainNonSilence = false,
        minTrailingSilence = emptyTrailingSilenceSeconds,
        minUtteranceLength = 0f,
    ),
    rule2 = EndpointRule(
        mustContainNonSilence = true,
        minTrailingSilence = speechTrailingSilenceSeconds,
        minUtteranceLength = 0f,
    ),
    rule3 = EndpointRule(
        mustContainNonSilence = false,
        minTrailingSilence = 0f,
        minUtteranceLength = maxUtteranceSeconds,
    ),
)

private fun OnlineRecognizerResult.toPublicResult() = SherpaRecognitionResult(
    text = text,
    tokens = tokens.toList(),
    timestamps = timestamps.toList(),
)
