package com.jdcr.jdcrsherpa.config

/** ASR 类型。一个 [JdcrSherpaConfig] 实例只持有一种 ASR。 */
sealed interface AsrEngineConfig

/** 在线 ASR 配置。所有参数只在 [com.jdcr.jdcrsherpa.JdcrSherpaManager.initialize] 时生效。 */
data class OnlineAsrEngineConfig(
    /** 声学模型、tokens 和推理后端配置。 */
    val model: SherpaOnlineModel,
    /**
     * 解码方式。常用值为 `greedy_search` 和 `modified_beam_search`，实际支持范围由模型决定。
     * greedy 延迟低；beam 配合热词通常更灵活，但 CPU 和内存开销更高。
     */
    val decodingMethod: String = "greedy_search",
    /** beam search 保留的候选路径数。常用 4~10；越大越耗时，不保证准确率一定提高。 */
    val maxActivePaths: Int = 4,
    /** 是否启用自动切句。关闭后只有 [com.jdcr.jdcrsherpa.JdcrSherpaManager.finishInput] 才产生 final。 */
    val enableEndpoint: Boolean = true,
    /** 自动切句阈值；[enableEndpoint] 为 false 时忽略。 */
    val endpoint: AsrEndpointConfig = AsrEndpointConfig(),
    /** 可选 ASR 热词。通常只对支持 beam search 热词的模型和解码方式有效。 */
    val hotwords: AsrHotwordsConfig? = null,
    /** 可选外部神经网络语言模型，文件相对于 [model] 的资源目录。 */
    val languageModel: AsrLanguageModelConfig? = null,
    /** 可选 CTC FST 解码图，文件相对于 [model] 的资源目录。 */
    val ctcFstDecoder: AsrCtcFstDecoderConfig? = null,
    /** 可选同音词替换资源，所有路径相对于 [model] 的资源目录。 */
    val homophoneReplacer: AsrHomophoneReplacerConfig? = null,
    /** 可选文本处理 FST 文件；多个文件按配置顺序交给 sherpa。 */
    val ruleFsts: List<String> = emptyList(),
    /** 可选文本处理 FAR 文件；多个文件按配置顺序交给 sherpa。 */
    val ruleFars: List<String> = emptyList(),
    /**
     * blank token 惩罚值。默认 0；建议从 0 开始，以 0.1 为步长实测，常用调试区间约 0~2。
     * 增大可能减少空白输出，但过大会引入插入错误。
     */
    val blankPenalty: Float = 0f,
    /**
     * 特征提取随机抖动幅度。移动端推理通常保持 0；需要时建议在 0~1 内小幅调整。
     */
    val dither: Float = 0f,
) : AsrEngineConfig {

    init {
        require(decodingMethod.isNotBlank()) { "decodingMethod 不能为空" }
        require(maxActivePaths > 0) { "maxActivePaths 必须大于 0" }
        require(blankPenalty.isFinite() && blankPenalty >= 0f) {
            "blankPenalty 必须是大于等于 0 的有限数"
        }
        require(dither.isFinite() && dither >= 0f) { "dither 必须是大于等于 0 的有限数" }
        ruleFsts.forEach(::validateRelativePath)
        ruleFars.forEach(::validateRelativePath)
    }
}

/** sherpa 默认的三条 Endpoint 规则。触发后只切分 ASR stream，不会停止录音或改变模式。 */
data class AsrEndpointConfig(
    /**
     * 尚未产生有效 token 时，尾部静音达到该秒数就清理空 stream，不会回调空的 final。
     * 默认 2.4 秒，常用 1~10 秒。
     */
    val emptyTrailingSilenceSeconds: Float = 2.4f,
    /**
     * 已产生有效 token 后，尾部静音达到该秒数就输出 final。默认 1.4 秒，常用 0.5~3 秒。
     */
    val speechTrailingSilenceSeconds: Float = 1.4f,
    /**
     * 没有足够长停顿时，单个 stream 达到该时长就强制输出 final。默认 20 秒，常用 10~120 秒。
     */
    val maxUtteranceSeconds: Float = 20f,
) {

    init {
        requirePositiveFinite(emptyTrailingSilenceSeconds, "emptyTrailingSilenceSeconds")
        requirePositiveFinite(speechTrailingSilenceSeconds, "speechTrailingSilenceSeconds")
        requirePositiveFinite(maxUtteranceSeconds, "maxUtteranceSeconds")
    }
}

data class AsrHotwordsConfig(
    /** 热词来源；格式必须与模型的 tokens/modeling unit 匹配。 */
    val hotwords: AsrHotwords,
    /** 热词增强分数。sherpa 默认 1.5，常用约 1~3；越大越容易误匹配。 */
    val score: Float = 1.5f,
) {

    init {
        require(score.isFinite() && score > 0f) { "ASR hotwords score 必须是大于 0 的有限数" }
    }
}

sealed interface AsrHotwords {

    /** 热词文件路径，相对于 ASR 模型目录。 */
    data class File(val path: String = "hotwords.txt") : AsrHotwords {
        init {
            validateRelativePath(path)
        }
    }

    /** 直接传给 sherpa stream 的 tokenized 热词文本，适合由 App 配置中心生成。 */
    data class Text(val value: String) : AsrHotwords {
        init {
            require(value.isNotBlank()) { "ASR 热词文本不能为空" }
        }
    }
}

data class AsrLanguageModelConfig(
    /** 外部语言模型文件，相对于 ASR 模型目录。 */
    val model: String,
    /** LM 权重，sherpa 默认 0.5；通常从 0.1~1.0 内调试，过大会压制声学模型。 */
    val scale: Float = 0.5f,
) {

    init {
        validateRelativePath(model)
        require(scale.isFinite() && scale >= 0f) { "language model scale 必须是大于等于 0 的有限数" }
    }
}

data class AsrCtcFstDecoderConfig(
    /** CTC 解码图文件，相对于 ASR 模型目录。 */
    val graph: String,
    /** FST 解码最大活跃状态数。sherpa 默认 3000；值越大通常越慢、占用越高。 */
    val maxActive: Int = 3_000,
) {

    init {
        validateRelativePath(graph)
        require(maxActive > 0) { "CTC FST maxActive 必须大于 0" }
    }
}

data class AsrHomophoneReplacerConfig(
    /** 同音词词典目录，相对于 ASR 模型目录。 */
    val dictionaryDirectory: String,
    /** lexicon 文件，相对于 ASR 模型目录。 */
    val lexicon: String,
    /** 同音词替换规则 FST，相对于 ASR 模型目录。 */
    val ruleFsts: List<String>,
) {

    init {
        validateRelativePath(dictionaryDirectory)
        validateRelativePath(lexicon)
        require(ruleFsts.isNotEmpty()) { "同音词替换 ruleFsts 不能为空" }
        ruleFsts.forEach(::validateRelativePath)
    }
}

private fun requirePositiveFinite(value: Float, name: String) {
    require(value.isFinite() && value > 0f) { "$name 必须是大于 0 的有限数" }
}
