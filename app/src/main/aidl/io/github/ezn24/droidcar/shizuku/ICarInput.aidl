// Shizuku UserService interface: runs in a resident shell process and injects touch events with millisecond latency.
// Compared with spawning `input` per event (~200-400ms), injectInputEvent talks to the system service directly.
package io.github.ezn24.droidcar.shizuku;

import android.view.Surface;

import android.os.ParcelFileDescriptor;

interface ICarInput {
    boolean tap(int displayId, int x, int y);
    boolean swipe(int displayId, int startX, int startY, int endX, int endY, int durationMs);

    // Continuous-drag primitive: one DOWN shared by the whole swipe, MOVE events injected one by one (real timestamps),
    // so the app-side velocity tracker computes correct fling inertia. Single pointer only.
    boolean pointerDown(int displayId, int x, int y);
    boolean pointerMove(int displayId, int x, int y);
    boolean pointerUp(int displayId, int x, int y);

    // Key injection (iDrive knob -> DPAD/confirm keys): same injectInputEvent path as touch;
    // KeyEvent carries targetDisplayId and goes straight to the virtual display, ms-level, never touches the phone display.
    // Returns false on failure (caller falls back to `input -d <id> keyevent <code>`).
    boolean keyEvent(int displayId, int keyCode);

    // Trusted virtual display (shell privilege): new tasks of third-party apps can land on it,
    // which fixes "tasks started from inside an app get redirected to the phone display" (AOSP security policy).
    // trusted=false: do not declare FLAG_TRUSTED, so the system cannot place third-party tasks on this display
    // (the dock display only hosts our own DockActivity; dropping trust stops other apps' tasks from escaping onto it).
    int createDisplay(String name, int width, int height, int dpi, in Surface surface, boolean trusted);
    boolean releaseDisplay(int displayId);

    // Resize a virtual display dynamically (creator only): the system dispatches the config change to the apps on it,
    // which relayout themselves. The map display's split <-> fullscreen switch uses this (task stays, state is kept).
    boolean resizeDisplay(int displayId, int width, int height, int dpi);

    // Hardware power of the physical main display (SurfaceControl.setDisplayPowerMode): false = power off (real screen-off),
    // true = power back on. The system logically stays awake (no lock, no Doze) and virtual displays keep rendering.
    // Same principle as scrcpy -S/--turn-screen-off; returns false on failure (ROM denied / display token unavailable).
    boolean setPhysicalScreenPower(boolean on);

    boolean ping();
    String diag();

    // True fake screen-off: power the built-in panel off/on at SurfaceControl level (POWER_MODE_OFF/NORMAL).
    // The system stays interactive (no sleep, no keyguard, virtual displays unaffected) while the panel is really off.
    // Needs ACCESS_SURFACE_FLINGER, which shell already holds (Honor Magic7 Pro measured granted=true).
    // Reflection chain SurfaceControl -> DisplayControl (token entry point migrated in newer systems), falling back level by level.
    boolean setScreenPower(boolean on);

    // PID of the service process: lets the app exclude itself when cleaning stale UserService processes other than the bound one
    // (virtual displays held by an old process cannot be released cross-process; killing the process is the only way, see CarInputClient).
    int pid();
    // System output only (REMOTE_SUBMIX); does not capture the microphone.
    ParcelFileDescriptor startAudioCapture(int sampleRate, int channels);
    void stopAudioCapture();

    // Whether a voice assistant is listening: checks whether the RECORD_AUDIO and RECORD_AUDIO_HOTWORD AppOps of the
    // Google app / Gemini are active (AppOpsManager.isOpActive; shell holds WATCH_APPOPS).
    // 2026-11-15 S24: the recording-config list does not show Gemini's HOTWORD recording, but these two ops are reliable.
    boolean isAssistantListening();

    // Car microphone injection (2026-11-17, see docs/MIC-RESEARCH.md): registers an AudioPolicy recording injection
    // (loopback + capture preset rule, needs MODIFY_AUDIO_ROUTING, which shell holds) and returns the pipe write end;
    // the app writes s16le mono PCM (sampleRate) into it, and meanwhile other apps' MIC / speech recognition / call recording
    // capture this audio. Pipe EOF (app died) or stopMicInjection unregisters it and restores the real microphone.
    ParcelFileDescriptor startMicInjection(int sampleRate);
    void stopMicInjection();

    // Apps currently recording (RECORD_AUDIO op active), "uid:package" comma-separated.
    // Maintained with AppOpsManager.startWatchingActive (shell holds WATCH_APPOPS); watching starts on the first call.
    String activeMicApps();

    // Remove a task completely (including the phone's Recents entry): IActivityTaskManager.removeTask, shell holds
    // REMOVE_TASKS. `am stack remove` only deletes the task and the Recents entry stays on the phone (2026-11-18 measured).
    // Returns the number of tasks removed.
    int removeTasks(in int[] taskIds);

    // Leave the virtual display and its tasks alive, with no compositor surface while disconnected.
    boolean detachDisplaySurface(int displayId);

    // Car call card fallback when the call notification has no CallStyle actions: 1 = answer the ringing call,
    // 2 = end the call, through ITelecomService (shell holds ANSWER_PHONE_CALLS / MODIFY_PHONE_STATE). Returns 1 on success.
    int callControl(int action);

    // VoIP far-end voice for the car: loopback capture of USAGE_VOICE_COMMUNICATION playback (taken off the phone
    // speaker), 16-bit mono PCM at sampleRate through the returned pipe. Closing the pipe stops it.
    ParcelFileDescriptor startCallCapture(int sampleRate);
    void stopCallCapture();

    // Apps (uid >= 10000) playing USAGE_NOTIFICATION_RINGTONE right now, comma-separated packages. WeChat rings without
    // any call notification while its screen is up (2026-11-22), so its ringtone is the only sign of the call. Shell
    // holds MODIFY_AUDIO_ROUTING, so AudioService reports real client uids to it.
    String ringingApps();

    // Multi-touch (appended, earlier transaction numbers unchanged): one touch stream per display, pointers keyed by
    // the head unit's contact slot. The first finger is a plain single-pointer stream (the proven path); a second finger
    // on the same display turns it into one multi-pointer stream (POINTER_DOWN / MOVE with all pointers / POINTER_UP),
    // which is what pinch-zoom recognizers need. x = y = 0 on touchUp keeps the pointer's last position.
    boolean touchDown(int slot, int displayId, int x, int y);
    boolean touchMove(int slot, int displayId, int x, int y);
    boolean touchUp(int slot, int displayId, int x, int y);

    // Lock-screen streaming (VirtualDeviceManager): the car's Bluetooth address, set before each session's displays
    // are created; empty = legacy displays only. closeVirtualDevice ends the session's virtual device (deferred while
    // a parked display is still on it).
    void setCompanionDevice(String btMac);
    boolean closeVirtualDevice();

    // Wake keys under the dim cover (appended): blocks until a volume key goes down on the phone, then returns its
    // KeyEvent code; 0 after timeoutMs, -1 when the reader cannot run. Read from `getevent` (shell is in the input group), because with the cover up
    // the focused window may be on a car display and key events never reach DroidCar. stopWakeKeyWatch ends the reader.
    int awaitWakeKey(int timeoutMs);
    void stopWakeKeyWatch();

    // Pocket guard under the dim cover (appended): locks the system gestures and bars (notification shade, quick
    // settings, home, recents, back) through IStatusBarService.disable as shell. Held until unlocked or [client] dies
    // (DroidCar crashed: the cover is gone, so the gestures must come back too). Returns false when the ROM refuses.
    boolean setSystemGesturesLocked(boolean locked, IBinder client);

    // Tasks on a display through ActivityTaskManager (one binder call instead of a whole `dumpsys activity activities`);
    // -1 when the hidden API is missing. Appended last: old transaction numbers stay.
    int taskCountOnDisplay(int displayId);

    // Visible root tasks on a display (RootTaskInfo.visible); -1 when the hidden API is missing. Appended last.
    int visibleTaskCountOnDisplay(int displayId);

    // Writes the phone's (default device) clipboard as shell (appended last). While DroidCar has activities on the car's
    // virtual-device displays, ClipboardService sends DroidCar's own writes to that device's clipboard whatever context
    // it uses, so nothing could be pasted on the phone while connected. Returns false when the hidden API refuses.
    boolean setPhoneClipboard(String label, String text);

    // Navigation voice on its own (appended last): loopback capture of USAGE_ASSISTANCE_NAVIGATION_GUIDANCE playback, which
    // also takes it out of the system capture and off the phone speaker, so Android Auto can play it on the car's
    // guidance channel (the car ducks music under it). 16-bit little-endian PCM; null when the AudioPolicy is refused.
    ParcelFileDescriptor startGuidanceCapture(int sampleRate, int channels);
    void stopGuidanceCapture();

    // A TCP connection to the car opened as shell (appended last): a VPN without bypass refuses our own socket on the car's
    // Wi-Fi (EPERM), while shell may bind and protect a socket from the VPN. networkHandle = Network.getNetworkHandle();
    // the connected socket comes back as a file descriptor, null on failure.
    ParcelFileDescriptor connectTcpOnNetwork(long networkHandle, String host, int port, int timeoutMs);

    // Bluetooth discoverability as shell (appended last): on for [seconds] unless renewed, off at once with on = false or when
    // [client] dies. Returns "ok ..." or the reason it was refused.
    String setDiscoverable(boolean on, int seconds, IBinder client);

    // Ends every touch still held (appended last) and returns how many there were. A finger whose UP never came used to
    // swallow all later taps, also in the next sessions, because this service outlives them.
    int releaseTouches();

    // Bluetooth capture (appended last): a system bug report made by `bugreportz` lies in the shell's own folder, and the
    // Bluetooth log itself is readable on some phones ("" = that one). Anything else is refused; null = not there.
    ParcelFileDescriptor openBluetoothReport(String path);
    void deleteBluetoothReport(String path);

    // Which microphone each recording app gets (appended last): "package source=1 device=25" joined by ", ". Device 25 = the
    // injected car microphone (REMOTE_SUBMIX), 15 = the phone's own.
    String recorderRoutes();

    // Takes back a pairing with [address] that is running or done and removes it from the phone (appended last): our call
    // to a car that had deleted the phone started a pairing from the phone, which an iDrive 6 keeps as a phone without
    // CarPlay. cancelBondProcess needs BLUETOOTH_PRIVILEGED. Returns what was done or why not.
    String forgetBond(String address);

    // Refresh rate the map and media displays request (appended last): the car's frame rate for this session, so a 60 fps
    // car gets a 60 Hz map (they were fixed at 30 Hz for heat and capped the map screen at 30 fps, user report 2026-12-10)
    void setSlowDisplayRefreshRate(float hz);

    // Independent of navigation and telephony. Close the returned reader to restore local routing.
    ParcelFileDescriptor startAssistantCapture(int sampleRate);
    void stopAssistantCapture();

    // Ids of the virtual displays this service process holds (appended last). The app cannot list private ones
    // (the dock) through its own DisplayManager, so its leftover cleanup asks here.
    int[] heldDisplays();

    // Why the service refused something: its uid and its last internal log lines (appended last). They only went to a
    // file on the phone that no exported log contains.
    String recentLog();

    // A phone (PSTN) call's own audio, s16le mono (appended last): the far end to read, and a pipe whose audio the other
    // side hears instead of the phone's microphone. null unless the phone is in such a call (MODE_IN_CALL) and allows it.
    // Ended by stopCallCapture / stopMicInjection or by closing the pipe.
    ParcelFileDescriptor startPhoneCallDownlink(int sampleRate);
    ParcelFileDescriptor startPhoneCallUplink(int sampleRate);

    // Only these apps' media / game sound goes to the car, the rest stays on the phone speaker (appended last); null =
    // the phone's whole output as before. Applied at once to a running system audio capture.
    void setCarAudioApps(in int[] uids);
    // Apps that will probably play on the phone: kept on its speaker before they start (see setCarAudioApps).
    void setPhoneAudioApps(in int[] uids);
    // Ringtones and alarms taken out of the phone's output, s16le (appended last): played by the car only, not by the
    // phone speaker as well. Ended by the stop call or by closing the pipe.
    ParcelFileDescriptor startRingtoneCapture(int sampleRate, int channels);
    void stopRingtoneCapture();
    // Notification sounds join the navigation voice from the next startGuidanceCapture on.
    void setNotificationsWithGuidance(boolean enabled);
    // Everything these apps play joins the navigation voice from the next startGuidanceCapture on (appended last).
    void setNavigationApps(in int[] uids);
}
