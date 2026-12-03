<p align="center">
  <img src="docs/images/icon.svg" width="120" alt="DroidCar 圖示">
</p>

<h1 align="center">DroidCar</h1>

<p align="center">
  讓 Android 手機像 iPhone 一樣連上 CarPlay 車機，不需 root<br>
  <a href="README.md">English</a> · <b>繁體中文</b> · <a href="README.zh-CN.md">简体中文</a>
</p>

---

DroidCar 讓 Android 手機在無線 CarPlay 裡取代 iPhone 的角色。車機看到的是一支 CarPlay 手機，照平常的方式連線：不用轉接盒，也不用改車。車機螢幕上是 DroidCar 的車機桌面，有地圖、音樂和手機上的 App，直接用車機的觸控螢幕和旋鈕操作。不需 root，只需要 [Shizuku](https://shizuku.rikka.app/)。百度 CarLife、ICCOA CarLink 與 Android Auto 車機也有實驗性支援，共用同一套車機桌面。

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
  <br><sub>說「Hey Google」，Gemini 直接顯示在車機上，可觸控操作（實驗性）</sub>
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

| 1280×720（16:9） | 960×540（16:9） |
| :---: | :---: |
| <img src="docs/screenshots/car-1280x720.png" alt="1280×720"> | <img src="docs/screenshots/car-960x540.png" alt="960×540"> |
| **800×480（5:3）** | **1280×480（8:3）** |
| <img src="docs/screenshots/car-800x480.png" alt="800×480"> | <img src="docs/screenshots/car-1280x480.png" alt="1280×480"> |

### 手機

<p align="center">
  <img src="docs/screenshots/phone-home.png" width="240" alt="手機主頁">
  <br><sub>手機主頁（Material Design 3，深淺色跟隨手機、主色跟隨系統桌布）</sub>
</p>

## 功能

- **儀表板**：連線後直接進入地圖與音樂分屏。地圖卡可以直接拖動、縮放；從儀表板往左拖可翻到應用頁，頁面跟著手指移動。翻頁時不會誤觸音樂卡。
- **依解析度自動排版**：寬螢幕（如 1920×720）左右分屏；窄螢幕（如 800×480、16:9）預設 Dock 在底部，也可以在設定改回左右分屏。
- **地圖**：記住最後使用的地圖 App，下次連線沿用；也可以在 **車機設定 → 預設地圖** 手動選擇任何已安裝的 App。
- **地圖的 Android Auto 車機介面**：打過補丁、接受其他車機主機的 Google 地圖與 Waze，會在車機地圖上顯示它們在 Android Auto 的車機介面（搜尋、地圖按鈕、轉彎卡），導航資訊也會送到儀表。見 [Google 地圖與 Waze 的 Android Auto 車機介面](#google-地圖與-waze-的-android-auto-車機介面)。
- **音樂**：點音樂卡開啟音樂 App；方向盤媒體鍵可切歌。
- **聲音走車機**：Shizuku 就緒時直接擷取系統播放的聲音，不需要螢幕錄製授權彈窗；只擷取播放的聲音，不會為此錄製手機麥克風。
- **Gemini 上車（實驗性）**：說「Hey Google」時，Gemini 的浮層與動畫直接顯示在車機上，可觸控操作。
- **Dock**：顯示時間、訊號、Wi-Fi 與電量（充電時顯示綠色），背景應用可從主畫面的「背景應用」切換或關閉。
- **車機桌布**：內建多款桌布，深色與淺色模式可分別設定，跟隨手機自動切換；也能從相簿選圖。
- **手機介面**：Material Design 3，底部分為「連線 / 車機 / 診斷」三頁；深淺色跟隨手機，主色跟隨系統。
- **多種車機協定**：在「啟動連線」下方選擇 CarPlay、百度 CarLife、ICCOA CarLink 或 Android Auto，連線時只啟動所選的協定。後三者為實驗性功能，見[路線圖](#路線圖)。
- **多語言**：繁體中文、簡體中文、英文，可在 **車機設定 → 顯示 → 語言** 切換。
- **車機畫面截圖**：在「診斷」頁一鍵把目前車機畫面存成 PNG（存到「下載/DroidCar」）。
- **車機麥克風**：任何 App 開始錄音（語音搜尋、語音訊息、Gemini、WhatsApp / Telegram / 微信通話等）時，自動改用車機麥克風收音，結束後還原手機麥克風（已在 WinPlay 驗證，真車待測）。
- **車機接聽電話**：手機來電與通話中（一般電話、WhatsApp、Telegram、微信）會在儀表板的音樂卡位置顯示來電者名稱、頭像，以及接聽 / 拒接或靜音 / 掛斷按鈕；WhatsApp、Telegram、微信主動撥出也會顯示。沒有通話按鈕的 App（微信）會在車機上開啟它自己的通話畫面。網路通話時對方的聲音從車機播出，並改用車機麥克風（已在 WinPlay 驗證，尚未實車測試）。
- **車輛儀表與 HUD**：把 Google 地圖、Waze、高德地圖的轉彎導航（轉彎方向、距離、道路名稱、預計到達時間與車道指示）以及正在播放的歌曲與專輯封面，送到支援在儀表或抬頭顯示器顯示 CarPlay 資訊的車上。在 **快速設定 → 儀表板導航資訊** 開啟；Waze 與高德需要的無障礙服務由本應用透過 Shizuku 開啟（已在 WinPlay 驗證，尚未實車測試）。
- **儀表副螢幕**：有第二塊儀表螢幕（alternate screen）的車機會收到獨立的畫面串流，依車機要求顯示地圖、轉向卡片或兩者並排（已用 ChairPlay 驗證，尚未實車測試）。
- **旋鈕與實體按鍵**：旋鈕、搖桿與 Home / 返回鍵會在 Dock、主畫面、儀表板、車機設定和後台管理上移動外框，按下即開啟；在儀表板上按一次確定才操作地圖或音樂 App 本身。實體返回鍵的邏輯與輔助小白點相同（已用 ChairPlay 驗證，尚未實車測試）。
- **多指觸控**：車機回報多指時，可雙指縮放地圖與相片。
- **鎖屏繼續投放**：手機鎖屏時畫面照常投到車機；可在主頁選擇真鎖屏或假鎖屏（螢幕常亮 + 暗幕）。
- **回到車機原廠選單**：桌面上帶車廠標誌的圖示可把畫面交還車機，按車機的 CarPlay 鍵即回到 DroidCar。
- **輔助小白點**：車機畫面最上層的小圓點，可拖動，點開有返回 / 主頁 / 後台三鍵；在儀表板時「返回」會發給最後操作的地圖或音樂 App。大小可在 **車機設定 → 顯示** 調整，深淺色跟隨手機。
- **手機快速設定**：在手機主頁的 **快速設定** 可開關輔助小白點、儀表板導航資訊及車機通知橫幅。
- **車機通知**：CarPlay 風格橫幅，顯示 App 圖示，從上方滑入，可點 × 或往上滑關閉；可另外指定只顯示哪些 App 的通知。
- **平板版面**：WhatsApp、Telegram、LINE、Instagram、ChatGPT、YouTube 等在車機上改用平板雙欄版面；Discord 以手機密度渲染，修正文字被截斷。
- **連線自動化**：連線成功 / 斷開時發出自訂 Intent（類似 MacroDroid「傳送 Intent」：廣播 / Activity / 服務、Action、套件、Extras 等），可搭配 Tasker 使用。
- **連線頁開關**：「車機聲音」決定是否推送聲音，不再每次連線前詢問；「車機斷開後等待回連」預設關閉，車機斷開即收起藍牙與熱點。斷線後會自動清除 App 存入系統的車機熱點，手機最近任務也不會留下車機上的 App。

## 路線圖

**更多車機協定**：目標是讓 DroidCar 適用於所有車，不只 CarPlay 車機。桌面、虛擬螢幕、合成器、編碼器和觸控是共用的，每種協定只需要加上自己的連線與串流層。細節見 [docs/MULTI-PROTOCOL.md](docs/MULTI-PROTOCOL.md)。

| 協定 | 車款 | 狀態 |
| --- | --- | --- |
| Apple CarPlay（無線） | 大多數車款、無線轉接盒 | ✅ 已支援 |
| 百度 CarLife | 中國市場車款（豐田、本田、一汽／上汽大眾…） | 🧪 實驗性（無線連線已完成，尚未實車測試） |
| ICCOA CarLink（小米 CarWith、OPPO、vivo） | 較新的中國車款 | 🧪 實驗性（已移植，尚未實車測試） |
| Android Auto | 大多數車款 | 🧪 實驗性（USB 與無線，尚未實車測試；嚴格的車機需要 Google 憑證） |
| SmartDeviceLink／Ford AppLink | Ford、Lincoln、部分豐田 | 🔍 評估中 |
| 華為 HiCar、WeLink、亿连 | 中國車款、後裝車機 | ❌ 沒有公開規格 |

**其他計畫**

- 只在測試台驗證過的功能（通話、儀表副螢幕、HEVC、旋鈕操控、鎖屏投放）做實車驗證
- 通話改走車機的電話音訊通道，取代目前的語音辨識通道
- 更像 CarPlay 的動畫：統一的彈簧曲線、從圖示放大開啟 App
- 還沒有 App 播放時，音樂卡也顯示上次播放的歌曲

## 需求

- Android 12 以上的手機（「應用橫屏」功能需要 Android 14 以上）
- 已安裝並啟動 [Shizuku](https://shizuku.rikka.app/)（以無線偵錯啟用，不需 root）。虛擬螢幕、觸控注入與聲音擷取都經由它完成，未就緒時無法連線
- 支援無線 CarPlay 的車機，且手機已與車機完成藍牙配對；或支援百度 CarLife、ICCOA CarLink、Android Auto 的車機（實驗性）

## 使用方式

1. 安裝 DroidCar，首次開啟時閱讀並接受免責聲明。
2. 啟動 Shizuku，並在 DroidCar 主頁授權。
3. 在車機上打開無線 CarPlay（配對模式），回到手機點 **啟動連線**。
4. 連線後車機會顯示儀表板。車機相關設定可在手機「車機」頁或車機上的設定 App 調整。

## Google 地圖與 Waze 的 Android Auto 車機介面

商店版的 Google 地圖和 Waze 只對 Google 的 Android Auto 顯示車機介面。用 [Morphe](https://github.com/MorpheApp/morphe-manager) 打補丁後，它們也會接受 DroidCar，車機地圖就會顯示它們在 Android Auto 的車機介面，而不是手機版畫面：搜尋與目的地清單、地圖按鈕、轉彎卡與車道指示，App 自己的導航資訊也會送到儀表 / HUD。


1. 用 Morphe Manager 為 App 打補丁並安裝：
   - **Google 地圖**：帶有 **Native navigation for any Android Auto host** 補丁的補丁包，例如 [JohnInNL 的補丁](https://gitlab.com/johninnld/nl-morphe-patches)。
   - **Waze**：帶有 **Accept AARE as car host** 補丁的補丁包，例如 [Forsigh 的補丁](https://github.com/Forsigh/waze-patches)。
2. 在 **車機設定 → 預設地圖** 選擇打過補丁的 App（或在車機上切換過去）。

不需要任何開關：只要地圖 App 提供車機介面並接受 DroidCar，就會自動使用。拒絕的 App（未打補丁的商店版）會自動改用手機版畫面，直到 App 更新前不會再嘗試。

## 測試狀況

DroidCar 目前主要在以下測試台上開發與驗證，真車測試仍在進行中：

- **CarPlay**：ChairPlay（主要測試台，含儀表副螢幕與旋鈕）、WinPlay（Windows）、DiPlay（Android）
- **Android Auto**：Android Studio 附帶的 Desktop Head Unit（DHU），以及 AARE 的桌面版車機（`adb forward tcp:5277 localabstract:aare_hu`）
- **百度 CarLife**：[carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool)（區域網路模式）
- **ICCOA CarLink**：目前沒有可用的無線測試台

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

### 函式庫

- [Shizuku](https://github.com/RikkaApps/Shizuku)：提供 shell 權限，用於虛擬屏與觸控注入
- [Bouncy Castle](https://www.bouncycastle.org/)：SRP 配對與串流加密
- [AndroidX](https://developer.android.com/jetpack/androidx)

## 授權

[GNU General Public License v3.0](LICENSE)。DroidCar 源自 CarDeck 作者以 MIT 授權釋出的程式碼，其授權聲明保留於 [NOTICE](NOTICE)。使用前請閱讀 [DISCLAIMER.md](DISCLAIMER.md)。
