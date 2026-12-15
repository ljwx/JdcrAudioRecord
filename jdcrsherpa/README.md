# jdcrsherpa

`jdcrsherpa` 是 sherpa-onnx 的 Android 薄封装，提供 Online/Offline ASR、KWS、可选模型 VAD、可选离线标点、模型预加载、快速模式切换和 native 生命周期管理。

模块只负责消费模型和 PCM，不负责下载、复制或更新模型。宿主 App 可以把模型放在 `assets`，也可以在运行时下载到任意可读文件目录。

## 模块内容

模块使用 sherpa-onnx `1.13.2` 的拆分形式：

- `libs/sherpa-onnx-java-1.13.2.jar` 提供 Java/Kotlin API。
- `src/main/jniLibs` 提供与 JAR 同版本的 `arm64-v8a` native 库。
- Demo App 的 `src/main/jniLibs` 另外提供同版本的 `armeabi-v7a` native 库；其他宿主如果需要 32 位支持，也必须自行提供这四个 `.so`。
- Online/Offline ASR、KWS、VAD、标点模型及 tokens/keywords 不打进本模块，由宿主 App 提供。
- `consumer-rules.pro` 会保留 sherpa-onnx 的 JNI 类，宿主开启 R8 时不需要重复配置。

当前模块的 `minSdk` 是 24，AAR 本身只包含 `arm64-v8a`，不支持 x86 和 x86_64 模拟器。

> JAR 和 JNI 库必须始终从同一个 sherpa-onnx release 提取并整体升级，不能只替换其中一部分。

## 职责边界

| 组件 | 职责 |
| --- | --- |
| 宿主 App | 下载和校验模型、选择保存目录、创建录音器、管理业务生命周期 |
| `JdcrAudioRecorder` | 采集 16-bit 单声道 PCM，并把数据发送给 Sink |
| `JdcrSherpaAudioSink` | 校验音频格式，把 PCM 转交给 `JdcrSherpaManager` |
| `JdcrSherpaManager` | 持有一种 ASR、可选 KWS/VAD/标点引擎，路由 PCM，处理显式模式切换和事件分发 |
| ASR/KWS/VAD/Punctuation Engine | 创建 sherpa-onnx native 对象，执行同步推理和释放资源 |

```mermaid
flowchart LR
    App["宿主 App"] -->|"提供模型目录"| Sherpa["JdcrSherpaManager"]
    Recorder["JdcrAudioRecorder"] -->|"16 kHz Mono PCM16"| Sink["JdcrSherpaAudioSink"]
    Sink --> Sherpa
    Sherpa -->|"并行观察 PCM"| VAD["可选 VAD Engine"]
    Sherpa -->|"当前模式"| KWS["KWS Engine"]
    Sherpa -->|"当前模式"| ASR["Online 或 Offline ASR Engine"]
    VAD -->|"SpeechStarted / SpeechEnded"| Listener["SherpaEventListener"]
    KWS -->|"KeywordDetected"| Listener["SherpaEventListener"]
    ASR -->|"Online Partial"| Listener
    ASR -->|"Final"| Punctuation["可选标点模型"]
    Punctuation -->|"补标点后的 Final"| Listener
```

## 双模型与模式切换

`JdcrSherpaConfig.asr` 接受 `OnlineAsrEngineConfig` 或 `OfflineAsrEngineConfig`，一个 Manager 只选择一种 ASR。它可以同时配置 KWS；`initialize()` 会一次加载已配置的 ASR、KWS、VAD 和标点模型，所有 native 引擎一直驻留到 `release()`，KWS/ASR 模式切换不会重新加载模型。

| API | 行为 |
| --- | --- |
| `initialize()` | 加载全部已配置模型并进入 `STOPPED`；重复调用是幂等的 |
| `startKeywordSpotting()` | 重置当前流并切换到 KWS，不重建模型 |
| `startRecognition()` | 重置当前流并切换到 ASR，不重建模型 |
| `stop()` | 停止消费 PCM，但保留模型，后续可快速恢复 |
| `reset()` | 清空当前模式的流状态，保留模型和当前模式 |
| `release()` | 释放 ASR/KWS/VAD/标点的 native 对象和内存 |

模式只由业务显式控制：

1. `initialize()` 只预加载模型，完成后保持 `STOPPED`，不会消费 PCM。
2. 调用 `startKeywordSpotting()` 后才进入 KWS。
3. 调用 `startRecognition()` 后才进入 ASR。
4. KWS 命中只产生 `KeywordDetected`，不会自动进入 ASR。
5. ASR 产生 `FinalResult` 后仍保持 ASR，后续 PCM 会继续形成下一句。
6. 只有调用 `start...()`、`stop()` 或 `release()` 才会改变模式。

需要 KWS 命中后马上使用 ASR 时，由业务在收到事件后显式切换：

```kotlin
listener = SherpaEventListener { event ->
    if (event is SherpaEvent.KeywordDetected) {
        sherpa.startRecognition()
    }
}
```

这次切换只 reset stream，不重建模型；切换后的第一包 PCM 直接进入新模式，不回放切换前的数据。

## 模型来源

### App assets

适合体积较小、必须随 App 安装的模型。路径相对于宿主 App 的 `assets` 根目录：

```text
app/src/main/assets/
├── sherpa/asr/
│   ├── encoder.int8.onnx
│   ├── decoder.int8.onnx
│   ├── joiner.int8.onnx
│   └── tokens.txt
├── sherpa/kws/
│   ├── encoder.int8.onnx
│   ├── decoder.int8.onnx
│   ├── joiner.int8.onnx
│   ├── tokens.txt
│   └── keywords.txt
├── sherpa/vad/
│   └── silero_vad.onnx
└── sherpa/punctuation/
    └── model.int8.onnx
```

```kotlin
val source = SherpaModelSource.Assets("sherpa/asr")
```

assets 模型会增加 APK/AAB 体积，但不需要运行时下载。

### App 下载到文件目录

大模型建议由 App 按版本下载，不要提交到 Git，也不要打进 SDK 或 APK。

```kotlin
val modelDirectory = File(
    requireNotNull(context.getExternalFilesDir(null)),
    "sherpa/asr/zipformer-ctc-zh-2025-06-30",
)

val source = SherpaModelSource.FileDirectory(modelDirectory)
```

推荐目录结构：

```text
Android/data/<package-name>/files/sherpa/
├── asr/
│   └── zipformer-ctc-zh-2025-06-30/
│       ├── model.int8.onnx
│       └── tokens.txt
├── kws/
│   └── kws-v1/
│       ├── encoder.int8.onnx
│       ├── decoder.int8.onnx
│       ├── joiner.int8.onnx
│       └── tokens.txt
├── vad/
│   └── silero-v1/
│       └── silero_vad.onnx
└── punctuation/
    └── ct-transformer-zh-en-int8/
        └── model.int8.onnx
```

模型下载建议：

1. 下载到临时文件或临时目录。
2. 校验文件大小和 SHA-256。
3. 所有文件完成后，原子重命名为正式版本目录。
4. 创建 `JdcrSherpaManager` 前确认目录完整且可读。
5. 新模型验证成功后，再删除不再使用的旧版本。

`FileDirectory` 接受真实的 `File` 目录。Android 文件选择器返回的 `content://` URI 不能直接交给 sherpa-onnx，需要由 App 先复制到自己的文件目录。

`getExternalFilesDir()` 不需要存储权限，但目录会在卸载 App 时被删除，外置存储也可能暂时不可用。模型不要放在 `externalCacheDir`，系统可能随时清理缓存。

## 支持的 ASR 模型配置

Online ASR 当前支持：

| 类型 | `SherpaOnlineModelFiles` | 主要文件 |
| --- | --- | --- |
| Transducer | `Transducer` | encoder、decoder、joiner、tokens |
| Online Paraformer | `Paraformer` | encoder、decoder、tokens |
| Online Zipformer2 CTC | `Zipformer2Ctc` | model、tokens |

模型文件名由 App 指定，不要求使用默认名称：

```kotlin
val downloadedAsrModel = SherpaOnlineModel(
    source = SherpaModelSource.FileDirectory(modelDirectory),
    files = SherpaOnlineModelFiles.Zipformer2Ctc(
        model = "model.int8.onnx",
    ),
    tokens = "tokens.txt",
    numThreads = 2,
)
```

KWS 必须使用 sherpa-onnx 支持的 KWS Transducer 模型，不能把普通 ASR CTC/Paraformer 模型直接当成 KWS 模型。

Offline ASR 当前先开放用户计划接入的非流式 Paraformer：

| 类型 | `SherpaOfflineModelFiles` | 主要文件 |
| --- | --- | --- |
| Offline Paraformer | `Paraformer` | model、tokens |

模型不随 SDK AAR 提供。App 下载并校验模型后，只需要把目录交给配置：

```kotlin
val offlineAsr = OfflineAsrEngineConfig(
    model = SherpaOfflineModel(
        source = SherpaModelSource.FileDirectory(downloadedParaformerDirectory),
        files = SherpaOfflineModelFiles.Paraformer(
            model = "model.int8.onnx",
        ),
        tokens = "tokens.txt",
        numThreads = 2,
        provider = "cpu",
        modelType = "paraformer", // 仅在该模型包明确要求时填写
    ),
    maxInputSeconds = 120f,
)

val config = JdcrSherpaConfig(asr = offlineAsr)
```

`provider` 只是透传 sherpa-onnx/ONNX Runtime 的 provider 名称，不等于任意 Android 设备都能用 GPU。默认使用 `cpu`；只有当前 native 库、设备和模型格式都明确支持某 provider 时才能修改。

当前本地 Demo 提供三套 ASR 做同环境对比。它们全部位于宿主 `app/src/main/assets`，不会进入 `jdcrsherpa` SDK/AAR：

| Demo 选项 | 模型 | 模式 | 语言/词表 | 文件合计 | 体验重点 |
| --- | --- | --- | --- | ---: | --- |
| Online / 现有 24MB | 现有 Zipformer Transducer 基线 | 流式 | 5,539 项字符词表 | 24,720,689 bytes | 包体和初始化成本低，用作历史效果基线 |
| Online / Large 160MB | `sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30` | 流式 | 中文，2,002 项字符词表 | 167,360,920 bytes | 边说边出 Partial，与小模型对比准确率、延迟和内存 |
| Offline ASR | `sherpa-onnx-paraformer-zh-2023-09-14` | 非流式 | 中文、英文及部分方言 | 243,446,974 bytes | VAD 自动逐句整段解码，对比整句上下文效果 |

现有 24MB 模型的 ONNX metadata 只能确认 `k2-fsa`、Zipformer 和流式 Transducer 结构，原始模型包名及训练集没有随文件保存。Demo 因此明确标为“现有基线”，不会把它误写成某个官方版本。模型更大也不保证业务语句一定更准；应使用相同设备、距离、环境和测试语句比较结果、首字延迟、Final 延迟与内存。

Online Large 模型信息：

```text
模型: sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30
结构: Streaming Zipformer Transducer, INT8 encoder/joiner
encoder: 161,141,793 bytes, SHA-256 5ac51e27981bb4dab01bb9be4958453ba50c3b61c063ddda0eab23fd3671aa4f
decoder: 5,165,083 bytes, SHA-256 06522ad63cec0fdf6809f4e1db9bb4f7d710c34582e3b35db62ac60eccafac7e
joiner: 1,033,416 bytes, SHA-256 b34584dc6f561089e1d747fedebb3765f2caa72c927ef54d7ca55e5ae40a814b
tokens: 20,628 bytes, SHA-256 6193c7ea1c96d0d9a1e9652789b40d13a8a913b434a5451e93158f5a09fd6652
下载: https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2
```

该模型放在 `app/src/main/assets/sherpa_online_asr_model/` 并已加入 `.gitignore`。Demo 使用 `greedy_search`，开启 Online Endpoint：产生有效文字后静音约 1.2 秒输出 Final，同时保留录音期间的 Partial。

当前本地 Demo 使用 sherpa-onnx 官方列出的阿里 Paraformer-large 转换模型：

```text
模型: sherpa-onnx-paraformer-zh-2023-09-14
语言: 中文、英文，支持部分方言
模型文件: model.int8.onnx
模型大小: 243,371,218 bytes
模型 SHA-256: f36a0433bcf096bd6d6f11b80a3ac8bed110bdca632fe0d731df8d1a84475945
下载: https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-paraformer-zh-2023-09-14.tar.bz2
```

该模型支持 token 时间戳，但不会自动输出标点。Demo 继续通过独立的 `PunctuationEngineConfig` 给 `FinalResult.text` 补标点。模型放在 `app/src/main/assets/sherpa_offline_asr_model/`，整个目录已加入 `.gitignore`，只用于本机验证，不会进入 Git 或 SDK AAR。正式商用前，宿主仍需自行确认模型许可证并建立下载、校验和版本管理流程。

## Online ASR 切句与调优配置

Endpoint 的三个阈值都可以由 App 配置。它们只结束当前 ASR stream，不停止录音，也不会切换到 KWS：

```kotlin
val asrConfig = OnlineAsrEngineConfig(
    model = asrModel,
    endpoint = AsrEndpointConfig(
        emptyTrailingSilenceSeconds = 2.4f,
        speechTrailingSilenceSeconds = 1.4f,
        maxUtteranceSeconds = 20f,
    ),
)
```

| 规则 | 场景 | 触发后的行为 |
| --- | --- | --- |
| `emptyTrailingSilenceSeconds` | 开启 ASR 后一直没人说话，或没有产生有效 token | 清理空 stream，不回调空 Final，继续识别 |
| `speechTrailingSilenceSeconds` | 已识别到文字，随后持续静音 | 回调 `FinalResult`，重置 stream，继续 ASR |
| `maxUtteranceSeconds` | 用户持续说话，没有足够长的停顿 | 强制回调一段 `FinalResult`，重置 stream，继续 ASR |

关闭 `enableEndpoint` 后，上述三个阈值都不生效；录音真正结束时仍应调用 `finishInput()` 输出剩余内容。

常用识别调优参数已经由 SDK 配置层开放：

| 配置 | 作用与注意事项 |
| --- | --- |
| `decodingMethod` | `greedy_search` 延迟低；`modified_beam_search` 可配合部分模型使用热词，但开销更高 |
| `maxActivePaths` | beam 候选路径数，常用 4~10；不是越大越准 |
| `hotwords` / `score` | ASR 上下文偏置；文件或文本格式必须与模型 tokens/modeling unit 匹配 |
| `blankPenalty` | 抑制 blank，建议从 0 以 0.1 小步测试；过大容易增加错字 |
| `dither` | 特征抖动，移动端通常保持 0 |
| `languageModel` | 可选外部 LM 及权重，只能与明确支持它的模型/解码方式组合 |
| `ctcFstDecoder` | 可选 CTC FST 图和最大活跃状态数 |
| `homophoneReplacer` | 可选同音词词典、lexicon 和替换 FST |
| `ruleFsts` / `ruleFars` | 可选 ITN/文本处理资源 |
| `SherpaOnlineModel` | 可配置线程数、provider、debug、model type、modeling unit 和 BPE vocab |

高级资源路径都相对于 ASR 模型目录。Sherpa 的参数可配置不代表任意组合都有效：模型包未提供 LM/FST/BPE 等配套资源时保持默认值，不要凭参数名强行开启。

## Offline ASR 输入与输出

Offline Paraformer 是非流式识别：`acceptPcm16()` / `acceptWaveform()` 可以持续分包输入 PCM，但不会产生 `PartialResult`；调用 `finishInput()` 后才同步解码整段音频并产生一个 `FinalResult`。

```kotlin
sherpa.startRecognition()

// 可以重复输入录音器产生的 PCM 分包
sherpa.acceptPcm16(shortSamples)

// 当前语句结束，触发一次离线整段解码
sherpa.finishInput()
```

解码完成后 Manager 仍保持 `RECOGNIZING`，内部会创建新的 OfflineStream，可以继续输入下一段。`stop()`、`reset()` 或切换到 KWS 会丢弃尚未调用 `finishInput()` 的当前离线输入，不会补发结果。

`maxInputSeconds` 默认限制单段为 120 秒，避免长时间忘记切段导致 native 音频缓存持续增长。达到上限时 SDK 会同步输出当前 `FinalResult`，然后继续接收下一段 PCM，不会停止录音或改变模式。App 仍应优先按真实业务边界调用 `finishInput()`；当前 VAD 只报告说话状态，不会自动替 Offline ASR 切段。

因此“完全停止录音再识别”还是“一句一句识别”由调用方如何确定边界决定：

- 当前 Demo 在 App 层监听 VAD；有效语音后静音约 0.8 秒产生 `SpeechEnded`，Demo 立即调用 `finishInput()` 输出该句 Final，录音和下一句识别都会继续。
- Demo 的“立即结束本句”按钮可以在没有等到 VAD 句尾时手动调用 `finishInput()`。
- 点击“停止识别”时，`JdcrSherpaAudioSink.onClose()` 仍会调用 `finishInput()`，补齐最后一段未自然结束的语音。
- 如果业务已经知道一句结束，可以不停止录音，主动调用一次 `finishInput()`；Manager 输出该句 Final 后会立即准备下一段。
- SDK 本身仍不自动绑定 VAD 与 Offline ASR；Demo 只是演示一种 App 策略。正式业务应根据场景决定是否把 `SpeechEnded` 作为切句边界，避免短暂停顿误切句。

## VAD

当前接入的是 sherpa-onnx 模型 VAD，支持 Silero VAD 和 TEN VAD。VAD 模型由 App 放在 assets 或下载目录，SDK 负责加载、推理和事件分发：

```kotlin
val vadConfig = VadEngineConfig(
    source = SherpaModelSource.Assets("sherpa/vad"),
    model = SherpaVadModel.Silero(
        path = "silero_vad.onnx",
        threshold = 0.5f,
        minSilenceDurationSeconds = 0.25f,
        minSpeechDurationSeconds = 0.25f,
        windowSizeSamples = 512,
        maxSpeechDurationSeconds = 5f,
    ),
    numThreads = 1,
)
```

参数含义：

| 参数 | 含义 | 常用起点 |
| --- | --- | --- |
| `threshold` | 语音概率阈值，越高越严格 | 0.5，通常在 0.3~0.7 内实测 |
| `minSilenceDurationSeconds` | 连续静音多久结束说话状态 | 0.25 秒，通常 0.25~1.0 秒 |
| `minSpeechDurationSeconds` | 多短的声音需要忽略 | 0.25 秒，通常 0.1~0.5 秒 |
| `windowSizeSamples` | 模型每个判断窗口的采样数 | 16 kHz Silero 为 512，TEN 为 256 |
| `maxSpeechDurationSeconds` | 单个 VAD 语音段的建议最大时长 | 默认 5 秒，通常 5~60 秒 |

VAD 和识别器接收同一份 PCM：

```text
PCM ──> VAD ──> SpeechStarted / SpeechEnded
  └──> 当前 ASR 或 KWS
```

SDK 不使用 VAD 过滤静音。ASR 必须收到尾部静音才能执行 Endpoint，KWS 也需要完整 PCM 避免漏掉短促或轻声唤醒词。VAD 只提供 `SpeechStarted`、`SpeechEnded` 和 `isSpeechDetected` 状态；如果没有配置 `vad`，不会加载模型或增加推理开销。

模型文件不放进 library，是为了让 App 自己决定随包、动态下载、版本回滚和许可证策略。这里的“App 提供”只指提供模型文件及路径，VAD 算法和生命周期仍由 SDK 管理。

Demo 使用 sherpa-onnx 官方 16 kHz Silero 模型，放在 `app/src/main/assets/sherpa_vad_model/silero_vad.onnx`，并已加入 `.gitignore`：

```text
下载地址: https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx
文件大小: 629 KB
SHA-256: 9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6
```

## 标点模型

标点不是在线 ASR 模型的解码开关，而是独立的离线模型。配置 `PunctuationEngineConfig` 后，SDK 会在 ASR 产生 `FinalResult` 时同步补标点；`PartialResult` 保持原样，避免对每个中间结果反复推理。

```kotlin
val punctuationConfig = PunctuationEngineConfig(
    source = SherpaModelSource.Assets("sherpa/punctuation"),
    model = "model.int8.onnx",
    numThreads = 1,
)
```

也可以将模型下载到 App 的文件目录：

```kotlin
val punctuationConfig = PunctuationEngineConfig(
    source = SherpaModelSource.FileDirectory(downloadedPunctuationDirectory),
)
```

Demo 使用 sherpa-onnx 官方中英文 int8 CT-Transformer 模型：

```text
https://github.com/k2-fsa/sherpa-onnx/releases/download/punctuation-models/sherpa-onnx-punct-ct-transformer-zh-en-vocab272727-2024-04-12-int8.tar.bz2
```

解压后只需要把包内的 `model.int8.onnx` 放到配置目录。Demo 的本地路径是 `app/src/main/assets/sherpa_punctuation/model.int8.onnx`，该大文件已被 `.gitignore` 忽略。

当前 Demo 下载文件的 SHA-256：

```text
压缩包: c0d5aa5f8eeb686032345e180bedf39319dc2e0556781c6264bcadba8328a6e1
model.int8.onnx: 65a3fb9f5ad7bfb96bf69e0dc4481df97f6ee60513c1d94ce981ba6effd524b1
```

正式产品使用前，宿主 App 还需要自行确认所选模型的许可证、版本、文件大小和 SHA-256；SDK 不替业务决定模型授权。

补标点只修改 `FinalResult.result.text`。`tokens` 和 `timestamps` 仍来自原始 ASR 结果，不包含新增标点的对齐信息。标点运行时失败会记录错误并返回原始 ASR 文本；模型缺失或初始化失败会让 `initialize()` 明确失败。

## 完整接入流程

下面示例使用外置目录中的 ASR 模型，以及 App assets 中的 KWS、VAD 和标点模型。

### 1. 创建模型配置

```kotlin
val asrModel = SherpaOnlineModel(
    source = SherpaModelSource.FileDirectory(downloadedAsrDirectory),
    files = SherpaOnlineModelFiles.Zipformer2Ctc(
        model = "model.int8.onnx",
    ),
    tokens = "tokens.txt",
    numThreads = 2,
)

val kwsModel = SherpaOnlineModel(
    source = SherpaModelSource.Assets("sherpa/kws"),
    files = SherpaOnlineModelFiles.Transducer(
        encoder = "encoder.int8.onnx",
        decoder = "decoder.int8.onnx",
        joiner = "joiner.int8.onnx",
    ),
    tokens = "tokens.txt",
    numThreads = 2,
)

val punctuationConfig = PunctuationEngineConfig(
    source = SherpaModelSource.Assets("sherpa/punctuation"),
)

val vadConfig = VadEngineConfig(
    source = SherpaModelSource.Assets("sherpa/vad"),
    model = SherpaVadModel.Silero(
        path = "silero_vad.onnx",
        threshold = 0.5f,
        minSilenceDurationSeconds = 0.25f,
    ),
)
```

### 2. 创建 `JdcrSherpaManager`

```kotlin
val sherpa = JdcrSherpaManager(
    context = applicationContext,
    config = JdcrSherpaConfig(
        asr = OnlineAsrEngineConfig(
            model = asrModel,
            decodingMethod = "greedy_search",
            enableEndpoint = true,
            endpoint = AsrEndpointConfig(
                emptyTrailingSilenceSeconds = 2.4f,
                speechTrailingSilenceSeconds = 1.4f,
                maxUtteranceSeconds = 20f,
            ),
        ),
        keywordSpotter = KwsEngineConfig(
            model = kwsModel,
            keywords = SherpaKeywords.File("keywords.txt"),
        ),
        vad = vadConfig,
        punctuation = punctuationConfig,
    ),
    listener = SherpaEventListener { event ->
        when (event) {
            SherpaEvent.SpeechStarted -> {
                // 用户开始说话
            }

            SherpaEvent.SpeechEnded -> {
                // 用户结束说话；这不等同于 ASR Final
            }

            is SherpaEvent.KeywordDetected -> {
                // event.keyword
            }

            is SherpaEvent.PartialResult -> {
                // event.result.text
            }

            is SherpaEvent.FinalResult -> {
                // event.result.text
            }
        }
    },
)
```

### 3. 提前加载全部模型并显式启动模式

`initialize()` 会加载配置中的 ASR、KWS、VAD 和标点模型，可能耗时且占用较多内存，应放在后台线程，并在真正开始识别前调用。

```kotlin
withContext(Dispatchers.IO) {
    sherpa.initialize()
}
```

全部模型初始化完成后处于 `STOPPED`。业务必须明确选择第一个模式，例如先用 ASR：

```kotlin
sherpa.startRecognition()
```

也可以先用 KWS：

```kotlin
sherpa.startKeywordSpotting()
```

### 4. 创建并启动录音器

```kotlin
val recorder = JdcrAudioRecorder(
    config = JdcrAudioRecordConfig(),
    sinks = listOf(JdcrSherpaAudioSink(sherpa)),
)

when (val outcome = recorder.startAndAwait()) {
    is JdcrRecordStartOutcome.Started -> Unit
    is JdcrRecordStartOutcome.Failed -> error("录音启动失败", outcome.cause)
    else -> error("录音未启动：$outcome")
}
```

`startAndAwait()` 是挂起函数，在 `AudioRecord` 和全部 Sink 完成启动后返回，不会阻塞调用线程。默认 `JdcrAudioRecordConfig` 是 16 kHz、单声道、PCM16，和默认 `JdcrSherpaConfig` 匹配。`JdcrSherpaAudioSink` 会在打开时再次幂等调用 `initialize()`，但不应依赖这一步做首次大模型加载，否则开始录音时会等待模型初始化。

### 5. 录音期间快速切换

录音器和已加载模型都不需要重建：

```kotlin
sherpa.startRecognition()
sherpa.startKeywordSpotting()
```

每次切换都会清空两个模式的当前 stream 状态，因此切换前尚未完成的 partial 结果不会继续保留。

临时不识别但希望模型继续驻留：

```kotlin
sherpa.stop()
```

录音器可以继续发送 PCM，`STOPPED` 模式会直接忽略。需要恢复时再次调用任一 `start...()`。

### 6. 停止和释放

正常停止录音时，`JdcrSherpaAudioSink` 会自动调用 `finishInput()`：Online ASR 输出当前 stream 的剩余内容，Offline ASR 执行整段解码。业务退出时，先结束录音器，再释放模型：

```kotlin
recorder.stop()
recorder.destroyAndAwait()
sherpa.release()
```

`release()` 后可以再次调用 `initialize()`，但频繁释放和重载大模型会产生明显延迟。短时间切换页面或模式时优先使用 `stop()`，确认业务不再使用时才调用 `release()`。

## 不使用 `JdcrAudioRecorder`

App 也可以直接输入 PCM：

```kotlin
sherpa.acceptPcm16(shortSamples)

// 或输入已归一化到 [-1, 1] 的 Float PCM
sherpa.acceptWaveform(floatSamples)

// ASR 输入真正结束时调用
sherpa.finishInput()
```

输入必须是单声道，采样率必须等于 `JdcrSherpaConfig.sampleRate`，默认是 16 kHz。不要把 PCM 字节直接强转为 `ShortArray`，必须按 16-bit little-endian 正确解码。

## KWS 关键词

关键词可以与 KWS 模型放在同一资源目录：

```kotlin
keywords = SherpaKeywords.File("keywords.txt")
```

也可以直接传文本，便于 App 动态配置：

```kotlin
keywords = SherpaKeywords.Text(
    "k āi x īn :1.7 #0.25 @开心",
)
```

使用 `Text` 时，sherpa-onnx 1.13.2 仍然需要在初始化 `KeywordSpotter` 时读取一个基础关键词文件，默认是模型目录下的 `keywords.txt`。文本内容会作为当前 stream 的附加关键词；基础文件名不同时可以显式指定：

```kotlin
keywords = SherpaKeywords.Text(
    value = "k āi x īn :1.7 #0.25 @开心",
    baseFile = "base_keywords.txt",
)
```

初始化前，SDK 会读取同一 KWS 模型的 `tokens.txt`，过滤掉包含未知 token、非法 score/threshold 或没有实际 token 的关键词行，只把有效内容交给 native。原始 `keywords.txt` 不会被修改；过滤后至少要保留一行，否则 `initialize()` 会抛出可捕获的参数异常。被过滤的数量会通过 `JdcrSherpa` tag 输出到 Logcat。

关键词格式由具体 KWS 模型和 sherpa-onnx 定义。拼音 token 必须存在于该模型的 `tokens.txt`，标签、boost 和 threshold 的位置不能随意调整。

模型已经加载后，可以只重建 KWS stream，不重建模型：

```kotlin
sherpa.updateKeywords(newKeywordsText)
```

`keywordsScore` 越高越容易命中，也越容易误唤醒；`keywordsThreshold` 越高越严格，也更容易漏唤醒。参数必须使用真实设备、真实距离和环境噪声测试，不能只用安静环境确定。

## 事件与线程

事件类型：

- `SpeechStarted`：VAD 确认进入说话状态；只在配置 VAD 时产生。
- `SpeechEnded`：VAD 确认静音达到阈值，或输入结束；只在配置 VAD 时产生。
- `KeywordDetected`：KWS 命中，不自动切换模式。
- `PartialResult`：Online ASR 中间结果；Offline ASR 不产生此事件。
- `FinalResult`：Online ASR endpoint/`finishInput()`，或 Offline ASR `finishInput()`/单段时长上限产生的最终结果；配置标点后，`text` 已补标点。

Online ASR 不需要等录音停止才返回内容：

1. 说话过程中，只要识别文本发生变化就回调 `PartialResult`。
2. 默认 endpoint 在已有语音后检测到约 1.4 秒尾部静音时回调 `FinalResult`；连续输入达到约 20 秒也会切出一个 final。
3. 每次 final 只重置当前 ASR stream，模式仍是 `RECOGNIZING`，录音不会停止，后续语音继续产生新的 partial/final。
4. 主动停止录音时，`JdcrSherpaAudioSink` 会调用 `finishInput()`，把最后一段未自然断句的内容输出为 final。

Offline ASR 没有 endpoint 和 partial；通常在 `finishInput()` 时同步返回整段 `FinalResult`，达到 `maxInputSeconds` 时也会自动切段。每次结束后都可以继续向同一个 Manager 输入下一段 PCM。

解码和事件回调都发生在 PCM 输入线程。回调中不要执行网络请求、文件 IO 或其他阻塞操作；更新 UI 时切换到主线程：

```kotlin
listener = SherpaEventListener { event ->
    mainHandler.post {
        // 更新 UI
    }
}
```

`acceptPcm16()` 和 `acceptWaveform()` 会同步完成当前可执行的处理；Offline ASR 的整段解码发生在 `finishInput()` 或自动达到单段上限的那次输入调用。上述 API 都不要在主线程调用，也不要从多个线程并发、乱序喂入 PCM。

事件不会隐式改变模式。回调中的 `sherpa.mode` 与事件发生前一致，除非业务自己在回调中调用了模式切换 API。

## 接入注意事项

### 模型兼容

- 模型文件必须属于同一模型包，不能混用不同版本的 encoder、decoder、joiner 和 tokens。
- Online ASR、Offline ASR 和 KWS 的模型及 tokens 不能互换。
- 仅升级 sherpa-onnx 运行库不会提升模型准确率，识别效果主要由模型、训练数据和解码配置决定。
- 模型越大不代表一定更适合业务，需要比较真实语料的字错率、延迟和峰值内存。
- `FileDirectory` 下的文件名必须使用相对路径，不能包含 `..`；SDK 会校验文件存在、可读且位于指定目录内。

### 内存与性能

- 一种 ASR、KWS、VAD 和标点同时配置时，多套模型会同时占用内存，这是快速切换和首条结果立即可用的代价。
- Offline 大模型的模型内存和单段 PCM 缓存会叠加；32 位进程尤其要控制 `maxInputSeconds` 并实测峰值。
- 32 位进程的可用地址空间更小，多模型常驻必须在目标 32 位设备上实测初始化峰值和长时间稳定性。
- `stop()` 不释放模型内存，`release()` 才释放。
- `initialize()` 必须放在后台线程，并尽量在用户开始说话前完成。
- `numThreads` 不是越大越快，移动端通常从 1 或 2 开始实测。
- 大模型建议通过 App 下载并按版本管理，不要提交 Git，也不要直接打进 SDK。

### 音频输入

- 推荐 16 kHz、单声道、PCM16，与模型训练配置保持一致。
- 采样率不一致时不要只修改配置数字，必须先正确重采样。
- PCM 丢包、重复、乱序、削波或音量过低都会直接影响识别效果。
- 模式切换会 reset 当前 stream，不要在一句话中途无意义地频繁切换。

### 生命周期

- 宿主 App 持有 `JdcrSherpaManager` 和录音器，SDK 不隐式创建全局单例。
- Activity/Service 销毁前应停止录音并调用 `release()`，避免 native 内存长期占用。
- 替换模型版本时，先停止输入并释放旧实例，再创建使用新目录的新实例。
- 不要在仍有 PCM 输入时并发调用 `release()`。

### ASR 近音词和业务词

当前封装默认使用 `greedy_search`，不会自动启用额外语言模型或 ASR 热词上下文。固定业务词、专有名词被识别成近音词时，可以通过 `AsrHotwordsConfig`、同音词替换或更匹配业务语料的模型改善，但不能把 KWS 的 `keywords` 当作 ASR 热词直接复用。

热词、外部 LM、FST 和同音词替换是否有效取决于模型和解码方式。修改这些配置需要重新创建并 `initialize()`，但不需要修改或发布新的 SDK 版本。

ASR 模型是否自带标点取决于具体模型；当前 Demo 的 Offline Paraformer 不会自动补逗号、句号。需要时由 App 提供标点模型并配置 `PunctuationEngineConfig`；不配置时不会加载模型，也不会增加标点推理开销。

## Demo

项目 `app` 模块的 `MainActivity` 提供两个一级 Tab：

- “录音”：验证普通录音、暂停和文件输出。
- “Sherpa”：提供 Online ASR、Offline ASR、KWS 三个固定 Tab；Online ASR 内可继续选择现有 24MB 基线或 2025 Large INT8。

Sherpa 页提供“预加载模型”“开始识别”“立即结束本句”“停止识别”和“清空识别记录”。每个选项都会显示模型名称、结构、大小和输出方式，多句 Final/关键词会保留在结果列表中：

- Online ASR 边说边显示 Partial，Endpoint 静音或“立即结束本句”产生 Final。
- Offline ASR 不产生 Partial；VAD 静音约 0.8 秒后自动逐句 Final，也可以手动结束本句。
- KWS 只输出 `KeywordDetected`。当前已加载 ASR 与 KWS 可以在采集期间快速切换，不重建模型。
- 两个 Online 模型之间、Online 与 Offline 之间必须先停止识别；切换时 Demo 会释放旧 Manager 并加载所选模型，避免多套大 ASR 同时驻留导致内存失控。

Demo 模型仅用于联调，位于宿主 `app/src/main/assets`，不属于 `jdcrsherpa` SDK 产物。Online Large、Offline ASR、VAD 和标点大文件已加入 `.gitignore`，克隆仓库后需要按上述来源自行准备；现有 24MB Online 基线和 KWS 仍保留在 App 中用于对照。
