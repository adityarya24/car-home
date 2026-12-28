# Car Home

A big-tile home screen for Android car boxes (the kind that plug into a CarPlay
car and run Android). The stock launcher on mine was laggy and hard to use while
driving, so I wrote this one.

Demo: https://x.com/adityarya_ai/status/2113925581184414074

- **Two looks**: driving shows your speed over your car on the road; parked shows
  the clock, weather and shortcuts. It switches by itself, from the box's GPS.
- **Its own map**: a dark 3D map follows the car. Ask for a route and the same
  panel becomes Google Maps, with live traffic, until you arrive. The map button
  in the dock swaps them by hand.
- **Voice on the steering button**: press it, say "navigate to India Gate" or
  "play Paint the Town Red". English and Hinglish both work.
- **Offline voice commands** (optional): with a 42 MB Hindi model on the box it
  knows "ghar chalo", "agla gaana", "petrol pump dikhao", "kids mode chalu karo",
  "awaaz kam karo", "light jalao" and more by itself. See below.
- **Kids mode**: one tap gives YouTube on 60% of the screen and Maps on 40%.
- **Fuel log, no OBD needed**: type what you paid and the price per litre. The
  box counts the kilometres from GPS and shows the average (after two full
  tanks), the km left and this month's spend. "2000 ka petrol dala" on the voice
  button fills in the amount.
- **Engine screen** (a preview for now): tap the car. It has a demo with made-up
  readings; reading a real OBD adapter is not built yet.
- **Papers**: home reminds you 30 days before the insurance or PUC ends.
- **Shortcuts**: Home, fuel (with the nearest pump), and a fixed app dock.
- **Big keyboard** for typing in Maps and YouTube without squinting.
- **Swipe from the left edge for Back**, even in full-screen apps.

Plain Java, no Gradle. The only library is MapLibre, inside the map app.

## Will it work on my box?

Tested on one box: Carlinkit TBOX Ambient, Android 13, 800x480 screen.

Car Home is a system app: it shares the system user id and is signed with the
public AOSP test platform key. That is what lets it run Maps inside its own
screen and type into other apps. So it **only installs on boxes whose firmware
is signed with that same test key**. Many cheap Android car boxes are. If yours
isn't, `adb install` fails with `INSTALL_FAILED_SHARED_USER_INCOMPATIBLE` and
nothing on the box changes.

Trying the install is the test, and it is safe either way.

The steering-button voice hook uses a setting of the Carlinkit firmware
(`setting_key_voice_assist`). On other boxes the voice works from the app's
launcher icon, and you may be able to map your button to it.

## Install

### First: turn on adb (once)

1. On your computer, install Android platform-tools (it has `adb`):
   https://developer.android.com/tools/releases/platform-tools
   (or `winget install Google.PlatformTools`, `brew install android-platform-tools`,
   `sudo apt install adb`).
2. On the box: Settings > About > tap **Build number** 7 times. Developer
   options appears (on some boxes it sits under System).
3. In Developer options, turn on **Wireless debugging** (box and computer on the
   same Wi-Fi or hotspot). Tap it, then **Pair device with pairing code**, and on
   the computer run:
   ```
   adb pair <ip>:<pairing-port>     # type the 6-digit code
   adb connect <ip>:<port>          # the port shown on the Wireless debugging screen
   adb devices                      # the box should be listed
   ```
   A USB cable works too if your box's USB port supports debugging (turn on
   **USB debugging** instead).

Some boxes hide Developer options or debugging completely. Then Car Home can't
be installed on that box.

### Easiest: let your AI agent do it

With `adb devices` showing the box, paste this into Claude Code, Codex or any agent
that can run commands:

```
Read https://raw.githubusercontent.com/adityarya24/car-home/master/AGENT_INSTALL.md and follow it to check my car box and install Car Home.
```

It checks the box first, and stops before changing anything if the box isn't
compatible.

### By hand

1. Download `carhome.apk` from Releases (or build it, below) and put it next to
   `setup.sh`.
2. Run `./setup.sh <box-ip>:<port>`. It installs the app, makes it the home
   screen, and turns on the panels, keyboard, music card and voice taps. It
   prints your stock launcher first: write that down.
3. On the box, tap **Home** once and type your home address. Long press Home to
   change it later.
4. Voice button (Carlinkit only):
   `adb shell settings put system setting_key_voice_assist dev.yuvaan.carhome`

After an update with `adb install -r`, run `setup.sh` again: Android drops the
accessibility service on reinstall.

### Undo

```
adb shell cmd package set-home-activity <stock launcher printed by setup.sh>
adb uninstall dev.yuvaan.carhome
```

## Build

Needs JDK 17 and the Android SDK (build-tools 34, platform android-34).

1. Get the AOSP test platform key into `keys/` (it is public, and gitignored
   here):
   ```
   mkdir -p keys
   base=https://android.googlesource.com/platform/build/+/refs/heads/main/target/product/security
   curl -s "$base/platform.pk8?format=TEXT" | base64 -d > keys/platform.pk8
   curl -s "$base/platform.x509.pem?format=TEXT" | base64 -d > keys/platform.x509.pem
   ```
2. `ANDROID_SDK=/path/to/sdk JDK=/path/to/jdk/bin ./build.sh` (Windows:
   `build.ps1`). The script checks the key's fingerprint before signing, and
   downloads Vosk and JNA into `libs/` the first time.

The map is a second, ordinary app in `carmap/`: `./carmap/build.sh` makes
`carmap/carmap.apk`, and `setup.sh` installs it if it is there. Without it, the
panel shows Google Maps all the time.

The car is one drawing, `res/drawable/car.xml`. Swap it for yours.

## Make the welcome yours

Each time the box starts, the car's lights come on and it greets you.

- Your name: `adb shell am start -n dev.yuvaan.carhome/.HomeActivity --es name Asha`
- Your voice: record a greeting (mp3, m4a, ogg or wav) and push it to
  `/sdcard/Android/data/dev.yuvaan.carhome/files/greeting/`. Start the file name
  with `morning`, `afternoon`, `evening` or `night` to keep it for that time. With
  several, it picks one at random; with none, it stays silent.
- Your film: push an mp4 (800x480, about 6 seconds, H.264) to
  `/sdcard/Android/data/dev.yuvaan.carhome/files/welcome/film.mp4` and it plays
  over the whole screen instead of the drawing. Your name shows from second 3 to
  5, and the last 0.6 seconds fade into the home screen.
- Your film from the moment the box starts: make the film's first 50 frames (at
  30 fps) into an Android boot animation that ends holding on frame 50, and push
  that frame as `files/welcome/hold.png` next to the film. On boxes that play
  `/data/bootanimation.zip`, Car Home sees it, keeps the held frame on the screen
  while Android finishes starting (it becomes the wallpaper), and carries the
  film on from there. How the zip gets to `/data` differs by box.
- After a stop under ten minutes the film plays without the voice.
- See it again: `adb shell am start -n dev.yuvaan.carhome/.HomeActivity --ez welcome true`

Your own car can replace the drawn one on the home screen (the hello keeps
the drawn one): push a transparent PNG of it from
behind, about 1000 px wide, to
`/sdcard/Android/data/dev.yuvaan.carhome/files/car/car.png` and restart Car
Home. The car fills the middle 81% of the width and its tyres touch the floor
at 78% of the height; the rest is room for its glow and reflection.

All of it stays on the box.

## Offline voice commands

Push the small Hindi model of [Vosk](https://alphacephei.com/vosk/models) once,
as one file (many small ones can fail over Wi-Fi):

```
curl -sO https://alphacephei.com/vosk/models/vosk-model-small-hi-0.22.zip
unzip -q vosk-model-small-hi-0.22.zip
tar cf model.tar -C vosk-model-small-hi-0.22 am conf graph ivector
adb push model.tar /data/local/tmp/
adb shell 'cd /sdcard/Android/data/dev.yuvaan.carhome/files && mkdir -p vosk && cd vosk && tar xf /data/local/tmp/model.tar && rm /data/local/tmp/model.tar'
```

Restart Car Home. The box then listens first itself, for the phrases in
`VoiceCommand.java`. Anything else (songs, places) goes to the box's Google
recognizer as the same sound, so nothing is said twice; with its English (India)
pack installed that works without internet too. Without the model, the voice
button opens Google's own dialog, as before.

Test it with a recording (16 kHz mono wav, plain 44-byte header) in `files/`:
`adb shell am start -n dev.yuvaan.carhome/.VoiceKey --es wav test.wav`

## Ask it anything (AI)

With a Gemini API key the voice button also answers questions ("aaj mausam kaisa
hai") out loud, and understands loose requests ("mood kharab hai, kuch achha laga
do") by picking one of the box's own commands. Without a key, such a sentence
opens a web search as before.

1. Make a key at [aistudio.google.com](https://aistudio.google.com/apikey). In a
   project without billing it is on Google's free tier, which has a daily limit
   and lets Google use what you say to improve its products.
2. On the box: all apps, then **AI key**. Type it, or show the box on a laptop
   with `scrcpy`, copy the key there and press Ctrl+V. It is checked and kept in
   the app's private files, out of backups and logs.

Tap the screen to stop an answer, or press the voice button to ask the next
thing; for three minutes it remembers what you were talking about.

Test without a key against your own server: add
`--es brain ws://127.0.0.1:8899` to the `say` or `wav` test, after
`adb reverse tcp:8899 tcp:8899`.

## Handy adb commands

- Fuel and papers (each is optional):
  `adb shell am start -n dev.yuvaan.carhome/.HomeActivity --es fuel Diesel --ei tank 48 --es insurance 2027-03-31 --es puc 2027-01-15`
- Test voice without talking:
  `adb shell am start -n dev.yuvaan.carhome/.VoiceKey --es say "navigate to India Gate"`
- Google Maps in the panel all the time: `adb shell am start -n dev.yuvaan.carhome/.HomeActivity --es map google`
  (`--es map own` brings back the app's own map between routes)
- Preview the driving screen: `adb shell am start -n dev.yuvaan.carhome/.HomeActivity --ei speed 48`
- Preview it with engine readings for a minute: the same with `--es engine drive`

## Privacy

No accounts, no analytics. Weather comes from open-meteo.com, the place name
from OpenStreetMap and the map from openfreemap.org, using the box's last location. Your home address stays on
the box. With an AI key, a question goes to Google's Gemini: its sound, the time,
the car's area (to about 10 km), the last song and the km left in the tank. Commands and
songs do not.
