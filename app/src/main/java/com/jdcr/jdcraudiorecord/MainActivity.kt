package com.jdcr.jdcraudiorecord

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.pipeline.sink.AacM4aFileSink
import com.jdcr.jdcraudiorecord.pipeline.sink.AudioVolumeSink
import com.jdcr.jdcraudiorecord.ui.theme.JdcrAudioRecordTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "需要录音权限才能演示", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        enableEdgeToEdge()
        setContent {
            JdcrAudioRecordTheme {
                var isRecording by remember { mutableStateOf(false) }
                var level by remember { mutableFloatStateOf(0f) }
                var m4aPath by remember { mutableStateOf<String?>(null) }
                var pipeline by remember { mutableStateOf<JdcrAudioRecordHelper?>(null) }

                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(
                            16.dp,
                            Alignment.CenterVertically
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (isRecording) "正在录音…" else "已停止"
                        )
                        LinearProgressIndicator(
                            progress = level,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                        Text(text = "音量（RMS 映射 0~1，教学用）")
                        m4aPath?.let { p ->
                            Text(
                                text = "AAC 文件：\n$p",
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                        Button(
                            onClick = {
                                if (isRecording) {
                                    pipeline?.stop()
                                    pipeline = null
                                    isRecording = false
                                } else {
                                    val outFile = File(
                                        cacheDir,
                                        "pipeline_demo_${System.currentTimeMillis()}.m4a"
                                    )
                                    m4aPath = outFile.absolutePath

                                    val config = JdcrAudioRecordConfig()

                                    val levelSink = AudioVolumeSink { _, norm ->
                                        mainHandler.post { level = norm }
                                    }
                                    val aacSink = AacM4aFileSink(
                                        outputPath = outFile.absolutePath,
                                        config = config,
                                    )

                                    val p = JdcrAudioRecordHelper(
                                        config = config,
                                        processors = emptyList(),
                                        sinks = listOf(levelSink, aacSink),
                                    )
                                    p.start()
                                    pipeline = p
                                    isRecording = true
                                }
                            }
                        ) {
                            Text(if (isRecording) "停止" else "开始（PCM→音量+ AAC .m4a）")
                        }
                    }
                }
            }
        }
    }
}
