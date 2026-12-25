# AGENTS.md - Guide for AI coding assistants and developers

This file is the working memory of the project: build rules, architecture, protocol facts and every pitfall that has already cost a debugging session. Read the topic file that covers the code you are about to change before changing it (table below). Items marked "(unverified on a real car)" were only tested on a bench receiver or not at all.

## 0. Working rules for every agent

More than one agent works on this repo (Claude Code and Codex, 2026-12). These rules keep a handover lossless; they come from the owner's own corrections, so follow them even where a tool's defaults differ.

### Taking over

- Read this file, then `git log` since the last commit you know, `git status` and the latest comment of every open issue (`gh issue list --repo ezn24/DroidCar`). Uncommitted or untracked files may be another agent's unfinished work: do not commit, delete, revert or reformat them without asking the owner.
- State lives in commits, this file and the issues. Do not write dated snapshot handoff documents: `docs/TECHNICAL-HANDOFF.md` (snapshot of 2026-12-12) listed issue states that were wrong three days later.
- The first change request of each day also checks new issues, replies and pull requests and mentions what is new in a line or two.

### Talking to the owner

- Reply in Traditional Chinese; code, comments, logs and commit messages stay English. No praise, no thanks openers: start with the finding.
- Every issue fix gets a confidence level (high / medium / low, with the reason: evidence in a log or inference), in the report and the closing message. Say plainly what is unverified: since 2026-12-09 the owner has no test car (the RAV4 was returned), so real-car checks go to issue reporters, never "try it in your car".
- Look at how others solved it on the first request, and to the end: for every matching issue in another project read the comments, open the attached logs and the commit that fixed it, and compare with our sequence. "No known fix" may only be said after that; name what was not read. Issue #14 (2026-12-24): the fix and a same-platform log with working reconnects sat in two HyperCar issues that had been listed as "similar" and not opened further.

### Commits, versions, builds

- Commit and push only when the owner asks; an approval covers only the changes it was given for. The same holds for GitHub actions (comments, edits, labels, releases): show the draft, post after a clear yes.
- One change per commit. Release notes are generated from commit subjects, so the subject is one user-readable change and the body says why. `0ff54ff` (2026-12-15) put curved displays, CFMOTO latency, Opus call audio, assistant lighting, music interruption, notification privacy, cluster destinations and map reuse under one subject, so the release notes hid seven of them.
- Never commit `keystore.properties.example` (holds a real alias and password locally), `tools/__pycache__/` or `.kotlin/`. Stage files by name, not `git add -A`.
- Test builds keep `appVersionName` and the released build number (section 2); bump the version only when a release follows, and only when told. Builds for the owner's phone are the signed release APK installed with `adb push` + `pm install`; check `ro.product.model` first (an emulator may be attached). Do not zip or send APKs unless asked.

### Documentation in the same commit

- Every new class or mechanism that changes behaviour gets a bullet in its topic file (`docs/agents/`) in the same commit: what it does, the measured evidence with a date, and `(unverified ...)` where nothing confirmed it. The work of 2026-12-13..15 (`HeadUnitProfile`, `CarCompatibility`, `EntryEvoAudio`, `ScreenSafety`, `VoiceOpus`, `MusicInterruption`, `AssistantAudio`, the `startAssistantCapture` AIDL call and others) went in without entries and was written up afterwards on 2026-12-16.
- Rewriting a bullet keeps its pitfalls and rejected approaches (section 20). The 2026-12-15 rewrite of "Voice assistant" dropped "mirror cropping was tried and dropped" and the note that recording callbacks do not see `src:HOTWORD`; both are exactly what stops the next agent from trying them again.

### Car-specific code

- A car is identified in one place: `HeadUnitProfile.identify` (model-specific exceptions) and `CarFamily` / `CarCompatibility` (a sibling's workaround tried after the same fault twice, kept only when it worked). Do not compare model strings anywhere else: `A2LL` (AirPlayClient), `FA85` (CfMotoPolicy, HevcConfig), a synthesized `"VW4211"` (SessionController) and `G01-EntryEVO-0317` (EntryEvoAudio) did until 2026-12-16 and were moved behind `HeadUnitProfile` without changing their answers (`HeadUnitProfileTest`). The bike's hotspot name (`LinkOrderPolicy.isCfMoto`) stays separate: it is needed before any identity arrives.
- A protocol value one car sends in its own way is read that way only for that car, even when the reading looks harmless for others: the CFMOTO's voice key (siriAction 1 then 3, no 2) was taken as a press for every car, and on the Jetour T-1, which sends the same pair when the driver opens the car's own assistant, it opened ours and ended the car's (issue #9, 2026-12-22; now `HeadUnitProfile.voiceKeyOnRelease`, `airplay/VoiceKey`).
- Scope timing changes and workarounds to the car that needed them, and put a generic Android fact where every car gets it. Read the call site before deciding which one a fix is: `CfMotoPolicy.claimLostNetwork` (a `Network` parcelled into different objects for `onAvailable` / `onLost`) already runs for every car in `WifiCarPlayConnector`, while its ENONET rebind and event retry belong to the bike's wait-for-link-properties flow (`requireReady`, `scopedBike`) and stay scoped: opening them to every car would change the Wi-Fi timing of cars that work (section 7) without evidence they need it (review 2026-12-16).

### Issue replies

- Simplified Chinese for Chinese owners, English otherwise. Plain and professional: the cause and the change per item, no courtesy phrases, no "I don't have this car" or "on my RAV4" lines, and nothing earlier replies already said (how to install, how to send a log).
- Without real progress do not explain the log again: say what to try and what to send. Never claim an untested fix works ("should", "please try").
- One issue per car (owner, 2026-12-24): the same car decides, not the same symptom or reporter. Tell cars apart by Bluetooth name / address, model and the VIN in 0x1D01 (never quote it). A fix that covers several cars is reported in each issue.
- Link the latest release; a test build only when the owner says so, linked as the artifact file (`.../actions/runs/<run>/artifacts/<id>`).
- A follow-up edits our existing comment instead of posting a new one (owner, 2026-12-11): fetch the live body (`gh api repos/ezn24/DroidCar/issues/comments/<id> --jq .body`), change only the needed part and PATCH it; the owner may have edited it. The id in a `#issuecomment-` URL printed by `gh issue comment` is not always the API id: list the comments to get it.

## Cross-protocol changes

- For every projection change check CarPlay, Android Auto, CarLife and ICCOA CarLink. Implement shared behavior once in the launcher, compositor, input, session hooks or audio layer. Check both phone and car controls, live changes, reconnect and cleanup. Cover the shared rule and protocol-specific limits in tests.
- Pass the negotiated receiver rate to HiddenDisplaySource. Keep wire formats, codec profiles, timing requirements and car-specific workarounds scoped to their transport. Document any features a transport cannot represent. Never assume a CarPlay connection or reuse its receiver state for another protocol.

## Topic files (sections 5-17)

These sections were moved out of this file on 2026-12-24, word for word, because the whole file was loaded into every session. "Section N" in code comments, commits and docs still means the section with that number.

**Before changing code in a row's packages, read that row's file.** They hold the pitfalls and the rejected approaches; the code alone does not show them. A car-specific change needs section 14 as well.

| Section | File | Covers | Code |
|---|---|---|---|
| 2 | [02-release-logs-replay](docs/agents/02-release-logs-replay.md) | Versions, CI, signing, in-app update, logs, issue forms, replay tests | `update/` `util/` `.github/` |
| 5 | [05-bluetooth-iap2](docs/agents/05-bluetooth-iap2.md) | Bluetooth, iAP2 link and messages, MFi, who starts the link, known cars, auto-connect, route guidance, car UI host | `bt/` `iap2/` `transport/` `nav/` `carapp/` `cars/` |
| 6 | [06-wireless-adapters](docs/agents/06-wireless-adapters.md) | CarPlay adapter boxes (smartBox, Carlinkit, Heyincar) | `bt/AdapterMode` |
| 7 | [07-wifi-join](docs/agents/07-wifi-join.md) | Joining the car hotspot, specifier and fallback timing, VPN | `net/Wifi*` `net/CarNetwork` |
| 8 | [08-connection-sequencing](docs/agents/08-connection-sequencing.md) | Order of a connection, mDNS, cancellation, Shizuku gate | `SessionController` `net/` |
| 9 | [09-airplay-session](docs/agents/09-airplay-session.md) | Pairing, SETUP order, heartbeats, Wi-Fi tunnel, screen ownership, safe areas, cluster stream | `airplay/` `launcher/ScreenSafety` |
| 10 | [10-video](docs/agents/10-video.md) | Encoder, HEVC, bitrate, glass, frame pacing | `video/` `render/` |
| 11 | [11-audio-mic-calls](docs/agents/11-audio-mic-calls.md) | Downlink audio, navigation voice, audio split, microphone, calls, assistant sound | `audio/` `call/` |
| 12 | [12-displays-launcher](docs/agents/12-displays-launcher.md) | Virtual displays, orientation, dashboard, dock, desktop, voice assistant, banners | `launcher/` `assist/` `notifications/` `shizuku/` |
| 13 | [13-touch-hid](docs/agents/13-touch-hid.md) | Touch injection, knob, HID descriptors, voice key | `input/` |
| 14 | [14-head-units](docs/agents/14-head-units.md) | Notes per car and per bench receiver | `HeadUnitProfile` `CarCompatibility` `aa/` |
| 15 | [15-phone-ui](docs/agents/15-phone-ui.md) | Phone app, settings pages, dialogs, music card | `phone/` `ui/` `media/` `legal/` |
| 16 | [16-power-screen](docs/agents/16-power-screen.md) | Screen off, dimming, lock-screen streaming | `ui/ScreenDimmer` `shizuku/VirtualDevice*` |
| 17 | [17-remote-debug](docs/agents/17-remote-debug.md) | Remote debug bridge | `app/src/remote/` |

## 1. Overview

- DroidCar turns a non-rooted Android phone into a **wireless CarPlay sender** (the iPhone role); Baidu CarLife, ICCOA CarLink and Android Auto are experimental second protocols on the same launcher (`docs/MULTI-PROTOCOL.md`). Reference devices: Honor Magic7 Pro, Samsung S24 (current daily test phone). Bench receivers: ChairPlay (main CarPlay bench, cluster screen + knob), DiPlay on a Redmi K40, WinPlay (Windows), CarPlayStation (Windows); Android Auto: Google's Desktop Head Unit and AARE's desktop head unit over `adb forward tcp:5277 localabstract:aare_hu` (the bench socket opens only in debug builds or after `adb shell setprop debug.droidcar.aa_bench 1`, since 2026-11-30); CarLife: carlife_pc_tool (LAN). Real cars: Audi MIB3 (MMI 3315, 6318, 9310, 4xxx), BMW, GM, VW MIB3, Ford, Cadillac CT5.
- The phone draws its own head-unit launcher on virtual displays, encodes it (H.264, optionally HEVC) and streams it to the head unit; head-unit touch is injected back into the virtual displays through Shizuku (shell uid 2000).
- Protocol chain: Bluetooth iAP2 (RFCOMM) -> head-unit Wi-Fi hotspot credentials -> Wi-Fi join -> mDNS (`_carplay-ctrl._tcp`, `_airplay._tcp`) -> AirPlay (pairing, encrypted RTSP control, event channel, stream setup) -> video + audio streams (+ optional microphone uplink).
- Shizuku is mandatory. Without it there are no virtual displays, no touch injection and no window/display state.
- Sui (root + Zygisk) serves the same Shizuku API without the Shizuku app: `ShizukuGate.state` asks the binder first and reports NOT_INSTALLED only when no service answers and the app is missing (before 2026-12-07 a missing app meant NOT_INSTALLED and the button opened the Shizuku website, issue #2); `SenderApp` calls `Sui.init`. (unverified with Sui)
- Hard fork of upstream `shaonialife/cardeck` (MIT), renamed DroidCar on 2026-11-23 and relicensed GPL-3.0 (`LICENSE`); the upstream MIT notices must stay in `NOTICE`. Repo: `ezn24/DroidCar` (renamed from `ezn24/cardeck-neo`, which still redirects), working branch `main` (was `neo` until 2026-11-30). Wireless-adapter mode was ported from `zz85/cardeck` (MIT). Upstream fixes can still be cherry-picked (MIT into GPL is allowed); our changes cannot flow back under MIT.

### Package and identifiers

- Source root: `app/src/main/java/io/github/ezn24/droidcar/`. Package `io.github.ezn24.droidcar` equals the `applicationId` (installs side by side with upstream CarDeck and the earlier CarDeck Neo builds).
- Remote-debug variant `applicationId`: `io.github.ezn24.droidcar.rd`.
- Always build component names as `packageName + "/" + X::class.java.name`. Never hard-code package strings or use relative class names (see Remote debug bridge). The external `cardeck-bridge` repo must follow the same package if it references it.
- A new package name is a new app: Shizuku permission, notification-listener access, overlay permission and appops grants must all be granted again.

### Language conventions

- Code comments and log messages: English (converted from Chinese 2026-11-21; logs exported before that are Chinese, so log parsers such as `tools/extract_car_fixtures.py` match both). Comments explain why and the measured evidence, not what the code does. A few hard-coded UI strings in Kotlin are still Chinese and should move to string resources.
- User-facing UI text: Android string resources only. Default `values/` is English (also the fallback for unsupported languages), `values-zh/` Simplified Chinese, `values-b+zh+Hant/` Traditional Chinese. Keep all three in sync. Settings menus must resolve text dynamically, never cache labels in static lists (language switch).
- `reference/` holds reference repos (gitignored). GPL ones: read for protocol facts only unless the user decides otherwise (DroidCar is GPL-3.0, so copying is license-compatible, but the rule stands). User decision 2026-11-27: AARE (Android Auto, GPL-3.0) may be ported; its protocol module lives as the Gradle module `:aap` (AARE's package `net.prototux.aare.aap` kept, own tests, Kotlin 2.0 needs imports instead of fully qualified `aap_protobuf.` names), the app-side transports and certificate store under `aa/`. Apache-2.0 ones (FT for CarLife / ICCOA) may be ported with their NOTICE carried into DroidCar's `NOTICE` and a header in each ported file. User decision 2026-11-29: Morphe Manager (GPL-3.0, `MorpheApp/morphe-manager`) may be ported for the phone UI: the phone side moves to Jetpack Compose under `phone/` following Morphe's components and motion (credited in `NOTICE` and each file header, no Morphe branding); the car side stays on Views with its own iOS-like design, and phone and car no longer share the settings screens. Multi-protocol plan and survey: `docs/MULTI-PROTOCOL.md`. Baidu CarLife (experimental, `carlife/`, ported from FT) has its own session object (`CarLifeController`) that reuses `HiddenDisplaySource`, `TouchRouter` and the Shizuku audio capture; it and CarPlay exclude each other and share the connect / disconnect switch (`startConnection` / `disconnect`). Since 2026-12-01 the connection starts only the protocol chosen in the connected segmented control under "Start connection" (CarPlay / CarLife / CarLink / Auto, `launcher/settings/ConnectProtocolPrefs`, default CarPlay; no "all" option at the user's request); before that every connect also ran the three experimental protocols (BLE scan, RFCOMM / TCP listeners, SDP polling) next to CarPlay's Bluetooth and Wi-Fi join. A non-CarPlay choice starts no iAP2 Bluetooth and no ctrl advertisement (`otherProtocolWaiting` keeps the hero card in "connecting"). ICCOA CarLink (`iccoa/`, ported from FT with its tests, `IccoaController`) works the same way, plus a PIN dialog for the car's 6-digit code. The encoder for both is `video/ProjectionEncoder`, system audio `audio/SystemAudioTap`. Android Auto (`aa/AndroidAutoController`, on `:aap`) joins the same switch and first-wins rule (its wireless loop polls for a Bluetooth-connected head unit every 5 s and `CarBluetoothReceiver` wakes it on any ACL connect, `AndroidAutoController.nudge`); head units that offer a resolution with margins get the launcher at the visible size through `render/InsetSurface` (one extra GPU copy, the compositor is untouched). (unverified on a real car)

## 2. Build, test, release

### Commands

```bash
./gradlew assembleStandardDebug          # daily build (remote-debug build: assembleRemoteDebug)
./gradlew testStandardDebugUnitTest      # unit tests (mostly protocol / codecs)
./gradlew :app:lintStandardDebug         # Android Lint; existing issues are baselined, new ones fail
./gradlew spotlessApply                  # formatting (ktlint official, rules in .editorconfig)
adb -s <serial> shell am force-stop io.github.ezn24.droidcar   # always before install
adb -s <serial> install -r app/build/outputs/apk/standard/debug/app-standard-debug.apk
```

- Quick test build while iterating (owner, 2026-12-25; the full set runs once before a commit): `./gradlew :app:testStandardReleaseUnitTest --tests '*<package>*' :app:assembleStandardRelease -x :app:lintVitalAnalyzeStandardRelease -x :app:lintVitalReportStandardRelease -x :app:lintVitalStandardRelease -Pdroidcar.buildNumber=<released>`. The tests run on the release variant so the code is compiled once. Measured that day with a one-line change: under 30 s, against 3.5 min with 2 GB of heap, both variants compiled and the lint check.
- Flavor dimension `bridge`: `standard` (daily/release, normal package) and `remote` (`.rd` suffix, debug bridge code only in `app/src/remote/`, dependencies via `remoteDebugImplementation`; nothing reaches standard builds). Task names are flavored (`assembleStandardDebug`, `lintStandardDebug`, `testStandardDebugUnitTest`).
- Do not start emulators. Real-car verification is done by the user. Do not claim a build or test passed unless it was actually run.

### Installing on the phone

- **Force-stop before install.** During a session the system install confirmation dialog lands on a car-side virtual display where nobody can tap it (`User rejected` / hang).
- If it is still rejected, run `input keyevent KEYCODE_WAKEUP` first: with the screen off the unanswered dialog is auto-rejected (`INSTALL_FAILED_ABORTED`, reproduced three times 2026-10-15).
- **Release then debug fails**: `INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match`. Either `adb uninstall` (loses data and Shizuku grant) or, preferred, verify with `./gradlew :app:assembleStandardRelease` output. Release builds are not debuggable, so `run-as` fails; use the log-export broadcast instead.
- **Uninstall does not free virtual displays** (2026-10-18). They are owned by the Shizuku UserService child process (`io.github.ezn24.droidcar:car_input`, uid shell), which survives uninstall. Installing then hangs (dialog on a virtual display) and every retry stacks another `PackageInstallerActivity` (11 observed). Recovery, in order:
  1. `adb shell ps -A -o PID,NAME | grep car_input`
  2. `adb shell kill <PID>` (displays are released immediately)
  3. `adb shell am force-stop com.android.packageinstaller`
  4. `adb install` again.
- `adb install --user 0` or `-g` does not bypass Honor's install confirmation.
- Check leftover displays: `dumpsys display | grep -oE '"CarPlay[A-Za-z]+", displayId [0-9]+'`.
- Wireless adb streaming install can hang silently on large APKs; use `adb push` + `pm install`.

### Commits

- Workflow: finish the feature, install for the user to verify, commit only when the user says "commit". Push only on explicit request; until then change local files only.
- Hooks: `.githooks/pre-commit` (enable once per clone: `git config core.hooksPath .githooks`) formats staged kt/kts and runs lint; failures block. Baseline `app/lint-baseline.xml`; fixed entries expire automatically; intentional waivers via `./gradlew :app:updateLintBaseline` after review.
- **Author/committer email must be a GitHub noreply address.** For this repo: `62716651+ezn24@users.noreply.github.com`. (Upstream `shaonialife/cardeck` uses `16135960+shaonialife@users.noreply.github.com`; that belongs to upstream.) Never a company or private address: pushed commits are permanently indexed. Defenses: repo-local `.git/config` email overriding the global one; `pre-commit` rejects non-whitelisted `user.email`; `pre-push` scans `%ae`/`%ce` of every pushed commit (covers `--no-verify`, cherry-picks, rebases, pulled history); history rewrite with `git filter-branch --env-filter` as last resort.
- `git reflog expire --expire=now --all` also empties the stash reflog (`git stash list` shows nothing though `refs/stash` remains). Restore with `git update-ref --create-reflog refs/stash <sha>`.
- In shell scripts, a variable followed by a CJK or full-width character must be written `${var}`, otherwise the character becomes part of the name.

## 3. Architecture

```
SessionController   Process-wide session manager: link lifecycle, pairing, Wi-Fi join, cancellation
SenderApp           Application; log session marker
MainActivity        Phone-side console UI (hero card state machine, 1 s polling)
PhoneSettingsActivity, AutomationActivity
bt/                 Bluetooth iAP2: Iap2BluetoothServer (bench calls back), client (real car, outbound),
                    BtSessionGate, BtProfiles, AdapterMode, CarBluetoothReceiver
iap2/               iAP2 link layer, CSM, sender session (0x5703 hotspot creds, 0x4301 AirPlay endpoint),
                    ReceiverProfile, MfiLengthMemory
transport/          Iap2LinkChannel, DuplexStream
net/                Wi-Fi join (WifiCarPlayConnector), ctrl mDNS advertiser, ctrl-int HTTP, TcpLiveness, EndpointHosts
airplay/            SRP pairing, encrypted RTSP control, event channel, stream negotiation, ChaCha20,
                    VirtualIap2Link (Wi-Fi tunnel), AirPlayClient
video/              MediaCodec Surface input H.264/HEVC, 128-byte header + ChaCha20 framing over TCP, HevcConfig
audio/              AudioPlaybackCapture / REMOTE_SUBMIX -> RTP/ChaCha20 over UDP; SilentProjectionActivity; mic uplink
capture/            HiddenDisplaySource, ScreenSource
launcher/           Hidden-display launcher (core): virtual displays, VirtualLauncher, DockActivity, GridActivity,
                    dashboard; launcher/settings/ settings panels shared by car two-pane UI and phone submenus
render/             DualDisplayComposer: GL composition of the virtual displays into the encoder Surface (frame pacing)
input/              TouchRouter: routes head-unit touch to dock/app/map displays; HID decoders
shizuku/            Shell (cmd execution), CarInputClient (touch injection, display create/resize, AIDL UserService)
service/            CarPlayService (foreground service)
media/              Notification listener -> media session state (music card)
notifications/      Notification banner controller/policy
assist/             Voice assistant overlay handling
ui/                 ScreenDimmer, WallpaperStore, PanelWindow, DarkMessageDialog
legal/              Disclaimer gate
util/               Bg, DebugFileLog, DeviceIdentity, LogExporter, SessionHooks, CarScreenshot
```

### Virtual displays (all created through the Shizuku shell)

- **CarPlayDock**: dock strip (left on landscape, bottom on portrait cars), own `DockActivity`, untrusted.
- **CarPlayApp**: native app display.
- **CarPlayAppHi**: supersampled app display (letterbox relief for portrait-locked apps). Not present on portrait cars.
- **CarPlayMap**: map display, dynamically resized between dashboard tile and fullscreen.
- **CarPlayMedia**: separate media display for the dashboard media pane.

### Coordinate systems

- Head-unit touch: advertised view coordinates (e.g. 1160x540). Stream/virtual display: scaled size (e.g. 1450x674). `TouchRouter.setCoordinateScale` maps between them at session setup; do not break this mapping. Map display coordinates equal its current (resized) content.
- `DualDisplayComposer` vertices and clip rects use **GL coordinates (origin bottom, y up)**; touch/stream use top origin. The rounded clip rect (`uClipRect`) must be passed in the same system as the vertices. A flip bug stayed hidden because full-height tiles are symmetric; half-height tiles (portrait) were discarded entirely (invisible map card, 2026-10-14). If a region is partly invisible, check vertex/clip coordinate consistency first.
- Stream dimensions must be even (H.264 4:2:0). An odd height put the encoder into an error state on the first frame and was silently swallowed. Aligned in `SessionController` with a fallback in `VideoSender`.

## 4. General engineering rules

### Threads

- Short one-off tasks: `Bg.run("name") { }` (`util/Bg.kt`, cached pool). Long-lived loops (GL composer, link reader/pacer, accept loops, watchdogs) keep dedicated named `Thread`s with interrupt and lifecycle ownership.
- Main thread: no I/O, no decoding (cover art uses a dedicated executor), no cold app scans. 2026-11-02 ANR: `GridActivity.reload` called `loadLabel/loadIcon` on the main thread for 10 s+. Cold paths through `cachedApps` on the main thread are blocked by a check. Cached icons are capped at 144 px.
- **Never call `Shell.exec` or Shizuku on the UI thread.** Each call is `newProcess` + wait (~100 ms, timeouts up to several seconds). Two real ANRs came from `VirtualLauncher.detach` (6 calls) and `AppOrientationCompat.setEnabled` (2 calls with 4 s timeouts). Runtime guard: `Shell.exec` counts `mainThreadViolations` and logs a main-thread shell warning with the command (wired in `SessionController.ensure`). That log line means new code is on the UI thread; move it to `Bg.run`. `AppOrientationCompat.setEnabledAsync` is the UI entry (serial executor keeps tap order).
- `BtProfiles.proxy()` uses `getProfileProxy`, whose callback is posted to the main Handler. Calling it on the main thread always waits the full 1.2 s timeout and returns null (explicit guard + warning). Any API that blocks waiting for a main-thread callback is background-only.
- Shell, task-close commands, APK icon and label loading always run in the background.

### Shell commands

- Quote arguments with `shellQuote`.
- **Read back every shell write.** `cmd window set-ignore-orientation-request` accepts only `true|1|false|0`; `reset` prints an error to stderr only and `Shell.exec` does not read stderr, so the orientation policy silently never applied for a long time. Strict commands like `cmd window` are the main risk.
- Android ICU rejects unescaped `}` in task-parsing regexes, which broke map, media and background-task operations. Use explicit hex escapes. A query or parse error must never block launching an app.

### Session lifecycle hooks

- Any side effect that should exist only during a session must be attached to both "stream started successfully" and `VideoSender.onEnded`. A car-initiated disconnect goes through `onEnded`, not `retireSession`; hooking only one end always leaks.
- `VideoSender.onEnded(byPeer)`: local `stop()` (round change, disconnect) also reaches `onEnded`; `byPeer` distinguishes them.
- Pattern for system writes (settings/cmd): apply in attach, reset in `retireSession`/`onEnded`, plus a startup cleanup for crashes.
- Anything owned by a process (virtual displays, etc.) needs a cross-version release path: process reaping is the only reliable fallback; `force-stop` cannot be relied on.
- New AIDL methods go at the end of the interface, keeping old transaction numbers, so an old Shizuku service during an update does not misinterpret touch calls.

## 18. Performance rules

- Pause phone-UI animations while covered (section 16).
- Periodic I-frame 30 s; keyframes on demand.
- Logging is asynchronous (`DebugFileLog`, single writer thread + queue). No synchronous file I/O on video, touch or audio threads; no per-frame logs.
- Composer is event driven, reuses buffers, idles at 1 fps after 1 s.
- Video packing is single pass, in-place encryption, buffered socket writes.
- Media polling only during sessions.
- Shell calls never on the main thread; cold app scans in the background; icon cache 144 px.

## 19. Known open issues

- Cadillac CT5: SETUP returned 500; a new identification after the car's link restart is waiting for a test on the car (issue #4).
- Real-car verification pending: random initial sequence (Ford), renegotiation, bitrate/CBR/QP/High profile (VW), HEVC, idle 1 fps downshift and 30 s I-frames, microphone uplink, wireless adapter mode, GM 0x4300 format, Audi MIB3 Bluetooth SYN|ACK frame order change (single SYN|ACK instead of ACK + SYN|ACK).
- Samsung audio: new REMOTE_SUBMIX source needs WinPlay end-to-end verification.
- Real sleep (power button) can still freeze the car picture; physical-touch wake with the panel off is verified only on Honor.
- Whether MIB3 strictly requires the Wi-Fi tunnel is uncertain (real iPhone negotiated iAPChannel = 0 on Audi 3315).
- First connection pays a dialog (~1.7 s) and a possible MFi 20 B silent wait (6 s) until the length memory exists.
- Deferred by the owner (2026-12-11, "not now"): desktop icon size and column count, both automatic (e.g. columns from the aspect ratio) and manual; very wide cars (CT5 1896x554) leave large gaps with the fixed 4 x 3 grid. Per-app size was advised against (density is per display).

## 20. Documentation conventions

- Record findings as they happen, in the topic file of their section (`docs/agents/`), or here for sections 0-4 and 18-19: measured performance results, pitfalls, design decisions, known issues, abandoned approaches. Place them with the matching topic, not as a dated log. Do not grow this file with topic details: it is loaded into every session.
- Keep one-off debugging details in code comments. Put here only what a future session would otherwise re-discover or break again.
- When a rule replaces an older one, update the existing bullet and note briefly what it replaced.
- Protocol deep dives belong in `docs/PROTOCOL-NOTES.md`; feature docs: `docs/AUTO-CONNECT.md`, `docs/WIFI-JOIN.md`, `docs/PHONE-SCREEN-OFF.md`, `docs/HID-KNOB.md`, `docs/MIC-RESEARCH.md`, `docs/DASHBOARD-UX.md`, `docs/REMOTE-DEBUG-DESIGN.md`.
- Docs must match the code. Build instructions that were not actually run must not be described as verified.
