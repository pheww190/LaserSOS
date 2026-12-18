/*
 *  OLED_Test.ino  —  prove a 0.96" 128x64 I2C OLED works before wiring it into the laser.
 *
 *  WIRING          OLED pin  ->  ESP32
 *                  GND       ->  GND
 *                  VCC       ->  3V3      (3.3 V, never VIN)
 *                  SCL       ->  GPIO 22
 *                  SDA       ->  GPIO 21
 *
 *  LIBRARY         Arduino IDE > Library Manager > "U8g2" by oliver
 *
 *  WHAT IT DOES    Scans the I2C bus, prints every address it finds to the serial
 *                  monitor at 115200, then draws a test screen with a moving bar.
 *
 *  IF THE IMAGE IS SHIFTED OR WRAPPED BY A COUPLE OF PIXELS, the controller is
 *  an SH1106, not an SSD1306 — very common on cheap 0.96" modules. Set
 *  USE_SH1106 to 1 and upload again.
 */
#include <Wire.h>
#include <U8g2lib.h>

#define USE_SH1106 0          // 0 = SSD1306 (most modules), 1 = SH1106

U8G2_SSD1306_128X64_NONAME_F_HW_I2C ssd(U8G2_R0, U8X8_PIN_NONE);
U8G2_SH1106_128X64_NONAME_F_HW_I2C  sh (U8G2_R0, U8X8_PIN_NONE);
U8G2 *d = nullptr;

void setup() {
  Serial.begin(115200);
  delay(400);
  Serial.println("\nOLED test");

  Wire.begin(21, 22);                 // SDA, SCL
  Serial.println("I2C scan:");
  int found = 0;
  for (uint8_t a = 1; a < 127; a++) {
    Wire.beginTransmission(a);
    if (Wire.endTransmission() == 0) {
      Serial.printf("  0x%02X\n", a);
      found++;
    }
  }
  if (!found) {
    Serial.println("  nothing answered. Check GND, 3V3, SDA=21, SCL=22.");
    return;
  }

  d = USE_SH1106 ? (U8G2 *)&sh : (U8G2 *)&ssd;
  d->begin();
  Serial.println(USE_SH1106 ? "driver: SH1106" : "driver: SSD1306");
}

void loop() {
  if (!d) { delay(1000); return; }

  static int x = 0;
  d->clearBuffer();
  d->setFont(u8g2_font_7x13B_tr);
  d->drawStr(0, 14, "LaserSOS");
  d->setFont(u8g2_font_6x12_tf);
  d->drawStr(0, 30, "display OK");
  d->drawFrame(0, 38, 128, 14);
  d->drawBox(x, 40, 20, 10);
  d->sendBuffer();

  x += 4;
  if (x > 106) x = 0;
  delay(60);
}
