package com.jdcr.jdcrsherpa.config

/**
 * 非流式 Offline ASR 配置。PCM 可以分包输入；调用
 * [com.jdcr.jdcrsherpa.JdcrSherpaManager.finishInput] 或达到单段上限时执行整段解码。
 */
data class OfflineAsrEngineConfig(
    /** 离线声学模型、tokens 和推理后端配置。 */
    val model: SherpaOfflineModel,
    /** 解码方式。Paraformer 通常保持 `greedy_search`，其他值必须由具体模型支持。 */
    val decodingMethod: String = "greedy_search",
    /** beam search 保留的候选路径数。常用 4~10；greedy search 下通常不会生效。 */
    val maxActivePaths: Int = 4,
    /** 可选热词；格式必须与模型的 tokens/modeling unit 匹配。 */
    val hotwords: AsrHotwordsConfig? = null,
    /** 可选同音词替换资源，所有路径相对于 [model] 的资源目录。 */
    val homophoneReplacer: AsrHomophoneReplacerConfig? = null,
    /** 可选文本处理 FST 文件；多个文件按配置顺序交给 sherpa。 */
    val ruleFsts: List<String> = emptyList(),
    /** 可选文本处理 FAR 文件；多个文件按配置顺序交给 sherpa。 */
    val ruleFars: List<String> = emptyList(),
    /** blank token 惩罚值。默认 0；建议只在真实测试证明有收益时小幅调整。 */
    val blankPenalty: Float = 0f,
    /** 特征提取随机抖动幅度。移动端推理通常保持 0。 */
    val dither: Float = 0f,
    /**
     * 单个 OfflineStream 的最长秒数，用于限制 native 音频缓存。达到上限时自动输出 FinalResult
     * 并继续下一段识别。默认 120 秒；常见语句建议 10~120 秒。
     */
    val maxInputSeconds: Float = 120f,
) : AsrEngineConfig {

    init {
        require(decodingMethod.isNotBlank()) { "decodingMethod 不能为空" }
        require(maxActivePaths > 0) { "maxActivePaths 必须大于 0" }
        require(blankPenalty.isFinite() && blankPenalty >= 0f) {
            "blankPenalty 必须是大于等于 0 的有限数"
        }
        require(dither.isFinite() && dither >= 0f) { "dither 必须是大于等于 0 的有限数" }
        require(maxInputSeconds.isFinite() && maxInputSeconds > 0f) {
            "maxInputSeconds 必须是大于 0 的有限数"
        }
        ruleFsts.forEach(::validateRelativePath)
        ruleFars.forEach(::validateRelativePath)
    }
}
