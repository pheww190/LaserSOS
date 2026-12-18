/*
 *  Cat_Play.ino  —  a cat batting a ball on a 128x64 OLED.
 *
 *  Every frame is DRAWN with U8g2 calls, not stored as a bitmap, so this file
 *  is about 4 KB and can be copied into the IDE without being truncated.
 *
 *  WIRING  (4-pin I2C module, header soldered)
 *      OLED GND -> GND      OLED VDD -> 3V3
 *      OLED SCK -> D26      OLED SDA -> D25
 *
 *  LIBRARY  U8g2 by oliver.   BOARD  ESP32 Dev Module, upload 921600.
 *
 *  If the picture is shifted two pixels, set USE_SH1106 to 1.
 */
#include <Wire.h>
#include <U8g2lib.h>

#define USE_SH1106 0
#define SDA_PIN 25
#define SCL_PIN 26
#define FRAME_MS 50                      // ~20 fps

U8G2_SSD1306_128X64_NONAME_F_HW_I2C ssd(U8G2_R0, U8X8_PIN_NONE, SCL_PIN, SDA_PIN);
U8G2_SH1106_128X64_NONAME_F_HW_I2C  sh (U8G2_R0, U8X8_PIN_NONE, SCL_PIN, SDA_PIN);
U8G2 *d = nullptr;

const int GROUND = 58;

void drawCat(float t) {
  d->setDrawColor(1);

  // ground
  d->drawLine(0, GROUND, 127, GROUND);

  // tail: a curve that swishes with the phase
  int tx = 20, ty = 42;
  for (int k = 1; k <= 5; k++) {
    int nx = 20 - k * 3 + (int)(3 * sin(t * 6.28f + k * 0.6f));
    int ny = 42 - k * 6 - (int)(3 * sin(t * 3.14f + k * 0.5f));
    d->drawLine(tx, ty, nx, ny);
    tx = nx; ty = ny;
  }

  // body as one ellipse, then two legs
  d->drawEllipse(40, 42, 23, 12, U8G2_DRAW_ALL);
  d->drawBox(26, 48, 5, GROUND - 48);            // back leg
  d->drawBox(44, 48, 5, GROUND - 48);            // front leg

  // head, ears
  d->drawDisc(66, 32, 10);
  d->drawTriangle(58, 26, 61, 15, 68, 24);
  d->drawTriangle(70, 24, 77, 15, 79, 27);

  // eye: a hole in the silhouette
  d->setDrawColor(0);
  d->drawDisc(70, 29, 1);
  d->setDrawColor(1);

  // whiskers
  d->drawLine(76, 34, 84, 32);
  d->drawLine(76, 37, 84, 38);

  // front paw reaching for the ball
  float reach = sin(t * 6.28f);
  int px = 76 + (int)(10 * reach);
  int py = 46 - (int)(14 * fabs(reach));
  d->drawLine(58, 44, px, py);
  d->drawDisc(px, py, 4);

  // ball: arcs away and bounces back
  float phase = fmod(t * 2.0f, 1.0f);
  int bx = 86 + (int)(32 * phase);
  int by = GROUND - 5 - (int)(fabs(sin(phase * 6.28f)) * 20);
  d->drawDisc(bx, by, 4);
}

void setup() {
  Serial.begin(115200);
  Wire.begin(SDA_PIN, SCL_PIN);
  delay(40);

  int addr = 0;
  for (uint8_t a = 1; a < 127; a++) {
    Wire.beginTransmission(a);
    if (Wire.endTransmission() == 0) {
      Serial.printf("I2C device at 0x%02X\n", a);
      if (a == 0x3C || a == 0x3D) addr = a;
    }
  }
  if (!addr) {
    Serial.println("no OLED at 0x3C/0x3D - check solder, 3V3, SCK->D26, SDA->D25");
    return;
  }

  d = USE_SH1106 ? (U8G2 *)&sh : (U8G2 *)&ssd;
  d->setI2CAddress(addr << 1);
  d->begin();
  d->setPowerSave(0);
  d->setContrast(255);
  Serial.println("playing");
}

void loop() {
  if (!d) { delay(1000); return; }
  float t = (millis() % 2400) / 2400.0f;         // one cycle every 2.4 s
  d->clearBuffer();
  drawCat(t);
  d->sendBuffer();
  delay(FRAME_MS);
}
