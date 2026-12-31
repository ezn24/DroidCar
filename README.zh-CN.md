<p align="center">
  <img src="docs/images/icon.svg" width="120" alt="DroidCar 图标">
</p>

<h1 align="center">DroidCar</h1>

<p align="center">
  让 Android 手机像 iPhone 一样连上 CarPlay 车机，无需 root<br>
  <a href="README.md">English</a> · <a href="README.zh-TW.md">繁體中文</a> · <b>简体中文</b>
</p>

<p align="center">
  DroidCar 由 AI 辅助开发，欢迎赞助一些 token 支持后续开发。<br>
  <a href="https://github.com/sponsors/ezn24"><img src="https://img.shields.io/badge/GitHub%20Sponsors-ezn24-EA4AAA?logo=githubsponsors&logoColor=white" alt="GitHub Sponsors"></a>
  <a href="https://ko-fi.com/ezn24"><img src="https://img.shields.io/badge/Ko--fi-ezn24-FF5E5B?logo=ko-fi&logoColor=white" alt="Ko-fi"></a>
</p>

---

DroidCar 让 Android 手机在无线 CarPlay 里取代 iPhone：车机照常连接，不用转接盒也不用改车。车机上是 DroidCar 的桌面，有地图、音乐和手机上的 App，用车机触控与旋钮操作。无需 root，只需要 [Shizuku](https://shizuku.rikka.app/)。CarLife、ICCOA CarLink 与 Android Auto 车机为实验性支持。

> **非官方项目**：与 Apple Inc. 及任何汽车制造商无关，未获授权或认证，**不是 MFi 产品**。CarPlay / AirPlay 是 Apple Inc. 的商标，仅用于说明兼容目标。
>
> **驾驶安全**：只在停车时连接与设置；行驶中可能断连，请以原厂导航作为安全冗余。完整条款见 [DISCLAIMER.md](DISCLAIMER.md)。

## 界面预览

### 车机

<p align="center">
  <img src="docs/screenshots/car-1920x720.png" alt="车机仪表盘 1920×720">
  <br><sub>仪表盘：左边地图可直接操作，右边音乐控制（1920×720）</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-gemini-1920x720.png" alt="车机上的 Gemini">
  <br><sub>原生模式下的 Gemini 车机界面（实验性）</sub>
</p>

### 地图 App

Google 地图和 Waze（用 Morphe 打补丁）会显示它们的 Android Auto 车机界面，见[下方说明](#google-地图与-waze-的-android-auto-车机界面)；高德地图车机版直接运行。

<p align="center">
  <img src="docs/screenshots/car-ui-google-maps.png" alt="Google 地图（Android Auto 车机界面）">
  <br><sub>Google 地图（Android Auto 车机界面）</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-ui-waze.png" alt="Waze（Android Auto 车机界面）">
  <br><sub>Waze（Android Auto 车机界面）</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-amap-auto.png" alt="高德地图车机版">
  <br><sub>高德地图车机版</sub>
</p>

### 不同分辨率与比例

版面会按车机分辨率自动调整：宽屏左右分屏，窄屏把 Dock 移到底部，让地图有更多空间。

| 分辨率 | 普通 Dock | 浮动 Dock |
| :---: | :---: | :---: |
| **1920×720**<br>8:3 | <img src="docs/screenshots/car-1920x720.png" alt="1920×720 普通 Dock"> | <img src="docs/screenshots/car-1920x720-floating.png" alt="1920×720 浮动 Dock"> |
| **1280×720**<br>16:9 | <img src="docs/screenshots/car-1280x720.png" alt="1280×720 普通 Dock"> | <img src="docs/screenshots/car-1280x720-floating.png" alt="1280×720 浮动 Dock"> |
| **960×540**<br>16:9 | <img src="docs/screenshots/car-960x540.png" alt="960×540 普通 Dock"> | <img src="docs/screenshots/car-960x540-floating.png" alt="960×540 浮动 Dock"> |
| **800×480**<br>5:3 | <img src="docs/screenshots/car-800x480.png" alt="800×480 普通 Dock"> | <img src="docs/screenshots/car-800x480-floating.png" alt="800×480 浮动 Dock"> |
| **1280×480**<br>8:3 | <img src="docs/screenshots/car-1280x480.png" alt="1280×480 普通 Dock"> | <img src="docs/screenshots/car-1280x480-floating.png" alt="1280×480 浮动 Dock"> |

「浮动 Dock」选项（设置 > Dock）让 Dock 在仪表盘和主屏幕上变成悬浮的胶囊；全屏 App 旁边会变回贴边的普通 Dock。

### 手机

<p align="center">
  <img src="docs/screenshots/phone-home.png" width="240" alt="手机主页">
  <br><sub>手机主页（Material Design 3，深浅色跟随手机、主色跟随系统壁纸）</sub>
</p>

## 功能

- **仪表板**：地图与音乐分屏，地图可直接操作，往左拖进入应用页。版面按屏幕调整（宽屏左右分屏，窄屏 Dock 在底部）。
  - 在手机打开「车机 → 仪表板 → 地图与媒体比例」，可选自动或 60:40 至 80:20 的固定比例。第一个数字代表地图。选好后立即生效，每台车分别记住设置。
  - 若 Shell 权限已就绪但触控服务未连接，点按手机连接条件中的第一项即可重新连接触控服务。
- **地图**：可用任何已安装的 App；打过补丁的 Google 地图与 Waze 会显示 Android Auto 车机界面（[说明](#google-地图与-waze-的-android-auto-车机界面)）。
- **Dock**：在侧边或底部，可选浮动样式；媒体与音量卡片，时钟与状态图标可调大小与位置。
  - 在「车机 → Dock」选择「侧边 Dock 位置 → 右边」后，侧边 Dock 会移到右边，底部 Dock 位置不变。切换时会重新加载车机画面。仪表盘预览会沿用 Dock 和壁纸设置。
- **原厂仪表与 HUD**　首页开启「仪表盘导航资讯」后会自动分享目的地。地图需提供目的地名称，车机也需订阅导航信息。
- **通话和语音助手**　在「车机 → 连接 → 音乐自动控制」分别选择跟随系统、降低音量或暂停。降低音量也会影响混在同一媒体声道的提示音。暂停需要通知使用权和支持播放控制的应用。
- **通知隐私**　在「车机 → 桌面与外观 → 通知」选择完整内容、仅显示应用或关闭。手机锁定时始终隐藏横幅内容。
- **动画**：App 从图标放大打开、缩回图标关闭，跟 CarPlay 一样。
- **每台车的设置**：显示与连接设置、App 大小、地图大小按车分别记住。
- **声音与麦克风**：播放的声音以全音量直接送到车机，由车机调整大小，无需授权弹窗；App 录音时改用车机麦克风。
- **导航语音**：车机有导航声道时会走该声道，可单独调整音量。大众和奥迪车机目前仍混在媒体声音里。
- **日志隐私**：复制、导出或反馈日志时，默认隐藏隐私信息。
- **通话**：普通电话、WhatsApp、Telegram、微信的通话显示在仪表板，可接听、挂断；网络通话的声音从车机播放。
- **仪表与 HUD**：转弯导航、车道与正在播放的歌曲发送到仪表、抬头显示器或仪表副屏。
- **语音助手显示方式**　在「车机 → 语音助手显示方式」选择流光、原生或关闭。按语音键或检测到助手使用麦克风时，屏幕边缘会亮起流光，地图和音乐仍可操作。原生模式可在支持的手机上显示助手操作界面。关闭只停用车机显示，语音指令仍交给手机默认助手处理。
- **操作**：多指触控、旋钮与 Home / 返回键、方向盘媒体键、辅助小白点。
- **车机通知**：CarPlay 风格横幅，可只显示指定 App。
- **平板布局**：WhatsApp、Telegram、微信、ChatGPT、YouTube 等改用平板布局。
- **锁屏投屏**：手机锁屏时继续投屏；假锁屏双击唤醒。
- **协议**：CarPlay，以及实验性的 CarLife、ICCOA CarLink、Android Auto（[路线图](#路线图)）。
- **其他**：车机壁纸、连接自动化（可配合 Tasker 的 Intent）、车机截图、繁中 / 简中 / 英文。

## 路线图

**更多车机协议**：目标是让 DroidCar 适用于所有车，不只 CarPlay 车机。桌面、虚拟屏、合成器、编码器和触控是共用的，每种协议只需要加上自己的连接与串流层。细节见 [docs/MULTI-PROTOCOL.md](docs/MULTI-PROTOCOL.md)。

| 协议 | 车型 | 状态 |
| --- | --- | --- |
| Apple CarPlay（无线） | 大多数车型、无线转接盒 | ✅ 已支持 |
| 百度 CarLife | 中国市场车型（丰田、本田、一汽／上汽大众…） | 🧪 实验性（无线连接已完成，尚未实车测试） |
| ICCOA CarLink（小米 CarWith、OPPO、vivo） | 较新的国产车型 | 🧪 实验性（已移植，尚未实车测试） |
| Android Auto | 大多数车型 | 🧪 实验性（无线已在丰田 RAV4 实车可用；USB 尚未实车测试；严格的车机需要 Google 证书） |
| SmartDeviceLink／Ford AppLink | 福特、林肯、部分丰田 | 🔍 评估中 |
| 华为 HiCar、WeLink、亿连 | 国产车型、后装车机 | ❌ 没有公开规格 |

**其他计划**

- 只在测试台验证过的功能（通话、仪表副屏、HEVC、旋钮操控、锁屏投屏）做实车验证
- 还没有应用播放时，音乐卡片也显示上次播放的歌曲

## 要求

- Android 12 及以上的手机（「应用横屏」功能需要 Android 14 及以上）
- Shell 权限，无需 root，以下两种方式二选一（虚拟屏、触摸注入与声音采集都经由它完成，未就绪时无法连接）：
  - 已安装并启动 [Shizuku](https://shizuku.rikka.app/)
  - 无线调试：由 DroidCar 自己与手机配对，不需要其他 App。请同时保持“USB 调试”打开；手机重启后需要连接一次 Wi-Fi 才能重新启动
- 支持无线 CarPlay 的车机，且手机已与车机完成蓝牙配对；或支持百度 CarLife、ICCOA CarLink、Android Auto 的车机（实验性）

## 使用方法

1. 安装 DroidCar，首次打开时阅读并接受免责声明。
2. 点按连接条件中的第一项，设置 Shizuku 或无线调试。
3. 在车机上打开无线 CarPlay（配对模式），回到手机点 **启动连接**。
4. 连接后车机会显示仪表盘。车机相关设置可在手机「车机」页或车机上的设置 App 调整。

## 使用 DroidCar 的 Android Auto

车机一次只接受一部无线 Android Auto 手机，而且通常会优先连接手机自带的 Android Auto。用 DroidCar 连接前，先关闭手机的无线 Android Auto，开关在 Android Auto 的开发者设置里：

1. 打开 Android Auto 设置：在手机 **设置** 里搜索 **Android Auto**（DroidCar 选择 **Auto** 时下方的提示也有按钮可以直接打开）。
2. 滚到最下面，连点版本约 10 次，允许开启开发者设置。
3. 点右上角 **⋮** → **开发者设置**。
4. 在里面关闭无线 Android Auto。
5. 在 DroidCar「启动连接」按钮下方的协议选择中选择 **Auto**，再点 **启动连接**。

想改回使用 Google 的 Android Auto 时再打开开关。关闭后，用 USB 线连接 Android Auto 仍然可用。如果车机仍然连到 Google 的 Android Auto，请在车机的 Android Auto 手机列表里移除这部手机，再连接一次。

## Google 地图与 Waze 的 Android Auto 车机界面

商店版的 Google 地图和 Waze 只对 Google 的 Android Auto 显示车机界面。用 [Morphe](https://github.com/MorpheApp/morphe-manager) 打补丁后也会接受 DroidCar：车机地图改为显示它们的 Android Auto 界面，导航信息也发送到仪表。

1. 用 Morphe Manager 为 App 打补丁并安装：
   - **Google 地图**：带有 **Native navigation for any Android Auto host** 补丁的补丁包，例如 [JohnInNL 的补丁](https://gitlab.com/johninnld/nl-morphe-patches)。
   - **Waze**：带有 **Accept AARE as car host** 补丁的补丁包，例如 [Forsigh 的补丁](https://github.com/Forsigh/waze-patches)。
2. 在 **车机设置 → 默认地图** 选择打过补丁的 App（或在车机上切换过去）。

无需开关。拒绝 DroidCar 的 App 会改用手机版画面，App 更新前不再尝试。

## 反馈问题

1. 重现问题。连接问题请点 **启动连接**，等到失败为止（约一分钟）。
2. 在 DroidCar 的 **诊断** 页点 **反馈问题**，选择问题类型。浏览器会打开已填好部分内容的 GitHub issue。
3. 日志已在剪贴板，长按日志栏粘贴；太长时会改为导出到 `Download/DroidCar/`，请附上该文件。

复制、导出或反馈的日志默认隐藏蓝牙地址、蓝牙名称和 Wi-Fi 名称。1.49.337 起不再记录热点密码、位置、车架号和序列号；更早版本的日志可能含有热点密码，请不要公开发布。

## 测试情况

DroidCar 目前主要在以下测试台上开发与验证，实车测试仍在进行中：

- **CarPlay**：ChairPlay（主要测试台，含仪表副屏与旋钮）、WinPlay（Windows）、DiPlay（Android）
- **Android Auto**：Android Studio 附带的 Desktop Head Unit（DHU），以及 AARE 的桌面版车机（`adb forward tcp:5277 localabstract:aare_hu`）
- **百度 CarLife**：[carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool)（局域网模式）
- **ICCOA CarLink**：目前没有可用的无线测试台

实车：

- **丰田 RAV4**（DENSO TEN T2 车机），Android Auto 无线：画面、触控、媒体音频、Waze 车机画面与车机的昼夜信号均正常（2026 年 12 月）。这台车的 CarPlay 目前还连不上。
- **宝马 118i F20**（iDrive 6，NBT Evo），CarPlay：画面、触控、App 与车子重启后自动重连均正常（2026 年 12 月）。需从车机菜单配对（移动设备 > 新设备）。
- **宝马**（MGU-35-P 车机），CarPlay：画面、触控、旋钮和声音在较长路程中均正常（2026 年 12 月）。倒车影像后切回画面的问题已在 1.49.337 修改，待实车测试。
- **宝马 G01**（EntryEVO），CarPlay：车主确认媒体声音正常；电话通话待测试。
- **大众 Tiguan L**（VW3260），CarPlay：在 1.5 小时的高速行程中稳定运行（2026 年 12 月）。
- **大众**（VW3263 车机），CarPlay：可正常使用，上车会自动重连。1.49.328 来电时车机会重启，1.49.337 已修复，待车主确认。
- **奇瑞捷途 T-1**，CarPlay：可正常使用；返回车机原厂界面的按钮待测试。
- **CFMOTO 1000MT-X**（摩托车），CarPlay：可正常使用，包括车把按键。
- **Honda Gathers VXU-227SWi**，通过 Carlinkit 5.0（2air）适配器使用 CarPlay：可正常使用，包括从原厂导航切回（1.49.337）。
- **凯迪拉克 CT5**（2025），CarPlay：画面与触控可用；声音与左侧空白已在 1.49 修改，待实车测试。
- **大众 Lavida NF**（VW4211）：可连接但画面全黑，已修改，待测试。

标注「尚未实车测试」的功能只在上述测试台验证过。

## 从源码构建

需要 JDK 17 与 Android SDK。在项目根目录执行：

```powershell
.\gradlew.bat :app:assembleStandardDebug
```

```powershell
.\gradlew.bat :app:testStandardDebugUnitTest :app:lintStandardDebug
```

Debug 版 APK 位于 `app/build/outputs/apk/standard/debug/`。安装前请先停止正在运行的 App（连接中直接安装，系统确认窗口可能会跑到车机画面上）：

```bash
adb shell am force-stop io.github.ezn24.droidcar
```

```bash
adb install -r app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

详细操作与验证方式见 [仪表盘使用说明](docs/DASHBOARD-UX.md)；给开发者与 AI 助手的项目约定见 [AGENTS.md](AGENTS.md)。

## 致谢与上游

- DroidCar 最初分支自 [shaonialife/cardeck](https://github.com/shaonialife/cardeck)，之后经过大幅改写。上游的协议研究、开发记录与测试台搭建说明保存在 [docs/UPSTREAM-README.md](docs/UPSTREAM-README.md)，协议细节见 [docs/PROTOCOL-NOTES.md](docs/PROTOCOL-NOTES.md)。
- 原版 CarDeck 可在[上游 Releases 页面](https://github.com/shaonialife/cardeck/releases/latest)下载。
- 无线 CarPlay 转接盒（smartBox / Carlinkit）支持移植自 [zz85/cardeck](https://github.com/zz85/cardeck)（MIT）。

### 协议参考

DroidCar 的 CarPlay 为独立实现。部分其他协议的代码依授权移植，并保留原授权声明（见 [NOTICE](NOTICE)）：

- 百度 CarLife 与 ICCOA CarLink：移植自 [FT](https://github.com/OneAboveAll1964/ft-app)（Apache-2.0）
- Android Auto：协议模块移植自 [AARE](https://github.com/prototux/AARE)（GPL-3.0），protobuf 定义来自 [aasdk](https://github.com/opencardev/aasdk)（GPL-3.0）
- 地图 App 的 Android Auto 车机界面：Car App Library 主机与模板绘制移植自 [AARE](https://github.com/prototux/AARE)（GPL-3.0）

以下项目仅用于对照协议事实与时序；除上列移植外，GPL 授权或未声明授权的项目均未复制其代码。

| 项目 | 角色 | 参考内容 |
| --- | --- | --- |
| [shilapi/xcertplay](https://github.com/shilapi/xcertplay)（GPL-3.0） | Android 上的 CarPlay 接收端 | iAP2 链路层、Bonjour、AirPlay 配对 |
| [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay)（GPL-3.0） | 接收端，xcertplay 衍生版 | 开发用的测试台 |
| [catplay-labs/catplay](https://github.com/catplay-labs/catplay) | Rust 实现的 CarPlay | 发送端会话顺序、画面与音频流格式 |
| [HaToan/carplay-wifi-extractor](https://github.com/HaToan/carplay-wifi-extractor) | 无线 CarPlay 工具 | 无线控制时序 |
| [Nitsuya/AADisplay](https://github.com/Nitsuya/AADisplay)（GPL-3.0） | 虚拟屏启动器 | 奥迪 MIB3 的 WiFi iAP2 隧道时序 |
| [amineross/showcase](https://github.com/amineross/showcase)（GPL-3.0）、[wiomoc/iap2](https://github.com/wiomoc/iap2) | 接收端实现 | 交叉核对 iAP2 消息清单 |
| [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy)（Apache-2.0） | 屏幕镜像 | 虚拟屏保持运行时关闭手机面板 |
| [MeshHun/carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool) | CarLife 车机模拟器 | 车机端握手顺序、测试台 |
| [xhcoding1998/Carlink](https://github.com/xhcoding1998/Carlink) | ICCOA CarLink 接收端 | 无线网络类型、通道方向 |
| [PiggyBackBayonet/MiAuto](https://github.com/PiggyBackBayonet/MiAuto)（AGPL-3.0） | ICCOA 车机端 | 真机行为记录 |
| [cfraz89/slipstream](https://github.com/cfraz89/slipstream) | Android 无线 CarPlay | 由谁发起蓝牙连接、严格车机要的 HEVC 格式 |
| [fw867/hypercar](https://github.com/fw867/hypercar)（GPL-3.0） | Android 无线 CarPlay | 宝马蓝牙与配对行为 |
| [wangxso/mcarplay](https://github.com/wangxso/mcarplay) | Android 无线 CarPlay | WiFi 隧道与大众连接特性 |

### 依赖库

- [Shizuku](https://github.com/RikkaApps/Shizuku)：提供 shell 权限，用于虚拟屏与触控注入
- [Bouncy Castle](https://www.bouncycastle.org/)：SRP 配对与流加密
- [AndroidX](https://developer.android.com/jetpack/androidx)

## 许可证

[GNU General Public License v3.0](LICENSE)。DroidCar 源自 CarDeck 作者以 MIT 许可发布的代码，其许可声明保留于 [NOTICE](NOTICE)。使用前请阅读 [DISCLAIMER.md](DISCLAIMER.md)。
