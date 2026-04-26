package com.jdcr.jdcraudiorecord

import android.media.AudioFormat
import android.media.AudioRecord
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.data.PcmFrame
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

abstract class JdcrAudioRecordBase(private val config: JdcrAudioRecordConfig) : JdcrAudioRecord {

    val coroutineExceptionHandler = CoroutineExceptionHandler { _, e ->
        e.printStackTrace()
        JdcrAudioRecordLog.e("录音协程收到异常", e)
    }
    private val rootJob = SupervisorJob()
    private var coroutine: CoroutineScope =
        CoroutineScope(Dispatchers.Default + rootJob + coroutineExceptionHandler)

    private var audioRecorder: AudioRecord? = null

    @Volatile
    protected var isRecording = false
    private val channelCount = if (config.channelConfig == AudioFormat.CHANNEL_IN_MONO) 1 else 2
    private val minBuffer = AudioRecord.getMinBufferSize(
        config.sampleRate,
        config.channelConfig,
        config.audioFormat
    )

    @androidx.annotation.RequiresPermission(android.Manifest.permission.RECORD_AUDIO)
    private fun initAudioRecorder() {
        if (audioRecorder == null) {
            synchronized(this) {
                if (audioRecorder == null) {
                    audioRecorder = AudioRecord(
                        config.audioSource,
                        config.sampleRate,
                        config.channelConfig,
                        config.audioFormat,
                        minBuffer * 2
                    )
                    JdcrAudioRecordLog.i("AudioRecord初始化完成:$audioRecorder")
                }
            }
        }
    }

    @androidx.annotation.RequiresPermission(android.Manifest.permission.RECORD_AUDIO)
    override fun start(): Result<Boolean> {
        JdcrAudioRecordLog.i("触发录音开始,是否已在录音:$isRecording")
        if (isRecording) return Result.success(true)
        initAudioRecorder()
        audioRecorder?.let {
            isRecording = true
            onStart()
            it.startRecording()
            loopHandleBuffer(it)
            return Result.success(true)
        }
        return Result.failure(IllegalStateException("初始化AudioRecord失败"))
    }

    protected open fun onStart() {

    }

    private fun loopHandleBuffer(audioRecord: AudioRecord) {
        coroutine.launch {
            val buffer = ShortArray(minBuffer / 2)
            while (isRecording) {
                val read = audioRecord.read(buffer, 0, buffer.size)
                if (read > 0) {
                    onFrame(
                        PcmFrame(
                            data = buffer.copyOf(read),
                            sampleRate = config.sampleRate,
                            channelCount = channelCount,
                        )
                    )
                }
            }
        }
    }

    protected open fun onFrame(frame: PcmFrame) {

    }

    override fun stop() {
        JdcrAudioRecordLog.i("触发录音停止,是否在录音:$isRecording")
        if (!isRecording) return
        runCatching {
            isRecording = false
            if (audioRecorder?.state == AudioRecord.STATE_INITIALIZED) {
                audioRecorder?.stop()
            }
            rootJob.cancelChildren()
            audioRecorder?.release()
            onStop()
        }
    }

    protected open fun onStop() {

    }

    override fun release() {
        JdcrAudioRecordLog.i("触发录音资源释放")
        stop()
        audioRecorder = null
    }

}