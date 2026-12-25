## 17. Remote debug bridge

Design in `docs/REMOTE-DEBUG-DESIGN.md`. Server lives in the sibling repo `../cardeck-bridge` (MIT, Node/TS, WebSocket + MCP in one process; `.npmrc` pins the public registry).

- App coupling is limited to `DebugFileLog.tap` (log sequence + hook) and `BridgeCommands` (whitelisted commands calling public `SessionController` APIs). Extend the whitelist only in `BridgeCommands` with review; never arbitrary shell.
- The `.rd` package needs its own Shizuku and notification grants, and the overlay permission (Honor silently blocks install-confirm intents from background receivers unless SYSTEM_ALERT_WINDOW; foreground fallback InstallReceiver -> BridgeSetupActivity).
- Call `SessionController.disconnect` before reinstalling (frees virtual displays).
- Remote variant disables auto-dim (`ScreenDimmer.autoDimAllowed=false`); keep-awake and manual dim remain. Manifest enables `usesCleartextTraffic`.
- Delta updates (72-97% traffic saved): all header u64 values are big-endian (device `readLong`; LE plus a short header buffer caused silent fallback to full); any device-side check failure falls back to the full APK.
- Pitfalls (2026-10-21):
  1. Self-launched components must be `applicationId/absoluteClassName`; relative names expand against the applicationId and do not exist in `.rd` builds (black car screen, 0 fps).
  2. During a session the process network is bound to the car hotspot (no internet). `InternetRoute` (remote) tracks cellular and opens sockets/DNS on it (`Network.socketFactory`, `getAllByName`), but prefers the default network when it is VALIDATED.
  3. Dead WebSocket connections without FIN: 25 s ping + 75 s soTimeout.
  4. Handshake is device-driven: device sends hello (with pairing code) first, server answers welcome.
  5. The bridge's stdin must be a FIFO, not `/dev/null`, or MCP over stdio receives nothing (`~/bin/cardeck-debug-up.sh`).
- Honor PackageInstaller: `createSession` then `openSession` (session 0 throws); status receiver needs an intent-filter in the manifest (else broadcasts never arrive, sessions stay Active; `abandonStaleSessions` at startup); same versionCode installs report success without changing anything, so pushes must bump the version; a byte-identical APK installed via `adb install -r` also does not count. Use `DarkMessageDialog` for confirmations (overlays are ignored).
- During a session, `am start` without `--display 0` lands on the focused virtual display; launch phone-side activities with `--display 0`.
