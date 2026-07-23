package com.jdcr.jdcraudiorecord.config

sealed interface AudioSourcePolicy {
    data class Exact(val source: Int) : AudioSourcePolicy {
        init {
            require(source >= 0) {
                "音频源不能小于 0"
            }
        }
    }

    data class Fallback(val sources: List<Int>) : AudioSourcePolicy {
        init {
            require(sources.isNotEmpty()) {
                "音频源列表不能为空"
            }
            require(sources.all { it >= 0 }) {
                "音频源不能小于 0"
            }
        }
    }
}
