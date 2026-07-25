package com.jdcr.jdcraudiorecord

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.sink.file.JdcrAacM4aFileSink
import com.jdcr.jdcraudiorecord.sink.JdcrVolumeSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartResult
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState
import com.jdcr.jdcraudiorecord.ui.theme.JdcrAudioRecordTheme
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRecorder: JdcrAudioRecorder? = null
    private var recorderStateJob: Job? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            Toast.makeText(
                this,
                "需要录音权限才能演示",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JdcrAudioRecordLog.enable(true)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        enableEdgeToEdge()
        setContent {
            JdcrAudioRecordTheme {
                var recorderState by remember {
                    mutableStateOf<JdcrRecordingState>(
                        JdcrRecordingState.Idle,
                    )
                }
                var level by remember { mutableFloatStateOf(0f) }
                var m4aPath by remember { mutableStateOf<String?>(null) }
                val isActive = recorderState.isActive
                val isPaused = recorderState is JdcrRecordingState.Paused
                val canPause = recorderState is JdcrRecordingState.Recording ||
                    isPaused

                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(
                            16.dp,
                            Alignment.CenterVertically,
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            when {
                                isPaused -> "已暂停输出，麦克风仍在采集"
                                recorderState is JdcrRecordingState.Starting ->
                                    "正在启动录音"
                                recorderState is JdcrRecordingState.Recording ->
                                    "正在录音"
                                recorderState is JdcrRecordingState.Stopping ->
                                    "正在停止录音"
                                recorderState is JdcrRecordingState.Failed ->
                                    "录音失败"
                                else -> "已停止"
                            },
                        )
                        LinearProgressIndicator(
                            progress = { level },
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        m4aPath?.let { path ->
                            Text("AAC 文件：\n$path")
                        }

                        if (canPause) {
                            Button(
                                onClick = {
                                    if (isPaused) {
                                        activeRecorder?.resume()
                                    } else {
                                        activeRecorder?.pause()
                                    }
                                },
                            ) {
                                Text(if (isPaused) "恢复输出" else "暂停输出")
                            }
                        }

                        Button(
                            enabled = recorderState !is JdcrRecordingState.Starting &&
                                recorderState !is JdcrRecordingState.Stopping,
                            onClick = {
                                if (isActive) {
                                    activeRecorder?.stop()
                                    level = 0f
                                } else {
                                    startDemoRecording(
                                        onLevel = { level = it },
                                        onFileCreated = { path ->
                                            m4aPath = path
                                        },
                                        onStateChanged = { recorderState = it },
                                    )
                                }
                            },
                        ) {
                            Text(if (isActive) "停止" else "开始录音")
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        recorderStateJob?.cancel()
        recorderStateJob = null
        activeRecorder?.destroy()
        activeRecorder = null
        super.onDestroy()
    }

    private fun startDemoRecording(
        onLevel: (Float) -> Unit,
        onFileCreated: (String) -> Unit,
        onStateChanged: (JdcrRecordingState) -> Unit,
    ) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        val outputFile = File(
            cacheDir,
            "jdcr_record_${System.currentTimeMillis()}.m4a",
        )
        val recorder = JdcrAudioRecorder(
            config = JdcrAudioRecordConfig(),
            sinks = listOf(
                JdcrVolumeSink { _, normalized ->
                    mainHandler.post { onLevel(normalized) }
                },
                JdcrAacM4aFileSink(outputFile),
            ),
        )

        recorderStateJob?.cancel()
        activeRecorder = recorder
        onFileCreated(outputFile.absolutePath)
        recorderStateJob = lifecycleScope.launch {
            recorder.state
                .onEach { state ->
                    onStateChanged(state)
                    if (state is JdcrRecordingState.Failed) {
                        Toast.makeText(
                            this@MainActivity,
                            "录音失败：${state.cause.message}",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    if (state.isTerminal && activeRecorder === recorder) {
                        activeRecorder = null
                        recorder.destroy()
                    }
                }
                .takeWhile { !it.isTerminal }
                .collect {}
        }

        val startResult = recorder.start()
        if (startResult is JdcrRecordStartResult.Rejected) {
            recorderStateJob?.cancel()
            recorderStateJob = null
            activeRecorder = null
            recorder.destroy()
            onStateChanged(JdcrRecordingState.Failed(Exception("失败")))
            Toast.makeText(
                this,
                "启动录音失败：$startResult",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private val JdcrRecordingState.isActive: Boolean
        get() = this is JdcrRecordingState.Starting ||
            this is JdcrRecordingState.Recording ||
            this is JdcrRecordingState.Paused ||
            this is JdcrRecordingState.Stopping

    private val JdcrRecordingState.isTerminal: Boolean
        get() = this is JdcrRecordingState.Stopped ||
            this is JdcrRecordingState.Failed ||
            this is JdcrRecordingState.Destroyed
}
