<p align="center">
  <img src="docs/images/icon.svg" width="120" alt="DroidCar 圖示">
</p>

<h1 align="center">DroidCar</h1>

<p align="center">
  讓 Android 手機像 iPhone 一樣連上 CarPlay 車機，不需 root<br>
  <a href="README.md">English</a> · <b>繁體中文</b> · <a href="README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  DroidCar 由 AI 輔助開發，歡迎贊助一些 token 支持後續開發。<br>
  <a href="https://github.com/sponsors/ezn24"><img src="https://img.shields.io/badge/GitHub%20Sponsors-ezn24-EA4AAA?logo=githubsponsors&logoColor=white" alt="GitHub Sponsors"></a>
  <a href="https://ko-fi.com/ezn24"><img src="https://img.shields.io/badge/Ko--fi-ezn24-FF5E5B?logo=ko-fi&logoColor=white" alt="Ko-fi"></a>
</p>

---

DroidCar 讓 Android 手機在無線 CarPlay 裡取代 iPhone：車機照常連線，不用轉接盒也不用改車。車機上是 DroidCar 的桌面，有地圖、音樂和手機上的 App，用車機觸控與旋鈕操作。不需 root，只需要 [Shizuku](https://shizuku.rikka.app/)。CarLife、ICCOA CarLink 與 Android Auto 車機為實驗性支援。

> **非官方專案**：與 Apple Inc. 及任何汽車製造商無關，未獲授權或認證，**不是 MFi 產品**。CarPlay / AirPlay 是 Apple Inc. 的商標，僅用於說明相容目標。
>
> **駕駛安全**：只在停車時連線與設定；行駛中可能斷線，請以原廠導航作為安全備援。完整條款見 [DISCLAIMER.md](DISCLAIMER.md)。

## 畫面預覽

### 車機

<p align="center">
  <img src="docs/screenshots/car-1920x720.png" alt="車機儀表板 1920×720">
  <br><sub>儀表板：左邊地圖可直接操作，右邊音樂控制（1920×720）</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-gemini-1920x720.png" alt="車機上的 Gemini">
  <br><sub>原生模式下的 Gemini 車機介面（實驗性）</sub>
</p>

### 地圖 App

Google 地圖和 Waze（以 Morphe 打補丁）會顯示它們的 Android Auto 車機介面，見[下方說明](#google-地圖與-waze-的-android-auto-車機介面)；高德地圖車機版直接執行。

<p align="center">
  <img src="docs/screenshots/car-ui-google-maps.png" alt="Google 地圖（Android Auto 車機介面）">
  <br><sub>Google 地圖（Android Auto 車機介面）</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-ui-waze.png" alt="Waze（Android Auto 車機介面）">
  <br><sub>Waze（Android Auto 車機介面）</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-amap-auto.png" alt="高德地圖車機版">
  <br><sub>高德地圖車機版</sub>
</p>

### 不同解析度與比例

版面會依車機解析度自動調整：寬螢幕左右分屏，窄螢幕把 Dock 移到底部，讓地圖有更多空間。

| 解析度 | 一般 Dock | 浮動 Dock |
| :---: | :---: | :---: |
| **1920×720**<br>8:3 | <img src="docs/screenshots/car-1920x720.png" alt="1920×720 一般 Dock"> | <img src="docs/screenshots/car-1920x720-floating.png" alt="1920×720 浮動 Dock"> |
| **1280×720**<br>16:9 | <img src="docs/screenshots/car-1280x720.png" alt="1280×720 一般 Dock"> | <img src="docs/screenshots/car-1280x720-floating.png" alt="1280×720 浮動 Dock"> |
| **960×540**<br>16:9 | <img src="docs/screenshots/car-960x540.png" alt="960×540 一般 Dock"> | <img src="docs/screenshots/car-960x540-floating.png" alt="960×540 浮動 Dock"> |
| **800×480**<br>5:3 | <img src="docs/screenshots/car-800x480.png" alt="800×480 一般 Dock"> | <img src="docs/screenshots/car-800x480-floating.png" alt="800×480 浮動 Dock"> |
| **1280×480**<br>8:3 | <img src="docs/screenshots/car-1280x480.png" alt="1280×480 一般 Dock"> | <img src="docs/screenshots/car-1280x480-floating.png" alt="1280×480 浮動 Dock"> |

「浮動 Dock」選項（設定 > Dock）讓 Dock 在儀表板和主畫面上變成懸浮的膠囊；全螢幕 App 旁邊會變回貼邊的一般 Dock。

### 手機

<p align="center">
  <img src="docs/screenshots/phone-home.png" width="240" alt="手機主頁">
  <br><sub>手機主頁（Material Design 3，深淺色跟隨手機、主色跟隨系統桌布）</sub>
</p>

## 功能

- **儀表板**：地圖與音樂分屏，地圖可直接操作，往左拖進入應用頁。版面依螢幕調整（寬螢幕左右分屏，窄螢幕 Dock 在底部）。
  - 在手機開啟「車機 → 儀表板 → 地圖與媒體比例」，可選自動或 60:40 至 80:20 的固定比例。第一個數字代表地圖。選好後立即套用，每台車分別記住設定。
  - 若 Shell 權限已就緒但觸控服務未連線，點選手機連線條件中的第一項即可重新連接觸控服務。
- **地圖**：可用任何已安裝的 App；打過補丁的 Google 地圖與 Waze 會顯示 Android Auto 車機介面（[說明](#google-地圖與-waze-的-android-auto-車機介面)）。
- **Dock**：在側邊或底部，可選浮動樣式；媒體與音量卡片，時鐘與狀態圖示可調大小與位置。
  - 在「車機 → Dock」選擇「側邊 Dock 位置 → 右邊」後，側邊 Dock 會移到右邊，底部 Dock 位置不變。切換時會重新載入車機畫面。儀表板預覽會沿用 Dock 和桌布設定。
- **原廠儀表與 HUD**　首頁開啟「儀表板導航資訊」後會自動分享目的地。地圖需提供目的地名稱，車機也需訂閱導航資訊。
- **通話和語音助理**　在「車機 → 連線 → 音樂自動控制」分別選擇跟隨系統、降低音量或暫停。降低音量也會影響混在同一媒體聲道的提示音。暫停需要通知存取權及支援播放控制的 App。
- **通知隱私**　在「車機 → 桌面與外觀 → 通知」選擇完整內容、只顯示 App 或關閉。手機鎖定時一律隱藏橫幅內容。
- **動畫**：App 從圖示放大開啟、縮回圖示關閉，跟 CarPlay 一樣。
- **每台車的設定**：顯示與連線設定、App 大小、地圖大小按車分別記住。
- **聲音與麥克風**：播放的聲音以全音量直接送到車機，由車機調整大小，不需授權彈窗；App 錄音時改用車機麥克風。
- **導航語音**：車機有導航聲道時會走該聲道，可單獨調整音量。福斯與奧迪車機目前仍混在媒體聲音裡。
- **日誌隱私**：複製、匯出或回報日誌時，預設隱藏隱私資訊。
- **通話**：一般電話、WhatsApp、Telegram、微信的通話顯示在儀表板，可接聽、掛斷；網路通話的聲音從車機播出。
- **儀表與 HUD**：轉彎導航、車道與正在播放的歌曲送到儀表、抬頭顯示器或儀表副螢幕。
- **語音助理顯示方式**　在「車機 → 語音助理顯示方式」選擇流光、原生或關閉。按語音鍵或偵測到助理使用麥克風時，螢幕邊緣會亮起流光，地圖與音樂仍可操作。原生模式可在支援的手機上顯示助理操作介面。關閉只停用車機顯示，語音指令仍交由手機預設助理處理。
- **操作**：多指觸控、旋鈕與 Home / 返回鍵、方向盤媒體鍵、輔助小白點。
- **車機通知**：CarPlay 風格橫幅，可只顯示指定 App。
- **平板版面**：WhatsApp、Telegram、微信、ChatGPT、YouTube 等改用平板版面。
- **鎖屏投放**：手機鎖屏時繼續投放；假鎖屏雙擊喚醒。
- **協定**：CarPlay，以及實驗性的 CarLife、ICCOA CarLink、Android Auto（[路線圖](#路線圖)）。
- **其他**：車機桌布、連線自動化（可搭配 Tasker 的 Intent）、車機截圖、繁中 / 簡中 / 英文。

## 路線圖

**更多車機協定**：目標是讓 DroidCar 適用於所有車，不只 CarPlay 車機。桌面、虛擬螢幕、合成器、編碼器和觸控是共用的，每種協定只需要加上自己的連線與串流層。細節見 [docs/MULTI-PROTOCOL.md](docs/MULTI-PROTOCOL.md)。

| 協定 | 車款 | 狀態 |
| --- | --- | --- |
| Apple CarPlay（無線） | 大多數車款、無線轉接盒 | ✅ 已支援 |
| 百度 CarLife | 中國市場車款（豐田、本田、一汽／上汽大眾…） | 🧪 實驗性（無線連線已完成，尚未實車測試） |
| ICCOA CarLink（小米 CarWith、OPPO、vivo） | 較新的中國車款 | 🧪 實驗性（已移植，尚未實車測試） |
| Android Auto | 大多數車款 | 🧪 實驗性（無線已在 Toyota RAV4 實車可用；USB 尚未實車測試；嚴格的車機需要 Google 憑證） |
| SmartDeviceLink／Ford AppLink | Ford、Lincoln、部分豐田 | 🔍 評估中 |
| 華為 HiCar、WeLink、亿连 | 中國車款、後裝車機 | ❌ 沒有公開規格 |

**其他計畫**

- 只在測試台驗證過的功能（通話、儀表副螢幕、HEVC、旋鈕操控、鎖屏投放）做實車驗證
- 還沒有 App 播放時，音樂卡也顯示上次播放的歌曲

## 需求

- Android 12 以上的手機（「應用橫屏」功能需要 Android 14 以上）
- Shell 權限，不需 root，以下兩種方式擇一（虛擬螢幕、觸控注入與聲音擷取都經由它完成，未就緒時無法連線）：
  - 已安裝並啟動 [Shizuku](https://shizuku.rikka.app/)
  - 無線偵錯：由 DroidCar 自己和手機配對，不需要其他 App。請同時保持「USB 偵錯」開啟；手機重新開機後需要連上一次 Wi-Fi 才能重新啟動
- 支援無線 CarPlay 的車機，且手機已與車機完成藍牙配對；或支援百度 CarLife、ICCOA CarLink、Android Auto 的車機（實驗性）

## 使用方式

1. 安裝 DroidCar，首次開啟時閱讀並接受免責聲明。
2. 點選連線條件中的第一項，設定 Shizuku 或無線偵錯。
3. 在車機上打開無線 CarPlay（配對模式），回到手機點 **啟動連線**。
4. 連線後車機會顯示儀表板。車機相關設定可在手機「車機」頁或車機上的設定 App 調整。

## 使用 DroidCar 的 Android Auto

車機一次只接受一支無線 Android Auto 手機，而且通常會優先連手機內建的 Android Auto。用 DroidCar 連線前，先關掉手機的無線 Android Auto，開關在 Android Auto 的開發人員設定裡：

1. 打開 Android Auto 設定：在手機 **設定** 裡搜尋 **Android Auto**（DroidCar 選 **Auto** 時下方的提示也有按鈕可以直接開）。
2. 捲到最下面，連點版本約 10 次，允許開啟開發人員設定。
3. 點右上角 **⋮** → **開發人員設定**。
4. 在裡面關閉無線 Android Auto。
5. 在 DroidCar「啟動連線」按鈕下方的協定選擇中選 **Auto**，再點 **啟動連線**。

要改回用 Google 的 Android Auto 時再把開關打開。關掉後，用 USB 線連 Android Auto 仍然可以用。如果車機還是連到 Google 的 Android Auto，請在車機的 Android Auto 手機清單裡移除這支手機，再連一次。

## Google 地圖與 Waze 的 Android Auto 車機介面

商店版的 Google 地圖和 Waze 只對 Google 的 Android Auto 顯示車機介面。用 [Morphe](https://github.com/MorpheApp/morphe-manager) 打補丁後也會接受 DroidCar：車機地圖改顯示它們的 Android Auto 介面，導航資訊也送到儀表。

1. 用 Morphe Manager 為 App 打補丁並安裝：
   - **Google 地圖**：帶有 **Native navigation for any Android Auto host** 補丁的補丁包，例如 [JohnInNL 的補丁](https://gitlab.com/johninnld/nl-morphe-patches)。
   - **Waze**：帶有 **Accept AARE as car host** 補丁的補丁包，例如 [Forsigh 的補丁](https://github.com/Forsigh/waze-patches)。
2. 在 **車機設定 → 預設地圖** 選擇打過補丁的 App（或在車機上切換過去）。

不需要開關。拒絕 DroidCar 的 App 會改用手機版畫面，App 更新前不再嘗試。

## 回報問題

1. 重現問題。連線問題請點 **啟動連線**，等到失敗為止（約一分鐘）。
2. 在 DroidCar 的 **診斷** 頁點 **回報問題**，選擇問題類型。瀏覽器會開啟已填好部分內容的 GitHub issue。
3. 日誌已在剪貼簿，長按日誌欄位貼上；太長時會改為匯出到 `Download/DroidCar/`，請附上該檔案。

複製、匯出或回報的日誌預設隱藏藍牙位址、藍牙名稱與 Wi-Fi 名稱。1.49.337 起不再記錄熱點密碼、位置、車身號碼與序號；更早版本的日誌可能含有熱點密碼，請不要公開張貼。

## 測試狀況

DroidCar 目前主要在以下測試台上開發與驗證，真車測試仍在進行中：

- **CarPlay**：ChairPlay（主要測試台，含儀表副螢幕與旋鈕）、WinPlay（Windows）、DiPlay（Android）
- **Android Auto**：Android Studio 附帶的 Desktop Head Unit（DHU），以及 AARE 的桌面版車機（`adb forward tcp:5277 localabstract:aare_hu`）
- **百度 CarLife**：[carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool)（區域網路模式）
- **ICCOA CarLink**：目前沒有可用的無線測試台

實車：

- **Toyota RAV4**（DENSO TEN T2 車機），Android Auto 無線：畫面、觸控、媒體音訊、Waze 車機畫面與車機的日夜訊號皆正常（2026 年 12 月）。這台車的 CarPlay 目前還連不上。
- **BMW 118i F20**（iDrive 6，NBT Evo），CarPlay：畫面、觸控、App 與車子重開後自動重連皆正常（2026 年 12 月）。需從車機選單配對（行動裝置 > 新裝置）。
- **BMW**（MGU-35-P 車機），CarPlay：畫面、觸控、旋鈕與聲音在較長路程中皆正常（2026 年 12 月）。倒車鏡頭後切回畫面的問題已在 1.49.337 修改，待實車測試。
- **BMW G01**（EntryEVO），CarPlay：車主確認媒體聲音正常；電話通話待測試。
- **福斯 Tiguan L**（VW3260），CarPlay：在 1.5 小時的高速公路行程中穩定運作（2026 年 12 月）。
- **福斯**（VW3263 車機），CarPlay：可正常使用，上車會自動重連。1.49.328 來電時車機會重啟，1.49.337 已修正，待車主確認。
- **奇瑞捷途 T-1**，CarPlay：可正常使用；返回車機原廠畫面的按鈕待測試。
- **CFMOTO 1000MT-X**（機車），CarPlay：可正常使用，包括車把按鍵。
- **Honda Gathers VXU-227SWi**，透過 Carlinkit 5.0（2air）轉接盒使用 CarPlay：可正常使用，包括從原廠導航切回（1.49.337）。
- **凱迪拉克 CT5**（2025），CarPlay：畫面與觸控可用；聲音與左側空白已在 1.49 修改，待實車測試。
- **福斯 Lavida NF**（VW4211）：可連線但畫面全黑，已修改，待測試。

標示「尚未實車測試」的功能只在上述測試台驗證過。

## 從原始碼建置

需要 JDK 17 與 Android SDK。在專案根目錄執行：

```powershell
.\gradlew.bat :app:assembleStandardDebug
```

```powershell
.\gradlew.bat :app:testStandardDebugUnitTest :app:lintStandardDebug
```

偵錯版 APK 位於 `app/build/outputs/apk/standard/debug/`。安裝前請先停止正在執行的 App（連線中直接安裝，系統確認視窗可能會跑到車機畫面上）：

```bash
adb shell am force-stop io.github.ezn24.droidcar
```

```bash
adb install -r app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

詳細操作與驗證方式見 [儀表板使用說明](docs/DASHBOARD-UX.md)；給開發者與 AI 助手的專案約定見 [AGENTS.md](AGENTS.md)。

## 致謝與上游

- DroidCar 最初分支自 [shaonialife/cardeck](https://github.com/shaonialife/cardeck)，之後經過大幅改寫。上游的協定研究、開發紀錄與測試台搭建說明保存在 [docs/UPSTREAM-README.md](docs/UPSTREAM-README.md)，協定細節見 [docs/PROTOCOL-NOTES.md](docs/PROTOCOL-NOTES.md)。
- 原版 CarDeck 可在[上游 Releases 頁面](https://github.com/shaonialife/cardeck/releases/latest)下載。
- 無線 CarPlay 轉接盒（smartBox / Carlinkit）支援移植自 [zz85/cardeck](https://github.com/zz85/cardeck)（MIT）。

### 協定參考

DroidCar 的 CarPlay 為獨立實作。部分其他協定的程式碼依授權移植，並保留原授權聲明（見 [NOTICE](NOTICE)）：

- 百度 CarLife 與 ICCOA CarLink：移植自 [FT](https://github.com/OneAboveAll1964/ft-app)（Apache-2.0）
- Android Auto：協定模組移植自 [AARE](https://github.com/prototux/AARE)（GPL-3.0），protobuf 定義來自 [aasdk](https://github.com/opencardev/aasdk)（GPL-3.0）
- 地圖 App 的 Android Auto 車機介面：Car App Library 主機與模板繪製移植自 [AARE](https://github.com/prototux/AARE)（GPL-3.0）

以下專案僅用於對照協定事實與時序；除上列移植外，GPL 授權或未聲明授權的專案均未複製其程式碼。

| 專案 | 角色 | 參考內容 |
| --- | --- | --- |
| [shilapi/xcertplay](https://github.com/shilapi/xcertplay)（GPL-3.0） | Android 上的 CarPlay 接收端 | iAP2 鏈路層、Bonjour、AirPlay 配對 |
| [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay)（GPL-3.0） | 接收端，xcertplay 衍生版 | 開發用的測試台 |
| [catplay-labs/catplay](https://github.com/catplay-labs/catplay) | Rust 實作的 CarPlay | 發送端會話順序、畫面與音訊串流格式 |
| [HaToan/carplay-wifi-extractor](https://github.com/HaToan/carplay-wifi-extractor) | 無線 CarPlay 工具 | 無線控制時序 |
| [Nitsuya/AADisplay](https://github.com/Nitsuya/AADisplay)（GPL-3.0） | 虛擬屏啟動器 | 奧迪 MIB3 的 WiFi iAP2 隧道時序 |
| [amineross/showcase](https://github.com/amineross/showcase)（GPL-3.0）、[wiomoc/iap2](https://github.com/wiomoc/iap2) | 接收端實作 | 交叉核對 iAP2 訊息清單 |
| [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy)（Apache-2.0） | 螢幕鏡像 | 虛擬屏保持運作時關閉手機面板 |
| [MeshHun/carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool) | CarLife 車機模擬器 | 車機端握手順序、測試台 |
| [xhcoding1998/Carlink](https://github.com/xhcoding1998/Carlink) | ICCOA CarLink 接收端 | 無線網路類型、通道方向 |
| [PiggyBackBayonet/MiAuto](https://github.com/PiggyBackBayonet/MiAuto)（AGPL-3.0） | ICCOA 車機端 | 真機行為紀錄 |
| [cfraz89/slipstream](https://github.com/cfraz89/slipstream) | Android 無線 CarPlay | 由誰發起藍牙連線、嚴格車機要的 HEVC 格式 |
| [fw867/hypercar](https://github.com/fw867/hypercar)（GPL-3.0） | Android 無線 CarPlay | BMW 藍牙與配對行為 |
| [wangxso/mcarplay](https://github.com/wangxso/mcarplay) | Android 無線 CarPlay | WiFi 隧道與福斯連線特性 |

### 函式庫

- [Shizuku](https://github.com/RikkaApps/Shizuku)：提供 shell 權限，用於虛擬屏與觸控注入
- [Bouncy Castle](https://www.bouncycastle.org/)：SRP 配對與串流加密
- [AndroidX](https://developer.android.com/jetpack/androidx)

## 授權

[GNU General Public License v3.0](LICENSE)。DroidCar 源自 CarDeck 作者以 MIT 授權釋出的程式碼，其授權聲明保留於 [NOTICE](NOTICE)。使用前請閱讀 [DISCLAIMER.md](DISCLAIMER.md)。
