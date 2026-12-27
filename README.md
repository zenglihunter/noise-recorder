# 噪音取证（Noise Recorder）

完全离线的 Android 原生取证录音应用（Kotlin + Jetpack Compose，minSdk 26 / targetSdk 35），针对楼上低频微弱脚步声记录、整夜息屏长录、最高 50× 软限幅放大回放与动态增强波形视频 MP4 导出设计。

## v1.2.0 音质与视频呈现优化

- **音质更清晰**：默认音源切换为 `VOICE_RECOGNITION`（Android 标准要求关闭降噪与自动增益，同时硬件前置增益通常比 `UNPROCESSED` 高得多、底噪更低；设置中仍可随时切换为系统同款 `MIC` 或 `UNPROCESSED`）。
- **去直流闷响 + 高余量软限幅**：放大回放、耳机监听与导出音频时自动启用 28 Hz 直流/超低频消除（原始无损 WAV 保持 100% 不动），并将软限幅线性余量提高到 `0.82`，搭配 **峰值对齐的智能推荐倍数**（自动把最高峰拉到 `-2.1 dBFS` 附近，不再盲目过推导致声音发糊发闷）。
- **更干净的导出 MP4**：移除视频画面中的「门限」虚线/文字及「放大 N×（软限幅）」字样，预留独立左侧纵轴区避免分贝刻度与橙色事件三角重叠，并将 AAC 音轨码率提升至 **192 kbps**。
- **更友好的文案与曲线细节**：主界面将「估算值 · 未校准」改为平和的「参考分贝」（说明收进设置）；录音页「门限」标签移至左侧并加半透明底衬，不再与右侧实时曲线重叠。

## v1.1.0 主要优化

- **清爽浅色默认主题 + 一键浅/深色切换**：默认采用浅灰白底、纯白卡片、青绿波形与珊瑚红大按钮，右上角月亮/太阳图标可一键切换夜间深色模式；同步换用浅色白底自适应应用图标。
- **开箱即录的极简体验**：主界面只保留大号正分贝读数、开始/停止大按钮、动态声音波动曲线与噪音事件清单；「门限微调」「耳机实时监听」收进底部可折叠「更多调节」面板，普通用户打开即可直接录。
- **全界面正分贝估算显示**：彻底去掉负分贝显示，统一采用直观的正分贝参考值（`clamp(dBFS + 95 + 校准偏移, 25, 120)`）；高级用户可在设置中调整 `±20 dB` 偏移。
- **最高 50× 软限幅放大 + 可选音源**：原始录音保持无损原样绝不改动；回放与导出放大滑杆支持 **1–50×**，并提供基于录音峰值的「推荐 N×」一键按钮。
- **动态自适应波形与 MP4 曲线增强**：App 滚动曲线、回放波形与导出的 1280×720 MP4 均改用 dB 域底噪→峰值动态自适应缩放，并叠加顶部包络折线，导出的 MP4 自动匹配当前浅色/深色主题。

## 核心技术特性

- **原始无降噪采集**：使用 `AudioRecord` 采集单声道 PCM 16-bit（48 kHz 优先，回退 44.1 kHz），显式禁用 `NoiseSuppressor`、`AcousticEchoCanceler`、`AutomaticGainControl`，并在设置面板显示实测音源、采样率与音效禁用状态。
- **无损分段存储与崩溃恢复**：5 分钟/段分段 WAV 无损落盘（每 2 秒 `fd.sync()` 更新文件头）+ 50ms 峰值缓存 `peaks.bin`，8 小时录音也可秒开波形；启动时自动扫描修复异常中断录音的 WAV 文件头，每段记录独立真实开始时间戳。
- **后台长录可靠性**：`microphone` 类型前台服务 + 低打扰常驻通知（时长、峰值、事件数、暂停/继续、停止）+ `PARTIAL_WAKE_LOCK` + 来电/音频焦点中断及系统麦克风静音自动暂停 + 低存储空间（< 40 MB）自动停止并保存。
- **导出能力**：
  - 导出原始未放大 WAV → `Music/NoiseRecorder/noise_YYYYMMDD_HHMMSS_raw.wav`
  - 导出放大版 WAV（最高 50×，支持选段）→ `Music/NoiseRecorder/noise_YYYYMMDD_HHMMSS_Nx[_clip].wav`
  - 导出 1280×720 H.264 + AAC 波形视频 MP4（含固定录制时间、动态推进当前时刻、已播/总时长、动态增强波形+包络线、门限虚线与橙色事件三角）→ 相册 `Movies/NoiseRecorder/noise_YYYYMMDD_HHMMSS.mp4`
- **完全离线与最小权限**：无 `INTERNET` 网络权限、无账号、无云同步、无广告、无统计 SDK。仅申请 `RECORD_AUDIO`、`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`、`WAKE_LOCK`。

## 构建方法

环境要求：JDK 17+、Android SDK（compileSdk 35 / build-tools 35.0.0）、Gradle 8.8。

```bash
# 运行 JVM 单元测试
./gradlew testDebugUnitTest

# 构建 R8 瘦身 Release APK（默认 debug 签名供直接侧载）
./gradlew assembleRelease

# 输出路径
# app/build/outputs/apk/release/app-release.apk
```

安装到手机：

```bash
adb install -r app/build/outputs/apk/release/app-release.apk
```

## 小米 15 / HyperOS 整夜防杀建议

点击 App 右上角设置图标 →「打开系统应用详情」：
1. 省电策略 → 设为 **无限制**；
2. 开启 **自启动**；
3. 在多任务界面下拉锁定本应用。

## 已知限制

- 原始录音采用分段无损 WAV（48 kHz 约 5.5 MB/分钟，8 小时约 2.6 GB），暂未内置 FLAC 压缩。
- 分贝读数为基于 dBFS 的估算值（未经过专业声级计校准），仅用于对比声音变化趋势与定位噪音时刻。
- 若手机 `UNPROCESSED` 音源电平偏低，可在右上角设置中切换为「高灵敏度 (MIC)」，下次录音生效。
- MP4 导出默认采用 `MediaCodec` H.264 + AAC（1280×720，20 fps，1.8 Mbps），超长录音（>15 分钟）建议先在波形上「选段」截取重点片段再导出。
