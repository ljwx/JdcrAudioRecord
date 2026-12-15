@file:JvmName("JdcrAudioSinkKt")

package com.jdcr.jdcraudiorecord.sink

internal fun Throwable?.appendFailure(error: Throwable): Throwable {
    if (this == null) {
        return error
    }
    if (this !== error) {
        addSuppressed(error)
    }
    return this
}
