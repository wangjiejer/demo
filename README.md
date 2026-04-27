# Speech Android SDK

Android 语音基础库，提供统一的 ASR / TTS / Wakeup / NLU 接口，支持多 Provider 切换。

## 架构

```
speech-android-sdk/
├── asr/          # 语音识别 (Automatic Speech Recognition)
│   ├── core/     # 接口定义：AsrEngine, AsrConfig, AsrResult, AsrListener
│   └── provider/ # 实现：Android, Google, Azure, Whisper, Baidu, iFlytek
├── tts/          # 语音合成 (Text-to-Speech)
│   ├── core/     # 接口定义：TtsEngine, TtsConfig, VoiceInfo, TtsListener
│   └── provider/ # 实现：Android, Azure, Baidu, iFlytek
├── wakeup/       # 唤醒词检测 (Wake Word Detection)
│   ├── core/     # 接口定义：WakeupEngine, WakeupConfig, WakeupResult, WakeupListener
│   └── provider/ # 实现：Porcupine, Custom (VAD + 自定义关键词)
└── nlu/          # 自然语言理解 (Natural Language Understanding)
    ├── core/     # 接口定义：NluEngine, NluConfig, NluResult, NluListener
    └── provider/ # 实现：Local (离线规则), Dialogflow, Rasa, iFlytek
```

## 设计原则

- **统一接口**: 每个模块定义核心接口，Provider 实现可热插拔
- **Kotlin 协程**: 全部异步操作使用 `suspend` 函数和 `Flow`
- **多 Provider**: 支持国内外主流云服务 + 端侧离线方案
- **最低 API 24**: 支持 Android 7.0+

## 快速开始

### 1. 添加依赖

```kotlin
// settings.gradle.kts
include(":asr", ":tts", ":wakeup", ":nlu")

// app/build.gradle.kts
dependencies {
    implementation(project(":asr"))
    implementation(project(":tts"))
    implementation(project(":wakeup"))
    implementation(project(":nlu"))
}
```

### 2. ASR 语音识别

```kotlin
// 使用 Android 内置识别（零配置）
val engine = AndroidAsrProvider()
engine.initialize(context, AsrConfig(language = "zh-CN"))

engine.startListening(object : AsrListener {
    override fun onResult(result: AsrResult) {
        Log.d("ASR", "识别结果: ${result.text}, 置信度: ${result.confidence}")
    }
    override fun onError(error: AsrError) {
        Log.e("ASR", "错误: ${error.message}")
    }
})

// 使用云端 Provider（如 Azure）
val azureEngine = AzureAsrProvider()
azureEngine.initialize(context, AsrConfig(
    language = "zh-CN",
    extras = mapOf(
        "speechKey" to "YOUR_KEY",
        "region" to "eastasia"
    )
))
val result = azureEngine.recognize(audioBytes)
```

### 3. TTS 语音合成

```kotlin
// 使用 Android 内置 TTS
val tts = AndroidTtsProvider()
tts.initialize(context, TtsConfig(language = "zh-CN", speed = 1.2f))
tts.speak("你好，我是你的语音助手")

// 使用 Azure Neural TTS（高质量）
val azureTts = AzureTtsProvider()
azureTts.initialize(context, TtsConfig(
    language = "zh-CN",
    voice = "zh-CN-XiaoxiaoNeural",
    extras = mapOf("speechKey" to "YOUR_KEY", "region" to "eastasia")
))
val audioData = azureTts.synthesize("今天天气真不错")
```

### 4. Wakeup 唤醒词

```kotlin
// 使用 Porcupine（推荐）
val wakeup = PorcupineWakeupProvider()
wakeup.initialize(context, WakeupConfig(
    wakeWords = listOf("Picovoice"),
    sensitivity = 0.6f,
    extras = mapOf("accessKey" to "YOUR_KEY")
))

wakeup.startListening(object : WakeupListener {
    override fun onWakeup(result: WakeupResult) {
        Log.d("Wakeup", "唤醒词: ${result.wakeWord}")
        // 开始 ASR 识别...
    }
})

// 使用自定义唤醒（VAD + 规则）
val customWakeup = CustomWakeupProvider()
customWakeup.initialize(context, WakeupConfig(
    wakeWords = listOf("你好小助手")
))
customWakeup.keywordDetector = object : KeywordDetector {
    override fun detect(audio: ShortArray, sampleRate: Int): String? {
        // 接入你的 TFLite 关键词模型
        return myModel.inference(audio)
    }
}
```

### 5. NLU 自然语言理解

```kotlin
// 使用离线规则引擎（零配置）
val nlu = LocalNluProvider()
nlu.initialize(context, NluConfig(language = "zh-CN"))

val result = nlu.understand("明天下午三点提醒我开会")
Log.d("NLU", "意图: ${result.intents.firstOrNull()?.name}")
Log.d("NLU", "实体: ${result.entities}")

// 输出:
// 意图: reminder.set
// 实体: [Entity(type=time, value=下午三点, normalizedValue=15:00:00)]

// 注册自定义意图
nlu.addIntentPattern("app.open", listOf("打开(.+)App", "启动(.+)"))

// 使用云端 Provider（如 Rasa）
val rasaNlu = RasaNluProvider()
rasaNlu.initialize(context, NluConfig(
    extras = mapOf("serverUrl" to "http://your-rasa-server:5005")
))
val cloudResult = rasaNlu.understand("帮我查一下北京的天气")
```

## Provider 总览

| 模块 | Provider | 离线 | 需要 Key | 适用场景 |
|------|----------|------|----------|----------|
| **ASR** | Android | ✅ | ❌ | 快速原型，依赖 Google 服务 |
| | Google Cloud | ❌ | ✅ | 高精度识别 |
| | Azure | ❌ | ✅ | 企业级，多语言 |
| | Whisper | ✅/❌ | 可选 | 端侧/云端，多语言 |
| | Baidu | ❌ | ✅ | 中文优化 |
| | iFlytek | ❌ | ✅ | 中文优化，实时流式 |
| **TTS** | Android | ✅ | ❌ | 基础合成 |
| | Azure Neural | ❌ | ✅ | 高质量神经语音 |
| | Baidu | ❌ | ✅ | 中文丰富音色 |
| | iFlytek | ❌ | ✅ | 中文情感语音 |
| **Wakeup** | Porcupine | ✅ | ✅ | 最佳端侧唤醒词引擎 |
| | Custom | ✅ | ❌ | 自定义关键词逻辑 |
| **NLU** | Local | ✅ | ❌ | 离线规则匹配 |
| | Dialogflow | ❌ | ✅ | Google 生态 |
| | Rasa | ❌ | ❌ (自建) | 开源自建 |
| | iFlytek | ❌ | ✅ | 中文 NLU |

## 权限

```xml
<!-- AndroidManifest.xml -->
<uses-permission android:name="android.permission.RECORD_AUDIO" />
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
```

## 模块切换示例

```kotlin
// 统一的 Provider 工厂
class SpeechKit {
    companion object {
        fun createAsr(provider: String): AsrEngine = when (provider) {
            "android" -> AndroidAsrProvider()
            "google"  -> GoogleAsrProvider()
            "azure"   -> AzureAsrProvider()
            "whisper" -> WhisperAsrProvider()
            "baidu"   -> BaiduAsrProvider()
            "iflytek" -> IflytekAsrProvider()
            else -> throw IllegalArgumentException("Unknown ASR provider: $provider")
        }

        fun createTts(provider: String): TtsEngine = when (provider) {
            "android" -> AndroidTtsProvider()
            "azure"   -> AzureTtsProvider()
            "baidu"   -> BaiduTtsProvider()
            "iflytek" -> IflytekTtsProvider()
            else -> throw IllegalArgumentException("Unknown TTS provider: $provider")
        }

        fun createWakeup(provider: String): WakeupEngine = when (provider) {
            "porcupine" -> PorcupineWakeupProvider()
            "custom"    -> CustomWakeupProvider()
            else -> throw IllegalArgumentException("Unknown Wakeup provider: $provider")
        }

        fun createNlu(provider: String): NluEngine = when (provider) {
            "local"      -> LocalNluProvider()
            "dialogflow" -> DialogflowNluProvider()
            "rasa"       -> RasaNluProvider()
            "iflytek"    -> IflytekNluProvider()
            else -> throw IllegalArgumentException("Unknown NLU provider: $provider")
        }
    }
}
```

## License

MIT
