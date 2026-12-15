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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.sink.file.JdcrAacM4aFileSink
import com.jdcr.jdcraudiorecord.sink.JdcrVolumeSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartResult
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState
import com.jdcr.jdcraudiorecord.ui.theme.JdcrAudioRecordTheme
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import com.jdcr.jdcrsherpa.JdcrSherpaManager
import com.jdcr.jdcrsherpa.SherpaEvent
import com.jdcr.jdcrsherpa.SherpaEventListener
import com.jdcr.jdcrsherpa.audio.JdcrSherpaAudioSink
import com.jdcr.jdcrsherpa.config.AsrEndpointConfig
import com.jdcr.jdcrsherpa.config.JdcrSherpaConfig
import com.jdcr.jdcrsherpa.config.KwsEngineConfig
import com.jdcr.jdcrsherpa.config.OfflineAsrEngineConfig
import com.jdcr.jdcrsherpa.config.OnlineAsrEngineConfig
import com.jdcr.jdcrsherpa.config.PunctuationEngineConfig
import com.jdcr.jdcrsherpa.config.SherpaKeywords
import com.jdcr.jdcrsherpa.config.SherpaModelSource
import com.jdcr.jdcrsherpa.config.SherpaOfflineModel
import com.jdcr.jdcrsherpa.config.SherpaOfflineModelFiles
import com.jdcr.jdcrsherpa.config.SherpaOnlineModel
import com.jdcr.jdcrsherpa.config.SherpaOnlineModelFiles
import com.jdcr.jdcrsherpa.config.SherpaVadModel
import com.jdcr.jdcrsherpa.config.VadEngineConfig
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeRecorder: JdcrAudioRecorder? = null
    private var recorderStateJob: Job? = null
    private var sherpaRecorder: JdcrAudioRecorder? = null
    private var sherpaRecorderStateJob: Job? = null
    private var sherpa: JdcrSherpaManager? = null
    @Volatile
    private var configuredAsrMode: SherpaTestMode? = null
    @Volatile
    private var configuredOnlineModel: OnlineAsrModelOption? = null
    @Volatile
    private var activeSherpaMode: SherpaTestMode? = null
    @Volatile
    private var offlineAutoSegmentationEnabled = false
    private val offlineSegmentFinishing = AtomicBoolean(false)
    private var preferredAsrMode = SherpaTestMode.OFFLINE_ASR
    private var preferredOnlineModel = OnlineAsrModelOption.LARGE_2025
    private val sherpaUiState = MutableStateFlow(SherpaDemoUiState())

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
                var selectedTab by remember { mutableStateOf(DemoTab.SHERPA) }
                var selectedSherpaMode by remember {
                    mutableStateOf(SherpaTestMode.OFFLINE_ASR)
                }
                var selectedOnlineModel by remember {
                    mutableStateOf(OnlineAsrModelOption.LARGE_2025)
                }
                val sherpaUi by sherpaUiState.collectAsState()
                val isActive = recorderState.isActive
                val isPaused = recorderState is JdcrRecordingState.Paused
                val canPause = recorderState is JdcrRecordingState.Recording ||
                    isPaused

                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                    ) {
                        TabRow(selectedTabIndex = selectedTab.ordinal) {
                            DemoTab.values().forEach { tab ->
                                Tab(
                                    selected = selectedTab == tab,
                                    onClick = { selectedTab = tab },
                                    text = { Text(tab.label) },
                                )
                            }
                        }

                        when (selectedTab) {
                            DemoTab.RECORDER -> Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("录音组件测试")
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

                            DemoTab.SHERPA -> Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = "Sherpa 完整功能验证",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                TabRow(selectedTabIndex = selectedSherpaMode.ordinal) {
                                    SherpaTestMode.values().forEach { mode ->
                                        Tab(
                                            selected = selectedSherpaMode == mode,
                                            onClick = {
                                                if (requestSherpaMode(mode)) {
                                                    selectedSherpaMode = mode
                                                }
                                            },
                                            text = {
                                                Text(
                                                    text = mode.label,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            },
                                        )
                                    }
                                }
                                if (selectedSherpaMode == SherpaTestMode.ONLINE_ASR) {
                                    TabRow(selectedTabIndex = selectedOnlineModel.ordinal) {
                                        OnlineAsrModelOption.values().forEach { model ->
                                            Tab(
                                                selected = selectedOnlineModel == model,
                                                onClick = {
                                                    if (requestOnlineModel(model)) {
                                                        selectedOnlineModel = model
                                                    }
                                                },
                                                text = { Text(model.label) },
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = if (selectedSherpaMode == SherpaTestMode.ONLINE_ASR) {
                                        selectedOnlineModel.modelName
                                    } else {
                                        selectedSherpaMode.modelName
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = if (selectedSherpaMode == SherpaTestMode.ONLINE_ASR) {
                                        selectedOnlineModel.description
                                    } else {
                                        selectedSherpaMode.description
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    text = "输出方式：${selectedSherpaMode.outputBehavior}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                HorizontalDivider()
                                Text(
                                    text = sherpaUi.status,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                sherpaUi.loadedModel?.let { loadedModel ->
                                    Text(
                                        text = "已加载：$loadedModel",
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (sherpaUi.partialResult.isNotEmpty()) {
                                    Text(
                                        text = "实时结果：${sherpaUi.partialResult}",
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "识别记录",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (sherpaUi.finalResults.isEmpty()) {
                                        Text(
                                            text = "暂无结果",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    } else {
                                        sherpaUi.finalResults.forEachIndexed { index, result ->
                                            Text("${index + 1}. $result")
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        enabled = !sherpaUi.isBusy && !sherpaUi.isRecording,
                                        onClick = { preloadSherpa(selectedSherpaMode) },
                                    ) {
                                        Text("预加载模型")
                                    }
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        enabled = !sherpaUi.isBusy && !sherpaUi.isRecording,
                                        onClick = { startSherpaTest(selectedSherpaMode) },
                                    ) {
                                        Text("开始识别")
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        enabled = !sherpaUi.isBusy &&
                                            sherpaUi.isRecording &&
                                            selectedSherpaMode.isAsr,
                                        onClick = ::finishCurrentSherpaSegment,
                                    ) {
                                        Text("立即结束本句")
                                    }
                                    Button(
                                        modifier = Modifier.weight(1f),
                                        enabled = sherpaUi.isRecording,
                                        onClick = ::stopSherpaTest,
                                    ) {
                                        Text("停止识别")
                                    }
                                }
                                TextButton(
                                    modifier = Modifier.align(Alignment.End),
                                    enabled = !sherpaUi.isBusy,
                                    onClick = ::clearSherpaResults,
                                ) {
                                    Text("清空识别记录")
                                }
                            }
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
        sherpaRecorderStateJob?.cancel()
        sherpaRecorderStateJob = null
        sherpaRecorder?.destroy()
        sherpaRecorder = null
        offlineAutoSegmentationEnabled = false
        activeSherpaMode = null
        sherpa?.release()
        sherpa = null
        configuredAsrMode = null
        configuredOnlineModel = null
        super.onDestroy()
    }

    private fun preloadSherpa(mode: SherpaTestMode) {
        if (sherpaUiState.value.isBusy || sherpaRecorder != null) return

        updateSherpaUi(
            isBusy = true,
            status = "正在预加载 ${mode.label}...",
            partialResult = "",
        )
        lifecycleScope.launch {
            val startedAtNanos = System.nanoTime()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    obtainSherpa(mode).initialize()
                }
            }
            result.onSuccess {
                val elapsedMillis = (System.nanoTime() - startedAtNanos) / 1_000_000L
                updateSherpaUi(
                    isBusy = false,
                    status = "模型预加载完成，耗时 ${elapsedMillis}ms",
                    loadedModel = loadedSherpaDescription(),
                )
            }.onFailure { error ->
                updateSherpaUi(
                    isBusy = false,
                    status = "模型预加载失败：${error.message}",
                )
            }
        }
    }

    private fun startSherpaTest(mode: SherpaTestMode) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (activeRecorder != null) {
            Toast.makeText(this, "请先停止普通录音测试", Toast.LENGTH_SHORT).show()
            return
        }
        if (sherpaUiState.value.isBusy || sherpaRecorder != null) return

        updateSherpaUi(
            isBusy = true,
            status = "正在启动 ${mode.label}...",
            partialResult = "",
        )
        lifecycleScope.launch {
            val result = runCatching {
                val currentSherpa = withContext(Dispatchers.IO) {
                    obtainSherpa(mode).also { it.initialize() }
                }
                when (mode) {
                    SherpaTestMode.ONLINE_ASR,
                    SherpaTestMode.OFFLINE_ASR -> currentSherpa.startRecognition()

                    SherpaTestMode.KWS -> currentSherpa.startKeywordSpotting()
                }
                activeSherpaMode = mode
                offlineAutoSegmentationEnabled = mode == SherpaTestMode.OFFLINE_ASR
                startSherpaRecorder(currentSherpa)
            }

            result.onSuccess {
                updateSherpaUi(
                    isBusy = false,
                    isRecording = sherpaRecorder != null,
                    status = "${mode.label} 识别中",
                    loadedModel = loadedSherpaDescription(),
                )
            }.onFailure { error ->
                offlineAutoSegmentationEnabled = false
                activeSherpaMode = null
                updateSherpaUi(
                    isBusy = false,
                    isRecording = false,
                    status = "${mode.label} 启动失败：${error.message}",
                )
            }
        }
    }

    private fun requestSherpaMode(mode: SherpaTestMode): Boolean {
        if (mode.isAsr) {
            preferredAsrMode = mode
        }
        if (!sherpaUiState.value.isRecording) return true
        if (sherpaUiState.value.isBusy) return false

        if (mode.isAsr && configuredAsrMode != mode) {
            Toast.makeText(
                this,
                "Online/Offline 切换需要先停止；当前 ASR 与 KWS 可以直接切换",
                Toast.LENGTH_SHORT,
            ).show()
            return false
        }
        return switchSherpaMode(mode)
    }

    private fun requestOnlineModel(model: OnlineAsrModelOption): Boolean {
        if (sherpaUiState.value.isRecording || sherpaUiState.value.isBusy) {
            Toast.makeText(this, "切换 Online 模型前请先停止识别", Toast.LENGTH_SHORT).show()
            return false
        }
        preferredOnlineModel = model
        return true
    }

    private fun switchSherpaMode(mode: SherpaTestMode): Boolean {
        val currentSherpa = sherpa ?: return false
        return runCatching {
            when (mode) {
                SherpaTestMode.ONLINE_ASR,
                SherpaTestMode.OFFLINE_ASR -> currentSherpa.startRecognition()

                SherpaTestMode.KWS -> currentSherpa.startKeywordSpotting()
            }
            activeSherpaMode = mode
            offlineAutoSegmentationEnabled = mode == SherpaTestMode.OFFLINE_ASR
        }.onSuccess {
            updateSherpaUi(
                status = "${mode.label} 识别中",
                partialResult = "",
            )
        }.onFailure { error ->
            updateSherpaUi(status = "切换 ${mode.label} 失败：${error.message}")
        }.isSuccess
    }

    private fun obtainSherpa(mode: SherpaTestMode): JdcrSherpaManager {
        val requiredAsrMode = if (mode.isAsr) {
            mode
        } else {
            configuredAsrMode ?: preferredAsrMode
        }
        val requiredOnlineModel = preferredOnlineModel.takeIf {
            requiredAsrMode == SherpaTestMode.ONLINE_ASR
        }
        sherpa?.takeIf {
            configuredAsrMode == requiredAsrMode &&
                configuredOnlineModel == requiredOnlineModel
        }?.let { return it }

        check(sherpaRecorder == null) { "切换 Online/Offline 前必须先停止录音" }
        sherpa?.release()
        sherpa = null
        configuredAsrMode = null
        configuredOnlineModel = null

        val asrConfig = when (requiredAsrMode) {
            SherpaTestMode.ONLINE_ASR -> OnlineAsrEngineConfig(
                model = SherpaOnlineModel(
                    source = SherpaModelSource.Assets(requiredOnlineModel!!.assetDirectory),
                    files = SherpaOnlineModelFiles.Transducer(
                        encoder = requiredOnlineModel.encoder,
                        decoder = requiredOnlineModel.decoder,
                        joiner = requiredOnlineModel.joiner,
                    ),
                    modelingUnit = requiredOnlineModel.modelingUnit,
                ),
                enableEndpoint = true,
                endpoint = AsrEndpointConfig(
                    emptyTrailingSilenceSeconds = 2.4f,
                    speechTrailingSilenceSeconds = 1.2f,
                    maxUtteranceSeconds = 20f,
                ),
            )

            SherpaTestMode.OFFLINE_ASR -> OfflineAsrEngineConfig(
                model = SherpaOfflineModel(
                    source = SherpaModelSource.Assets("sherpa_offline_asr_model"),
                    files = SherpaOfflineModelFiles.Paraformer(
                        model = "model.int8.onnx",
                    ),
                    modelType = "paraformer",
                ),
            )

            SherpaTestMode.KWS -> error("KWS 必须复用已选择的 ASR 配置")
        }

        val kwsModel = SherpaOnlineModel(
            source = SherpaModelSource.Assets("sherpa_kws_model"),
            files = SherpaOnlineModelFiles.Transducer(
                encoder = "encoder.onnx",
                decoder = "decoder.onnx",
                joiner = "joiner.onnx",
            ),
        )
        return JdcrSherpaManager(
            context = applicationContext,
            config = JdcrSherpaConfig(
                asr = asrConfig,
                keywordSpotter = KwsEngineConfig(
                    model = kwsModel,
                    keywords = SherpaKeywords.File("keywords.txt"),
                    maxActivePaths = 10,
                    keywordsScore = 1.2f,
                    keywordsThreshold = 0.1f,
                    numTrailingBlanks = 1,
                ),
                punctuation = PunctuationEngineConfig(
                    source = SherpaModelSource.Assets("sherpa_punctuation"),
                ),
                vad = VadEngineConfig(
                    source = SherpaModelSource.Assets("sherpa_vad_model"),
                    model = SherpaVadModel.Silero(
                        minSilenceDurationSeconds = 0.8f,
                        minSpeechDurationSeconds = 0.2f,
                        maxSpeechDurationSeconds = 20f,
                    ),
                ),
            ),
            listener = SherpaEventListener(::handleSherpaEvent),
        ).also {
            sherpa = it
            configuredAsrMode = requiredAsrMode
            configuredOnlineModel = requiredOnlineModel
        }
    }

    private fun startSherpaRecorder(currentSherpa: JdcrSherpaManager) {
        check(
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        ) { "录音权限已被撤销" }

        val recorder = JdcrAudioRecorder(
            config = JdcrAudioRecordConfig(queueCapacity = 500),
            sinks = listOf(JdcrSherpaAudioSink(currentSherpa)),
        )
        sherpaRecorder = recorder
        sherpaRecorderStateJob?.cancel()
        sherpaRecorderStateJob = lifecycleScope.launch {
            recorder.state
                .onEach { state ->
                    updateSherpaUi(isRecording = state.isActive)
                    if (state is JdcrRecordingState.Failed) {
                        updateSherpaUi(status = "Sherpa 录音失败：${state.cause.message}")
                    }
                    if (state.isTerminal && sherpaRecorder === recorder) {
                        sherpaRecorder = null
                        offlineAutoSegmentationEnabled = false
                        activeSherpaMode = null
                        runCatching { currentSherpa.stop() }
                        recorder.destroy()
                    }
                }
                .takeWhile { !it.isTerminal }
                .collect {}
        }

        val startResult = recorder.start()
        if (startResult is JdcrRecordStartResult.Rejected) {
            sherpaRecorderStateJob?.cancel()
            sherpaRecorderStateJob = null
            sherpaRecorder = null
            offlineAutoSegmentationEnabled = false
            activeSherpaMode = null
            recorder.destroy()
            error("录音请求被拒绝")
        }
    }

    private fun stopSherpaTest() {
        offlineAutoSegmentationEnabled = false
        val recorder = sherpaRecorder
        if (recorder == null) {
            runCatching { sherpa?.stop() }
            activeSherpaMode = null
            updateSherpaUi(isRecording = false, status = "识别已停止")
            return
        }
        recorder.stop()
        updateSherpaUi(status = "正在停止识别...")
    }

    private fun handleSherpaEvent(event: SherpaEvent) {
        mainHandler.post {
            when (event) {
                SherpaEvent.SpeechStarted -> updateSherpaUi(
                    status = "检测到说话",
                )

                SherpaEvent.SpeechEnded -> updateSherpaUi(
                    status = if (activeSherpaMode == SherpaTestMode.OFFLINE_ASR) {
                        "检测到句尾，正在离线解码..."
                    } else {
                        "检测到静音"
                    },
                )

                is SherpaEvent.KeywordDetected -> updateSherpaUi(
                    status = "KWS 已识别关键词",
                    finalResults = appendSherpaResult("关键词：${event.keyword}"),
                )

                is SherpaEvent.PartialResult -> updateSherpaUi(
                    status = "ASR 识别中",
                    partialResult = event.result.text,
                )

                is SherpaEvent.FinalResult -> updateSherpaUi(
                    status = "ASR 已输出最终结果，继续监听下一句",
                    partialResult = "",
                    finalResults = appendSherpaResult(event.result.text),
                )
            }
        }
        if (event === SherpaEvent.SpeechEnded) {
            finishOfflineSegmentFromVad()
        }
    }

    private fun finishOfflineSegmentFromVad() {
        if (!offlineAutoSegmentationEnabled ||
            activeSherpaMode != SherpaTestMode.OFFLINE_ASR ||
            !offlineSegmentFinishing.compareAndSet(false, true)
        ) {
            return
        }
        try {
            sherpa?.finishInput()
        } catch (error: Throwable) {
            mainHandler.post {
                updateSherpaUi(status = "Offline ASR 自动分段失败：${error.message}")
            }
        } finally {
            offlineSegmentFinishing.set(false)
        }
    }

    private fun finishCurrentSherpaSegment() {
        val currentSherpa = sherpa ?: return
        val currentMode = activeSherpaMode ?: return
        if (!currentMode.isAsr || !sherpaUiState.value.isRecording) return

        updateSherpaUi(isBusy = true, status = "正在结束当前句...")
        lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    if (currentMode == SherpaTestMode.OFFLINE_ASR) {
                        if (!offlineSegmentFinishing.compareAndSet(false, true)) {
                            return@withContext
                        }
                        try {
                            currentSherpa.finishInput()
                        } finally {
                            offlineSegmentFinishing.set(false)
                        }
                    } else {
                        currentSherpa.finishInput()
                    }
                }
            }
            result.onSuccess {
                updateSherpaUi(isBusy = false)
            }.onFailure { error ->
                updateSherpaUi(
                    isBusy = false,
                    status = "结束当前句失败：${error.message}",
                )
            }
        }
    }

    private fun clearSherpaResults() {
        updateSherpaUi(partialResult = "", finalResults = emptyList())
    }

    private fun appendSherpaResult(result: String): List<String> =
        (sherpaUiState.value.finalResults + result).takeLast(20)

    private fun loadedSherpaDescription(): String {
        val asr = configuredAsrMode ?: return ""
        val asrName = if (asr == SherpaTestMode.ONLINE_ASR) {
            configuredOnlineModel?.modelName ?: asr.modelName
        } else {
            asr.modelName
        }
        return "$asrName + 中文 KWS + Silero VAD + 离线标点"
    }

    private fun updateSherpaUi(
        isBusy: Boolean = sherpaUiState.value.isBusy,
        isRecording: Boolean = sherpaUiState.value.isRecording,
        status: String = sherpaUiState.value.status,
        partialResult: String = sherpaUiState.value.partialResult,
        finalResults: List<String> = sherpaUiState.value.finalResults,
        loadedModel: String? = sherpaUiState.value.loadedModel,
    ) {
        sherpaUiState.value = SherpaDemoUiState(
            isBusy = isBusy,
            isRecording = isRecording,
            status = status,
            partialResult = partialResult,
            finalResults = finalResults,
            loadedModel = loadedModel,
        )
    }

    private fun startDemoRecording(
        onLevel: (Float) -> Unit,
        onFileCreated: (String) -> Unit,
        onStateChanged: (JdcrRecordingState) -> Unit,
    ) {
        if (sherpaRecorder != null) {
            Toast.makeText(this, "请先停止 Sherpa 测试", Toast.LENGTH_SHORT).show()
            return
        }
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

private enum class OnlineAsrModelOption(
    val label: String,
    val modelName: String,
    val description: String,
    val assetDirectory: String,
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val modelingUnit: String,
) {
    EXISTING_BASELINE(
        label = "现有 24MB",
        modelName = "现有 Online Zipformer 基线模型",
        description = "流式 Transducer，模型和 tokens 合计 24,720,689 bytes。原始模型包名和训练集没有随文件保存，因此只作为现有 Demo 基线，不猜测具体版本。",
        assetDirectory = "sherpa_model",
        encoder = "encoder.onnx",
        decoder = "decoder.onnx",
        joiner = "joiner.onnx",
        modelingUnit = "",
    ),
    LARGE_2025(
        label = "Large 160MB",
        modelName = "Zipformer Large INT8（中文，2025-06-30）",
        description = "官方中文流式 Transducer，模型和 tokens 合计 167,360,920 bytes。模型更大不等于你的业务一定更准，需要与基线使用相同语句和环境实测。",
        assetDirectory = "sherpa_online_asr_model",
        encoder = "encoder.int8.onnx",
        decoder = "decoder.onnx",
        joiner = "joiner.int8.onnx",
        modelingUnit = "cjkchar",
    ),
}

private enum class SherpaTestMode(
    val label: String,
    val modelName: String,
    val description: String,
    val outputBehavior: String,
) {
    ONLINE_ASR(
        label = "Online ASR",
        modelName = "Online Zipformer 模型对比",
        description = "可在现有基线和 2025 Large INT8 之间切换。",
        outputBehavior = "边说边返回 Partial；静音约 1.2 秒或手动结束本句时返回 Final。",
    ),
    OFFLINE_ASR(
        label = "Offline ASR",
        modelName = "Paraformer Large INT8（中英及部分方言，2023-09-14）",
        description = "约 232MB 的非流式模型。整句上下文通常更完整，但每句话结束后才执行解码。",
        outputBehavior = "VAD 检测约 0.8 秒静音后自动逐句 Final，也可手动结束当前句。",
    ),
    KWS(
        label = "KWS",
        modelName = "中文拼音 KWS Transducer INT8",
        description = "约 4.8MB，关键词来自 keywords.txt，例如开心、耍酷、悠闲、喜欢、吃惊、跳舞、唱歌和摇滚。",
        outputBehavior = "持续监听，只在命中关键词时返回 KeywordDetected。",
    ),
    ;

    val isAsr: Boolean
        get() = this != KWS
}

private enum class DemoTab(val label: String) {
    RECORDER("录音"),
    SHERPA("Sherpa"),
}

private data class SherpaDemoUiState(
    val isBusy: Boolean = false,
    val isRecording: Boolean = false,
    val status: String = "尚未开始识别",
    val partialResult: String = "",
    val finalResults: List<String> = emptyList(),
    val loadedModel: String? = null,
)
