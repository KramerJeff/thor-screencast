# Thor Screencast — Design

Date: 2026-12-02

## Intent

The user plays games on an AYN Thor (dual-screen Android handheld) and wants to see the Thor's **top screen** on a TV through an Amazon **Fire TV**, while still holding and playing on the Thor. Low lag is the top priority because the user watches the TV while their hands are on the Thor's controls.

## Goals

- Stream the Thor's top screen to a Fire TV over home Wi-Fi with lag low enough to play games (target: under 100 ms glass-to-glass on decent Wi-Fi).
- Stream game audio to the TV, in sync with the picture.
- Fire TV is found automatically on the network. No typing IP addresses in the normal path.
- Simple to use: open the Thor app, pick the TV, grant capture permission, play.

## Non-goals

- Streaming the bottom screen.
- Sending controller input from the TV side back to the Thor.
- Recording, streaming to the internet, or multiple TVs at once.
- Using Fire TV's built-in Miracast / Display Mirroring, or Chromecast.
- Publishing to app stores.

## Anti-goals (failure even if it technically works)

- Lag that makes games feel unplayable (over ~150 ms).
- Audio drifting noticeably out of sync with video over a long session.
- Buffering that grows over time instead of dropping stale frames.
- Accounts, cloud services, ads, or anything leaving the local network.

## Constraints

- AYN Thor runs Android 13 (API 33). Its top screen is `Display.DEFAULT_DISPLAY` (1920x1080 AMOLED). The bottom screen is a secondary display and is not captured.
- Target Fire TV: **Hisense 50U6HF** (2022 Fire TV smart TV, Fire OS 7 = Android 9 / API 28, MediaTek SoC). `KEY_LOW_LATENCY` (API 30) is not available, so decoder latency relies on immediate rendering plus MediaTek vendor low-latency keys where they exist. Receiver `minSdk` 25 so it also runs on other Fire TVs, but only the 50U6HF is a target.
- No device access during the build. Done means: all tests pass, both APKs build, and the user gets a hardware test checklist. Tuning happens later on the user's devices.
- Android blocks third-party apps from starting Miracast, so a sideloaded receiver app on the Fire TV is required.
- Screen capture uses `MediaProjection`, which needs user consent each session and a foreground service of type `mediaProjection`.
- Audio capture uses `AudioPlaybackCaptureConfiguration` (API 29+). Apps that opt out of capture will be silent on the TV. This is acceptable.
- Development machine is Windows with the Android SDK installed. No JDK on PATH; use Android Studio's bundled JBR or install a JDK 17.
- Project rules (from the user's CLAUDE.md): work on a feature branch, never `main`; all git operations done by a Sonnet subagent; test-driven development; no code comments.

## Approaches considered

1. **Sender app on Thor + receiver app on Fire TV, direct stream over LAN. (Chosen.)** Hardware H.264 encode on the Thor, hardware decode on the Fire TV in low-latency mode. ~50–100 ms lag. Cost: one-time sideload on the Fire TV.
2. **Sender app only; Fire TV watches in its web browser.** No Fire TV install, but browser playback buffering adds 200–500 ms. Rejected: works against the gaming use case.
3. **Existing third-party mirroring apps.** Most rely on Miracast (blocked) or add lag and ads. Rejected, and not a build.

The user picked approach 1.

## Design

### Project layout

One Gradle multi-module Kotlin project:

- `:protocol` — pure Kotlin/JVM library. Wire format, framing, settings, session state machines, frame-drop policy. All unit-tested on the JVM.
- `:sender` — Android phone app for the Thor (`minSdk` 33, `targetSdk` 34).
- `:receiver` — Android TV app for the Fire TV (`minSdk` 25), with a leanback launcher entry and banner so it shows on the Fire TV home screen.

### Discovery

- Receiver advertises an NSD (mDNS) service `_thorcast._tcp` with the TV's device name while its main screen is open.
- Sender browses for that service and lists found TVs. User taps one to connect.
- Fallback: a "Connect by IP" option in the sender for networks that block mDNS.

### Connection and wire format

- Single TCP connection from sender to receiver, `TCP_NODELAY` on.
- Handshake: sender sends a hello with protocol version, video width/height, codec, audio format. Receiver replies accept/reject.
- After handshake, length-prefixed packets: `type (video config | video frame | audio chunk | ping | bye)`, `timestamp µs`, `flags (keyframe)`, `length`, `payload`.
- Ping/pong once per second to measure round-trip and detect a dead connection (timeout 3 s).

### Video path (sender)

- `MediaProjection` → `VirtualDisplay` → input `Surface` of a `MediaCodec` H.264 encoder.
- Defaults: 1920x1080, 60 fps, 12 Mbps CBR. Settings: resolution 1080p / 720p, bitrate 4–20 Mbps.
- Low-latency encoder settings where supported: `KEY_LATENCY` 0, `KEY_PRIORITY` 0 (realtime), keyframe interval 2 s, `KEY_REPEAT_PREVIOUS_FRAME_AFTER` so static screens still send frames.
- Request a keyframe on new connection and when the receiver asks (after it drops frames).
- Sender-side drop: if the network can't keep up and unsent video builds up on the Thor, drop queued frames up to the next keyframe and request a new keyframe. Audio is dropped the same way past ~100 ms of backlog. (Builder's call.)
- Rotation: capture uses the top display's current size. If it changes (rotation), restart the encoder at the new size and send a new video config; the receiver reconfigures its decoder. (Builder's call.)

### Video path (receiver)

- `MediaCodec` H.264 decoder rendering to a full-screen `SurfaceView`.
- `KEY_LOW_LATENCY` 1 on API 30+ when the decoder supports it. On older MediaTek decoders, also set known MediaTek vendor low-latency format keys; unknown keys are ignored by the codec, so setting them is safe. (Builder's call.)
- Render each output buffer immediately (no timestamp scheduling).
- Drop policy: if more than a small backlog of undecoded frames builds up (e.g., > 3), drop until the next keyframe and ask the sender for one. Lag must never grow over time.
- Keep the screen on while streaming. Letterbox if the aspect ratio differs from the TV.

### Audio path

- Sender captures with `AudioPlaybackCaptureConfiguration` matching `USAGE_GAME`, `USAGE_MEDIA`, `USAGE_UNKNOWN`. Needs `RECORD_AUDIO` permission.
- Send raw PCM, 48 kHz stereo 16-bit (~1.5 Mbps). No audio codec, to avoid encode/decode delay.
- Receiver plays through `AudioTrack` with a small buffer (low-latency performance mode where available).
- Sync policy: audio and video are both played as soon as they arrive; if the audio buffer backlog exceeds ~100 ms, drop audio to catch up.
- Thor speaker: captured audio still plays on the Thor. No mute toggle in this version, since it can't be verified without the device. README tells the user to lower the Thor's volume and reports whether that also silences the TV. (Builder's call; revisit after device testing.)

### Sender UI

- Main screen: list of found TVs, "Connect by IP", settings (resolution, bitrate, audio on/off).
- While casting: status (connected TV, measured round-trip), Stop button. A persistent notification with a Stop action.
- Casting continues while the user is in a game (foreground service).

### Receiver UI

- Waiting screen: "Waiting for Thor…" with the TV name and IP address shown.
- On connect: full-screen video. On disconnect: back to the waiting screen.
- D-pad Back stops the stream.

### Error handling

- Capture permission denied → stay on main screen with a message.
- Connection lost → sender stops casting and shows a message; receiver returns to waiting screen.
- Encoder or decoder failure → stop cleanly with a message, never crash.

### Testing

- TDD on `:protocol`: packet encode/decode round trips, handshake, malformed/truncated input, settings → encoder config mapping, sender and receiver session state machines, frame-drop and audio-backlog policies.
- Android modules: unit tests for view-model/state logic with fakes for codec, network, and NSD.
- Hardware paths (capture, encode, decode, audio) verified manually on the real Thor and Fire TV.
- Final check: all unit tests pass and both APKs build. Hardware test checklist in the README for the user to run (install, discovery, picture, audio, lag estimate, 30-minute drift check, rotation, disconnect).

### Deliverables

- `sender-debug.apk` and `receiver-debug.apk`.
- README with: how to sideload the receiver on Fire TV (Developer Options → install unknown apps, via Downloader app or `adb`), how to use, known limits.

## Left to the builder

- Exact package names, module internals, threading model.
- UI styling (keep it plain and readable at TV distance).
- Exact backlog thresholds, tuned on device.
- Whether to use Jetpack Compose or Views (Compose for TV support on Fire OS 6 is weaker; Views is fine for the receiver).
