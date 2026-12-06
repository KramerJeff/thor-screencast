# ThorCast

ThorCast shows the top screen of your AYN Thor on your TV, with game sound, over Wi-Fi. It is built to keep lag low.

It has two apps:

- **Thor Cast Sender** runs on the Thor.
- **Thor Cast Receiver** runs on your TV: any Fire TV, Google TV or Android TV device on Android 7.1 or newer.

Both devices must be on the same Wi-Fi network.

## Compatible TVs

The receiver needs Android 7.1 or newer. On Fire TV that means Fire OS 6 or newer.

Tested:

- Hisense 50U6HF (Fire TV smart TV)

Should work (not tested yet):

- **Fire TV streaming devices:** Fire TV Stick (3rd gen and newer), Stick Lite, Stick 4K, Stick 4K Max, Fire TV Cube.
- **Fire TV smart TVs:** Amazon Fire TV Omni and 4-Series, and Fire TV models from Hisense, Toshiba, Insignia and others.
- **Google TV devices:** Chromecast with Google TV, Google TV Streamer.
- **Android TV boxes:** NVIDIA Shield TV and other Android TV boxes.
- **Google TV / Android TV smart TVs:** Sony Bravia, TCL, Hisense, Philips and others.

Not compatible:

- Fire TV devices on Fire OS 5 (the oldest Fire TV boxes and sticks) or on Vega OS (some newer models). Check Settings, My Fire TV, About.
- Samsung (Tizen), LG (webOS), Roku, Apple TV and Vizio TVs. These can't run Android apps. Plug in a Fire TV or Google TV stick instead.

## What you get

- Top screen only. The bottom screen is not sent.
- Video: H.264, 1080p or 720p, 60 fps.
- Game audio: sent as uncompressed sound so there is no encoding delay.
- If the network can't keep up, the apps drop frames and audio to catch up instead of building up lag.

## Build the apps

You need Android Studio installed (it provides Java and the Android SDK). Open PowerShell in the project folder.

1. Point to Android Studio's Java:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
```

2. Build both apps:

```powershell
.\gradlew.bat assembleDebug
```

3. To run the tests too:

```powershell
.\gradlew.bat clean :protocol:test assembleDebug
```

The finished apps are here:

- Thor: `sender\build\outputs\apk\debug\sender-debug.apk`
- TV: `receiver\build\outputs\apk\debug\receiver-debug.apk`

## Install on the TV

### Turn on developer settings

**Fire TV:**

1. Go to Settings, My Fire TV, About.
2. If you don't see Developer Options in My Fire TV, click the device name 7 times in About. Developer Options then appears.
3. Open Developer Options.
4. Turn ADB debugging ON.
5. Turn Apps from Unknown Sources (or Install unknown apps) ON.

**Google TV / Android TV:**

1. Go to Settings, System, About.
2. Click Android TV OS build 7 times until it says you are a developer.
3. Go back to Settings, System, Developer options.
4. Turn USB debugging ON. If you see Network debugging or Wireless debugging, turn that ON too.
5. Unknown sources are allowed per app. You turn this on for the Downloader app in Option B, step 5.

Menu names vary a little between brands.

### Option A: install from your PC with adb (recommended)

1. Find the TV's IP address:
   - Fire TV: Settings, My Fire TV, About, Network.
   - Google TV / Android TV: Settings, Network & Internet, then your Wi-Fi network.
2. Connect to the TV:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" connect <tv-ip>:5555
```

   If the connection is refused on a Google TV, use Wireless debugging instead: pair and connect with the address and code it shows, the same way as the Thor steps below.

3. The first time, the TV asks "Allow USB debugging?". Choose Always allow and OK.
4. Install the app:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r receiver\build\outputs\apk\debug\receiver-debug.apk
```

### Option B: Downloader app

1. Install the Downloader app on the TV. It is in the Amazon Appstore on Fire TV and the Google Play Store on Google TV / Android TV.
2. On your PC, open PowerShell in the folder that holds receiver-debug.apk (`receiver\build\outputs\apk\debug`) and start a small web server:

```powershell
python -m http.server 8000
```

3. Find your PC's IP address:

```powershell
ipconfig
```

Use the IPv4 Address of your Wi-Fi adapter.

4. In Downloader on the TV, enter `http://<pc-ip>:8000/receiver-debug.apk` and choose Go. The PC and the TV must be on the same Wi-Fi.
5. Open the downloaded file and choose Install. On Google TV / Android TV, allow Downloader to install unknown apps when asked. Press Ctrl+C in PowerShell to stop the server afterwards.

Thor Cast Receiver then shows up in your apps list.

## Install on the Thor

Easiest way, copy the file:

1. Copy `sender\build\outputs\apk\debug\sender-debug.apk` to the Thor (USB cable or a file share).
2. Open it from a file manager on the Thor and allow installing from that app when asked.

Or over Wi-Fi with adb:

1. On the Thor go to Settings, Developer options, Wireless debugging and turn it on.
2. Choose Pair device with pairing code. Note the pairing address and code.

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" pair <thor-ip>:<pairing-port>
```

3. Enter the pairing code. Then connect, using the address shown on the main Wireless debugging screen:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" connect <thor-ip>:<port>
```

4. Install:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r sender\build\outputs\apk\debug\sender-debug.apk
```

## How to use

1. On the TV, open Thor Cast Receiver. It shows "Waiting for Thor" and the TV's address (IP and port 47800).
2. On the Thor, open Thor Cast Sender.
3. Optional settings on the main screen:
   - Resolution: 1080p or 720p.
   - Bitrate: 4 to 20 Mbps (default 12).
   - Send game audio: on or off.
4. Tap your TV under "TVs on this network".
5. Allow the notification and audio permissions the first time, then allow screen capture.
6. The Thor shows "Casting to <TV name>" and the round trip time. The TV shows your screen.
7. You can now switch to your game. Casting keeps running in the background.
8. To stop, tap Stop in the app or in the notification, or press Back on the TV remote.

If your TV is not listed, tap Connect by IP and type the address from the TV's waiting screen, such as `192.168.1.20` or `192.168.1.20:47800`.

## Sound on the Thor

The Thor keeps playing the game sound from its own speakers while casting. There is no mute button in this version. Lower the Thor's volume, or use headphones. Then check whether the TV also goes quiet. If it does, tell us, because it means the volume change affects the captured sound on your device.

## Known limits

- Some games and apps block audio capture. Their sound will be silent on the TV. The picture still works.
- Only the top screen is sent.
- Only one Thor can stream to the TV at a time.
- This is a debug build, installed by hand.

## Troubleshooting

- **TV not in the list:** Some routers block discovery. Use Connect by IP with the address on the TV's waiting screen.
- **"The TV is already receiving another stream":** The TV is busy. Stop the other stream first, or wait for it to end.
- **"The TV app is a different version":** Install the latest receiver and sender builds on both devices.
- **No game sound on the TV:** The game may block capture. Make sure Send game audio is on and you allowed the audio permission.
- **"Port 47800 is in use":** Close other apps on the TV and reopen Thor Cast Receiver.
- **Wi-Fi drops:** The stream stops within about 3 seconds and both apps return to idle. Start casting again once Wi-Fi is back.
- **Choppy picture or lag:** Lower the bitrate, or switch to 720p. A 5 GHz Wi-Fi connection helps.
- **Debug logs:** Run this on a device connected with adb. Every log line from both apps uses the tag ThorCast, so this shows everything.

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" logcat -s ThorCast
```

## Hardware test checklist

Tick each item on the real devices.

- [ ] The TV appears in the Thor's list.
- [ ] Connect by IP works.
- [ ] The picture is correct and not stretched.
- [ ] Audio plays on the TV.
- [ ] Lag estimate: film both screens with a phone at 240 fps while a stopwatch app runs on the Thor. Count the frames between the time on the Thor and the time on the TV.
- [ ] A 30-minute session shows no growing lag and no audio drift.
- [ ] Rotate the Thor. The picture follows.
- [ ] Turn off the TV's Wi-Fi mid-stream. Both sides recover within about 3 seconds.
- [ ] Stop capture from the notification. The TV returns to waiting.
- [ ] A second connection attempt while streaming shows "The TV is already receiving another stream".
- [ ] Lowering the Thor's volume: note whether the TV goes silent too.
