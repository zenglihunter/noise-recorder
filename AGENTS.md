# AGENTS.md — 噪音录制（Noise Recorder）项目记忆与协作规范

> 本文件供 **本机、云端与 VPS** 上的开发者和 AI 助手共同维护。
> 每次开工前先 `git pull` 读取最新进度；每次功能修改或发版完成后，更新「当前状态」与「待办事项」并 `git push`，即可实现多端无缝接力。

## 1. 当前状态

- **最新版本**：`v1.6.2`（`versionCode = 10`）
- **应用名称**：`噪音录制`（包名 `com.noiserecorder.app`）
- **技术栈**：Kotlin + Jetpack Compose（Material 3），`minSdk 26` / `targetSdk 35` / `compileSdk 35`，目标体验机型包括 Xiaomi 15 / HyperOS
- **开源协议**：MIT License
- **仓库性质**：公开仓库（`PUBLIC`），提交前必须确认无个人隐私、邮箱、Token 或本机绝对路径
- **发布包路径**：`releases/noise-recorder-v1.6.2.apk`（R8 混淆瘦身，约 1.39 MB，v2 签名校验通过）
- **已知小待办**：
  - `VideoPlayerScreen.kt` 中视频播放进度条下方的元数据行（录制时间 / 文件大小 / 文件名）在窄屏上会紧贴换行，后续发版时可拆行或加分隔符优化排版。

## 2. 不可违背的核心原则

1. **完全离线与最小权限**：
   - 合并后的 `AndroidManifest.xml` 只允许保留：`RECORD_AUDIO`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`WAKE_LOCK`（以及 AndroidX 自动注入的 `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`）。
   - **禁止**引入 `INTERNET`、`READ_MEDIA_VIDEO`、广告 SDK、统计 SDK、账号或云同步。
2. **原始无损录音不可修改**：
   - 保存的原始分段 WAV 文件必须保持 100% 未经加工的原始采样。
   - 放大（1–50× 软限幅）、28 Hz `DcBlocker` 与 `NoiseFloorReducer` 降底噪处理，**只能**作用于实时监听、回放、放大版 WAV 导出与 MP4 导出。
3. **默认消费者友好体验**：
   - 默认浅色主题，支持一键切换深色主题；
   - 图标保持纯白底居中安全区内的浅色风格（`ic_launcher_background.xml` + `ic_launcher_foreground.xml`）；
   - 分贝读数统一为**正整数参考值**（不显示负 dB，不显示 `0.1` 小数），表盘与「平均」使用稳态 **RMS + 0.5 秒防抖刷新**，曲线（`0.15s`）、「最高」与事件触发保留**瞬时峰值（Peak）**；
   - 导出 MP4 视频保持画面干净，不显示「门限」虚线/文字，也不显示「放大 N×」字样。
4. **公开仓库隐私红线**：
   - 严禁提交邮箱、API Token、个人真实姓名、本机/云端绝对路径、或无关项目文件名；
   - Git 作者使用匿名/noreply 配置，发布前检查 `git diff` 与 `strings <apk>`。

## 3. 代码结构索引

- **入口与导航**：`app/src/main/java/com/noiserecorder/app/MainActivity.kt`（3 个主 Tab：录音 / 录音库 / 视频，外加回放页与视频预览页）
- **数据模型与偏好**：
  - `model/Models.kt`（`LiveRecordingSnapshot`、`RecordingMeta`、`ExportedVideoMeta` 等）
  - `storage/AppPreferences.kt`（主题、音源、校准偏移、曲线窗口 `30/60/120` 秒默认 `30`、降底噪开关默认开）
- **音频采集、监测与 DSP**：
  - `audio/AudioCaptureEngine.kt`（优先 `VOICE_RECOGNITION`，显式关闭 NS/AEC/AGC，48 kHz 优先回退 44.1 kHz）
  - `audio/AmbientMonitor.kt`（前台只读监测，不写文件，进后台/录音前同步释放麦克风；保留 130 秒历史）
  - `audio/AudioMath.kt`（`computeRmsDbfs`、正分贝换算、`DcBlocker`、`NoiseFloorReducer` 两级降底噪、高余量软限幅、中文环境音档位）
  - `audio/EventDebouncer.kt`（2 秒内峰值合并标记噪音事件）
  - `audio/SegmentedPlayer.kt`（流式播放分段 WAV，实时切换增益与降底噪）
- **后台录音与无损存储**：
  - `service/RecordingService.kt`（`microphone` 前台服务、`PARTIAL_WAKE_LOCK`、音频焦点与系统静音自动暂停、低空间保护）
  - `storage/SegmentWavWriter.kt`、`SegmentedPcmReader.kt`、`WavHeader.kt`、`RecordingRepository.kt`（5 分钟/段无损 WAV + 2 秒 `fd.sync()` + `peaks.bin` 缓存 + 异常恢复）
  - `storage/ExportedVideoRepository.kt`（独立目录 `files/videos/`，无需相册读取权限）
- **导出与视频裁剪**：
  - `export/AudioExporter.kt`（原始 WAV / 放大+降噪 WAV → `Music/NoiseRecorder/`）
  - `export/WaveformVideoExporter.kt` + `EglSurfaceRenderer.kt`（1280×720 H.264 + 192 kbps AAC MP4 → 视频库 & `Movies/NoiseRecorder/`）
  - `export/VideoTrimmer.kt`（`MediaExtractor` + `MediaMuxer` 无损裁剪 + 缩略图生成）
- **界面与组件**：
  - `ui/theme/Theme.kt`（浅/深色配色与 `softCard` 阴影修饰符）
  - `ui/components/NoiseGaugeAndSheet.kt`（弧形光环 + 发光游标珠表盘、中文环境音对照 BottomSheet）
  - `ui/components/WaveformCharts.kt`（固定 `0–100 dB` 从左向右滚动曲线 + 交互式回放/选段波形）
  - `ui/components/HelpDiagnosticsSheet.kt`、`PermissionDialog.kt`
  - `ui/screens/RecordScreen.kt`、`LibraryScreen.kt`、`PlaybackScreen.kt`、`VideoLibraryScreen.kt`、`VideoPlayerScreen.kt`
- **单元测试**：`app/src/test/java/com/noiserecorder/app/`（当前共 14 项，全通过）
- **宣传素材**：`docs/screenshots/01-cover.jpg` ～ `04-video-privacy.jpg`（`README.md` 2×2 展示）

## 4. 构建、测试与发布流程

环境要求：JDK 17+、Android SDK（`compileSdk 35` / `build-tools 35.0.0`）、Gradle 8.8。

```bash
# 1. 拉取最新代码与记忆
git pull origin main

# 2. 运行 JVM 单元测试 + 构建 R8 瘦身 Release APK
./gradlew testDebugUnitTest assembleRelease --no-daemon

# 3. 校验签名与权限（确认无 INTERNET / READ_MEDIA_VIDEO）
apksigner verify --verbose app/build/outputs/apk/release/app-release.apk
aapt2 dump badging app/build/outputs/apk/release/app-release.apk | grep -E "^(package:|application-label:|uses-permission:)"

# 4. 复制发布包到 releases/，更新 app/build.gradle.kts 版本号、README.md 与本文件
cp app/build/outputs/apk/release/app-release.apk releases/noise-recorder-vX.Y.Z.apk
```

> 若所在环境无法直连 Maven Central（如 HTTP 429），可在本地 `~/.gradle/init.d/` 配置镜像重定向，不要修改仓库内 `settings.gradle.kts`。

## 5. 协作偏好

- 使用简洁清晰的中文回复；
- 需要用户做方案选择时，优先提供结构化选项供点选，减少打字/口述负担；
- 涉及明显的 UI / 视觉布局改动时，尽量先出预览效果确认后再改代码；
- 每次改动后务必跑通单元测试与 Release 构建，并在提交前做隐私关键词扫描。
