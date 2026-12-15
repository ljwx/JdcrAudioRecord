package com.jdcr.jdcraudiorecord.state

import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo

/** 一次启动操作的最终结果。 */
sealed interface JdcrRecordStartOutcome {

    /** AudioRecord 和所有 Sink 均已完成启动。 */
    data class Started(val info: JdcrRecordingInfo) : JdcrRecordStartOutcome

    /** 启动阶段发生异常，相关资源已经完成清理。 */
    data class Failed(val cause: Throwable) : JdcrRecordStartOutcome

    /** 当前已有录音任务正在启动、录音、暂停或停止。 */
    object Already : JdcrRecordStartOutcome

    /** 录音器已经销毁，不能再接收启动请求。 */
    object Rejected : JdcrRecordStartOutcome

    /** 启动完成前收到了停止或销毁请求。 */
    object Aborted : JdcrRecordStartOutcome
}
