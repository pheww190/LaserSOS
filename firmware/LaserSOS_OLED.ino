/*
 *  LaserSOS_OLED.ino  v4  —  ESP32 laser + 0.96" OLED status screen.
 *
 *  The same endpoints as v3 (the Android app is unchanged), plus a display that
 *  shows what the board is doing, so you can tell its state without the phone:
 *
 *      LaserSOS  v4
 *      Mode  OFF|ON|SOS
 *      laser OFF          <- filled block when the beam is on
 *      AP  192.168.4.1
 *      1 client           <- phones connected to the hotspot
 *
 *  WIRING  laser (two-wire module)
 *    red   (+)  ->  GPIO 26
 *    black (-)  ->  GND
 *    (3.3 V on a pin is weak for a 5 V module: if the beam is dim or the board
 *     resets, move red to VIN and switch black to GND through a 2N2222/BC547.)
 *
 *  WIRING  OLED (4-pin I2C)
 *    GND -> GND      VCC -> 3V3      SCL -> GPIO 22      SDA -> GPIO 21
 *
 *  LIBRARY  Arduino IDE > Library Manager > "U8g2" by oliver
 *  BOARD    ESP32 Dev Module, upload 921600, flash 4MB
 *
 *  The display is redrawn only when something changes (and once a second for the
 *  client count), so the I2C bus stays quiet and the board stays cool.
 *
 *  SAFETY: Class 2/3R laser. Never at eyes, people, vehicles or aircraft.
 */
#include <WiFi.h>
#include <WebServer.h>
#include <Wire.h>
#include <U8g2lib.h>

// ---------------------------------------------------------------- settings
const int   LASER_PIN = 26;
const bool  LASER_ACTIVE_HIGH = true;
const int   LED_PIN = 2;
const char* AP_SSID = "LaserSOS";
const char* AP_PASS = "sos123456";

#define USE_SH1106 0          // 1 if the image is shifted a couple of pixels
#define SDA_PIN 21
#define SCL_PIN 22

const uint32_t UNIT_MS = 200;
const uint32_t DOT = 1, DASH = 3;

// ---------------------------------------------------------------- state
enum Mode { MODE_OFF, MODE_ON, MODE_SOS };
Mode mode = MODE_OFF;
bool laserOn = false;

WebServer server(80);
U8G2_SSD1306_128X64_NONAME_F_HW_I2C ssd(U8G2_R0, U8X8_PIN_NONE);
U8G2_SH1106_128X64_NONAME_F_HW_I2C  sh (U8G2_R0, U8X8_PIN_NONE);
U8G2 *d = nullptr;

// ---------------------------------------------------------------- Morse
struct Step { bool on; uint32_t ms; };
const int MAX_STEPS = 24;
Step steps[MAX_STEPS];
int stepCount = 0, stepIndex = 0;
uint32_t stepStart = 0;

void addStep(bool on, uint32_t units) {
  if (stepCount < MAX_STEPS) steps[stepCount++] = { on, units * UNIT_MS };
}

void buildSOS() {
  const uint8_t letters[3][3] = { { DOT, DOT, DOT }, { DASH, DASH, DASH }, { DOT, DOT, DOT } };
  stepCount = 0;
  for (int L = 0; L < 3; L++) {
    for (int s = 0; s < 3; s++) { addStep(true, letters[L][s]); addStep(false, 1); }
    stepCount--;
    addStep(false, (L == 2) ? 7 : 3);
  }
}

// ---------------------------------------------------------------- output
void setLaser(bool on) {
  laserOn = on;
  digitalWrite(LASER_PIN, (on == LASER_ACTIVE_HIGH) ? HIGH : LOW);
  digitalWrite(LED_PIN, on ? HIGH : LOW);
}

const char* modeName() {
  return (mode == MODE_ON) ? "ON" : (mode == MODE_SOS) ? "SOS" : "OFF";
}

// ---------------------------------------------------------------- display
void drawScreen() {
  if (!d) return;
  d->clearBuffer();
  d->setFont(u8g2_font_6x12_tf);
  d->drawStr(0, 10, "LaserSOS  v4");

  d->setFont(u8g2_font_7x13B_tr);
  char line[24];
  snprintf(line, sizeof line, "Mode  %s", modeName());
  d->drawStr(0, 26, line);

  d->setFont(u8g2_font_6x12_tf);
  d->drawStr(0, 40, "laser");
  if (laserOn) d->drawBox(40, 30, 10, 10);      // filled = beam on
  else         d->drawFrame(40, 30, 10, 10);    // hollow = beam off

  d->drawStr(0, 52, "AP  192.168.4.1");

  int clients = WiFi.softAPgetStationNum();
  snprintf(line, sizeof line, "%d client%s", clients, clients == 1 ? "" : "s");
  d->drawStr(0, 64, line);
  d->sendBuffer();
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
  if (m == MODE_OFF)      setLaser(false);
  else if (m == MODE_ON)  setLaser(true);
  else { stepIndex = 0; stepStart = millis(); setLaser(steps[0].on); }
  drawScreen();
}

// ---------------------------------------------------------------- setup
void setup() {
  pinMode(LASER_PIN, OUTPUT);
  pinMode(LED_PIN, OUTPUT);
  setLaser(false);
  buildSOS();

  Wire.begin(SDA_PIN, SCL_PIN);
  d = USE_SH1106 ? (U8G2 *)&sh : (U8G2 *)&ssd;
  d->begin();
  drawScreen();

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);      // modem sleep stays on: less heat

  server.on("/", []() {
    server.send(200, "text/plain", "LaserSOS ready. Use the app: /on /off /sos /status");
  });
  server.on("/on",     []() { applyMode(MODE_ON);  sendStatus(); });
  server.on("/off",    []() { applyMode(MODE_OFF); sendStatus(); });
  server.on("/sos",    []() { applyMode(MODE_SOS); sendStatus(); });
  server.on("/status", []() { sendStatus(); });
  server.begin();

  drawScreen();
}

// ---------------------------------------------------------------- loop
void loop() {
  server.handleClient();

  if (mode == MODE_SOS) {
    if (millis() - stepStart >= steps[stepIndex].ms) {
      stepStart += steps[stepIndex].ms;
      stepIndex = (stepIndex + 1) % stepCount;
      setLaser(steps[stepIndex].on);
    }
  }

  // redraw once a second for the client count; nothing else changes on its own
  static uint32_t last = 0;
  if (millis() - last > 1000) { last = millis(); drawScreen(); }
}
