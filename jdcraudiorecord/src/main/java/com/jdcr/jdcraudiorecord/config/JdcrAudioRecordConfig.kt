package com.jdcr.jdcraudiorecord.config

import android.media.AudioFormat
import android.media.MediaRecorder

/**
 * int sampleRate = 16000; // 语音识别最佳采样率
 * int channelConfig = AudioFormat.CHANNEL_IN_MONO; // 单声道节省资源
 * int audioFormat = AudioFormat.ENCODING_PCM_16BIT; // 兼容性最佳
 * int bufferSize = (sampleRate / 100) * 2; // 计算10ms所需的缓冲区大小
 * bufferSize = Math.max(bufferSize, AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat));
 *
 */

data class JdcrAudioRecordConfig(
    val audioSource: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION,
    val sampleRate: Int = 16000,
    val channelConfig: Int = AudioFormat.CHANNEL_IN_MONO,
    val audioFormat: Int = AudioFormat.ENCODING_PCM_16BIT,
)
