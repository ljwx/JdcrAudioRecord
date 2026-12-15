package com.jdcr.jdcrsherpa

import android.content.Context
import com.jdcr.jdcrsherpa.config.JdcrSherpaConfig
import com.jdcr.jdcrsherpa.config.OfflineAsrEngineConfig
import com.jdcr.jdcrsherpa.config.OnlineAsrEngineConfig
import com.jdcr.jdcrsherpa.engine.AsrEngine
import com.jdcr.jdcrsherpa.engine.KwsEngine
import com.jdcr.jdcrsherpa.engine.OfflineAsrEngine
import com.jdcr.jdcrsherpa.engine.PunctuationEngine
import com.jdcr.jdcrsherpa.engine.RecognitionEngine
import com.jdcr.jdcrsherpa.engine.VadEngine
import com.jdcr.jdcrsherpa.engine.toSherpaSamples

/**
 * sherpa-onnx 的轻量门面。
 *
 * 宿主负责模型资源和 PCM 来源；本类只管理 ASR、KWS、可选 VAD/标点、模式切换和 native 生命周期。
 * 所有输入方法都同步完成处理，同一个实例可以从不同线程调用，但不建议并发喂入 PCM。
 */
class JdcrSherpaManager(
    context: Context,
    val config: JdcrSherpaConfig,
    listener: SherpaEventListener? = null,
) {

    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    var listener: SherpaEventListener? = listener

    @Volatile
    var mode: SherpaMode = SherpaMode.UNINITIALIZED
        private set

    val isInitialized: Boolean
        get() = mode != SherpaMode.UNINITIALIZED

    /** 未配置 VAD 或 VAD 尚未确认说话时为 false。 */
    val isSpeechDetected: Boolean
        get() = synchronized(lock) { vadEngine?.isSpeechDetected == true }

    private var asrEngine: RecognitionEngine? = null
    private var kwsEngine: KwsEngine? = null
    private var vadEngine: VadEngine? = null
    private var punctuationEngine: PunctuationEngine? = null

    /** 模型加载可能较慢，建议在后台线程调用。重复调用是幂等的。 */
    fun initialize() {
        synchronized(lock) {
            if (isInitialized) return

            var newAsr: RecognitionEngine? = null
            var newKws: KwsEngine? = null
            var newVad: VadEngine? = null
            var newPunctuation: PunctuationEngine? = null
            try {
                newAsr = when (val asrConfig = config.asr) {
                    is OnlineAsrEngineConfig -> {
                        AsrEngine(appContext, config.sampleRate, config.featureDim, asrConfig)
                    }

                    is OfflineAsrEngineConfig -> {
                        OfflineAsrEngine(
                            appContext,
                            config.sampleRate,
                            config.featureDim,
                            asrConfig,
                        )
                    }

                    null -> null
                }
                newKws = config.keywordSpotter?.let {
                    KwsEngine(appContext, config.sampleRate, config.featureDim, it)
                }
                newVad = config.vad?.let {
                    VadEngine(appContext, config.sampleRate, it)
                }
                newPunctuation = config.punctuation?.let {
                    PunctuationEngine(appContext, it)
                }
            } catch (error: Throwable) {
                newPunctuation?.release()
                newVad?.release()
                newKws?.release()
                newAsr?.release()
                throw error
            }

            asrEngine = newAsr
            kwsEngine = newKws
            vadEngine = newVad
            punctuationEngine = newPunctuation
            mode = SherpaMode.STOPPED
        }
    }

    fun startKeywordSpotting() {
        synchronized(lock) {
            requireInitialized()
            val kws = checkNotNull(kwsEngine) { "没有配置 KWS" }
            asrEngine?.reset()
            kws.reset()
            mode = SherpaMode.KEYWORD_SPOTTING
        }
    }

    fun startRecognition() {
        synchronized(lock) {
            requireInitialized()
            val asr = checkNotNull(asrEngine) { "没有配置 ASR" }
            kwsEngine?.reset()
            asr.reset()
            mode = SherpaMode.RECOGNIZING
        }
    }

    /** 停止消费 PCM，但保留已经加载的模型，后续可以快速切回任一模式。 */
    fun stop() {
        synchronized(lock) {
            requireInitialized()
            asrEngine?.reset()
            kwsEngine?.reset()
            vadEngine?.reset()
            mode = SherpaMode.STOPPED
        }
    }

    fun reset() {
        synchronized(lock) {
            requireInitialized()
            vadEngine?.reset()
            when (mode) {
                SherpaMode.KEYWORD_SPOTTING -> kwsEngine?.reset()
                SherpaMode.RECOGNIZING -> asrEngine?.reset()
                SherpaMode.STOPPED,
                SherpaMode.UNINITIALIZED -> Unit
            }
        }
    }

    /** 输入归一化到 [-1, 1] 的单声道 PCM。 */
    fun acceptWaveform(samples: FloatArray) {
        if (samples.isEmpty()) return
        dispatch(process(samples))
    }

    /** 输入单声道 PCM 16-bit little-endian 解码后的采样值。 */
    fun acceptPcm16(samples: ShortArray) {
        if (samples.isEmpty()) return
        acceptWaveform(samples.toSherpaSamples())
    }

    /**
     * 告知当前 PCM 输入结束。ASR 会输出剩余 final；VAD 正在说话时会输出 SpeechEnded。
     */
    fun finishInput() {
        val events = synchronized(lock) {
            requireInitialized()
            when (mode) {
                SherpaMode.RECOGNIZING -> {
                    vadEngine?.finishInput().orEmpty() +
                        postProcessAsrEventsLocked(asrEngine?.finishInput().orEmpty())
                }

                SherpaMode.KEYWORD_SPOTTING -> vadEngine?.finishInput().orEmpty()
                SherpaMode.STOPPED,
                SherpaMode.UNINITIALIZED -> emptyList()
            }
        }
        dispatch(events)
    }

    /** 使用文本直接重建 KWS stream，不需要重建模型。 */
    fun updateKeywords(keywords: String) {
        require(keywords.isNotBlank()) { "关键词内容不能为空" }
        synchronized(lock) {
            requireInitialized()
            checkNotNull(kwsEngine) { "没有配置 KWS" }.updateKeywords(keywords)
        }
    }

    /** 释放 native 模型。释放后仍可再次 initialize。 */
    fun release() {
        synchronized(lock) {
            punctuationEngine?.release()
            vadEngine?.release()
            kwsEngine?.release()
            asrEngine?.release()
            punctuationEngine = null
            vadEngine = null
            kwsEngine = null
            asrEngine = null
            mode = SherpaMode.UNINITIALIZED
        }
    }

    private fun process(samples: FloatArray): List<SherpaEvent> = synchronized(lock) {
        requireInitialized()
        val vadEvents = when (mode) {
            SherpaMode.KEYWORD_SPOTTING,
            SherpaMode.RECOGNIZING -> vadEngine?.acceptWaveform(samples).orEmpty()

            SherpaMode.STOPPED,
            SherpaMode.UNINITIALIZED -> emptyList()
        }
        when (mode) {
            SherpaMode.KEYWORD_SPOTTING -> {
                val event = kwsEngine?.acceptWaveform(samples)
                if (event == null) vadEvents else vadEvents + event
            }

            SherpaMode.RECOGNIZING -> {
                vadEvents + postProcessAsrEventsLocked(asrEngine?.acceptWaveform(samples).orEmpty())
            }

            SherpaMode.STOPPED -> emptyList()
            SherpaMode.UNINITIALIZED -> error("JdcrSherpa 尚未初始化")
        }
    }

    private fun postProcessAsrEventsLocked(events: List<SherpaEvent>): List<SherpaEvent> {
        val punctuation = punctuationEngine ?: return events
        return events.map { event ->
            if (event is SherpaEvent.FinalResult) {
                event.copy(
                    result = event.result.copy(
                        text = punctuation.addPunctuation(event.result.text),
                    ),
                )
            } else {
                event
            }
        }
    }

    private fun dispatch(events: List<SherpaEvent>) {
        val callback = listener ?: return
        events.forEach(callback::onEvent)
    }

    private fun requireInitialized() {
        check(isInitialized) { "JdcrSherpa 尚未初始化" }
    }
}
