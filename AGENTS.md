# Melodia 极越 01 车机版开发与重构红线

## 运行环境与目标设备
- 目标设备：极越 01（高通 SA8295P，`arm64-v8a`，Android 12 / API 32，35.6 英寸 6K 超宽屏，实车无 ADB）。
- 应用包名：`com.lin0721.linmusic`。
- 签名约束：Release 构建必须保持 `jiyue_release.jks`（`alias=jiyue`，v2+v3 签名），禁止更改签名配置或包名，保证实车无缝覆盖安装。

## 绝对不可破坏的实车验证规则（小宇宙 Simo Companion SDK 1.2.1）
1. **音频焦点零竞争 + PlayPermit 门控**
   - 检测到 `com.jidu.media.universe`（小宇宙 Host）已安装时，底层 ExoPlayer / 播放器初始化必须保持 `handleAudioFocus = false`，严禁主动调用 `requestAudioFocus` 或通过 `ExternalInterruptionResumeController` 自动续播。
   - 实际本地出声必须经过 PlayPermit 门控：若 `playbackClient.session()` 为空，保持静默并标记 `pendingPlayAfterGrant = true`，先触发 `requestSession()`，仅在 `granted()` 回调中启动播放。
   - 收到 `revoked()` 或 `AUDIOFOCUS_LOSS` 时，必须同时暂停底层播放器与 `PlayerManager`，上报 `PlaybackFacts(PAUSED)` 并进入 5 秒冷却；严禁在后台或定时轮询中自动抢回 Dock。
2. **方向盘按键与语音让权**
   - 小宇宙 Host 已安装时，`JiyueRootWheelReader` 与无障碍服务 `onKeyEvent` 必须立即让权（`return false`），由小宇宙统一仲裁方向盘切歌和语音控制，避免与内置 QQ 音乐双切歌。
   - 严禁随意修改协议字段：`simo_companion_voice_defaults.xml` 保持 `revision="5"`、`simo_companion_appearance_defaults.xml` 保持 `revision="4"`、`ADAPTER_CAPS = 95`、`PLAYBACK_CAPS = 90047`、`PRIMARY_KIND = "audio"`、`flags = 0`、`startedBy = "COMPANION_UI"`、`reportMetadata` 第 4 参数为 `mediaId`、`reportState` extras 包含 `"capabilities"`、`command()` 立即先回 `received` 再回 `completed`。
3. **车机状态栏歌词与防崩校验**
   - 小宇宙 Host 已安装时，隐藏自研悬浮窗歌词，由小宇宙接管车机状态栏原生渲染。
   - `TimedTextTrack`（`pushTimedLyrics`）推送前必须严格过滤空白行/空白词，强制 `startMs` 严格递增且词级时间戳 `wEnd > wStart` 无重叠，防止 SDK 抛出 `IllegalArgumentException: Invalid cue text` 崩溃。
   - 切歌时必须立即清空上一首残留歌词。
4. **已有稳定性与性能修复禁回退**
   - 保持 `MelodiaPlaybackService.onDestroy()` 释放 `registerLocalPlayerControl(null, null)`。
   - 禁止在主线程或播放热路径重新引入 `runBlocking`（包括 `HeaderInterceptor`、`MelodiaPlaybackService`、`DynamicCoverBackground`、`MainActivity.attachBaseContext`）。
   - 保持 `LYRIC_BAR_ON/OFF` 对应的 `250ms/1000ms` 动态同步频率，保持 `CrossfadePlayer` 按实际出错的播放器实例归因错误。
   - 保留无 ADB 诊断胶囊（仅在 `hostInstalled && !sessionGranted` 时显示，授权后自动隐藏）。
5. **6K 超宽屏视觉基线**
   - 保留延伸至状态栏与底部 Dock 下方的全出血模糊封面背景及右侧半透明磨砂玻璃容器（`PaneBackdrop`）。
   - 保留仅作用于右侧浏览区的 `LocalDensity` 缩放（约 `1.26x` density、`1.12x` fontScale），不要改动左侧播放卡片的缩放比例。

## 提交与验证要求
- 每次修改必须先列出改动计划和涉及文件，再编辑代码。
- 所有改动完成后必须执行 Gradle 编译与单元测试，确认零编译错误、零回归后再汇报。
