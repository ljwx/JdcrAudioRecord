package com.jdcr.jdcraudiorecord.state

import com.jdcr.jdcraudiorecord.data.JdcrRecordingInfo

sealed interface JdcrRecordingState {

    object Idle : JdcrRecordingState

    object Starting : JdcrRecordingState

    data class Recording(val info: JdcrRecordingInfo) : JdcrRecordingState

    data class Paused(val info: JdcrRecordingInfo) : JdcrRecordingState

    object Stopping : JdcrRecordingState

    object Stopped : JdcrRecordingState

    data class Failed(val cause: Throwable) : JdcrRecordingState

    object Destroyed : JdcrRecordingState

}
