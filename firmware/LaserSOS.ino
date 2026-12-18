/*
 *  LaserSOS.ino  v3  —  ESP32 + 650 nm laser, driven by the LaserSOS Android app.
 *
 *  NO WEB PAGE. The sketch serves four JSON endpoints and nothing else, so the
 *  radio and the CPU do as little as possible while it waits for a command:
 *
 *      GET /on      laser on, held
 *      GET /off     laser off
 *      GET /sos     blink  ... --- ...  until /off
 *      GET /status  {"mode":"off|on|sos","laser":true|false}
 *
 *  Wi-Fi modem sleep is left ON (the default). That is the biggest difference
 *  from the earlier version: the radio naps between the app's requests instead
 *  of staying awake. For less heat again, raise the app's poll interval.
 *
 *  WIRING  (30-pin ESP32 DevKit, CP2102) — two-wire laser module
 *    Laser red   (+)  ->  GPIO 26
 *    Laser black (-)  ->  GND
 *
 *    GPIO 26 gives 3.3 V and about 12 mA. A two-wire module is built for 5 V
 *    and may pull more than that: if the beam is weak, or the board resets when
 *    the laser comes on, move the red wire to VIN (5 V) and switch the black
 *    wire to GND through a 2N2222/BC547 (1k on the base) or a logic-level
 *    MOSFET, still driven from GPIO 26.
 *
 *  BOARD SETTINGS (Arduino IDE)
 *    Tools > Board        : ESP32 Dev Module
 *    Tools > Upload Speed : 921600   (115200 if the upload fails)
 *    Tools > Flash Size   : 4MB (32Mb)
 *
 *  SAFETY: Class 2/3R laser. Never point it at eyes, people, vehicles or aircraft.
 *
 *  No libraries to install: Wi-Fi and WebServer ship with the ESP32 core.
 */

#include <WiFi.h>
#include <WebServer.h>

// ---------------------------------------------------------------- settings
const int   LASER_PIN = 26;             // red wire
const bool  LASER_ACTIVE_HIGH = true;   // HIGH = beam on
const int   LED_PIN = 2;                // onboard blue LED mirrors the laser

const char* AP_SSID = "LaserSOS";       // hotspot name
const char* AP_PASS = "sos123456";      // 8 characters or more (WPA2)

const uint32_t UNIT_MS = 200;           // Morse unit: dot = 1, dash = 3
const uint32_t DOT = 1, DASH = 3;       // in units

// ---------------------------------------------------------------- state
enum Mode { MODE_OFF, MODE_ON, MODE_SOS };
Mode mode = MODE_OFF;
bool laserOn = false;

WebServer server(80);

// ---------------------------------------------------------------- Morse
struct Step { bool on; uint32_t ms; };

const int MAX_STEPS = 24;               // ... --- ... is 18 steps
Step  steps[MAX_STEPS];
int   stepCount = 0;
int   stepIndex = 0;
uint32_t stepStart = 0;

void addStep(bool on, uint32_t units) {
  if (stepCount < MAX_STEPS) steps[stepCount++] = { on, units * UNIT_MS };
}

// Build  ... --- ...  with the standard gaps:
//   1 unit between symbols, 3 between letters, 7 at the end of the message.
void buildSOS() {
  const uint8_t letters[3][3] = {
    { DOT,  DOT,  DOT  },               // S
    { DASH, DASH, DASH },               // O
    { DOT,  DOT,  DOT  }                // S
  };
  stepCount = 0;
  for (int L = 0; L < 3; L++) {
    for (int s = 0; s < 3; s++) {
      addStep(true,  letters[L][s]);
      addStep(false, 1);
    }
    stepCount--;                        // turn that gap into a letter gap
    addStep(false, (L == 2) ? 7 : 3);
  }
}

// ---------------------------------------------------------------- output
void setLaser(bool on) {
  laserOn = on;
  digitalWrite(LASER_PIN, (on == LASER_ACTIVE_HIGH) ? HIGH : LOW);
  digitalWrite(LED_PIN, on ? HIGH : LOW);
}

// ---------------------------------------------------------------- replies
void sendStatus() {
  String j = F("{\"mode\":\"");
  j += (mode == MODE_ON) ? "on" : (mode == MODE_SOS) ? "sos" : "off";
  j += F("\",\"laser\":");
  j += laserOn ? "true" : "false";
  j += '}';
  server.sendHeader("Cache-Control", "no-store");
  server.send(200, "application/json", j);
}

void applyMode(Mode m) {
  mode = m;
  if (m == MODE_OFF) {
    setLaser(false);
  } else if (m == MODE_ON) {
    setLaser(true);
  } else {
    stepIndex = 0;
    stepStart = millis();
    setLaser(steps[0].on);
  }
}

// ---------------------------------------------------------------- setup
void setup() {
  pinMode(LASER_PIN, OUTPUT);
  pinMode(LED_PIN, OUTPUT);
  setLaser(false);

  buildSOS();

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);        // 192.168.4.1; modem sleep stays on
  // No WiFi.setSleep(false) here on purpose: it keeps the radio awake and warm.

  // One short line, so a browser that lands here knows what to do. No page,
  // no assets, no captive-portal redirect.
  server.on("/", []() {
    server.send(200, "text/plain", "LaserSOS ready. Use the app: /on /off /sos /status");
  });
  server.on("/on",     []() { applyMode(MODE_ON);  sendStatus(); });
  server.on("/off",    []() { applyMode(MODE_OFF); sendStatus(); });
  server.on("/sos",    []() { applyMode(MODE_SOS); sendStatus(); });
  server.on("/status", []() { sendStatus(); });

  server.begin();
}

// ---------------------------------------------------------------- loop
void loop() {
  server.handleClient();

  // SOS runs on millis(), never delay(), so /status keeps answering while it blinks.
  if (mode == MODE_SOS) {
    if (millis() - stepStart >= steps[stepIndex].ms) {
      stepStart += steps[stepIndex].ms;
      stepIndex = (stepIndex + 1) % stepCount;
      setLaser(steps[stepIndex].on);
    }
  }
}
