package com.jdcr.jdcraudiorecord.state

import com.jdcr.jdcraudiorecord.JdcrAudioRecorder

sealed interface JdcrRecordStartResult {
    /** 本次非阻塞启动请求已受理；需要直接取得启动结果时改用 [JdcrAudioRecorder.startAndAwait]。 */
    object Accept : JdcrRecordStartResult

    /** 当前已有录音任务正在启动、录音、暂停或停止。 */
    object Already : JdcrRecordStartResult

    /** 录音器已经销毁，不能再接收启动请求。 */
    object Rejected : JdcrRecordStartResult
}
