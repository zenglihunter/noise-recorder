# 楼上噪音取证（Noise Recorder）

完全离线的 Android 原生取证录音应用（Kotlin + Jetpack Compose），针对小米 15 / HyperOS 息屏长录、低频微弱脚步声采集、实时 1–20 倍软限幅放大回放与波形视频 MP4 导出设计。

## 核心特性

- **原始无降噪采集**：使用 `AudioRecord` 直接采集单声道 PCM 16-bit，音频源优先级 `UNPROCESSED → VOICE_RECOGNITION → MIC`，采样率优先 `48 kHz`（不支持时回退 `44.1 kHz`）。显式尝试禁用 `NoiseSuppressor`、`AcousticEchoCanceler`、`AutomaticGainControl`，并在右上角「？」诊断面板展示实际音频源、采样率与各音效禁用状态。
- **无损分段存储与崩溃恢复**：采用 5 分钟/段的分段 WAV 无损落盘（每 2 秒强制 `fd.sync()` 更新文件头）+ 50ms 峰值缓存 `peaks.bin`，即便整夜 8 小时录音也能瞬时打开波形并精确跳转。App 启动时自动扫描并修复异常中断录音的 WAV 文件头，保留已录数据与事件记录。
  > 说明：选择分段 WAV 而非实时 FLAC 编码，是为了在息屏整夜录音中保持零编码 CPU 开销、精确单采样跳转、以及断电/强杀后的 100% 字节级文件头恢复。5 分钟/段体积约 27.5 MB（48 kHz），约 330 MB/小时；诊断面板和录音库底部会实时提示可用空间与预计可录时长。
- **后台与息屏可靠性**：`microphone` 类型前台服务 + 低打扰常驻通知（已录时长、峰值、事件数、暂停/继续、停止按钮）+ `PARTIAL_WAKE_LOCK` + 来电/音频焦点中断及麦克风被系统静音（`isClientSilenced`）自动暂停并保留恢复入口 + 低存储空间（< 40 MB）自动停止并保存已有部分。
- **分贝双模式与滚动曲线**：默认负分贝（dBFS），一键切换正分贝估算值（`clamp(dBFS + 95 + 校准偏移, 25, 120)`，带「估算·未校准」标注和 ±20 校准滑杆）。所有读数、峰值、曲线刻度、标记线标签和事件数值同步换算；内部触发门限始终按 dBFS 判断，2 秒去抖合并保留最高峰值。
- **1–20× 实时放大回放与选段**：放大倍数**绝不**写入原始文件。回放、监听、放大版 WAV 导出与 MP4 导出统一使用线性区 + `tanh` 软限幅，微弱脚步声清晰放大且不爆音。支持波形点按/拖动定位、选段循环试听、一键跳转事件位置（含 0.4s 前置缓冲以完整听见脚步起音）。
- **导出能力**：
  - 导出原始未放大 WAV → `Music/NoiseRecorder/noise_YYYYMMDD_HHMMSS_raw.wav`
  - 导出放大版 WAV（有选段则仅导出选段）→ `Music/NoiseRecorder/noise_YYYYMMDD_HHMMSS_Nx[_clip].wav`
  - 导出 1280×720（16:9）H.264 + AAC 波形视频 MP4（含固定「录制时间：X月X日 HH:MM:SS」、动态推进「当前时刻 HH:MM:SS」、进度时长、高亮波形、门限虚线与橙色事件三角）→ 相册 `Movies/NoiseRecorder/noise_YYYYMMDD_HHMMSS.mp4`，兼容微信与系统相册播放。
- **完全离线与最小权限**：无网络权限（无 `INTERNET`）、无账号、无后端、无广告、无统计 SDK。仅申请 `RECORD_AUDIO`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`WAKE_LOCK`。

## 项目结构

```text
app/src/main/java/com/noiserecorder/app/
├── audio/
│   ├── AudioCaptureEngine.kt   # 音频源/采样率探测、NS/AEC/AGC 显式禁用、监听 AudioTrack
│   ├── AudioMath.kt            # dBFS 换算、正负模式、软限幅与时间/体积格式化
│   ├── EventDebouncer.kt       # 2 秒峰值合并去抖器（内部恒用 dBFS）
│   └── SegmentedPlayer.kt      # 分段流式播放、实时 1-20x 放大与选段循环
├── storage/
│   ├── AppPreferences.kt       # 偏好持久化
│   ├── WavHeader.kt            # RIFF/WAV 文件头生成与崩溃修复
│   ├── SegmentWavWriter.kt     # 5 分钟分段写入、2s sync、peaks.bin 实时缓存
│   ├── SegmentedPcmReader.kt   # 跨分段精确随机读取与真实时钟映射
│   └── RecordingRepository.kt  # 原子 meta.json 存储、异常恢复与波形降采样
├── service/
│   └── RecordingService.kt     # 前台服务、唤醒锁、音频焦点中断、低空间保护与通知
├── export/
│   ├── AudioExporter.kt        # 原始/放大/选段 WAV 导出、MediaStore 与系统分享
│   ├── EglSurfaceRenderer.kt   # EGL14 + GLES20 精确 PTS 帧推送
│   └── WaveformVideoExporter.kt# 1280×720 H.264 + AAC MP4 合成（含进度与取消）
└── ui/
    ├── theme/Theme.kt          # 深色夜间配色
    ├── components/             # 滚动音量曲线、交互波形、帮助/诊断面板、权限说明弹窗
    └── screens/                # 录音页、录音库、播放/编辑页
```

## 构建方法

环境要求：JDK 17+、Android SDK（compileSdk 35 / build-tools 35.0.0）、Gradle 8.8（已内置 `./gradlew` 或可直接使用系统 `gradle`）。

```bash
# 运行 JVM 单元测试
gradle testDebugUnitTest

# 构建 Debug APK
gradle assembleDebug

# 输出路径
# app/build/outputs/apk/debug/app-debug.apk
```

安装到手机：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## 小米 15 / HyperOS 整夜防杀建议

点击 App 右上角「？」→「打开系统应用详情」：
1. 省电策略 → 设为 **无限制**；
2. 开启 **自启动**；
3. 在多任务界面下拉锁定本应用。

## 实际音频源与已知限制

- 应用会按 `UNPROCESSED → VOICE_RECOGNITION → MIC` 顺序探测，按 `48 kHz → 44.1 kHz` 选择采样率；不同机型或 HyperOS 版本上，`UNPROCESSED` 是否开放以及是否允许关闭硬件级降噪以右上角「？」诊断面板的实测显示为准。
- 原始格式当前为无损分段 WAV（约 5.5 MB/分钟，8 小时约 2.6 GB），尚未内置 FLAC 编码压缩。
- 来电或麦克风被系统抢占时会自动暂停并关闭当前分段，来电结束后需点击「继续录音」恢复；每段记录独立真实开始时间戳，跨暂停回放与导出时间依然对齐真实时钟。
- MP4 导出采用 `MediaCodec` H.264 + AAC（1280×720，20 fps，1.8 Mbps），超长录音（>15 分钟）建议先在波形上「选段」截取重点片段再生成视频。
- 第二期（P1：定时录音、仅保留噪音片段、倍速播放、录音备注、自动清理策略）已在 `RecordingMeta` / `PlayerUiState` / `FutureSettingsStub` 中预留字段。
