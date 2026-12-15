package com.jdcr.jdcrsherpa.engine

import android.content.Context
import android.content.res.AssetManager
import com.jdcr.jdcrsherpa.config.SherpaOfflineModel
import com.jdcr.jdcrsherpa.config.SherpaOfflineModelFiles
import com.jdcr.jdcrsherpa.config.SherpaModelSource
import com.jdcr.jdcrsherpa.config.SherpaOnlineModel
import com.jdcr.jdcrsherpa.config.SherpaOnlineModelFiles
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig
import java.io.File

private const val EMPTY_KEYWORDS_ASSET = "jdcrsherpa/empty_keywords.txt"

internal data class ResolvedSherpaModel(
    val assetManager: AssetManager?,
    val nativeConfig: OnlineModelConfig,
    val resource: ResolvedModelSource,
)

internal data class ResolvedSherpaOfflineModel(
    val assetManager: AssetManager?,
    val nativeConfig: OfflineModelConfig,
    val resource: ResolvedModelSource,
)

internal class ResolvedModelSource(
    private val context: Context,
    private val source: SherpaModelSource,
) {

    val assetManager: AssetManager?
        get() = if (source is SherpaModelSource.Assets) context.assets else null

    fun path(relativePath: String): String = when (source) {
        is SherpaModelSource.Assets -> {
            val directory = source.directory.trim('/')
            val path = if (directory.isEmpty()) relativePath else "$directory/$relativePath"
            context.assets.open(path).close()
            path
        }

        is SherpaModelSource.FileDirectory -> {
            val directory = source.directory.canonicalFile
            require(directory.isDirectory) { "模型目录不存在或不是目录: $directory" }

            val file = File(directory, relativePath).canonicalFile
            val insideDirectory = file.parentFile == directory ||
                file.path.startsWith(directory.path + File.separator)
            require(insideDirectory) { "模型文件不在指定目录内: $file" }
            require(file.isFile && file.canRead()) { "模型文件不存在或不可读: $file" }
            file.absolutePath
        }
    }

    fun directoryPath(relativePath: String): String = when (source) {
        is SherpaModelSource.Assets -> {
            val directory = source.directory.trim('/')
            val path = if (directory.isEmpty()) relativePath else "$directory/$relativePath"
            val entries = requireNotNull(context.assets.list(path)) { "模型资源目录不存在: $path" }
            require(entries.isNotEmpty()) { "模型资源目录不存在或为空: $path" }
            path
        }

        is SherpaModelSource.FileDirectory -> {
            val directory = source.directory.canonicalFile
            require(directory.isDirectory) { "模型目录不存在或不是目录: $directory" }

            val child = File(directory, relativePath).canonicalFile
            val insideDirectory = child == directory ||
                child.path.startsWith(directory.path + File.separator)
            require(insideDirectory) { "资源目录不在指定模型目录内: $child" }
            require(child.isDirectory && child.canRead()) { "资源目录不存在或不可读: $child" }
            child.absolutePath
        }
    }

    fun readText(relativePath: String): String {
        val resolvedPath = path(relativePath)
        return when (source) {
            is SherpaModelSource.Assets -> context.assets.open(resolvedPath).bufferedReader().use {
                it.readText()
            }

            is SherpaModelSource.FileDirectory -> File(resolvedPath).bufferedReader().use {
                it.readText()
            }
        }
    }

    fun emptyKeywordsPath(): String = when (source) {
        is SherpaModelSource.Assets -> {
            context.assets.open(EMPTY_KEYWORDS_ASSET).close()
            EMPTY_KEYWORDS_ASSET
        }

        is SherpaModelSource.FileDirectory -> {
            val directory = File(context.cacheDir, "jdcrsherpa")
            check(directory.isDirectory || directory.mkdirs()) {
                "无法创建 sherpa 缓存目录: $directory"
            }
            val file = File(directory, "empty_keywords.txt")
            check(file.isFile || file.createNewFile() || file.isFile) {
                "无法创建 sherpa 空关键词文件: $file"
            }
            file.absolutePath
        }
    }
}

internal fun SherpaOnlineModel.resolve(context: Context): ResolvedSherpaModel {
    val resource = ResolvedModelSource(context, source)
    val nativeConfig = OnlineModelConfig().apply {
        tokens = resource.path(this@resolve.tokens)
        numThreads = this@resolve.numThreads
        provider = this@resolve.provider
        debug = this@resolve.debug
        modelType = this@resolve.modelType
        modelingUnit = this@resolve.modelingUnit
        bpeVocab = this@resolve.bpeVocab?.let(resource::path).orEmpty()

        when (val modelFiles = files) {
            is SherpaOnlineModelFiles.Transducer -> {
                transducer = OnlineTransducerModelConfig(
                    encoder = resource.path(modelFiles.encoder),
                    decoder = resource.path(modelFiles.decoder),
                    joiner = resource.path(modelFiles.joiner),
                )
            }

            is SherpaOnlineModelFiles.Paraformer -> {
                paraformer = OnlineParaformerModelConfig(
                    encoder = resource.path(modelFiles.encoder),
                    decoder = resource.path(modelFiles.decoder),
                )
            }

            is SherpaOnlineModelFiles.Zipformer2Ctc -> {
                zipformer2Ctc = OnlineZipformer2CtcModelConfig(
                    model = resource.path(modelFiles.model),
                )
            }
        }
    }
    return ResolvedSherpaModel(resource.assetManager, nativeConfig, resource)
}

internal fun SherpaOfflineModel.resolve(context: Context): ResolvedSherpaOfflineModel {
    val resource = ResolvedModelSource(context, source)
    val nativeConfig = OfflineModelConfig().apply {
        tokens = resource.path(this@resolve.tokens)
        numThreads = this@resolve.numThreads
        provider = this@resolve.provider
        debug = this@resolve.debug
        modelType = this@resolve.modelType
        modelingUnit = this@resolve.modelingUnit
        bpeVocab = this@resolve.bpeVocab?.let(resource::path).orEmpty()

        when (val modelFiles = files) {
            is SherpaOfflineModelFiles.Paraformer -> {
                paraformer = OfflineParaformerModelConfig(
                    model = resource.path(modelFiles.model),
                )
            }
        }
    }
    return ResolvedSherpaOfflineModel(resource.assetManager, nativeConfig, resource)
}
