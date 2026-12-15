package com.jdcr.jdcrsherpa.config

data class KwsEngineConfig(
    /** KWS 模型、tokens 和推理后端配置。 */
    val model: SherpaOnlineModel,
    /** 启动前确定的关键词来源。 */
    val keywords: SherpaKeywords,
    /** beam 候选路径数，常用 4~10；越大 CPU 和内存开销越高。 */
    val maxActivePaths: Int = 4,
    /** 全局关键词增强分数，常用约 1~3；越大越容易命中，也越容易误唤醒。 */
    val keywordsScore: Float = 1.5f,
    /** 全局命中阈值，范围 0~1；越大越严格，通常从 0.2~0.5 开始实测。 */
    val keywordsThreshold: Float = 0.25f,
    /** 命中前允许的尾部 blank 数，常用 1~3；过大可能增加触发延迟。 */
    val numTrailingBlanks: Int = 1,
    /** 特征提取随机抖动幅度。移动端推理通常保持 0，建议只在 0~1 内小幅调整。 */
    val dither: Float = 0f,
) {

    init {
        require(maxActivePaths > 0) { "maxActivePaths 必须大于 0" }
        require(keywordsScore > 0f) { "keywordsScore 必须大于 0" }
        require(keywordsThreshold in 0f..1f) { "keywordsThreshold 必须在 0 到 1 之间" }
        require(numTrailingBlanks >= 0) { "numTrailingBlanks 不能小于 0" }
        require(dither.isFinite() && dither >= 0f) { "dither 必须是大于等于 0 的有限数" }
    }
}

sealed interface SherpaKeywords {

    /** 关键词文件和模型使用相同的资源来源。 */
    data class File(val path: String = "keywords.txt") : SherpaKeywords {
        init {
            require(path.isNotBlank()) { "关键词文件路径不能为空" }
        }
    }

    /**
     * [baseFile] 用于初始化 KeywordSpotter，[value] 作为当前 stream 的附加关键词。
     * sherpa-onnx 1.13.2 的 Java API 即使使用文本关键词，初始化时也要求有效的关键词文件。
     */
    data class Text(
        val value: String,
        val baseFile: String = "keywords.txt",
    ) : SherpaKeywords {
        init {
            require(value.isNotBlank()) { "关键词内容不能为空" }
            validateRelativePath(baseFile)
        }
    }
}
