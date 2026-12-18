# OLED Sync

Draw or type on your phone; the picture appears on a 0.96" 128×64 OLED wired to an ESP32. No router, no cloud — the board makes its own Wi-Fi network and the phone talks to it directly.

```
phone (draw pad) ──Wi-Fi "OLED-Sync"──► ESP32 (192.168.4.1) ──I2C──► OLED 128×64
```

This repo started as a laser project; the laser files are still here at the bottom, unused.

## Hardware

| Part | Notes |
|---|---|
| ESP32 DevKit, 30-pin, CP2102 | Any classic ESP32 board |
| 0.96" OLED, 128×64, I2C, 4-pin | SSD1306 or SH1106 |

**Wiring**

| OLED | ESP32 |
|---|---|
| GND | GND |
| VCC | **3V3** (these are 3.3 V modules, not 5 V) |
| SCL | **GPIO 22** |
| SDA | **GPIO 21** |

## Flash the firmware

`firmware/OLED_Draw.ino` — Arduino IDE, board **ESP32 Dev Module**, upload 921600. Install **U8g2** from Library Manager first. If the picture is shifted two pixels, set `#define USE_SH1106 1`.

No web page is served: three small endpoints and a 1 KB framebuffer.

| Request | Effect |
|---|---|
| `POST /frame` | form field `d=` holding the 1024-byte framebuffer as **base64url** (1366 chars), 1 bit per pixel, 8 px per byte, LSB = leftmost, rows top to bottom. A raw 1024-byte `text/plain` body is also accepted, and a body read straight off the socket as a last resort. |
| `GET /text?m=hello` | typed text, drawn with the on-board font (`%0A` for a new line) |
| `GET /clear` | blank the screen |
| `GET /status` | `{"w":128,"h":64,"ap":"OLED-Sync"}` |

The board hashes each incoming frame and skips the redraw when it is identical, so holding a pen still costs nothing on the I2C bus.

## Install the app

`android/OLEDSync.apk` — Android 5.0+. **Uninstall the old "Laser SOS" app first**: this build is signed with a different key, so Android refuses to update over it.

1. Join Wi-Fi **`OLED-Sync`**, password **`draw1234`** (say "stay connected" when Android warns there is no internet)
2. Open **OLED Sync**
3. Draw with a finger — **Pen** / **Eraser** / **Clear**, then **Send to OLED**
4. **Live: on** sends the frame as you lift your finger, at most ~2.5 a second
5. Or type a message and press **Text**

A full frame is 1 KB, sent as 1366 base64 characters in a form field — the one encoding the ESP32 web server parses the same way in every core version. Over 400 kHz I2C the panel redraws in about 20 ms, so live drawing is comfortable and the queue never builds.

If a send fails, the app now prints the board's own message, e.g. `HTTP 400: body 0 bytes, expected 1024`, which says exactly which step lost the data.

## Verify the protocol yourself

The bit order is the only thing that can go wrong, so it is worth one check: draw something in the app, and if the OLED shows it mirrored or wrapped, the byte order is wrong — tell me and I will flip it. The shipped order (LSB = leftmost, 16 bytes per row) round-trips a 128×64 image with **0 differing pixels of 8192**.

---

# LaserSOS (earlier project, unused)

An ESP32 driving a 650 nm laser module from the phone: **ON**, **OFF**, or **SOS**, which blinks `... --- ...` in Morse. Firmware in `firmware/LaserSOS.ino` and `firmware/LaserSOS_OLED.ino`, app was `LaserControl`.

## Hardware

| Part | Notes |
|---|---|
| ESP32 DevKit, 30-pin, CP2102 | Any classic ESP32 board works |
| 650 nm laser dot module, 5 V | Two-wire (red/black) or three-wire with a signal pin |
| 5 V supply | USB from a laptop, or a powerbank once it is flashed |

**Wiring**

| Laser | ESP32 |
|---|---|
| red (+) | **GPIO 26** |
| black (−) | **GND** |

GPIO 26 gives 3.3 V and about 12 mA. A two-wire module is built for 5 V and may pull more than that: if the beam is weak, or the board resets when the laser comes on, move the red wire to **VIN (5 V)** and switch the black wire to GND through a 2N2222 / BC547 (1 kΩ on the base) or a logic-level MOSFET, still driven from GPIO 26.

## Flash the firmware

Open `firmware/LaserSOS.ino` in the Arduino IDE (put it in a folder named `LaserSOS`).

- Board: **ESP32 Dev Module**
- Upload speed: **921600** (drop to 115200 if the upload fails)
- Flash size: **4MB (32Mb)**

No libraries to install — `WiFi` and `WebServer` ship with the ESP32 core.

The sketch serves JSON only. There is no web page in it on purpose: serving one costs radio and CPU time for nothing, since the app does the talking.

## Install the app

`android/LaserSOS-1.1.apk` — Android 5.0 and up. Copy it to the phone, open it, allow install from unknown apps.

1. Join the **`LaserSOS`** Wi-Fi network, password **`sos123456`**
2. If Android asks "this network has no internet — stay connected?", choose **stay connected**
3. Open the app. The status line reads `Mode OFF · laser OFF` when it can reach the board
4. **ON** holds the beam, **OFF** kills it, **SOS** blinks the pattern

The board address defaults to `192.168.4.1` and is editable in the app.

## Endpoints

| Request | Effect |
|---|---|
| `GET /on` | laser on, held |
| `GET /off` | laser off |
| `GET /sos` | blink `... --- ...` until `/off` |
| `GET /status` | `{"mode":"off\|on\|sos","laser":true\|false}` |

Morse timing: 200 ms unit, dot 1 unit, dash 3, gap between symbols 1, between letters 3, at the end 7. It runs on `millis()` rather than `delay()`, so `/status` keeps answering while the laser blinks.

## Power

Once flashed the board is standalone — unplug the laptop and feed it from a 5 V powerbank. Two things to know:

- **Auto-off powerbanks** shut down below roughly 50–100 mA. The ESP32 idles near that line, so a board on a powerbank can die after a minute. Use one with a hard switch or a low-current mode, or keep a phone charging from it.
- **USB-A to USB-C** is the safe cable; some C-to-C chargers refuse a device that does not negotiate and the board simply stays dark.

Wi-Fi modem sleep is left on in the firmware so the radio naps between requests. The app polls every 2.5 s and stops polling entirely when it is in the background.

## Project layout

```
firmware/LaserSOS.ino        the sketch: Morse on millis(), four endpoints
android/                     the app source, and a built APK
  src/com/lasersos/app/MainActivity.java
  app/AndroidManifest.xml
  app/res/                   icon and strings
desktop/                     optional Java (11+) app for a laptop, same endpoints
  LaserControl.java          javac LaserControl.java && java LaserControl
  LaserControl.jar
```

## Building the APK without Android Studio

The APK here was built from the command line with the Android SDK (platform 34, build-tools 34.0.0):

```sh
BT=$ANDROID_HOME/build-tools/34.0.0
AJ=$ANDROID_HOME/platforms/android-34/android.jar

$BT/aapt2 compile --dir android/app/res -o build/res.zip
$BT/aapt2 link -o build/base.apk -I $AJ --manifest android/app/AndroidManifest.xml \
    -R build/res.zip --java build/gen --min-sdk-version 21 --target-sdk-version 34 --auto-add-overlay
javac -source 8 -target 8 -classpath $AJ -d build/classes $(find android/src build/gen -name '*.java')
java -Xmx512m -cp $BT/lib/d8.jar com.android.tools.r8.D8 --lib $AJ --min-api 21 \
    --output build/dex $(find build/classes -name '*.class')
cp build/base.apk build/app.apk && (cd build/dex && zip -q ../app.apk classes.dex)
$BT/zipalign -f 4 build/app.apk build/aligned.apk
$BT/apksigner sign --ks my.jks --out LaserSOS.apk build/aligned.apk
```

The shipped APK is signed with a throwaway key, which is fine for sideloading. For anything you distribute, sign with a key you keep.

## Safety

A 650 nm dot module is a Class 2/3R laser product. Never point it at eyes, at people, at vehicles or at aircraft. Use it on a wall at short range.

## Notes

- The Android app needs `usesCleartextTraffic` because the board speaks plain HTTP on a local IP; Android 9+ blocks that by default.
- The desktop app is plain Java 11 with no dependencies: `java -jar desktop/LaserControl.jar`, and `--test 192.168.4.1` prints the board's status without opening a window.
