package com.jdcr.jdcrsherpa.engine

import android.content.Context
import android.util.Log
import com.jdcr.jdcrsherpa.config.PunctuationEngineConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuation
import com.k2fsa.sherpa.onnx.OfflinePunctuationConfig
import com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig

internal class PunctuationEngine(
    context: Context,
    config: PunctuationEngineConfig,
) {

    private var punctuation: OfflinePunctuation?

    init {
        val source = ResolvedModelSource(context, config.source)
        val nativeConfig = OfflinePunctuationConfig(
            model = OfflinePunctuationModelConfig(
                ctTransformer = source.path(config.model),
                numThreads = config.numThreads,
                debug = config.debug,
                provider = config.provider,
            ),
        )
        punctuation = OfflinePunctuation(
            assetManager = source.assetManager,
            config = nativeConfig,
        )
    }

    fun addPunctuation(text: String): String {
        if (text.isBlank()) return text
        val current = punctuation ?: return text
        return runCatching { current.addPunctuation(text) }
            .onFailure { Log.e(TAG, "标点恢复失败，返回原始 ASR 文本", it) }
            .getOrDefault(text)
            .ifBlank { text }
    }

    fun release() {
        punctuation?.release()
        punctuation = null
    }

    private companion object {
        const val TAG = "JdcrSherpa"
    }
}
