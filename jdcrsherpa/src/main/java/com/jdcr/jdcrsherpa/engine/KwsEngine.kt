package com.jdcr.jdcrsherpa.engine

import android.content.Context
import android.util.Log
import com.jdcr.jdcrsherpa.SherpaEvent
import com.jdcr.jdcrsherpa.config.KwsEngineConfig
import com.jdcr.jdcrsherpa.config.SherpaKeywords
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineStream

internal class KwsEngine(
    context: Context,
    private val sampleRate: Int,
    featureDim: Int,
    config: KwsEngineConfig,
) {

    private var spotter: KeywordSpotter?
    private var stream: OnlineStream?
    private val validTokens: Set<String>
    private val defaultKeywords: String

    init {
        val resolved = config.model.resolve(context)
        validTokens = parseSherpaTokens(resolved.resource.readText(config.model.tokens))

        val defaultResult = when (val keywords = config.keywords) {
            is SherpaKeywords.File -> filterSherpaKeywords(
                resolved.resource.readText(keywords.path),
                validTokens,
            )

            is SherpaKeywords.Text -> filterSherpaKeywords(
                resolved.resource.readText(keywords.baseFile),
                validTokens,
            )
        }
        defaultKeywords = defaultResult.text

        val additionalResult = when (val keywords = config.keywords) {
            is SherpaKeywords.File -> FilteredSherpaKeywords("", 0, 0)
            is SherpaKeywords.Text -> filterSherpaKeywords(keywords.value, validTokens)
        }
        val initialKeywords = combineKeywords(additionalResult.text, defaultKeywords)
        require(initialKeywords.isNotBlank()) { "过滤后没有可用的 KWS 关键词" }

        val removedCount = defaultResult.removedCount + additionalResult.removedCount
        if (removedCount > 0) {
            Log.w(TAG, "已过滤 $removedCount 行与 tokens.txt 不匹配的 KWS 关键词")
        }

        val spotterConfig = KeywordSpotterConfig().apply {
            featConfig = FeatureConfig(
                sampleRate = sampleRate,
                featureDim = featureDim,
                dither = config.dither,
            )
            modelConfig = resolved.nativeConfig
            maxActivePaths = config.maxActivePaths
            keywordsFile = resolved.resource.emptyKeywordsPath()
            keywordsScore = config.keywordsScore
            keywordsThreshold = config.keywordsThreshold
            numTrailingBlanks = config.numTrailingBlanks
        }
        spotter = KeywordSpotter(
            assetManager = resolved.assetManager,
            config = spotterConfig,
        )
        stream = spotter?.createStream(initialKeywords)
        check(stream?.ptr != 0L) { "创建 KWS stream 失败，请检查关键词格式" }
    }

    fun acceptWaveform(samples: FloatArray): SherpaEvent.KeywordDetected? {
        val currentStream = stream ?: return null
        val currentSpotter = spotter ?: return null

        currentStream.acceptWaveform(samples, sampleRate)
        while (currentSpotter.isReady(currentStream)) {
            currentSpotter.decode(currentStream)
        }

        val result = currentSpotter.getResult(currentStream)
        if (result.keyword.isBlank()) return null
        currentSpotter.reset(currentStream)
        return SherpaEvent.KeywordDetected(
            keyword = result.keyword,
            tokens = result.tokens.toList(),
            timestamps = result.timestamps.toList(),
        )
    }

    fun updateKeywords(keywords: String) {
        val currentSpotter = spotter ?: error("KWS 已释放")
        val filtered = filterSherpaKeywords(keywords, validTokens)
        if (filtered.removedCount > 0) {
            Log.w(TAG, "已过滤 ${filtered.removedCount} 行与 tokens.txt 不匹配的 KWS 关键词")
        }
        val combined = combineKeywords(filtered.text, defaultKeywords)
        require(combined.isNotBlank()) { "过滤后没有可用的 KWS 关键词" }

        val newStream = currentSpotter.createStream(combined)
        check(newStream.ptr != 0L) { "创建 KWS stream 失败，请检查关键词格式" }
        stream?.release()
        stream = newStream
    }

    fun reset() {
        stream?.let { spotter?.reset(it) }
    }

    fun release() {
        stream?.release()
        stream = null
        spotter?.release()
        spotter = null
    }

    private companion object {
        const val TAG = "JdcrSherpa"
    }
}

private fun combineKeywords(additional: String, defaults: String): String =
    listOf(additional, defaults).filter(String::isNotBlank).joinToString("\n")

internal fun ShortArray.toSherpaSamples(): FloatArray = FloatArray(size) { index ->
    this[index] / 32768.0f
}
