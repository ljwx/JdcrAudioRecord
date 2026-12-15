package com.jdcr.jdcrsherpa.config

data class SherpaOfflineModel(
    /** 模型目录来源。模型相关的高级资源也应放在这个目录中。 */
    val source: SherpaModelSource,
    /** 离线模型类型及其文件。 */
    val files: SherpaOfflineModelFiles,
    /** tokens 文件，相对于 [source] 目录。 */
    val tokens: String = "tokens.txt",
    /** ONNX Runtime 线程数，移动端通常从 1~2 开始实测。 */
    val numThreads: Int = 2,
    /** ONNX Runtime provider；Android 通常使用 `cpu`。 */
    val provider: String = "cpu",
    /** 是否输出 sherpa native 调试日志。 */
    val debug: Boolean = false,
    /** 模型明确要求时填写 model type；普通 Paraformer 保持空字符串。 */
    val modelType: String = "",
    /** 热词等功能需要时填写 modeling unit，例如 `bpe`；必须与模型说明一致。 */
    val modelingUnit: String = "",
    /** BPE 词表文件，相对于 [source] 目录；非 BPE 模型保持 null。 */
    val bpeVocab: String? = null,
) {

    init {
        validateRelativePath(tokens)
        require(numThreads > 0) { "numThreads 必须大于 0" }
        require(provider.isNotBlank()) { "provider 不能为空" }
        bpeVocab?.let(::validateRelativePath)
    }
}

/** 当前先开放用户计划使用的 Offline Paraformer；后续模型类型可在这里继续扩展。 */
sealed interface SherpaOfflineModelFiles {

    data class Paraformer(
        val model: String = "model.int8.onnx",
    ) : SherpaOfflineModelFiles {
        init {
            validateRelativePath(model)
        }
    }
}
