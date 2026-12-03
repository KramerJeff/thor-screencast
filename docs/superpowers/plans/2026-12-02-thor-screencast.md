# Thor Screencast Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Two Android apps that stream the AYN Thor's top screen and game audio to a Hisense 50U6HF Fire TV over Wi-Fi with gaming-grade latency.

**Architecture:** A pure Kotlin/JVM `:protocol` module holds every piece of logic that can be tested without a device: wire format, settings, codec format keys, handshake, heartbeat, session state machines and drop policies. `:sender` (Thor) and `:receiver` (Fire TV) are thin Android shells that wire `MediaProjection`/`MediaCodec`/`AudioRecord`/`AudioTrack`/`NsdManager`/sockets to that logic.

**Tech Stack:** Kotlin, Gradle 9.4.1 wrapper, Android Gradle Plugin 9.x, Android Views (no Compose), JUnit via `kotlin("test")`.

**Spec:** `docs/superpowers/specs/2026-12-02-thor-screencast-design.md`

## Global Constraints

- All git operations (init, branch, add, commit) are done by a Sonnet subagent. Never commit to `main`; work on branch `feature/thor-screencast`.
- Test-driven: every `:protocol` behavior gets its failing test first.
- No code comments anywhere.
- `JAVA_HOME` = `C:\Program Files\Android\Android Studio\jbr` (JDK 25). Android SDK at `%LOCALAPPDATA%\Android\Sdk`, platform `android-37.0`, build-tools `36.0.0`.
- Gradle wrapper 9.4.1 (already cached at `~/.gradle/wrapper/dists/gradle-9.4.1-bin`). Use the newest AGP 9.x that runs on Gradle 9.4.1; if it demands a newer Gradle, step the AGP version down rather than up the wrapper. AGP 9 has built-in Kotlin; do not add `org.jetbrains.kotlin.android`.
- `:sender`: `minSdk 33`, `targetSdk 34`, `compileSdk 37`, applicationId `com.thorcast.sender`.
- `:receiver`: `minSdk 25`, `targetSdk 34`, `compileSdk 37`, applicationId `com.thorcast.receiver`, leanback launcher + banner, `android.software.leanback` and `android.hardware.touchscreen` both `required="false"`.
- `:protocol` package `com.thorcast.protocol`, JVM target 17.
- NSD service type `_thorcast._tcp`. Receiver TCP port fixed at `47800`.
- Video: H.264, defaults 1920x1080, 60 fps, 12 Mbps CBR, keyframe interval 2 s. Bitrate range 4–20 Mbps. Resolutions 1080p / 720p.
- Audio: raw PCM 48 000 Hz, stereo, 16-bit. Max audio backlog 100 ms.
- Heartbeat: ping every 1 s, connection dead after 3 s with no pong/packet.
- Max packet payload 8 MiB.

## Review Focus

1. A second Thor (or the same Thor reconnecting) connects while the TV is already streaming → receiver replies `HelloAck(false, "busy")` and keeps the current stream. Test in Task 4.
2. Wi-Fi drops mid-stream → both sides notice within 3 s and return to idle/waiting without user action. Test in Task 4.
3. Garbage or truncated bytes on port 47800 (port scanner, other app) → `ProtocolException`, receiver closes that socket and stays on the waiting screen. Test in Task 2.
4. Audio unavailable (RECORD_AUDIO denied or audio off in settings) → video still streams, hello carries `audioChannels = 0`, receiver creates no `AudioTrack`. Test in Task 4.
5. User stops capture from the Android system UI (projection `onStop`) → sender sends `Bye`, service stops, receiver goes back to waiting. Test in Task 4 (`SenderSession` on `CaptureStopped`).

---

### Task 0: Repository and branch (Sonnet subagent)

- [ ] **Step 1:** In `C:\Users\jeffk\projects\thor-screencast`: `git init -b main`, add `.gitignore` (Gradle/Android: `.gradle/`, `build/`, `local.properties`, `.idea/`, `*.iml`, `captures/`, `.kotlin/`), commit `chore: initial commit` on `main`.
- [ ] **Step 2:** `git checkout -b feature/thor-screencast`, commit `docs/` (spec and this plan) as `docs: add design and plan`.
- [ ] **Step 3:** `git status` shows clean tree on `feature/thor-screencast`.

### Task 1: Gradle skeleton

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `local.properties` (`sdk.dir`), wrapper files
- Create: `protocol/build.gradle.kts`, `sender/build.gradle.kts`, `receiver/build.gradle.kts`, each app's minimal `AndroidManifest.xml` and an empty launcher `MainActivity`
- Test: `protocol/src/test/kotlin/com/thorcast/protocol/SmokeTest.kt`

- [ ] **Step 1:** Generate the wrapper with the cached distribution: `~/.gradle/wrapper/dists/gradle-9.4.1-bin/*/gradle-9.4.1/bin/gradle wrapper --gradle-version 9.4.1`.
- [ ] **Step 2:** Write `SmokeTest` asserting `ProtocolInfo.VERSION == 1`. Run `./gradlew :protocol:test` → FAIL (unresolved `ProtocolInfo`).
- [ ] **Step 3:** Add `object ProtocolInfo { const val VERSION = 1; const val SERVICE_TYPE = "_thorcast._tcp"; const val PORT = 47800 }` in `protocol/src/main/kotlin/com/thorcast/protocol/ProtocolInfo.kt`.
- [ ] **Step 4:** `./gradlew :protocol:test :sender:assembleDebug :receiver:assembleDebug` → BUILD SUCCESSFUL.
- [ ] **Step 5:** Commit (Sonnet subagent): `build: gradle skeleton with protocol, sender, receiver`.

### Task 2: Packet wire format

**Files:**
- Create: `protocol/src/main/kotlin/com/thorcast/protocol/Packet.kt`, `PacketCodec.kt`
- Test: `protocol/src/test/kotlin/com/thorcast/protocol/PacketCodecTest.kt`

**Interfaces:**
- Produces:
  - `sealed interface Packet` with: `Hello(version: Int, width: Int, height: Int, audioSampleRate: Int, audioChannels: Int, deviceName: String)`, `HelloAck(accepted: Boolean, reason: String)`, `VideoConfig(width: Int, height: Int, csd: ByteArray)`, `VideoFrame(ptsUs: Long, keyframe: Boolean, data: ByteArray)`, `AudioChunk(ptsUs: Long, data: ByteArray)`, `Ping(sentAtMs: Long)`, `Pong(sentAtMs: Long)`, `object KeyframeRequest`, `object Bye`. ByteArray-carrying classes override `equals`/`hashCode` with `contentEquals`.
  - `class ProtocolException(message: String) : IOException(message)`
  - `object PacketCodec { fun write(out: DataOutputStream, packet: Packet); fun read(input: DataInputStream): Packet }`
- Wire: `type: Byte`, `length: Int` (body bytes), body. Unknown type, negative length or length > 8 MiB → `ProtocolException`. Stream ends mid-packet → `ProtocolException`. Clean EOF before a header → `EOFException`.

- [ ] **Step 1: Write failing tests**
  - `roundTripsEveryPacketType`: for each sample packet, `read(write(p)) == p`.
  - `rejectsUnknownType`: bytes `[0x7F, 0,0,0,0]` → `assertFailsWith<ProtocolException>`.
  - `rejectsOversizedLength`: valid type, length `8 * 1024 * 1024 + 1` → `ProtocolException`.
  - `rejectsNegativeLength`: length `-1` → `ProtocolException`.
  - `rejectsTruncatedBody`: header says 100, 10 bytes follow → `ProtocolException`.
  - `cleanEofBeforeHeaderIsEof`: empty stream → `assertFailsWith<EOFException>`.
  - `rejectsGarbage`: 64 bytes of `"GET / HTTP/1.1\r\n..."` → `ProtocolException`.
- [ ] **Step 2:** `./gradlew :protocol:test --tests "*PacketCodecTest"` → FAIL (unresolved references).
- [ ] **Step 3:** Implement `Packet.kt`, `PacketCodec.kt`. Strings are UTF-8 with an `Int` length prefix.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit (Sonnet subagent): `feat(protocol): packet wire format`.

### Task 3: Settings, endpoints, codec format keys

**Files:**
- Create: `protocol/src/main/kotlin/com/thorcast/protocol/StreamSettings.kt`, `Endpoint.kt`, `CodecFormats.kt`
- Test: `StreamSettingsTest.kt`, `EndpointTest.kt`, `CodecFormatsTest.kt`

**Interfaces:**
- Produces:
  - `enum class Resolution(val shortSide: Int) { P1080(1080), P720(720) }`
  - `data class StreamSettings(val resolution: Resolution = P1080, val bitrateMbps: Int = 12, val fps: Int = 60, val audioEnabled: Boolean = true)`; `init` clamps nothing, instead `fun StreamSettings.validated(): StreamSettings` coerces bitrate into 4..20.
  - `data class VideoSize(val width: Int, val height: Int)`
  - `fun encodeSize(displayWidth: Int, displayHeight: Int, resolution: Resolution): VideoSize` — scale so the short side equals `min(resolution.shortSide, display short side)`, keep aspect, round both to even, keep orientation.
  - `data class Endpoint(val host: String, val port: Int = ProtocolInfo.PORT)`; `fun parseEndpoint(text: String): Endpoint?`
  - `object CodecFormats { const val MIME = "video/avc"; fun encoderKeys(settings: StreamSettings): Map<String, Int>; fun decoderKeys(sdkInt: Int): Map<String, Int> }`

- [ ] **Step 1: Write failing tests**
  - `encodeSize(1920,1080,P1080) == VideoSize(1920,1080)`; `(1920,1080,P720) == (1280,720)`; portrait `(1080,1920,P720) == (720,1280)`; smaller display `(1280,720,P1080) == (1280,720)`; odd result rounds even: `(2400,1080,P720) == (1600,720)`.
  - `StreamSettings(bitrateMbps = 50).validated().bitrateMbps == 20`; `2 → 4`; default bitrate 12, fps 60.
  - `parseEndpoint("192.168.1.20") == Endpoint("192.168.1.20", 47800)`; `"192.168.1.20:5000"` port 5000; `"  10.0.0.5 "` trimmed; `""`, `"abc:def"`, `"1.2.3.4:70000"`, `"1.2.3.4:0"` → `null`.
  - `encoderKeys(default)` contains `"bitrate" to 12_000_000`, `"frame-rate" to 60`, `"i-frame-interval" to 2`, `"bitrate-mode" to 2` (CBR), `"latency" to 0`, `"priority" to 0`, `"repeat-previous-frame-after"` > 0 (value in µs, `1_000_000 / fps`).
  - `decoderKeys(28)` contains `"vdec-lowlatency" to 1` and `"vendor.low-latency.enable" to 1`, and does **not** contain `"low-latency"`; `decoderKeys(30)` also contains `"low-latency" to 1`; both contain `"priority" to 0`.
- [ ] **Step 2:** `./gradlew :protocol:test` → FAIL.
- [ ] **Step 3:** Implement the three files.
- [ ] **Step 4:** `./gradlew :protocol:test` → PASS.
- [ ] **Step 5:** Commit (Sonnet subagent): `feat(protocol): settings, endpoints, codec keys`.

### Task 4: Handshake, heartbeat, session state machines

**Files:**
- Create: `protocol/src/main/kotlin/com/thorcast/protocol/Handshake.kt`, `Heartbeat.kt`, `ReceiverSession.kt`, `SenderSession.kt`
- Test: `HandshakeTest.kt`, `HeartbeatTest.kt`, `ReceiverSessionTest.kt`, `SenderSessionTest.kt`

**Interfaces:**
- Produces:
  - `object Handshake { fun hello(size: VideoSize, audio: Boolean, deviceName: String): Packet.Hello; fun answer(hello: Packet.Hello, busy: Boolean): Packet.HelloAck }` — audio off → `audioSampleRate = 0, audioChannels = 0`; on → `48000, 2`. `answer`: version mismatch → `HelloAck(false, "version")`; busy → `HelloAck(false, "busy")`; width/height ≤ 0 → `HelloAck(false, "size")`; else `HelloAck(true, "")`.
  - `class Heartbeat(private val timeoutMs: Long = 3000, private val intervalMs: Long = 1000) { fun onSent(nowMs: Long); fun onReceived(nowMs: Long); fun shouldPing(nowMs: Long): Boolean; fun isDead(nowMs: Long): Boolean; fun onPong(pong: Packet.Pong, nowMs: Long): Long }` (`onPong` returns RTT ms and counts as received).
  - `sealed interface ReceiverState { object Waiting; data class Streaming(val peer: String, val hello: Packet.Hello) }` and `class ReceiverSession { val state: ReceiverState; fun onHello(peer: String, hello: Packet.Hello): Packet.HelloAck; fun onEnded(peer: String) }` — `onEnded` from a non-current peer is ignored.
  - `sealed interface SenderState { object Idle; data class Connecting(val endpoint: Endpoint); data class Streaming(val endpoint: Endpoint, val rttMs: Long); data class Stopped(val reason: StopReason) }`, `enum class StopReason { USER, REJECTED_BUSY, REJECTED_VERSION, CONNECTION_LOST, CAPTURE_STOPPED, CODEC_ERROR, PERMISSION_DENIED }`, `class SenderSession { val state: SenderState; fun connect(endpoint: Endpoint); fun onAck(ack: Packet.HelloAck); fun onRtt(ms: Long); fun stop(reason: StopReason) }`.

- [ ] **Step 1: Write failing tests**
  - Handshake: audio off → channels 0; matching hello → accepted; `version = 2` → reason `"version"`; busy → reason `"busy"`; width 0 → reason `"size"`.
  - Heartbeat: fresh at t=0, `isDead(2999) == false`, `isDead(3000) == true`; `onReceived(2500)` then `isDead(5000) == false`; `shouldPing` true after 1000 ms since last `onSent`; `onPong(Pong(100), 140) == 40`.
  - ReceiverSession: first hello accepted → `Streaming`; second hello from other peer → `HelloAck(false,"busy")`, state still first peer; `onEnded(other)` ignored; `onEnded(current)` → `Waiting`; after that a new hello is accepted.
  - SenderSession: `connect` → `Connecting`; accepted ack → `Streaming(rtt 0)`; `onRtt(35)` updates; ack `"busy"` → `Stopped(REJECTED_BUSY)`; `"version"` → `Stopped(REJECTED_VERSION)`; `stop(CAPTURE_STOPPED)` from `Streaming` → `Stopped(CAPTURE_STOPPED)`; `onRtt` while `Stopped` changes nothing; `connect` from `Stopped` → `Connecting`.
- [ ] **Step 2:** `./gradlew :protocol:test` → FAIL.
- [ ] **Step 3:** Implement the four files.
- [ ] **Step 4:** `./gradlew :protocol:test` → PASS.
- [ ] **Step 5:** Commit (Sonnet subagent): `feat(protocol): handshake, heartbeat, sessions`.

### Task 5: Drop policies

**Files:**
- Create: `protocol/src/main/kotlin/com/thorcast/protocol/SendQueue.kt`, `FrameGate.kt`, `AudioBacklog.kt`
- Test: `SendQueueTest.kt`, `FrameGateTest.kt`, `AudioBacklogTest.kt`

**Interfaces:**
- Produces:
  - `class SendQueue(maxVideoFrames: Int = 3, maxAudioMs: Int = 100, bytesPerMs: Int = 192) { fun offer(packet: Packet): Boolean; fun take(timeoutMs: Long): Packet?; val needsKeyframe: Boolean; fun clearKeyframeNeed(); fun close() }` — thread-safe. Control packets (everything except `VideoFrame`/`AudioChunk`) are never dropped and jump ahead of media. When queued video frames would exceed `maxVideoFrames`, drop every queued video frame, set `needsKeyframe`, and reject non-keyframe video until a keyframe is offered. When queued audio exceeds `maxAudioMs` (bytes / `bytesPerMs`), drop oldest audio chunks until under. `take` returns `null` on timeout or after `close`.
  - `class FrameGate(maxBacklog: Int = 3) { fun onFrame(frame: Packet.VideoFrame, pendingInDecoder: Int): GateDecision }`, `enum class GateDecision { DECODE, DROP, DROP_AND_REQUEST_KEYFRAME }` — when `pendingInDecoder > maxBacklog`, return `DROP_AND_REQUEST_KEYFRAME` once and `DROP` for following non-keyframes; a keyframe always returns `DECODE` and resets.
  - `class AudioBacklog(maxMs: Int = 100, bytesPerMs: Int = 192) { fun shouldDrop(queuedBytes: Int): Boolean }`.

- [ ] **Step 1: Write failing tests**
  - SendQueue: 3 frames queued then a 4th non-key → queue has no video, `needsKeyframe == true`, further non-key `offer` returns false, keyframe accepted and next `take` returns it; `Bye` offered after media is returned first; 120 ms of audio (`23_040` bytes in 10 ms chunks of 1920 bytes) → queued audio ≤ 100 ms and the oldest are the ones gone; `take(10)` on empty returns null; `close()` makes `take` return null immediately.
  - FrameGate: `pending 0` → DECODE; `pending 4` non-key → DROP_AND_REQUEST_KEYFRAME, next non-key (pending 0) → DROP, keyframe → DECODE, then non-key → DECODE.
  - AudioBacklog: `shouldDrop(19_200) == false`, `shouldDrop(19_201) == true`.
- [ ] **Step 2:** `./gradlew :protocol:test` → FAIL.
- [ ] **Step 3:** Implement. `SendQueue` uses one lock + condition over two `ArrayDeque`s (control, media).
- [ ] **Step 4:** `./gradlew :protocol:test` → PASS.
- [ ] **Step 5:** Commit (Sonnet subagent): `feat(protocol): sender and receiver drop policies`.

### Task 6: Receiver app (Fire TV)

**Files (all under `receiver/src/main/`):**
- `AndroidManifest.xml`: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `WAKE_LOCK`; `MainActivity` with `LEANBACK_LAUNCHER` and `LAUNCHER` categories, `android:banner="@drawable/banner"`, landscape.
- `kotlin/com/thorcast/receiver/MainActivity.kt` — waiting screen (TV name, IP, port) ↔ full-screen `SurfaceView`; keep-screen-on while streaming; Back stops the stream; `SurfaceView` sized to the video's aspect ratio inside a black full-screen container (letterbox), resized on each `VideoConfig`.
- `.../ServiceAdvertiser.kt` — `NsdManager.registerService` with `ProtocolInfo.SERVICE_TYPE`, name = `Settings.Global.DEVICE_NAME` or `Build.MODEL`, port 47800; registered in `onStart`, unregistered in `onStop`.
- `.../StreamServer.kt` — `ServerSocket(47800)` accept loop on a thread; per connection: `PacketCodec.read` loop, routes `Hello` through `ReceiverSession`, answers with `HelloAck`; replies `Pong` to `Ping`; `Heartbeat` on a scheduled check; any `IOException`/`ProtocolException` closes that socket and calls `onEnded(peer)`. Rejected connections are closed after sending the ack.
- `.../VideoDecoder.kt` — `MediaCodec.createDecoderByType(CodecFormats.MIME)`, configured from `VideoConfig` (`csd-0`/`csd-1` split from `csd`, or passed as one `csd-0` buffer) plus `CodecFormats.decoderKeys(Build.VERSION.SDK_INT)`; queues input via `FrameGate`; output released with `render = true` immediately; reconfigures on a new `VideoConfig`; `DROP_AND_REQUEST_KEYFRAME` sends `KeyframeRequest` back.
- `.../AudioPlayer.kt` — created only when `hello.audioChannels > 0`; `AudioTrack` 48 kHz stereo PCM16, smallest valid buffer, `PERFORMANCE_MODE_LOW_LATENCY` on API 26+; drops chunks when `AudioBacklog.shouldDrop` says so (queued bytes estimated from written frames minus `playbackHeadPosition`).
- `res/drawable/banner.xml` (320x180 vector with app name), `res/layout/activity_main.xml`, `res/values/strings.xml`.

- [ ] **Step 1:** Implement the files above.
- [ ] **Step 2:** `./gradlew :receiver:assembleDebug :receiver:lintDebug` → BUILD SUCCESSFUL, no lint errors.
- [ ] **Step 3:** `aapt2 dump badging receiver/build/outputs/apk/debug/receiver-debug.apk` shows `leanback-launchable-activity` and `sdkVersion:'25'`.
- [ ] **Step 4:** Commit (Sonnet subagent): `feat(receiver): fire tv receiver app`.

### Task 7: Sender app (Thor)

**Files (all under `sender/src/main/`):**
- `AndroidManifest.xml`: `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`; `CastService` with `foregroundServiceType="mediaProjection"`.
- `kotlin/com/thorcast/sender/MainActivity.kt` — list of found TVs, "Connect by IP" dialog (`parseEndpoint`, error toast on `null`), settings (resolution radio, bitrate slider 4–20, audio switch) saved in `SharedPreferences`; requests `RECORD_AUDIO` and `POST_NOTIFICATIONS`, then `MediaProjectionManager.createScreenCaptureIntent()`; casting view shows TV name, RTT, Stop button. Permission denied for capture → message, stays on list.
- `.../TvDiscovery.kt` — `NsdManager.discoverServices(SERVICE_TYPE)`, resolves each to `Endpoint`, exposes a list via callback; handles one resolve at a time (API 33 restriction).
- `.../CastService.kt` — starts foreground with notification (Stop action), gets projection, owns `SenderSession`, `ScreenEncoder`, `AudioCapturer`, `StreamClient`. Registers `MediaProjection.Callback.onStop` → `stop(CAPTURE_STOPPED)`. Registers `DisplayManager.DisplayListener` on `DEFAULT_DISPLAY`: size change → restart encoder via `encodeSize`, resize `VirtualDisplay`, send new `VideoConfig`. Broadcasts `SenderState` to the activity.
- `.../ScreenEncoder.kt` — `MediaCodec` encoder from `CodecFormats.encoderKeys(settings)` (+ `KEY_COLOR_FORMAT = COLOR_FormatSurface`), `createInputSurface()` → `VirtualDisplay`; output thread emits `VideoConfig` on `BUFFER_FLAG_CODEC_CONFIG` and `VideoFrame` otherwise; `requestKeyframe()` uses `PARAMETER_KEY_REQUEST_SYNC_FRAME`.
- `.../AudioCapturer.kt` — `AudioPlaybackCaptureConfiguration` matching `USAGE_GAME`, `USAGE_MEDIA`, `USAGE_UNKNOWN`; `AudioRecord` 48 kHz stereo PCM16; reads 10 ms chunks (1920 bytes) into `AudioChunk`. Skipped when audio is off or `RECORD_AUDIO` denied.
- `.../StreamClient.kt` — `Socket` with `tcpNoDelay = true`, connect timeout 3 s; sends `Handshake.hello`, waits for `HelloAck`; writer thread drains `SendQueue`; reader thread handles `Pong` (RTT), `KeyframeRequest`, `Bye`; checks `SendQueue.needsKeyframe` and calls `requestKeyframe()`; `Heartbeat` pings and dead detection → `stop(CONNECTION_LOST)`; on stop sends `Bye` and closes.
- `res/layout/…`, `res/values/strings.xml`.

- [ ] **Step 1:** Implement the files above.
- [ ] **Step 2:** `./gradlew :sender:assembleDebug :sender:lintDebug` → BUILD SUCCESSFUL, no lint errors.
- [ ] **Step 3:** Commit (Sonnet subagent): `feat(sender): thor sender app`.

### Task 8: README, test checklist, final verification

**Files:**
- Create: `README.md`

- [ ] **Step 1:** Write `README.md`: what it does; build (`$env:JAVA_HOME`, `./gradlew assembleDebug`); APK paths; sideloading on the 50U6HF (Settings → My Fire TV → Developer Options → ADB debugging and Install unknown apps; install via the Downloader app or `adb connect <tv-ip>` + `adb install`); installing on the Thor; how to use; Thor volume note (lower the Thor's volume, check whether the TV goes silent too); known limits (apps that block capture are silent, bottom screen not sent).
- [ ] **Step 2:** Add the hardware checklist: TV appears in Thor list; Connect by IP works; picture correct and not stretched; audio plays on TV; lag estimate (film both screens with a phone at 240 fps, count frames on a stopwatch app); 30-minute session with no growing lag or audio drift; rotate the Thor; turn off TV Wi-Fi mid-stream (both sides recover in ~3 s); stop capture from the notification; second connection attempt shows "busy".
- [ ] **Step 3:** `./gradlew clean :protocol:test assembleDebug` → all tests pass, both APKs built.
- [ ] **Step 4:** Commit (Sonnet subagent): `docs: readme and hardware test checklist`.
