package com.jdcr.jdcrsherpa

data class SherpaRecognitionResult(
    val text: String,
    val tokens: List<String>,
    val timestamps: List<Float>,
)

sealed interface SherpaEvent {

    /** VAD 经过最短语音时长确认后进入说话状态。 */
    object SpeechStarted : SherpaEvent

    /** VAD 检测到连续静音达到阈值，或当前 PCM 输入结束。 */
    object SpeechEnded : SherpaEvent

    data class KeywordDetected(
        val keyword: String,
        val tokens: List<String>,
        val timestamps: List<Float>,
    ) : SherpaEvent

    data class PartialResult(
        val result: SherpaRecognitionResult,
    ) : SherpaEvent

    data class FinalResult(
        val result: SherpaRecognitionResult,
    ) : SherpaEvent
}

fun interface SherpaEventListener {
    /** 回调运行在 PCM 输入线程中，调用方不要在这里执行阻塞操作。 */
    fun onEvent(event: SherpaEvent)
}

enum class SherpaMode {
    UNINITIALIZED,
    STOPPED,
    KEYWORD_SPOTTING,
    RECOGNIZING,
}
