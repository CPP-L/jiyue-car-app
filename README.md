<div align="center">
  <img src="docs/images/cover.png" alt="Melodia" />

参考 Spotify UI 构建的现代化第三方音乐客户端，支持网易云音乐与酷狗音乐账号。


[![GitHub Release](https://img.shields.io/github/v/release/ShuiGongYU/Melodia?style=flat-square&color=blue)](https://github.com/ShuiGongYU/Melodia/releases)
[![Platform](https://img.shields.io/badge/Platform-Android%208.0%2B%20%7C%20Windows%20%7C%20Linux-green?style=flat-square)](https://github.com/ShuiGongYU/Melodia/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.x-purple?style=flat-square)](https://kotlinlang.org)
[![License](https://img.shields.io/badge/License-GPLv3-green?style=flat-square)](LICENSE)

[官网](https://shuigongyu.github.io/Melodia/) · [插件格式](https://shuigongyu.github.io/Melodia/docs/plugin-format/) · [皮肤格式](https://shuigongyu.github.io/Melodia/docs/skin-format/)
</div>

---

## 截图预览

### 手机

<div align="center">
  <img src="docs/screenshots/home.webp" width="19%" alt="首页" />
  <img src="docs/screenshots/library.webp" width="19%" alt="音乐库" />
  <img src="docs/screenshots/player.webp" width="19%" alt="播放器" />
  <img src="docs/screenshots/lyrics.webp" width="19%" alt="歌词" />
  <img src="docs/screenshots/profile.webp" width="19%" alt="个人主页" />
</div>

### 平板

<div align="center">
  <img src="docs/screenshots/tablet-portrait-home.webp" width="32%" alt="平板竖屏首页" />
  <img src="docs/screenshots/tablet-portrait-panel.webp" width="32%" alt="平板竖屏播放侧栏" />
</div>
<div align="center">
  <img src="docs/screenshots/tablet-landscape-panel.webp" width="32%" alt="平板横屏播放侧栏" />
  <img src="docs/screenshots/tablet-fullscreen-lyrics.webp" width="32%" alt="平板全屏播放页歌词" />
  <img src="docs/screenshots/tablet-fullscreen-info.webp" width="32%" alt="平板全屏播放页歌曲信息" />
</div>

### 桌面端

<div align="center">
  <img src="docs/screenshots/desktop-home.webp" width="49%" alt="桌面端首页" />
  <img src="docs/screenshots/desktop-library.webp" width="49%" alt="桌面端音乐库" />
</div>
<div align="center">
  <img src="docs/screenshots/desktop-lyrics.webp" width="32%" alt="桌面端歌词" />
  <img src="docs/screenshots/desktop-artist.webp" width="32%" alt="桌面端歌手页" />
  <img src="docs/screenshots/desktop-library-compact.webp" width="32%" alt="桌面端音乐库（紧凑）" />
</div>

---

## 下载与反馈

- **安装包下载**：前往 [GitHub Releases](https://github.com/ShuiGongYU/Melodia/releases) 获取最新预编译安装包
  - Android：`release.apk`
  - Windows x64：`setup.exe` 安装包或免安装 `zip`
  - Linux x64 / arm64：`deb`（Debian / Ubuntu 系）或 `AppImage`（通用）
- **蓝奏云**：https://wware.lanzn.com/b01gic8ioj 密码:cem2
- **缺陷与建议**：[GitHub Issues](https://github.com/ShuiGongYU/Melodia/issues)
- **交流 QQ 群也可以下载**：`331832966`
- **或者tg**：https://t.me/+OZRD58lnMy85NjE0

---

## 插件

- **插件仓库**：[ShuiGongYU/melodia-plugins](https://github.com/ShuiGongYU/melodia-plugins)
- **在线浏览与下载**：<https://shuigongyu.github.io/melodia-plugins/>
- **插件规范**：[docs/plugin-format.md](docs/plugin-format.md)；目录格式见 [docs/plugin-catalog.md](docs/plugin-catalog.md)

---
## 项目架构

项目以三个主模块为核心：网易云与酷狗接口、加密、数据仓储与大部分 ViewModel 只在 `shared` 中维护一份，Android 与桌面端各自负责界面和平台能力；另有插件接口与基线配置文件两个辅助模块：

| 模块 | 类型 | 职责 |
|---|---|---|
| `shared` | Kotlin Multiplatform（Android + 桌面 JVM） | 数据模型、网络与原生加密（网易云、酷狗）、多平台账号与统一数据模型、各业务域 `data` / `domain`、跨平台 ViewModel 与展示逻辑、播放器抽象 `PlaybackController` 及心动模式 / 漫游 / 私人FM 等特殊播放控制 |
| `app` | Android 应用 | Jetpack Compose 界面、Media3 播放、下载、本地音乐、识曲、悬浮与系统歌词、预见式返回等 Android 专属能力 |
| `desktopApp` | Compose Desktop 应用（Windows / Linux） | 桌面窗口与界面、libmpv 播放、托盘、系统媒体控制（Windows SMTC / Linux MPRIS）与全局快捷键、桌面歌词、插件运行时；系统能力经平台接口接入 |
| `plugin-api` / `plugin-sample` | Kotlin JVM 库 / 示例插件 | 插件对外接口与数据模型，以及一个可直接参考的示例插件 |
| `baselineprofile` | Android 测试模块 | 生成 Baseline Profile，优化 Android 冷启动与滚动性能 |

代码按**业务域 (Feature-Driven)** 组织：`core` 承载全局共享基础设施与通用能力，`feature` 下每个业务域自持 `data` / `domain` / `ui` 结构。依赖方向单向收敛——`feature` 依赖 `core`，`core` 不反向依赖 `feature`，各业务域之间解耦无循环依赖；`app` 与 `desktopApp` 都依赖 `shared`，两者互不依赖。

```text
shared/src/
├── commonMain/kotlin/com/lin0721/linmusic/
│   ├── core/                    # 共享基础能力
│   │   ├── api · auth · network · model · preferences · format   # 接口、鉴权、加密网络、模型、偏好与格式化
│   │   ├── kugou/ · platform/   # 酷狗协议与接口、多平台账号与统一数据仓储
│   │   ├── player/              # PlaybackController 抽象、播放队列，心动模式 / 漫游 / 私人FM 控制器
│   │   ├── source/ · offline/ · cache/   # 音源路由与外部音源、离线可播判断、元数据缓存与离线回退
│   │   ├── plugin/              # 插件扩展点注册与宿主接口
│   │   └── listentogether/ · deeplink/ · share/ · …   # 一起听、链接解析、分享卡片等跨端通用能力
│   ├── feature/                 # 各业务域的 data / domain、跨平台 ViewModel（ui）与展示逻辑（presentation）
│   └── di/                      # 网络与仓储的 Koin 模块，两端共用
├── androidMain/                 # Context 相关实现（DataStore 落盘、网络状态、音乐库偏好等）
├── desktopMain/                 # 桌面 JVM 平台实现（日志、设备信息等）
└── desktopTest/                 # shared 的单元测试（在 JVM 上运行）

app/src/main/java/com/lin0721/linmusic/
├── MelodiaApplication.kt        # 应用程序入口：Koin 依赖注入初始化与 Coil 预热
├── MainActivity.kt              # 单 Activity 架构：系统窗口适应与悬浮窗权限引导
├── MelodiaApp.kt                # 顶层组合：导航骨架编排与播放器图层联动
├── MelodiaNavHost.kt            # 核心路由分发与平滑转场动画配置
├── MelodiaOverlays.kt           # 全屏播放器底栏、底部弹窗与全局反馈浮层
├── MelodiaNavigationState.kt    # 自定义导航回退栈管理与参数上下文恢复
├── NavFrameRegistry.kt          # 按栈帧持有页面 ViewModel，返回时恢复页面现场
├── MelodiaPlayerSheetState.kt   # 全屏播放器展开/收起手势状态机
├── MelodiaSidebarState.kt       # 侧边栏抽屉滑动状态机
├── core/                        # Android 专属基础能力（Media3 播放引擎、下载、本地音乐扫描、Material 3 主题与组件、预见式返回、车机适配等）
├── di/                          # Android 侧 Koin 模块（Local, Player, Download, Update, ViewModel 等）
└── feature/                     # 各业务域的 Compose 界面与 Android 专属 ViewModel（本地音乐、云盘、识曲、下载管理等）

desktopApp/src/main/kotlin/com/lin0721/linmusic/desktop/
├── Main.kt                      # 应用入口：Koin 初始化、主窗口、托盘、全局快捷键与桌面歌词窗口
├── di/                          # Koin 模块、按系统选择平台实现、构造界面所需的依赖集合
├── app/                         # 启动基础设施：日志、崩溃处理、单实例、数据目录、缓存迁移、窗口位置
├── data/                        # 桌面偏好（含音乐库快捷入口）、音乐库偏好、下载、图片加载等数据层实现
├── platform/                    # 系统能力接口（媒体会话、全局热键、开机自启、窗口效果、网页登录、系统对话框）
│   ├── windows/                 # Windows 实现：Win32 热键、SMTC 桥接、DWM 窗口样式、注册表
│   ├── linux/                   # Linux 实现：MPRIS、SNI 托盘、Portal / X11 全局热键、XDG 自启动、PulseAudio 采样
│   └── fallback/                # 尚未适配系统的空实现，界面据此隐藏对应入口
├── player/                      # libmpv 的 JNA 绑定与 PlaybackController 实现
├── plugin/                      # 原生插件宿主与 LX 脚本插件运行时
└── ui/
    ├── shell/                   # 应用壳：界面状态、两侧栏布局、路由到页面的注册表、标题栏与播放栏接线
    ├── navigation/              # 浏览器式返回栈与按栈帧保存页面现场
    ├── components/ · track/     # 通用组件与歌曲行、歌曲操作
    ├── library/                 # 音乐库侧栏（收起 / 默认 / 放大三态）与快捷入口
    ├── home/ · playlist/ · …    # 按功能分包的页面（歌手、搜索、播客、个人主页、私信、一起听、设置等）
    └── player/ · nowplaying/ · lyricsview/ · miniplayer/  # 播放条与队列、正在播放侧栏、全屏歌词、迷你播放器

desktopApp/native-src/
├── smtc/                        # SMTC 桥接 DLL 源码（C++/WinRT，CMake 构建）
└── installer/                   # 安装与卸载程序源码（CMake 构建）

packaging/
├── linux/                       # 精简 libmpv 构建脚本、AppImage 组装脚本与桌面文件
└── aur/                         # AUR PKGBUILD 模板，发版时按 deb 产物渲染
```

桌面端界面只依赖平台接口与 `shared` 中的 ViewModel：依赖在 `Main.kt` 构造一次后显式向下传递，界面层不直接访问 Koin；接入新的桌面系统时，只需在 `platform/` 下补一套接口实现并在 `di/PlatformModule.kt` 中按系统选择。

---


## 统一错误处理

Repository 边界统一产出 Kotlin `Result<T>`，异常类型抽象为领域错误模型 `AppError`（包括网络中断、风控拦截、鉴权过期、数据解析失败及业务错误码）。UI 表现层针对不同错误语义分流呈现对应的重试引导或提示。

---

## 构建与开发

### 环境要求

- **JDK**：Java 21（推荐 Eclipse Temurin 21）
- **Gradle**：9.3+（项目内置 Gradle Wrapper 9.3.1）
- **Android Gradle Plugin (AGP)**：9.1.1+
- **Android SDK**：Compile / Target SDK 36，Min SDK 26 (Android 8.0+)
- **IDE**：Android Studio Ladybug (2024.2.1) 或更高版本
- **桌面端（仅在需要运行或打包时）**：
  - 64 位 Windows 10 及以上
  - `libmpv-2.dll`：使用定制的精简音频版（[mpv-winbuild-cmake](https://github.com/ShuiGongYU/mpv-winbuild-cmake) 的 `AUDIO_ONLY` 构建），运行或打包前由 Gradle 按 `gradle.properties` 中固定的 Release 自动下载到 `desktopApp/native/` 并校验 SHA256（不入库）；也可单独执行 `./gradlew :desktopApp:downloadLibmpv`
  - SMTC 桥接 DLL 由 Gradle 在运行与打包前自动调用 CMake 编译，需安装 CMake 与 Visual Studio（含“使用 C++ 的桌面开发”工作负载及 Windows 10/11 SDK）；本地缺少时跳过编译，运行时退回全局媒体键（发版构建传 `-PrequireSmtc=true`，编不出来直接失败）
  - 打包安装程序需安装 [WiX Toolset 3.14](https://github.com/wixtoolset/wix3/releases) 并将其 `bin` 目录加入 `PATH`（用于生成内嵌在 `setup.exe` 中的 MSI），安装与卸载程序同样由 CMake 编译；打包所用 JDK 21 由 Gradle 工具链自动下载
- **桌面端 Linux（仅在需要运行或打包时）**：
  - x64 或 arm64，GNOME / KDE / Hyprland 等 X11 或 Wayland 桌面
  - 系统需安装 libmpv（Debian / Ubuntu 为 `libmpv2`，Arch 为 `mpv`）与 PulseAudio 或 PipeWire-Pulse；托盘、媒体控制与全局热键经 D-Bus 接入
  - 打包 deb 需要 `dpkg-deb` 与 `fakeroot`；AppImage 额外需要 `appimagetool`，并用 `packaging/linux/build-libmpv.sh` 编译内置的精简 libmpv
  - 不需要 Android SDK，构建时加 `--configure-on-demand` 跳过 `:app` 的配置

### 常用命令

- **Android 调试构建**：
  ```bash
  ./gradlew :app:assembleDebug
  ```
- **运行单元测试**（`shared` 的测试跑在桌面 JVM 目标上）：
  ```bash
  ./gradlew :app:testDebugUnitTest :shared:desktopTest :desktopApp:test
  ```
- **构建 Android Release 安装包**：
  ```bash
  ./gradlew :app:assembleRelease
  ```
- **运行桌面端**：
  ```bash
  ./gradlew :desktopApp:run
  ```
- **打包桌面端**（发布版启用 ProGuard 裁剪，产物位于 `desktopApp/build/compose/binaries/main-release/`）：
  ```bash
  # Windows
  ./gradlew :desktopApp:packageReleaseZip :desktopApp:packageReleaseSetup
  # Linux：deb 与分发目录
  ./gradlew :desktopApp:packageReleaseDeb :desktopApp:createReleaseDistributable --configure-on-demand
  # Linux：组装 AppImage
  bash packaging/linux/build-libmpv.sh .cache/libmpv
  bash packaging/linux/assemble-appimage.sh desktopApp/build/compose/binaries/main-release/app/Melodia .cache/libmpv x86_64 Melodia.AppImage
  ```

---

## 非常感谢

- [NeteaseCloudMusicApi](https://github.com/binaryify/NeteaseCloudMusicApi) - 网易云音乐 API 分析与实现参考
- [api-enhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced) - 增强接口与加密逻辑参考
- [KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi) - 酷狗音乐接口、签名与加密参考
- [qq-music-api](https://github.com/Rain120/qq-music-api) - QQ 音乐接口参考
- [Mei](https://github.com/ljyh223/Mei) - QQ 音乐歌词解析参考
- [AMLL 歌词库](https://github.com/amll-dev/amll-ttml-db) - TTML 逐字歌词、对唱与背景和声歌词来源
- [SPlayer](https://github.com/SPlayer-Dev/SPlayer) - 现代流媒体架构设计启发
- [Spotify](https://spotify.com) - 移动端流媒体交互范式与 UI/UX 体验灵感
- [node-vibrant](https://github.com/Vibrant-Colors/node-vibrant) - 取色算法参考
- [SuperLyric](https://github.com/HChenX/SuperLyric) - 系统级实时歌词协议与 AIDL 规范
- [LyricInfo](https://github.com/limczhh/LyricInfo) - 蓝牙/系统歌词协议规范
- [Lyricon](https://github.com/proify/Lyricon) - 词幕协议广播规范
- [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) - 跨平台共享层与桌面端界面框架
- [Media3](https://github.com/androidx/media) - Android 端播放内核
- [mpv](https://github.com/mpv-player/mpv) - 桌面端音频播放内核 libmpv
- [media-kit](https://github.com/media-kit/media-kit) - 精简的纯音频 libmpv 构建
- [JNA](https://github.com/java-native-access/jna) - 桌面端调用 libmpv、Win32 与 X11 接口
- [dbus-java](https://github.com/hypfvieh/dbus-java) - Linux 端 MPRIS、托盘与 Portal 的 D-Bus 通信
- [AppImage](https://github.com/AppImage/appimagetool) - Linux 通用安装包打包
- [libusb](https://github.com/libusb/libusb) - USB 音频独占输出
- [TagLib](https://github.com/Kyant0/taglib) - 本地音乐标签读写
- [Retrofit](https://github.com/square/retrofit) - 网络接口定义
- [OkHttp](https://github.com/square/okhttp) - 网络请求
- [Koin](https://github.com/InsertKoinIO/koin) - 依赖注入
- [Coil](https://github.com/coil-kt/coil) - 图片加载
- [Haze](https://github.com/chrisbanes/haze) - 毛玻璃模糊效果

---

## 免责声明

1. 本项目为个人技术交流与 Android 现代原生架构学习研究所用。
2. 本项目不包含任何商业目的，不提供任何形式的商业变现或增值服务。
3. 软件中调用的所有音频及元数据均来源于公开网络接口，版权归属于原权利人所有。请在下载安装后 24 小时内删除，严禁用于任何商业用途。
