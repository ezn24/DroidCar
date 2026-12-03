<p align="center">
  <img src="docs/images/icon.svg" width="120" alt="DroidCar icon">
</p>

<h1 align="center">DroidCar</h1>

<p align="center">
  Connect an Android phone to a CarPlay head unit, just like an iPhone. No root needed.<br>
  <b>English</b> · <a href="README.zh-TW.md">繁體中文</a> · <a href="README.zh-CN.md">简体中文</a>
</p>

---

DroidCar lets an Android phone take the iPhone's place in wireless CarPlay. The head unit sees a CarPlay phone and connects the way it always does: no dongle, no changes to the car. On its screen you get DroidCar's car launcher with maps, music and the apps on your phone, controlled with the head unit's touchscreen and knob. No root is needed, only [Shizuku](https://shizuku.rikka.app/). Baidu CarLife, ICCOA CarLink and Android Auto head units have experimental support with the same launcher.

> **Unofficial project**: not affiliated with Apple Inc. or any car manufacturer, not authorized or certified, and **not an MFi product**. CarPlay and AirPlay are trademarks of Apple Inc., mentioned only to describe compatibility.
>
> **Driving safety**: connect and change settings only while parked. The connection can drop while driving, so keep the factory navigation as a safety backup. Full terms in [DISCLAIMER.md](DISCLAIMER.md).

## Screenshots

### Head unit

<p align="center">
  <img src="docs/screenshots/car-1920x720.png" alt="Dashboard at 1920×720">
  <br><sub>Dashboard: the map on the left is directly usable, music controls on the right (1920×720)</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-gemini-1920x720.png" alt="Gemini on the head unit">
  <br><sub>Say "Hey Google" and Gemini appears right on the head unit, touch included (experimental)</sub>
</p>

### Map apps

Google Maps and Waze (patched with Morphe) show their Android Auto car screen, see [below](#android-auto-car-screen-for-google-maps-and-waze); the Amap car edition runs as is.

<p align="center">
  <img src="docs/screenshots/car-ui-google-maps.png" alt="Google Maps (Android Auto car screen)">
  <br><sub>Google Maps (Android Auto car screen)</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-ui-waze.png" alt="Waze (Android Auto car screen)">
  <br><sub>Waze (Android Auto car screen)</sub>
</p>

<p align="center">
  <img src="docs/screenshots/car-amap-auto.png" alt="Amap car edition">
  <br><sub>Amap car edition</sub>
</p>

### Different resolutions and aspect ratios

The layout adapts to the head unit's resolution: wide screens split side by side, narrow screens move the Dock to the bottom to give the map more room.

| 1280×720 (16:9) | 960×540 (16:9) |
| :---: | :---: |
| <img src="docs/screenshots/car-1280x720.png" alt="1280×720"> | <img src="docs/screenshots/car-960x540.png" alt="960×540"> |
| **800×480 (5:3)** | **1280×480 (8:3)** |
| <img src="docs/screenshots/car-800x480.png" alt="800×480"> | <img src="docs/screenshots/car-1280x480.png" alt="1280×480"> |

### Phone

<p align="center">
  <img src="docs/screenshots/phone-home.png" width="240" alt="Phone home screen">
  <br><sub>Phone home screen (Material Design 3; follows the phone's dark/light mode and the system accent color)</sub>
</p>

## Features

- **Dashboard**: after connecting you land on a map + music split view. The map card can be dragged and zoomed directly; drag left from the dashboard to reach the app pages, and the page follows your finger. Swiping no longer opens the music app by accident.
- **Layout adapts to resolution**: wide screens (e.g. 1920×720) split side by side; narrow screens (e.g. 800×480, 16:9) default to a bottom Dock, which you can switch back to side by side in settings.
- **Maps**: remembers the last map app you used and keeps it for the next connection; you can also pick any installed app under **Car settings → Default map**.
- **Android Auto car screen for maps**: Google Maps and Waze builds patched to accept other car hosts show their Android Auto screen on the car map (search, map buttons, turn cards), and their turn-by-turn data goes to the cluster. See [Android Auto car screen for Google Maps and Waze](#android-auto-car-screen-for-google-maps-and-waze).
- **Music**: tap the music card to open your music app; steering-wheel media keys skip tracks.
- **Audio through the car**: with Shizuku ready, system playback audio is captured directly, with no screen-recording consent dialog. Only playback audio is captured; the phone's microphone is not recorded for this.
- **Gemini in the car (experimental)**: when you say "Hey Google", the Gemini overlay and animation show up on the head unit and respond to touch.
- **Dock**: shows time, signal, Wi-Fi and battery (green while charging); running apps can be switched or closed from "Recent apps" on the home grid.
- **Car wallpapers**: built-in wallpapers, set separately for dark and light mode and switched automatically with the phone; you can also pick your own photo.
- **Phone UI**: Material Design 3 with three tabs at the bottom — Connect / Car / Diagnostics; follows the phone's dark/light mode and system accent color.
- **Several head-unit protocols**: pick CarPlay, Baidu CarLife, ICCOA CarLink or Android Auto under **Start connection**, and only that protocol is started. The last three are experimental, see the [Roadmap](#roadmap).
- **Languages**: Traditional Chinese, Simplified Chinese and English, switchable under **Car settings → Display → Language**.
- **Car screen capture**: one tap on the Diagnostics tab saves the current head-unit screen as a PNG (in Download/DroidCar).
- **Car microphone**: when any app starts recording (voice search, voice messages, Gemini, WhatsApp / Telegram / WeChat calls…), audio comes from the car's microphone instead, and the phone mic is restored afterwards (verified with WinPlay; not yet tested in a real car).
- **Calls on the car**: incoming and ongoing calls (phone, WhatsApp, Telegram, WeChat) replace the dashboard music card with the caller's name and photo and answer / decline or mute / hang-up buttons. Outgoing calls in WhatsApp, Telegram and WeChat show up too; apps without call buttons (WeChat) open their own call screen on the car. During internet calls the other party's voice plays through the car and the car microphone is used (verified with WinPlay; not yet tested in a real car).
- **Instrument cluster and HUD**: turn-by-turn guidance from Google Maps, Waze and Amap (maneuver, distance, road name, arrival time and lane guidance) and the current track with album art are sent to cars that show CarPlay info on the cluster or head-up display. Turn it on with **Quick settings → Cluster navigation info**; Waze and Amap need the accessibility service the app grants through Shizuku (verified with WinPlay; not yet tested in a real car).
- **Cluster screen**: receivers with a second cluster display (alternate screen) get their own stream of the map, a turn card, or both side by side, as the car asks for it (tested with ChairPlay; not yet tested in a real car).
- **Knob and buttons**: rotary knobs, joysticks and Home / Back buttons move a highlight frame over the Dock, home grid, dashboard, car settings and recent apps; press to open. On the dashboard, press once to control the map or music app itself. Physical Back follows the same rules as the assistive dot (tested with ChairPlay; not yet tested in a real car).
- **Multi-touch**: pinch to zoom maps and photos on head units that report more than one finger.
- **Locked phone**: streaming keeps going while the phone is locked. On the home page you choose between a real lock and a fake lock (screen stays on under a dark overlay).
- **Back to the car's own menu**: a launcher icon with the car's logo hands the screen back to the head unit; the car's CarPlay button returns to DroidCar.
- **Assistive dot**: a small draggable dot on top of the car screen with Back / Home / Recents. On the dashboard, Back goes to the map or music app you touched last. Size is adjustable in **Car settings → Display**; follows the phone's dark/light mode.
- **Phone quick settings**: On the phone home screen, use **Quick settings** to toggle Assistive Dot, cluster navigation info and car notification banners.
- **Car notifications**: CarPlay-style banners with the app icon that slide in from the top; dismiss with × or by swiping up. You can limit notifications to selected apps.
- **Tablet layouts**: WhatsApp, Telegram, LINE, Instagram, ChatGPT, YouTube and others use their tablet layout on the car screen; Discord renders at the phone's density so text is no longer clipped.
- **Connection automation**: send your own Intents when the car connects or disconnects (MacroDroid-style: broadcast / activity / service, action, package, extras…), e.g. for Tasker.
- **Connect-tab switches**: "Car audio" decides whether audio is sent, with no prompt before each connection; "Wait for the car to reconnect" is off by default, so a disconnect from the car releases Bluetooth and the hotspot. The car hotspot the app saved is forgotten on disconnect, and car apps no longer pile up in the phone's recents.

## Roadmap

**More head-unit protocols** — DroidCar should work with every car, not only CarPlay ones. The launcher, virtual screens, compositor, encoder and touch handling are shared; each protocol adds its own connection and streaming layer. Details in [docs/MULTI-PROTOCOL.md](docs/MULTI-PROTOCOL.md).

| Protocol | Cars | Status |
| --- | --- | --- |
| Apple CarPlay (wireless) | Most cars, wireless adapters | ✅ Available |
| Baidu CarLife | Chinese-market cars (Toyota, Honda, VW China…) | 🧪 Experimental (wireless session done, untested on a car) |
| ICCOA CarLink (Xiaomi CarWith, OPPO, vivo) | Newer Chinese cars | 🧪 Experimental (ported, untested on a car) |
| Android Auto | Most cars | 🧪 Experimental (USB and wireless, untested on a car; strict head units need Google's certificate) |
| SmartDeviceLink / Ford AppLink | Ford, Lincoln, some Toyota | 🔍 Evaluating |
| Huawei HiCar, WeLink, EasyConnection | Chinese / aftermarket units | ❌ No public specification |

**Other plans**

- Real-car verification of the features that were only tested on bench receivers (calls, cluster screen, HEVC, knob control, lock-screen streaming)
- Calls through the car's telephony audio channel instead of the voice-recognition channel
- CarPlay-like motion: unified spring animations and opening apps from their icon
- A music card that shows the last played song before any app starts playing

## Requirements

- An Android 12+ phone ("Force landscape" needs Android 14+)
- [Shizuku](https://shizuku.rikka.app/) installed and running (started via wireless debugging, no root). Virtual displays, touch injection and audio capture all go through it; the app can't connect without it
- A head unit with wireless CarPlay, already paired with the phone over Bluetooth; or a Baidu CarLife, ICCOA CarLink or Android Auto head unit (experimental)

## How to use

1. Install DroidCar, then read and accept the disclaimer on first launch.
2. Start Shizuku and grant access from the DroidCar home screen.
3. Turn on wireless CarPlay (pairing mode) on the head unit, then tap **Start connection** on the phone.
4. Once connected the head unit shows the dashboard. Car-side settings are on the phone's Car tab or in the settings app on the head unit.

## Android Auto car screen for Google Maps and Waze

The store versions of Google Maps and Waze only show their car screen to Google's Android Auto. Patched with [Morphe](https://github.com/MorpheApp/morphe-manager), they also accept DroidCar, which then shows their Android Auto screen on the car map instead of the phone layout: search and destination lists, map buttons, turn cards and lane guidance, with the app's own turn-by-turn data sent to the cluster / HUD.


1. Patch the app with Morphe Manager and install it:
   - **Google Maps**: a patch bundle with **Native navigation for any Android Auto host**, e.g. [JohnInNL's patches](https://gitlab.com/johninnld/nl-morphe-patches).
   - **Waze**: a patch bundle with **Accept AARE as car host**, e.g. [Forsigh's patches](https://github.com/Forsigh/waze-patches).
2. Pick the patched app as the map under **Car settings → Default map** (or switch to it on the car).

There is no switch: DroidCar uses the car screen whenever the map app offers one and accepts DroidCar. An app that refuses (the unpatched store versions) falls back to its phone screen by itself and is not tried again until it is updated.

## Testing status

DroidCar is developed and checked mainly on these benches; real-car testing is still in progress:

- **CarPlay**: ChairPlay (main bench, including the cluster screen and the knob), WinPlay (Windows), DiPlay (Android)
- **Android Auto**: the Desktop Head Unit (DHU) from Android Studio, and AARE's desktop head unit (`adb forward tcp:5277 localabstract:aare_hu`)
- **Baidu CarLife**: [carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool) (LAN mode)
- **ICCOA CarLink**: no wireless bench available yet

Features marked "not yet tested in a real car" were only checked on these benches.

## Building from source

Requires JDK 17 and the Android SDK. From the project root:

```powershell
.\gradlew.bat :app:assembleStandardDebug
```

```powershell
.\gradlew.bat :app:testStandardDebugUnitTest :app:lintStandardDebug
```

The debug APK is in `app/build/outputs/apk/standard/debug/`. Stop the running app before installing (if you install mid-session, the system confirmation dialog can end up on the car screen):

```bash
adb shell am force-stop io.github.ezn24.droidcar
```

```bash
adb install -r app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

See the [dashboard guide](docs/DASHBOARD-UX.md) for detailed usage and testing; project conventions for developers and AI assistants are in [AGENTS.md](AGENTS.md). Most project docs are written in Chinese.

## Credits and upstream

- DroidCar started as a fork of [shaonialife/cardeck](https://github.com/shaonialife/cardeck) and has since been heavily reworked. The upstream protocol research, development log and test-bench setup are archived in [docs/UPSTREAM-README.md](docs/UPSTREAM-README.md); protocol details are in [docs/PROTOCOL-NOTES.md](docs/PROTOCOL-NOTES.md).
- The original CarDeck builds are on the [upstream Releases page](https://github.com/shaonialife/cardeck/releases/latest).
- Wireless CarPlay adapter (smartBox / Carlinkit) support is ported from [zz85/cardeck](https://github.com/zz85/cardeck) (MIT).

### Protocol references

DroidCar's CarPlay is an independent implementation. Some code for the other protocols is ported under its license, with the original notices kept (see [NOTICE](NOTICE)):

- Baidu CarLife and ICCOA CarLink: ported from [FT](https://github.com/OneAboveAll1964/ft-app) (Apache-2.0)
- Android Auto: protocol module ported from [AARE](https://github.com/prototux/AARE) (GPL-3.0), protobuf definitions from [aasdk](https://github.com/opencardev/aasdk) (GPL-3.0)
- Android Auto car screen of map apps: the Car App Library host and template renderers are ported from [AARE](https://github.com/prototux/AARE) (GPL-3.0)

The projects below were studied for protocol facts and timing only; apart from the ports above, no code from GPL-licensed or unlicensed projects is copied.

| Project | Role | Used for |
| --- | --- | --- |
| [shilapi/xcertplay](https://github.com/shilapi/xcertplay) (GPL-3.0) | CarPlay receiver on Android | iAP2 link layer, Bonjour, AirPlay pairing |
| [shihabal3amri/DiPlay](https://github.com/shihabal3amri/DiPlay) (GPL-3.0) | Receiver, derived from xcertplay | The test bench DroidCar is developed against |
| [catplay-labs/catplay](https://github.com/catplay-labs/catplay) | Rust CarPlay implementation | Sender-side session order, screen/audio stream formats |
| [HaToan/carplay-wifi-extractor](https://github.com/HaToan/carplay-wifi-extractor) | Wireless CarPlay tooling | Wireless control timing |
| [Nitsuya/AADisplay](https://github.com/Nitsuya/AADisplay) (GPL-3.0) | Virtual-display launcher | Audi MIB3 Wi-Fi iAP2 tunnel timing |
| [amineross/showcase](https://github.com/amineross/showcase) (GPL-3.0), [wiomoc/iap2](https://github.com/wiomoc/iap2) | Receiver implementations | Cross-checking iAP2 message lists |
| [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy) (Apache-2.0) | Screen mirroring | Turning off the phone panel while displays stay on |
| [MeshHun/carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool) | CarLife head-unit simulator | Head-unit handshake order, bench |
| [xhcoding1998/Carlink](https://github.com/xhcoding1998/Carlink) | ICCOA CarLink receiver | Wireless network types, channel directions |
| [PiggyBackBayonet/MiAuto](https://github.com/PiggyBackBayonet/MiAuto) (AGPL-3.0) | ICCOA head-unit side | Real-phone behaviour notes |

### Libraries

- [Shizuku](https://github.com/RikkaApps/Shizuku) — shell-level access for virtual displays and input injection
- [Bouncy Castle](https://www.bouncycastle.org/) — SRP pairing and stream encryption
- [AndroidX](https://developer.android.com/jetpack/androidx)

## License

[GNU General Public License v3.0](LICENSE). DroidCar started from MIT-licensed code by the CarDeck authors; their notices are kept in [NOTICE](NOTICE). Please read [DISCLAIMER.md](DISCLAIMER.md) before use.
