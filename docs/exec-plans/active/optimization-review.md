# Optimisation review (2026-11-30)

A read-only review of the whole app (`app/src/main`, `:aap`): eight parallel reviewers by area, Android Lint and an
unreferenced-declaration scan. What was done since is under Status. Line numbers are as of commit 38d7f55 plus the
uncommitted ScreenDimmer change. Each item: impact / risk, location, problem, fix. "Unverified" = inferred from code,
not measured on a device.

Protocol wire bytes, timing windows and heartbeats (AGENTS.md §5, §8, §9) are out of scope: no item changes them.

## Status

- 2026-11-30: all P0 items fixed (not built yet). P3 partly done: View-era phone UI and its resources (72 resource
  files, 76 strings / colours in all locales), MainActivity dead UI state, the forget-network prompt, the dashboard
  split handle, composer / video leftovers, small protocol helpers, `WifiApproval`, `goToCarHome`. Still open in P3:
  the unreachable projection grant flow in MainActivity, `Iap2LinkPacket` (test-only), ADTS path, `AssistWindow`
  frame fields, Shizuku service stubs, ICCOA `inspect()`, AA `WirelessAutoStarter` / `TcpServer` LAN branch,
  `:aap` unused channels.
- 2026-12-01: all 12 P1 items done (not built yet): protocol chips (1), log panel batched and visibility-gated (2),
  light visibility-gated music tick (3), desktop reload only on change (4), deadline-driven iAP2 pacer (5), cluster-only
  frames paced at the alt fps (6), media metadata cache (7), pulse ring only while connecting + background at 10 fps on
  the Connect page (8), readiness re-read every 5 s (9), Recents wiggle stops after ~2.6 s (10), RFCOMM retry backoff
  with ACL nudge (11), cheaper ICCOA record handling + balanced scan (12; no ScanFilter, the name hint must keep working).
- 2026-12-01 P2 done: per-thread ChaCha20-Poly1305 reuse, pre-sized cipher frame joins, RTSP CSeq parsed once, hex
  dumps built only when logged, HID descriptor parsed once (event channel and tunnel), video drain timeout 50 ms,
  rounded-icon LRU cache, map density cached per display, one task dump when closing car apps (poll 400 ms),
  letterbox probe skipped for apps outside the landscape list, Google lane tree walk throttled, disclaimer tick
  stops at 0, dock poll 30 s, repeated iAP2 tx lines throttled, assistant dump pre-check, ringer / assistant probes
  built once in the Shizuku service. P2 still open: video / audio buffer reuse (copies per frame / packet), event
  reader offset buffers, KnobFocus ring bitmap, wallpaper decode cache, CarLife AES cipher cache, wake / Wi-Fi lock
  scope, `cmd wifi status` polling, `refreshShellState` batching, accessibility event types off outside sessions,
  event-driven mic / ringer watch, media callback pruning, single log timestamp. APK size: not started.

## P0: bugs and leaks found on the way

| # | Where | Problem | Fix |
|---|---|---|---|
| 1 | `airplay/AirPlayClient.kt:3200, 3282` | `responseHeads` stores every RTSP reply head by CSeq and never removes them (~3600/h from `/feedback` alone, 0.5-1 MB/h). Only two diagnostic logs read it. | Return the head with the queued response, or keep only the last N. |
| 2 | `airplay/AirPlayClient.kt:1630, 1737` | Two single-thread executors per client are never shut down; every round builds a new client, so each reconnect leaks two threads. | `shutdown()` in `release()` (not `close()`). |
| 3 | `launcher/DockActivity.kt:161` | `addDashboardListener` lambda never removed; each session leaks the destroyed Dock activity and keeps calling it. | Keep it in a field, remove in `onDestroy`. |
| 4 | `MainActivity.kt:2409` | `parseCarPlayDisplays` regex `CarPlay(Dock\|AppHi\|App\|Map)` misses `CarPlayMedia`: leftover media displays are never found or reset. | `CarPlay([A-Za-z]+)`. |
| 5 | `shizuku/Shizuku.kt:171-206` | `Shell.exec` timeout is not enforced: `readBytes()` blocks until EOF before `waitFor(timeout)`; a hung command blocks forever. stderr is drained and dropped on an extra Bg task. | Watchdog `destroy()` after the timeout; capture stderr into `Result` (helps "read back every write"). |
| 6 | `render/DualDisplayComposer.kt:1660, 1675, 1706` | Compose pacing uses `System.currentTimeMillis()`; a backwards clock step (NTP) makes `waitMs` huge and freezes the car picture. | `SystemClock.uptimeMillis()`. |
| 7 | `aa/AndroidAutoController.kt:130` | The adb bench localabstract server starts in release builds on every connect; any local app can reach an abstract socket. | Gate on `BuildConfig.DEBUG` or a developer toggle. |
| 8 | `SessionController.kt:2229-2238`, `audio/AudioProfileMemory.kt:94-132` | An exhausted audio profile for one head unit makes the next session call `clearAll()`, wiping every head unit's memory; the log still promises "video only next time". | Reset only that unit (`reset(ctx, identity)`), fix the log. |
| 9 | `audio/AudioSender.kt:696-699, 872-903` | The AAC self-check also runs on the PCM path: spawns a thread + AAC decoder fed raw PCM, logs a misleading line. | Gate on `codec == AAC_LC`. |
| 10 | `video/VideoSender.kt:569-571` | Missing codec config logs "dropping a frame" once per frame (30-60 lines/s) with no recovery; screen stays black. | Log once, request a keyframe / fall back. |
| 11 | `carlife/CarLifeDiscovery.kt:42-84` | `start()` right after `stop()` can leave two beacon loops; `stop()` before `responder` is assigned leaves UDP 8999 bound forever. | Join the old loop; assign the socket before the blocking receive. |

## P1: biggest steady-state cost (battery, heat, smoothness)

| # | Where | Problem | Fix | Risk |
|---|---|---|---|---|
| 1 | `SessionController.kt:777-783` | Every CarPlay connect (auto-connect included) also starts CarLife (2 RFCOMM servers incl. generic SPP, 6 TCP listeners on all interfaces, UDP beacon), ICCOA (unfiltered LOW_LATENCY BLE scan, rescans every 3 s) and AA (5 s bonded-device poll + SDP, adb server). Shares the radio with iAP2 RFCOMM and the Wi-Fi join (interference unverified). | Per-protocol enable switch (default off while experimental), or start them only when CarPlay makes no progress / the target is not a known CarPlay unit. **Needs your decision** (AGENTS §1 says they share one switch). | med |
| 2 | `MainActivity.kt:169-173, 2387-2393` | Every log line is posted to the main thread and does `ui.logText += line` (copies up to 44k chars, recomposes) for the whole session, even under the dim cover and with Diagnostics closed. | Only while the log panel is visible; otherwise mark dirty and render once on open; batch to ~4 Hz. `LogPanel` as a bounded `LazyColumn` instead of one 44k-char `Text`. | low |
| 3 | `launcher/GridActivity.kt:179-317` | The music-card tick runs every second all session (also behind a fullscreen app/map and when nothing plays): ~10 `findViewById`, `setImageBitmap`, new listeners → the desktop display redraws, so the composer encodes a frame every second. | Tick only when the dashboard is visible and playing / in a call; update only time + progress; set the bitmap only when it changed. | low |
| 4 | `GridActivity.onResume` → `reload()` (884-933) | Every return to the desktop rebinds up to 5 pages (re-inflates cells, rasterises icons on the main thread) and re-blurs the wallpaper (`invalidateBackdrop`). | Diff the page lists; invalidate the backdrop only when wallpaper / blur changed. | low |
| 5 | `transport/Iap2LinkChannel.kt:218-245, 352-379` | The iAP2 pacer wakes every 20 ms for the whole Bluetooth link life (≈180k wakeups/h); `nextDeadlineMillis()` allocates a list each tick. | Wait until the real deadline (cap 1 s when none), `notifyAll()` after `sendControl` / `sendFileTransfer` / `feed`. Deadlines unchanged. | low-med |
| 6 | `render/DualDisplayComposer.kt:1704, 1106/1639` | With the cluster (alt) screen on, any new map frame forces a full main-stream compose + encode at 60 fps even when the map is hidden; the alt surface also redraws when unchanged. | Separate alt-only path (update map texture + `renderAlt`, no main swap), alt cadence = alt fps, skip unchanged alt frames. | med |
| 7 | `media/MediaListenerService.kt:123-204` | The 1 Hz session poll calls `controller.metadata`, which parcels the album-art bitmap through binder/ashmem every second (size on the S24 unverified). Outside sessions every playback callback still runs a full refresh. | Poll only `playbackState`; take metadata from `onMetadataChanged` / token change (5 s safety re-poll); outside sessions mark dirty only. | low |
| 8 | `phone/PhoneScreens.kt:476-484, 941-971` | `HeroPlate` creates an infinite transition unconditionally (a frame every vsync, 120 Hz) even when the ring is not drawn; the ring is read in composition. `AnimatedBackground` redraws the screen at 20 fps on every tab and allocates brushes per frame. | Create the transition only while connecting, draw in `drawBehind`; cache brushes, run only on page 0 / stop after idle. | low |
| 9 | `MainActivity.kt:1301-1306, 1536-1634, 2128-2149` | The 1 s hero tick calls `ShizukuGate.state()` 3× (binder + permission), reads bonded devices 2×, reflection for the device name, even when idle. | Event-driven readiness (Shizuku listeners, BOND_STATE_CHANGED, resume); keep the tick only while connecting / connected. | low |
| 10 | `launcher/RecentAppsActivity.kt:60-72` | The edit-mode wiggle is an infinite animator per icon: redraws every vsync, so composer + encoder run at full rate while the page is open (defeats the 1 fps idle downshift). | Stop after a few cycles, or a static badge. **Design decision.** | low |
| 11 | `bt/Iap2BluetoothClient.kt:207-288` | With the car out of range the connect loop pages over RFCOMM every ~3 s + 3 profile binder queries forever. | After N minutes of failures back off to 15-30 s; wake immediately on the target's `ACL_CONNECTED`. | med |
| 12 | `iccoa/IccoaDiscovery.kt:136-232` | Unfiltered BLE scan: every advertisement from every nearby device builds hex strings on the main looper (tens-hundreds/s in traffic). | `ScanFilter`s for the ICCOA UUIDs (or compute the hint first and return early), `SCAN_MODE_BALANCED`. | low |

## P2: per-frame / per-packet work and repeated system calls

- **Crypto and buffers** (three reviewers found the same pattern): `AirPlayCrypto.chachaSeal/Open` builds a new `ChaCha20Poly1305` + params per call, used per video frame, per audio packet (~136/s), per control/event message and per mic packet. Reuse one cipher per direction, seal into reusable buffers (`VideoSender.kt:596-628`, `AudioSender.kt:705-932`, `CarMic.kt:76-132`, `ControlCipher.kt:40,62` `reduce{+}` is O(n²)). Optional: platform Conscrypt ChaCha20 (native) after a byte-compat test. Video makes 3 full-frame copies per frame; audio ~6 KB garbage per packet.
- **Event channel / touch path** (`AirPlayClient.kt:2733-2860`, `VirtualIap2Link.kt:914, 947`, `BinaryPlist.kt:291`): ~10-15 allocations per touch event (array `+=`, regex CSeq parse, hex string built and thrown away for every EA packet, plist trailer string). Offset buffers, parse once, build hex only when logged.
- **HID per report** (`SessionController.kt:3116-3166`): ~6 descriptor walks per touch report (60-120 Hz). Cache one classification per uuid. `VirtualIap2Link.kt:772` re-parses the descriptor per 0x6802 report.
- **Audio side polls**: mic watch every 400 ms calls `ringingApps()` (new shell context + reflection + audioserver binder) and `audioManager.mode`; assistant watch every 400-450 ms spawns `dumpsys window windows` and creates a package context per call (`assist/AssistOverlayController.kt:58-187`). Event-driven `registerAudioPlaybackCallback` / AppOps watchers, cache contexts and `Method`s.
- **Shell / dumpsys repeats**: `closeVehicleApps` up to ~20 full `dumpsys activity activities` (`VirtualLauncher.kt:2778-2799`; also 2394, 2461, 2550, 2762 lack `-t 3`); `applyMapDensity` 2-3 shells per map launch (cache per display); `LetterboxHintController.probe` dumps after every launch even for unlisted apps; `refreshShellState` runs 7 shells incl. full `dumpsys display` on every `onCreate` (`MainActivity.kt:2416-2517`); `cmd wifi status` polled every 0.5-5 s in several loops (`SessionController.kt:1458-3656`).
- **Bitmaps**: `AppIcons.rounded` rasterises on the main thread in every bind / lazy-list scroll (Grid, Dock, settings, phone `AppIcon`): add an LRU cache. `KnobFocus.redraw` allocates a target-sized ARGB bitmap (up to ~3.6 MB) per key press. Wallpaper decoded at full size separately by Grid, Dock and every Recents open. Phone wallpaper strip re-decodes ~16 thumbnails per tap. `AltScreenOutput` renders a new card bitmap per nav update even when unchanged.
- **Navigation reader**: `readGoogleLanes` walks the Maps tree (up to 400 nodes) before its throttle; the accessibility service receives content-change events from three map apps all day once enabled (`eventTypes = 0` while no car is subscribed).
- **Smaller wakeups**: `VideoSender` `dequeueOutputBuffer(10 ms)` → 100 ms; composer woken by inputs that are not drawn; CarLife timer 50 ms and 6 writer threads polling 500 ms; AA audio-idle thread 250 ms; `MediaListenerService` 5 s main-looper tick outside sessions; Dock 3 s refresh duplicated by its listener; disclaimer dialog recomposes 5×/s forever.
- **Logging volume**: `Iap2SenderSession.sendCsmFrame` and `VirtualIap2Link.sendRawCsmLocked` log every now-playing / route-guidance push (1-2k lines/h); `TouchRouter.kt:571` builds a diag string per touch event before its rate limit; every log line formatted twice (`SessionController.appendLog` + `DebugFileLog`).
- **Wake lock**: partial wake lock + Wi-Fi low-latency lock held from `startConnection`, including up to 5 min (or indefinitely) of waiting for the car (`service/CarPlayService.kt:35-53`).

## P3: dead code (verified by grep; safe to delete in one cleanup commit)

- **View-era phone UI** (phase 8 of the Compose plan): `ui/MorphUi.kt` (346 lines incl. `NavPillDrawable`), `ui/DriftBackgroundView.kt`, `ui/SignalWavesView.kt`, `ui/PanelWindow.kt`; layouts `dialog_disclaimer`, `dialog_message`, `dialog_target_picker`, `item_target_device`, `fragment_panel_display`, `fragment_panel_dock`; ~35 drawables, 8 colour lists, 2 anims and ~41 strings (all three locales). Lint UnusedResources: 54 new + 81 baselined. Unused Compose helpers `shapedIndication`, `SectionCard`, `VerticalGap`, `ConnectedCard`.
- **MainActivity**: UI state nothing renders (`deviceSubtitle`, `shizukuChip`, `audioTag`, `audioDesc`, `btnAudio`, `updateShizukuChip` still running every second), the unreachable projection grant flow (~120 lines), `scrollConsoleToBottom`, `HeroState` duplicating `HeroPhase`, Phase-0 bench log lines.
- **SessionController**: `promptForgetSavedNetworkIfAny`, `statusLine`, orphaned doc comments; `specifierDeepFallback` hand-builds a `connect-network` command instead of `WifiConnectCommand.build`. AGENTS §7 no longer matches the code (connect-network first, no forget prompt).
- **Dashboard split handle**: `dashHandleHit` (always false) and the `TouchRouter` handle branch, `DashSplitHandle` view, `previewDashSplit*`, `commitDashSplit*`, `dashSplitScreenPos`, `clampDashSplitStream`, `splitUsableLen`, `splitMainLen`, `PREF_KEY_DASH_SPLIT`, composer `tileEdgeOverride` + per-frame `dashSplitGeom` call. Keep `dashSplitGeom` / `clampDashSplitFraction`.
- **Render / video**: `lastPortraitTileDiag`, `launcherDashHint`, `composeFrame(fullRedraw)` parameter, `VideoSender.writeMessage`; stale comments (30 fps floor, 1 s IDR).
- **Protocol helpers**: `iap2/Iap2LinkPacket.kt` (test-only), `WIFI_CONFIG_WAIT_NANOS`, `Param.asString` (strips one NUL, the AGENTS §5 bug; keep one all-NUL helper), `CARPLAY_CTRL_TYPE`, `lastInviteAtMillis`, `dhcpServerAddress`, `AirPlayClient.fetchInfo` / `controlEncrypted` / `eventOtherLogged`, `VirtualIap2Link.sendLinkBytes` / `forceControlNegotiation`, `DuplexClosedException`, `InMemoryStreamPair` (move to test), link-generation callback chain (log-only).
- **Audio / call / assist**: ADTS wrapping path and `AudioTuning`, `AssistWindow` frame fields (mirror-crop leftover), `CarMicController.logged` / `Active.reason`, `AudioSender.thread` / `syncThread`, WeChat avatar diagnostics in `CallAvatar`.
- **Shizuku service**: `tap`, `swipe`, `pointerDown/Move/Up`, `diag` bodies (keep the AIDL slots as stubs), `ShizukuGate.guidanceOf` (test-only).
- **Experimental protocols**: CarLife `startAudio/stopAudio` (copy of `SystemAudioTap`), `ProtoWriter` unused encoders, `goToCarHome`, `onCar`; ICCOA `inspect()` (~70 lines); AA `WirelessAutoStarter` class body, `WifiApproval.kt`, `WirelessConnector.findHeadUnits` / `connect`, `CertificateStore` unused methods, `TcpServer` LAN branch (~50 lines); `:aap` unused channels (`NavigationStatusChannel` worth keeping if nav status is planned).

## APK size

- Release ships unminified (`isMinifyEnabled = false`): APK 33.5 MB, ~30 MB dex.
- `:aap` has 276 `.proto` files (5.8 MB of classes); only 160 are reachable from code. Deleting the other 116 (radio, GalVerification, media browser, ...) saves roughly 0.8-1 MB dex (estimate; aap tests import some radio types).
- R8 with `-dontobfuscate` + keep rules would save much more, but the app uses a lot of reflection (hidden APIs, AIDL): needs a careful keep list and a full device test.

## Suggested order

1. P0 fixes (small, independent).
2. P3 dead-code removal in one commit (no behaviour change, shrinks review surface).
3. P1 items 2-5, 7-9 (low risk, biggest felt gain); item 1 and 10 after your decision; 6, 11, 12 next.
4. P2 crypto/buffer reuse with byte-exact tests; then the shell/dumpsys and bitmap caches.
5. APK size (proto pruning, then R8 if wanted).
