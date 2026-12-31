<p align="center">
  <img src="docs/images/icon.svg" width="120" alt="DroidCar icon">
</p>

<h1 align="center">DroidCar</h1>

<p align="center">
  Connect an Android phone to a CarPlay head unit, just like an iPhone. No root needed.<br>
  <b>English</b> · <a href="README.zh-TW.md">繁體中文</a> · <a href="README.zh-CN.md">简体中文</a>
</p>

<p align="center">
  DroidCar is built with AI assistance. Sponsor some tokens to keep development going.<br>
  <a href="https://github.com/sponsors/ezn24"><img src="https://img.shields.io/badge/GitHub%20Sponsors-ezn24-EA4AAA?logo=githubsponsors&logoColor=white" alt="GitHub Sponsors"></a>
  <a href="https://ko-fi.com/ezn24"><img src="https://img.shields.io/badge/Ko--fi-ezn24-FF5E5B?logo=ko-fi&logoColor=white" alt="Ko-fi"></a>
</p>

---

DroidCar lets an Android phone take the iPhone's place in wireless CarPlay: the car connects as usual, with no dongle and no changes. Its screen shows DroidCar's launcher with maps, music and your phone's apps, run by the car's touchscreen and knob. No root, only [Shizuku](https://shizuku.rikka.app/). CarLife, ICCOA CarLink and Android Auto head units are experimental.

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
  <br><sub>Native mode with Gemini on the car display (experimental)</sub>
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

| Resolution | Standard Dock | Floating Dock |
| :---: | :---: | :---: |
| **1920×720**<br>8:3 | <img src="docs/screenshots/car-1920x720.png" alt="1920×720 Standard Dock"> | <img src="docs/screenshots/car-1920x720-floating.png" alt="1920×720 Floating Dock"> |
| **1280×720**<br>16:9 | <img src="docs/screenshots/car-1280x720.png" alt="1280×720 Standard Dock"> | <img src="docs/screenshots/car-1280x720-floating.png" alt="1280×720 Floating Dock"> |
| **960×540**<br>16:9 | <img src="docs/screenshots/car-960x540.png" alt="960×540 Standard Dock"> | <img src="docs/screenshots/car-960x540-floating.png" alt="960×540 Floating Dock"> |
| **800×480**<br>5:3 | <img src="docs/screenshots/car-800x480.png" alt="800×480 Standard Dock"> | <img src="docs/screenshots/car-800x480-floating.png" alt="800×480 Floating Dock"> |
| **1280×480**<br>8:3 | <img src="docs/screenshots/car-1280x480.png" alt="1280×480 Standard Dock"> | <img src="docs/screenshots/car-1280x480-floating.png" alt="1280×480 Floating Dock"> |

The Floating Dock option (Settings > Dock) turns the Dock into a pill over the dashboard and the home screen; beside a full-screen app it goes back to the normal edge-to-edge Dock.

### Phone

<p align="center">
  <img src="docs/screenshots/phone-home.png" width="240" alt="Phone home screen">
  <br><sub>Phone home screen (Material Design 3; follows the phone's dark/light mode and the system accent color)</sub>
</p>

## Features

- **Dashboard**: map + music split view; the map is directly usable, drag left for the app pages. The layout adapts to the screen (side by side on wide screens, Dock at the bottom on narrow ones).
  - On the phone, open **Car → Dashboard → Map and media split**. Choose Auto or a fixed ratio from 60:40 to 80:20. The map comes first. The split updates immediately and each car remembers its choice.
  - If shell access is ready but touch is unavailable, tap the first item in the connection prerequisites to reconnect the input service.
- **Maps**: any installed app; patched Google Maps and Waze show their Android Auto car screen ([details](#android-auto-car-screen-for-google-maps-and-waze)).
- **Dock**: on the side or at the bottom, optionally floating; a media and volume card, and a clock and status icons you can size and place.
  - In **Car → Dock**, turn on **Side Dock position → Right** to move a side Dock to the right. Bottom Docks stay in place. Changing sides reloads the car screen. The Dashboard preview follows the same Dock and wallpaper settings.
- **Cluster or HUD** — Enable **Cluster navigation info** on Home to share destinations automatically. A destination name is sent only when the map provides one and the receiver subscribes to route guidance.
- **Music during calls and voice input** — In **Car → Connection → Automatic music control**, choose system default, lower volume or pause for each. Lowering the media channel can also quiet prompts mixed into it. Pausing needs notification access and a controllable media session.
- **Notification privacy** — In **Car → Home screen and look → Notifications**, select full content, app only or off. Locked phones always hide banner text.
- **Motion**: apps open out of their icon and close back into it, like CarPlay.
- **Per-car settings**: display and connection settings, app size and map size are kept for each car.
- **Audio and microphone**: playback audio goes to the car at full level without a consent dialog, and the car sets the volume; apps that record use the car's microphone.
- **Navigation voice**: goes to the car's navigation channel where the car offers one, with its own volume. On Volkswagen and Audi units it stays in the media sound for now.
- **Private details in logs**: hidden by default when a log is copied, exported or reported.
- **Calls**: phone, WhatsApp, Telegram and WeChat calls show on the dashboard with answer / hang-up buttons; internet-call voice plays in the car.
- **Cluster and HUD**: turn-by-turn guidance, lanes and the current track go to the instrument cluster, HUD or a second cluster screen.
- **Voice assistant display** — On the Car screen choose Edge glow, Native or Off. Edge glow responds to the voice key and detected assistant activity without covering the map or taking over touch. Native shows the interactive assistant window on supported phones. The phone’s default assistant handles voice requests in all modes.
- **Controls**: multi-touch, knob and Home / Back buttons, steering-wheel media keys, an assistive dot.
- **Car notifications**: CarPlay-style banners, optionally limited to selected apps.
- **Tablet layouts**: WhatsApp, Telegram, WeChat, ChatGPT, YouTube and others use their tablet layout.
- **Locked phone**: streaming continues while locked; the fake lock wakes with a double tap.
- **Protocols**: CarPlay, plus experimental CarLife, ICCOA CarLink and Android Auto ([Roadmap](#roadmap)).
- **Also**: car wallpapers, connection automation (Intents for Tasker), car screenshots, Traditional / Simplified Chinese and English.

## Roadmap

**More head-unit protocols** — DroidCar should work with every car, not only CarPlay ones. The launcher, virtual screens, compositor, encoder and touch handling are shared; each protocol adds its own connection and streaming layer. Details in [docs/MULTI-PROTOCOL.md](docs/MULTI-PROTOCOL.md).

| Protocol | Cars | Status |
| --- | --- | --- |
| Apple CarPlay (wireless) | Most cars, wireless adapters | ✅ Available |
| Baidu CarLife | Chinese-market cars (Toyota, Honda, VW China…) | 🧪 Experimental (wireless session done, untested on a car) |
| ICCOA CarLink (Xiaomi CarWith, OPPO, vivo) | Newer Chinese cars | 🧪 Experimental (ported, untested on a car) |
| Android Auto | Most cars | 🧪 Experimental (wireless works on a Toyota RAV4; USB untested on a car; strict head units need Google's certificate) |
| SmartDeviceLink / Ford AppLink | Ford, Lincoln, some Toyota | 🔍 Evaluating |
| Huawei HiCar, WeLink, EasyConnection | Chinese / aftermarket units | ❌ No public specification |

**Other plans**

- Real-car verification of the features that were only tested on bench receivers (calls, cluster screen, HEVC, knob control, lock-screen streaming)
- A music card that shows the last played song before any app starts playing

## Requirements

- An Android 12+ phone ("Force landscape" needs Android 14+)
- Shell access, no root needed, through one of two ways (virtual displays, touch injection and audio capture all go through it; the app can't connect without it):
  - [Shizuku](https://shizuku.rikka.app/), installed and running
  - Wireless debugging: DroidCar pairs with the phone itself, no other app needed. Leave USB debugging on as well. After a phone restart it needs Wi-Fi once to start again
- A head unit with wireless CarPlay, already paired with the phone over Bluetooth; or a Baidu CarLife, ICCOA CarLink or Android Auto head unit (experimental)

## How to use

1. Install DroidCar, then read and accept the disclaimer on first launch.
2. Tap the first item under the connection prerequisites and set up Shizuku or wireless debugging.
3. Turn on wireless CarPlay (pairing mode) on the head unit, then tap **Start connection** on the phone.
4. Once connected the head unit shows the dashboard. Car-side settings are on the phone's Car tab or in the settings app on the head unit.

## Using DroidCar's Android Auto

A car accepts only one wireless Android Auto phone at a time, and it usually picks the phone's own Android Auto first. Turn off the phone's wireless Android Auto before connecting with DroidCar. The switch is in Android Auto's developer settings:

1. Open Android Auto's settings: search for **Android Auto** in the phone's **Settings** (DroidCar's hint under **Auto** has a button for it).
2. Scroll to the bottom and tap the version about 10 times, then allow developer settings.
3. Tap **⋮** at the top right → **Developer settings**.
4. Turn off wireless Android Auto there.
5. In DroidCar pick **Auto** in the protocol selector under the **Connect** button, then tap **Connect**.

Turn the switch back on when you want Google's Android Auto again. USB Android Auto keeps working with the switch off. If the car still connects to Google's Android Auto, remove the phone from the car's Android Auto phone list and connect again.

## Android Auto car screen for Google Maps and Waze

The store versions of Google Maps and Waze show their car screen only to Google's Android Auto. Patched with [Morphe](https://github.com/MorpheApp/morphe-manager) they accept DroidCar too: the car map then shows their Android Auto screen, and their guidance goes to the cluster.

1. Patch the app with Morphe Manager and install it:
   - **Google Maps**: a patch bundle with **Native navigation for any Android Auto host**, e.g. [JohnInNL's patches](https://gitlab.com/johninnld/nl-morphe-patches).
   - **Waze**: a patch bundle with **Accept AARE as car host**, e.g. [Forsigh's patches](https://github.com/Forsigh/waze-patches).
2. Pick the patched app as the map under **Car settings → Default map** (or switch to it on the car).

No switch is needed. An app that refuses DroidCar falls back to its phone screen and is not tried again until it updates.

## Reporting a problem

The quickest way is the app's own button:

1. Reproduce the problem (for a connection problem: tap **Start connection** and wait until it fails, about a minute).
2. In DroidCar open the **Diagnostics** tab and tap **Report a problem**.
3. Choose **Connection problem**, **Bug while connected** or **Feature request**. **Hide private details** is on by default; leave it on unless asked for the raw log.
4. The browser opens a new GitHub issue (sign in to GitHub if asked) with the protocol, car, phone and DroidCar version filled in. The log is already on the clipboard: long-press the **Log** field and paste. If the log is longer than a GitHub issue allows, DroidCar exports it to `Download/DroidCar/` instead; attach that file.
5. Add a title, describe what happened, tick the checks and submit.

What gets filled in:

- **Protocol**: the one selected on the home screen.
- **Car**: what the head unit reported about itself the last time it connected (Android Auto: make and model; CarPlay: the head unit's maker and model). The car's Bluetooth name is added only when private details are not hidden. Empty for a car that never got that far; type it in.
- **Phone** and **DroidCar version**: read from the phone.

Copied, exported and reported logs hide private details by default: they keep only the maker part of every Bluetooth address (`A4:04:50:xx:xx:xx#1`) and replace Wi-Fi network names and Bluetooth device names with `<car-wifi-1>`, `<bt-name-1>` and so on. IP addresses, timings and protocol data stay, since problems are solved from them. Since 1.49.337 the log never contains Wi-Fi passwords, positions, vehicle or serial numbers, song titles, notification text or caller names; logs from older versions can hold the hotspot's password, so do not post those in public. DroidCar does not use your GitHub account: everything is sent by you, in the browser.

Without the button: open a [new issue](https://github.com/ezn24/DroidCar/issues/new/choose), and get the log from **Diagnostics → Session logs → Copy logs** or **Export log file**.

## Testing status

DroidCar is developed and checked mainly on these benches; real-car testing is still in progress:

- **CarPlay**: ChairPlay (main bench, including the cluster screen and the knob), WinPlay (Windows), DiPlay (Android)
- **Android Auto**: the Desktop Head Unit (DHU) from Android Studio, and AARE's desktop head unit (`adb forward tcp:5277 localabstract:aare_hu`)
- **Baidu CarLife**: [carlife_pc_tool](https://github.com/MeshHun/carlife_pc_tool) (LAN mode)
- **ICCOA CarLink**: no wireless bench available yet

Real cars:

- **Toyota RAV4** (DENSO TEN T2 head unit), Android Auto wireless: picture, touch, media audio, the Waze car screen and the car's day / night signal work (December 2026). CarPlay does not connect on this car yet.
- **BMW 118i F20** (iDrive 6, NBT Evo), CarPlay: picture, touch, apps, and reconnecting after the car restarts work (December 2026). Pair from the car's own menu (Mobile devices > New device).
- **BMW** with the MGU-35-P head unit, CarPlay: picture, touch, knob and sound work on longer drives (December 2026). Coming back from the reversing camera was changed in 1.49.337 and is waiting for a test.
- **BMW G01** (EntryEVO), CarPlay: media sound confirmed by its owner; phone calls are waiting for a test.
- **VW Tiguan L** (VW3260), CarPlay: stable on a 1.5-hour motorway drive (December 2026).
- **Volkswagen** with the VW3263 head unit, CarPlay: works and reconnects by itself when you get in. An incoming call restarted the head unit in 1.49.328; 1.49.337 fixes that and is waiting for confirmation.
- **Chery Jetour T-1**, CarPlay: works; the button back to the car's own screen is waiting for a test.
- **CFMOTO 1000MT-X** (motorcycle), CarPlay: works, including the handlebar buttons.
- **Honda Gathers VXU-227SWi** through a Carlinkit 5.0 (2air) adapter, CarPlay: works, including the way back from the factory navigation (1.49.337).
- **Cadillac CT5** (2025), CarPlay: picture and touch; sound and the empty left edge were changed in 1.49 and are waiting for a test.
- **VW Lavida NF** (VW4211): connects but the screen stayed black; a change is waiting for a test.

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

See the [dashboard guide](docs/DASHBOARD-UX.md) for detailed usage and testing; project conventions for developers and AI assistants are in [AGENTS.md](AGENTS.md). The project docs are in English, except the archived upstream README.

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
| [cfraz89/slipstream](https://github.com/cfraz89/slipstream) | Wireless CarPlay from Android | Who starts the Bluetooth link, HEVC form for strict head units |
| [fw867/hypercar](https://github.com/fw867/hypercar) (GPL-3.0) | Wireless CarPlay from Android | BMW Bluetooth and pairing behaviour |
| [wangxso/mcarplay](https://github.com/wangxso/mcarplay) | Wireless CarPlay from Android | Wi-Fi tunnel and VW session quirks |

### Libraries

- [Shizuku](https://github.com/RikkaApps/Shizuku) — shell-level access for virtual displays and input injection
- [Bouncy Castle](https://www.bouncycastle.org/) — SRP pairing and stream encryption
- [AndroidX](https://developer.android.com/jetpack/androidx)

## License

[GNU General Public License v3.0](LICENSE). DroidCar started from MIT-licensed code by the CarDeck authors; their notices are kept in [NOTICE](NOTICE). Please read [DISCLAIMER.md](DISCLAIMER.md) before use.
