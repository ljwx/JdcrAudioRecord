package com.jdcr.jdcrsherpa.config

/** 可选模型 VAD 配置。VAD 观察 PCM 并产生事件，不会过滤 ASR/KWS 的输入。 */
data class VadEngineConfig(
    /** VAD 模型所在目录，可以来自 App assets 或下载后的文件目录。 */
    val source: SherpaModelSource,
    /** VAD 模型和检测阈值。 */
    val model: SherpaVadModel = SherpaVadModel.Silero(),
    /** ONNX Runtime 线程数，移动端通常使用 1~2。 */
    val numThreads: Int = 1,
    /** ONNX Runtime provider；Android 通常使用 `cpu`。 */
    val provider: String = "cpu",
    /** 是否输出 sherpa native 调试日志，正式环境通常关闭。 */
    val debug: Boolean = false,
) {

    init {
        require(numThreads > 0) { "VAD numThreads 必须大于 0" }
        require(provider.isNotBlank()) { "VAD provider 不能为空" }
    }
}

sealed interface SherpaVadModel {

    val path: String
    val threshold: Float
    val minSilenceDurationSeconds: Float
    val minSpeechDurationSeconds: Float
    val windowSizeSamples: Int
    val maxSpeechDurationSeconds: Float

    /** Silero VAD。16 kHz 模型通常使用 512 samples（约 32 ms）窗口。 */
    data class Silero(
        override val path: String = "silero_vad.onnx",
        /** 语音概率阈值，范围 0~1；常用约 0.3~0.7，越高越严格。 */
        override val threshold: Float = 0.5f,
        /** 连续静音达到该秒数后结束说话状态；常用约 0.25~1.0 秒。 */
        override val minSilenceDurationSeconds: Float = 0.25f,
        /** 短于该秒数的声音不算有效语音；常用约 0.1~0.5 秒。 */
        override val minSpeechDurationSeconds: Float = 0.25f,
        /** 模型输入窗口，必须与所用模型匹配；16 kHz Silero 推荐 512。 */
        override val windowSizeSamples: Int = 512,
        /** 单个 VAD 语音段的建议最大时长；常用约 5~60 秒。 */
        override val maxSpeechDurationSeconds: Float = 5f,
    ) : SherpaVadModel {
        init {
            validateVadModel()
        }
    }

    /** TEN VAD。16 kHz 模型通常使用 256 samples（约 16 ms）窗口。 */
    data class Ten(
        override val path: String = "ten-vad.onnx",
        /** 语音概率阈值，范围 0~1；常用约 0.3~0.7，越高越严格。 */
        override val threshold: Float = 0.5f,
        /** 连续静音达到该秒数后结束说话状态；常用约 0.25~1.0 秒。 */
        override val minSilenceDurationSeconds: Float = 0.25f,
        /** 短于该秒数的声音不算有效语音；常用约 0.1~0.5 秒。 */
        override val minSpeechDurationSeconds: Float = 0.25f,
        /** 模型输入窗口，必须与所用模型匹配；16 kHz TEN VAD 推荐 256。 */
        override val windowSizeSamples: Int = 256,
        /** 单个 VAD 语音段的建议最大时长；常用约 5~60 秒。 */
        override val maxSpeechDurationSeconds: Float = 5f,
    ) : SherpaVadModel {
        init {
            validateVadModel()
        }
    }
}

private fun SherpaVadModel.validateVadModel() {
    validateRelativePath(path)
    require(threshold.isFinite() && threshold in 0f..1f) { "VAD threshold 必须在 0 到 1 之间" }
    require(minSilenceDurationSeconds.isFinite() && minSilenceDurationSeconds >= 0f) {
        "VAD minSilenceDurationSeconds 必须是大于等于 0 的有限数"
    }
    require(minSpeechDurationSeconds.isFinite() && minSpeechDurationSeconds >= 0f) {
        "VAD minSpeechDurationSeconds 必须是大于等于 0 的有限数"
    }
    require(windowSizeSamples > 0) { "VAD windowSizeSamples 必须大于 0" }
    require(maxSpeechDurationSeconds.isFinite() && maxSpeechDurationSeconds > 0f) {
        "VAD maxSpeechDurationSeconds 必须是大于 0 的有限数"
    }
}
