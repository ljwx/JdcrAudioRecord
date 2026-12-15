package com.jdcr.jdcrsherpa.config

import java.io.File

/** 模型由宿主 App 提供，SDK 只消费资源，不负责复制、下载或更新。 */
sealed interface SherpaModelSource {

    /** [directory] 是相对于宿主 App assets 根目录的路径。 */
    data class Assets(val directory: String) : SherpaModelSource {
        init {
            validateRelativePath(directory, allowEmpty = true)
        }
    }

    /** [directory] 可以是宿主 App 的 filesDir、缓存目录或下载后的任意可读目录。 */
    data class FileDirectory(val directory: File) : SherpaModelSource {
        init {
            require(directory.path.isNotBlank()) { "模型目录不能为空" }
        }
    }
}

internal fun validateRelativePath(path: String, allowEmpty: Boolean = false) {
    if (allowEmpty && path.isEmpty()) return
    require(path.isNotBlank()) { "资源路径不能为空" }
    require(!File(path).isAbsolute) { "资源路径必须相对于模型目录: $path" }
    require(path.replace('\\', '/').split('/').none { it == ".." }) {
        "资源路径不能包含 ..: $path"
    }
}
