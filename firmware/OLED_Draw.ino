/*
 *  OLED_Draw.ino  —  ESP32 + 0.96" 128x64 OLED as a remote display.
 *
 *  The phone does the drawing; the board just shows what it is sent. No page is
 *  served, no HTML, no assets: three small endpoints and a framebuffer.
 *
 *      POST /frame        1024 bytes = 128x64 pixels, 1 bit each, XBM order
 *                         (8 pixels per byte, LSB = leftmost pixel, rows top to bottom)
 *      GET  /text?m=hi    typed text, drawn with the on-board font
 *      GET  /clear        blank the screen
 *      GET  /status       {"w":128,"h":64,"ap":"OLED-Sync"}
 *
 *  WIRING  OLED (4-pin I2C)
 *      GND -> GND      VCC -> 3V3      SCL -> GPIO 22      SDA -> GPIO 21
 *
 *  LIBRARY  Arduino IDE > Library Manager > "U8g2" by oliver
 *  BOARD    ESP32 Dev Module, upload 921600, flash 4MB
 *
 *  Cheap 0.96" modules are often SH1106 rather than SSD1306. If the picture is
 *  shifted a couple of pixels, set USE_SH1106 to 1.
 *
 *  The board skips a redraw when the incoming frame is identical to the last
 *  one, so holding a pen still costs nothing on the I2C bus.
 */
#include <WiFi.h>
#include <WebServer.h>
#include <Wire.h>
#include <U8g2lib.h>
#include <mbedtls/base64.h>

#define USE_SH1106 0
#define SDA_PIN 21
#define SCL_PIN 22

const char* AP_SSID = "OLED-Sync";
const char* AP_PASS = "draw1234";

const int W = 128, H = 64, FRAME_BYTES = W * H / 8;   // 1024

uint8_t frame[FRAME_BYTES];
uint32_t lastHash = 0;
bool hasFrame = false;

WebServer server(80);
U8G2_SSD1306_128X64_NONAME_F_HW_I2C ssd(U8G2_R0, U8X8_PIN_NONE);
U8G2_SH1106_128X64_NONAME_F_HW_I2C  sh (U8G2_R0, U8X8_PIN_NONE);
U8G2 *d = nullptr;

uint32_t hashOf(const uint8_t *p, size_t n) {
  uint32_t h = 2166136261u;                 // FNV-1a
  for (size_t i = 0; i < n; i++) { h ^= p[i]; h *= 16777619u; }
  return h;
}

void showFrame() {
  if (!d) return;
  d->clearBuffer();
  d->drawXBMP(0, 0, W, H, frame);           // XBM bit order matches the protocol
  d->sendBuffer();
}

void sendJson() {
  char j[64];
  snprintf(j, sizeof j, "{\"w\":%d,\"h\":%d,\"ap\":\"%s\"}", W, H, AP_SSID);
  server.sendHeader("Cache-Control", "no-store");
  server.send(200, "application/json", j);
}

/*
 *  A frame arrives one of three ways, and any of them works:
 *
 *    1. POST  d=<base64url>          form field — the path the app uses, because
 *                                    it is the one the ESP32 web server parses
 *                                    without surprises
 *    2. POST  body = 1024 raw bytes  Content-Type: text/plain
 *    3. POST  body read off the socket when neither of the above produced it
 *
 *  Base64url is the 1024-byte framebuffer written with A-Z a-z 0-9 - _ and no
 *  padding: 1366 characters, which fits a form field comfortably.
 */
bool decodeBase64Url(const String &in, uint8_t *out, size_t outLen) {
  String s = in;
  s.replace('-', '+');
  s.replace('_', '/');
  while (s.length() % 4) s += '=';
  size_t written = 0;
  int rc = mbedtls_base64_decode(out, outLen, &written,
                                 (const unsigned char *)s.c_str(), s.length());
  return rc == 0 && written == outLen;
}

void handleFrame() {
  bool got = false;
  String why = "no frame";

  String b64 = server.arg("d");
  if (b64.length()) {
    got = decodeBase64Url(b64, frame, FRAME_BYTES);
    if (!got) { why = "bad base64 (" + String(b64.length()) + " chars)"; }
  }

  if (!got) {
    String body = server.arg("plain");
    if ((int)body.length() == FRAME_BYTES) {
      memcpy(frame, body.c_str(), FRAME_BYTES);
      got = true;
    } else if ((int)body.length() > 0) {
      why = "body " + String(body.length()) + " bytes, expected 1024";
    }
  }

  if (!got) {
    int want = server.header("Content-Length").toInt();
    if (want == FRAME_BYTES) {
      WiFiClient &c = server.client();
      size_t n = 0;
      uint32_t t0 = millis();
      while (n < (size_t)FRAME_BYTES && millis() - t0 < 2000) {
        if (c.available()) {
          int r = c.read(frame + n, FRAME_BYTES - n);
          if (r > 0) n += r;
        } else {
          delay(1);
        }
      }
      if (n == (size_t)FRAME_BYTES) got = true;
      else why = "socket gave " + String((int)n) + " bytes";
    }
  }

  if (!got) {
    server.send(400, "text/plain", why.c_str());
    return;
  }

  uint32_t h = hashOf(frame, FRAME_BYTES);
  if (!hasFrame || h != lastHash) {         // identical frame: no redraw
    lastHash = h;
    hasFrame = true;
    showFrame();
  }
  server.send(200, "application/json", "{\"ok\":true}");
}

void handleText() {
  String m = server.arg("m");
  if (m.length() > 120) m = m.substring(0, 120);
  if (d) {
    d->clearBuffer();
    d->setFont(u8g2_font_6x12_tf);
    int y = 14;
    int lineStart = 0;
    for (int i = 0; i <= (int)m.length(); i++) {
      if (i == (int)m.length() || m[i] == '\n') {
        String line = m.substring(lineStart, i);
        d->drawStr(0, y, line.c_str());
        lineStart = i + 1;
        y += 13;
        if (y > H) break;
      }
    }
    d->sendBuffer();
  }
  memset(frame, 0, FRAME_BYTES);            // text replaces the drawing
  hasFrame = false;
  server.send(200, "application/json", "{\"ok\":true}");
}

void handleClear() {
  memset(frame, 0, FRAME_BYTES);
  hasFrame = false;
  if (d) { d->clearBuffer(); d->sendBuffer(); }
  server.send(200, "application/json", "{\"ok\":true}");
}

void setup() {
  Serial.begin(115200);

  Wire.begin(SDA_PIN, SCL_PIN);
  d = USE_SH1106 ? (U8G2 *)&sh : (U8G2 *)&ssd;
  d->begin();
  d->clearBuffer();
  d->setFont(u8g2_font_6x12_tf);
  d->drawStr(0, 20, "OLED-Sync");
  d->drawStr(0, 36, "join Wi-Fi:");
  d->drawStr(0, 50, AP_SSID);
  d->drawStr(0, 62, "192.168.4.1");
  d->sendBuffer();

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);            // modem sleep stays on

  server.on("/",      HTTP_GET,  []() { server.send(200, "text/plain", "OLED-Sync: POST /frame, GET /text?m=, /clear, /status"); });
  server.on("/frame", HTTP_POST, handleFrame);
  server.on("/text",  HTTP_GET,  handleText);
  server.on("/clear", HTTP_GET,  handleClear);
  server.on("/status",HTTP_GET,  sendJson);
  server.begin();
}

void loop() {
  server.handleClient();
}
