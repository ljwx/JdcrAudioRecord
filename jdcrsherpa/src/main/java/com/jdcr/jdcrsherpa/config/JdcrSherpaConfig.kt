package com.jdcr.jdcrsherpa.config

data class JdcrSherpaConfig(
    /** 可选 Online 或 Offline ASR；未配置时不能调用 startRecognition。 */
    val asr: AsrEngineConfig? = null,
    /** 可选 KWS；未配置时不能调用 startKeywordSpotting。 */
    val keywordSpotter: KwsEngineConfig? = null,
    /** PCM 和模型采样率，必须一致；语音模型通常是 16_000 Hz，不是准确率调节项。 */
    val sampleRate: Int = 16_000,
    /** 模型的声学特征维度，常见值是 80；必须按模型说明设置。 */
    val featureDim: Int = 80,
    /** 可选离线标点；只处理 ASR Final 文本。 */
    val punctuation: PunctuationEngineConfig? = null,
    /** 可选 VAD；未配置时不加载 VAD 模型，也不产生说话状态事件。 */
    val vad: VadEngineConfig? = null,
) {

    init {
        require(asr != null || keywordSpotter != null) { "ASR 和 KWS 至少配置一个" }
        require(punctuation == null || asr != null) { "配置标点时必须同时配置 ASR" }
        require(sampleRate > 0) { "sampleRate 必须大于 0" }
        require(featureDim > 0) { "featureDim 必须大于 0" }
    }
}
