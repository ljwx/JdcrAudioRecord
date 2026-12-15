package com.jdcr.jdcrsherpa.config

data class SherpaOnlineModel(
    /** 模型目录来源。模型相关的高级资源也应放在这个目录中。 */
    val source: SherpaModelSource,
    /** 在线模型类型及其文件。 */
    val files: SherpaOnlineModelFiles,
    /** tokens 文件，相对于 [source] 目录。 */
    val tokens: String = "tokens.txt",
    /** ONNX Runtime 线程数，移动端通常从 1~2 开始实测。 */
    val numThreads: Int = 2,
    /** ONNX Runtime provider；Android 通常使用 `cpu`。 */
    val provider: String = "cpu",
    /** 是否输出 sherpa native 调试日志。 */
    val debug: Boolean = false,
    /** 模型明确要求时填写 model type；普通模型保持空字符串。 */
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

sealed interface SherpaOnlineModelFiles {

    data class Transducer(
        val encoder: String = "encoder.int8.onnx",
        val decoder: String = "decoder.int8.onnx",
        val joiner: String = "joiner.int8.onnx",
    ) : SherpaOnlineModelFiles {
        init {
            validateRelativePath(encoder)
            validateRelativePath(decoder)
            validateRelativePath(joiner)
        }
    }

    data class Paraformer(
        val encoder: String,
        val decoder: String,
    ) : SherpaOnlineModelFiles {
        init {
            validateRelativePath(encoder)
            validateRelativePath(decoder)
        }
    }

    data class Zipformer2Ctc(
        val model: String,
    ) : SherpaOnlineModelFiles {
        init {
            validateRelativePath(model)
        }
    }
}
