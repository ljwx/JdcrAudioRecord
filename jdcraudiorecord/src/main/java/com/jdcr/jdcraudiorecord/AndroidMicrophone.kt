package com.jdcr.jdcraudiorecord

import android.Manifest
import androidx.annotation.RequiresPermission
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartOutcome
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

@RequiresPermission(Manifest.permission.RECORD_AUDIO)
suspend fun recordMicrophone(sink: JdcrAudioSink, config: JdcrAudioRecordConfig = JdcrAudioRecordConfig()) {
    val recorder = JdcrAudioRecorder(config, listOf(sink))
    try {
        when (val start = recorder.startAndAwait()) {
            is JdcrRecordStartOutcome.Started -> {
                val end = recorder.state.first {
                    it is JdcrRecordingState.Failed || it == JdcrRecordingState.Stopped
                }
                if (end is JdcrRecordingState.Failed) throw end.cause
            }
            is JdcrRecordStartOutcome.Failed -> throw start.cause
            else -> error("录音未启动 $start")
        }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            try { recorder.stopAndAwait() } finally { recorder.destroyAndAwait() }
        }
    }
}
