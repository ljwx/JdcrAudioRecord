package com.jdcr.jdcraudiorecord.exception

import com.jdcr.jdcraudiorecord.config.JdcrPcmFormat

sealed class JdcrAudioRecordException(message: String, cause: Throwable? = null) :
    Exception(message, cause) {

    class PermissionDenied(
        message: String,
        cause: Throwable? = null,
    ) : JdcrAudioRecordException(
        message = message,
        cause = cause,
    )

    class SourceUnsupported(
        message: String,
        val audioSource: Int,
        cause: Throwable? = null,
    ) : JdcrAudioRecordException(
        message = "$message：audioSource=$audioSource",
        cause = cause,
    )

    class FormatUnsupported(
        message: String,
        val format: JdcrPcmFormat,
        val minBufferSizeResult: Int? = null,
    ) : JdcrAudioRecordException(
        message = buildString {
            append("$message：format=$format")
            if (minBufferSizeResult != null) {
                append("，minBufferSizeResult=$minBufferSizeResult")
            }
        },
    )

    class StartFailed(
        message: String,
        val audioSource: Int,
        cause: Throwable? = null,
    ) : JdcrAudioRecordException(
        message = "$message：audioSource=$audioSource",
        cause = cause,
    )

    class ReadFailed(
        message: String,
        val errorCode: Int? = null,
    ) : JdcrAudioRecordException(
        message = if (errorCode == null) {
            message
        } else {
            "$message：errorCode=$errorCode"
        },
    )

    class ConsumerTooSlow(message: String, val queueCapacity: Int) :
        JdcrAudioRecordException(message = "$message,capacity=${queueCapacity}")

    class SinkFailed(
        message: String,
        val sinkName: String,
        cause: Throwable,
    ) : JdcrAudioRecordException(
        message = "$message：sink=$sinkName",
        cause = cause,
    )

}
