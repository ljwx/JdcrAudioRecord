package com.jdcr.jdcrsherpa.config

/** sherpa-onnx 离线 CT-Transformer 标点模型配置。 */
data class PunctuationEngineConfig(
    /** 标点模型目录来源。 */
    val source: SherpaModelSource,
    /** CT-Transformer ONNX 文件，相对于 [source] 目录。 */
    val model: String = "model.int8.onnx",
    /** ONNX Runtime 线程数，移动端通常使用 1~2。 */
    val numThreads: Int = 1,
    /** ONNX Runtime provider；Android 通常使用 `cpu`。 */
    val provider: String = "cpu",
    /** 是否输出 sherpa native 调试日志。 */
    val debug: Boolean = false,
) {

    init {
        validateRelativePath(model)
        require(numThreads > 0) { "numThreads 必须大于 0" }
        require(provider.isNotBlank()) { "provider 不能为空" }
    }
}
