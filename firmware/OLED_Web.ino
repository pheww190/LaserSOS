/*
 *  OLED_Web.ino  —  ESP32 + 128x64 OLED, driven from a page served by the board.
 *
 *  Draw or type in the browser, the panel shows it. The page is one small
 *  string in flash, served only when a browser asks for it: nothing runs in the
 *  background, no assets are fetched, and Wi-Fi modem sleep stays ON. That is
 *  what keeps the board cool — a page sitting in flash costs nothing.
 *
 *  WHY THIS VERSION EXISTS: the app could send a frame (HTTP 200) and the panel
 *  stayed blank, which means the fault is between the board and the glass, not
 *  in the transport. So this sketch reports what it can see:
 *
 *      /diag     I2C addresses found, driver, address, frames drawn
 *      /driver?set=sh1106   switch controller without a reflash
 *
 *  WIRING  OLED 4-pin:  GND -> GND,  VDD -> 3V3,  SCK/SCL -> GPIO 26 (D26),  SDA -> GPIO 25 (D25)
 *  LIBRARY              Arduino IDE > Library Manager > "U8g2" by oliver
 *  BOARD                ESP32 Dev Module, upload 921600, flash 4MB
 *
 *  IF THE PANEL IS BLANK: the board draws a splash at boot. No splash means
 *  wiring, power, address or controller — open /diag and read it. Splash but no
 *  drawings means the frame path, and /diag will show frames drawn.
 */
#include <WiFi.h>
#include <WebServer.h>
#include <Wire.h>
#include <U8g2lib.h>
#include <mbedtls/base64.h>

#define SDA_PIN 25          // data  (D25)
#define SCL_PIN 26          // clock (D26)
const char* AP_SSID = "OLED-Sync";
const char* AP_PASS = "draw1234";

const int W = 128, H = 64, FRAME_BYTES = W * H / 8;

uint8_t frame[FRAME_BYTES];
uint32_t lastHash = 0;
uint32_t framesDrawn = 0;
bool hasFrame = false;
bool useSh1106 = false;
uint8_t i2cAddr = 0x3C;

WebServer server(80);
/* rotation, reset, clock, data — must match SDA_PIN / SCL_PIN above */
U8G2_SSD1306_128X64_NONAME_F_HW_I2C ssd(U8G2_R0, U8X8_PIN_NONE, SCL_PIN, SDA_PIN);
U8G2_SH1106_128X64_NONAME_F_HW_I2C  sh (U8G2_R0, U8X8_PIN_NONE, SCL_PIN, SDA_PIN);
U8G2 *d = nullptr;

// ---------------------------------------------------------------- display
String scanBus() {
  String s;
  for (uint8_t a = 1; a < 127; a++) {
    Wire.beginTransmission(a);
    if (Wire.endTransmission() == 0) {
      if (s.length()) s += ",";
      s += "0x";
      s += String(a, HEX);
    }
  }
  return s.length() ? s : "none";
}

/** Use whichever of the two standard OLED addresses answers; 0x3C if neither does. */
void pickAddress() {
  String s = scanBus();
  if (s.indexOf("0x3c") >= 0)      i2cAddr = 0x3C;
  else if (s.indexOf("0x3d") >= 0) i2cAddr = 0x3D;
  Serial.print("OLED address: 0x");
  Serial.println(i2cAddr, HEX);
}

void initDisplay() {
  d = useSh1106 ? (U8G2 *)&sh : (U8G2 *)&ssd;
  d->setI2CAddress(i2cAddr << 1);
  d->begin();
  d->setPowerSave(0);
  d->setContrast(255);
}

void splash() {
  if (!d) return;
  d->clearBuffer();
  d->setFont(u8g2_font_6x12_tf);
  d->drawStr(0, 12, "OLED-Sync");
  d->drawStr(0, 28, "web ready");
  d->drawStr(0, 44, "192.168.4.1");
  d->drawStr(0, 60, useSh1106 ? "SH1106" : "SSD1306");
  d->sendBuffer();
}

void showFrame() {
  if (!d) return;
  d->clearBuffer();
  d->drawXBMP(0, 0, W, H, frame);
  d->sendBuffer();
  framesDrawn++;
}

// ---------------------------------------------------------------- frames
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
    if (!got) why = "bad base64 (" + String(b64.length()) + " chars)";
  }
  if (!got) {
    String body = server.arg("plain");
    if ((int)body.length() == FRAME_BYTES) { memcpy(frame, body.c_str(), FRAME_BYTES); got = true; }
    else if ((int)body.length() > 0) why = "body " + String(body.length()) + " bytes";
  }
  if (!got) {
    int want = server.header("Content-Length").toInt();
    if (want == FRAME_BYTES) {
      WiFiClient &c = server.client();
      size_t n = 0; uint32_t t0 = millis();
      while (n < (size_t)FRAME_BYTES && millis() - t0 < 2000) {
        if (c.available()) { int r = c.read(frame + n, FRAME_BYTES - n); if (r > 0) n += r; }
        else delay(1);
      }
      if (n == (size_t)FRAME_BYTES) got = true; else why = "socket gave " + String((int)n);
    }
  }
  if (!got) { server.send(400, "text/plain", why.c_str()); return; }

  uint32_t h = 2166136261u;
  for (int i = 0; i < FRAME_BYTES; i++) { h ^= frame[i]; h *= 16777619u; }
  if (!hasFrame || h != lastHash) { lastHash = h; hasFrame = true; showFrame(); }
  server.send(200, "application/json", "{\"ok\":true}");
}

void handleText() {
  String m = server.arg("m");
  if (m.length() > 120) m = m.substring(0, 120);
  if (d) {
    d->clearBuffer();
    d->setFont(u8g2_font_6x12_tf);
    int y = 14, from = 0;
    for (int i = 0; i <= (int)m.length(); i++) {
      if (i == (int)m.length() || m[i] == '\n') {
        d->drawStr(0, y, m.substring(from, i).c_str());
        from = i + 1; y += 13;
        if (y > H) break;
      }
    }
    d->sendBuffer();
  }
  memset(frame, 0, FRAME_BYTES);
  hasFrame = false;
  server.send(200, "application/json", "{\"ok\":true}");
}

void handleDiag() {
  String bus = scanBus();
  bool found = bus.indexOf("0x3c") >= 0 || bus.indexOf("0x3d") >= 0;
  String j = "{\"i2c\":\"";
  j += bus;
  j += "\",\"found\":";
  j += found ? "true" : "false";
  j += ",\"addr\":\"0x";
  j += String(i2cAddr, HEX);
  j += "\",\"driver\":\"";
  j += useSh1106 ? "sh1106" : "ssd1306";
  j += "\",\"frames\":";
  j += String(framesDrawn);
  j += ",\"clients\":";
  j += String(WiFi.softAPgetStationNum());
  j += "}";
  server.send(200, "application/json", j);
}

// ---------------------------------------------------------------- page
const char PAGE[] PROGMEM = R"HTML(<!doctype html><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1">
<title>OLED</title><style>
body{background:#0b0e13;color:#eef2f6;font:15px system-ui,sans-serif;margin:0;padding:14px}
canvas{width:100%;background:#fff;border-radius:10px;touch-action:none;image-rendering:pixelated;display:block}
button{font:inherit;padding:11px 14px;border-radius:10px;border:1px solid #2a3441;background:#151b23;color:#eef2f6;margin:8px 6px 0 0}
button.on{border-color:#8fd0ff;color:#8fd0ff}
input{font:inherit;padding:10px;border-radius:10px;border:1px solid #2a3441;background:#151b23;color:#eef2f6;width:50%}
#s{margin-top:12px;color:#7f8b99;font-size:13px}
hr{border:0;border-top:1px solid #1d2530;margin:16px 0}
</style>
<canvas id=c width=128 height=64></canvas>
<div><button id=pen class=on>Pen</button><button id=er>Eraser</button><button id=clr>Clear</button><button id=send>Send</button></div>
<div style="margin-top:8px"><input id=t placeholder="text"><button id=tb>Text</button></div>
<hr>
<div><b>Video</b> &nbsp;<span style="color:#7f8b99;font-size:13px">12 fps, 1-bit</span></div>
<div><button id=cam>Camera</button><button id=file>Pick file</button><button id=stop>Stop</button>
<input id=f type=file accept="video/*" hidden></div>
<div id=s>ready</div>
<video id=v playsinline muted loop hidden></video>
<script>
const c=document.getElementById('c'),x=c.getContext('2d'),s=document.getElementById('s'),v=document.getElementById('v');
x.fillStyle='#fff';x.fillRect(0,0,128,64);
let er=0,last=null;
function pos(e){const r=c.getBoundingClientRect();return[Math.round((e.clientX-r.left)*128/r.width),Math.round((e.clientY-r.top)*64/r.height)];}
function dot(p){x.fillStyle=er?'#fff':'#000';x.beginPath();x.arc(p[0],p[1],1.1,0,7);x.fill();}
c.addEventListener('pointerdown',e=>{c.setPointerCapture(e.pointerId);last=pos(e);dot(last);});
c.addEventListener('pointermove',e=>{if(!last)return;const p=pos(e);x.strokeStyle=er?'#fff':'#000';x.lineWidth=2;x.beginPath();x.moveTo(last[0],last[1]);x.lineTo(p[0],p[1]);x.stroke();last=p;});
c.addEventListener('pointerup',()=>{last=null;});
function b64u(b){let t='';for(let i=0;i<b.length;i++)t+=String.fromCharCode(b[i]);
return btoa(t).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');}
function encode(data){const b=new Uint8Array(1024);let sum=0;
for(let i=0;i<data.length;i+=4)sum+=data[i]*30+data[i+1]*59+data[i+2]*11;
const thr=(sum/(data.length/4))/100*0.85;
for(let y=0;y<64;y++)for(let px=0;px<128;px++){const i=(y*128+px)*4;
const l=(data[i]*30+data[i+1]*59+data[i+2]*11)/100;if(l<thr)b[y*16+(px>>3)]|=1<<(px&7);}
return b;}
async function post(bytes){try{const r=await fetch('/frame',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:'d='+b64u(bytes)});return r.ok;}catch(e){return false;}}
async function send(){const d=x.getImageData(0,0,128,64).data;s.textContent=await post(encode(d))?'sent':'failed';}
document.getElementById('send').onclick=send;
document.getElementById('clr').onclick=async()=>{x.fillStyle='#fff';x.fillRect(0,0,128,64);await fetch('/clear');s.textContent='cleared';};
const pen=document.getElementById('pen'),er2=document.getElementById('er');
pen.onclick=()=>{er=0;pen.classList.add('on');er2.classList.remove('on');};
er2.onclick=()=>{er=1;er2.classList.add('on');pen.classList.remove('on');};
document.getElementById('tb').onclick=async()=>{const t=document.getElementById('t');if(!t.value)return;
await fetch('/text?m='+encodeURIComponent(t.value));s.textContent='text sent';};
const off=document.createElement('canvas');off.width=128;off.height=64;
const oc=off.getContext('2d',{willReadFrequently:true});
let running=false,stopAt=0;
async function loop(){if(!running)return;
  if(v.readyState>=2){
    oc.drawImage(v,0,0,128,64);
    await post(encode(oc.getImageData(0,0,128,64).data));
    s.textContent='frame '+v.currentTime.toFixed(1)+'s';
  }
  if(Date.now()>stopAt){running=false;s.textContent='stopped';return;}
  setTimeout(loop,83);            /* ~12 fps */
}
function start(){if(running)return;running=true;stopAt=Date.now()+120000;loop();}
document.getElementById('stop').onclick=()=>{running=false;v.pause();s.textContent='stopped';};
document.getElementById('cam').onclick=async()=>{
  try{const st=await navigator.mediaDevices.getUserMedia({video:{width:640,height:480}});
    v.srcObject=st;v.hidden=true;await v.play();start();}
  catch(e){s.textContent='camera blocked: '+e.message;}};
document.getElementById('file').onclick=()=>document.getElementById('f').click();
document.getElementById('f').onchange=e=>{const f=e.target.files[0];if(!f)return;
  v.srcObject=null;v.src=URL.createObjectURL(f);v.hidden=true;v.play();start();};
fetch('/diag').then(r=>r.json()).then(j=>{s.textContent='bus '+j.i2c+' · '+j.driver+' @'+j.addr;}).catch(()=>{});
</script>)HTML";

// ---------------------------------------------------------------- setup
void setup() {
  Serial.begin(115200);
  Wire.begin(SDA_PIN, SCL_PIN);          // once, exactly as the working test sketch does
  delay(40);
  Serial.print("I2C:");
  Serial.println(scanBus());
  pickAddress();

  initDisplay();
  splash();
  Serial.print("display: ");
  Serial.println(useSh1106 ? "SH1106" : "SSD1306");
  Serial.println("splash drawn - if the panel is dark, it is not answering");

  WiFi.mode(WIFI_AP);
  WiFi.softAP(AP_SSID, AP_PASS);        // modem sleep left on: the radio naps

  server.on("/", []() { server.send_P(200, "text/html", PAGE); });
  server.on("/frame", HTTP_POST, handleFrame);
  server.on("/text", handleText);
  server.on("/clear", []() {
    memset(frame, 0, FRAME_BYTES); hasFrame = false;
    if (d) { d->clearBuffer(); d->sendBuffer(); }
    server.send(200, "application/json", "{\"ok\":true}");
  });
  server.on("/diag", handleDiag);
  server.on("/addr", []() {
    int a = server.arg("set").toInt();
    if (a == 0x3C || a == 0x3D) { i2cAddr = (uint8_t)a; initDisplay(); splash(); }
    server.send(200, "application/json", "{\"addr\":\"" + String("0x") + String(i2cAddr, HEX) + "\"}");
  });
  server.on("/status", []() {
    server.send(200, "application/json",
                "{\"w\":128,\"h\":64,\"ap\":\"" + String(AP_SSID) + "\"}");
  });
  server.begin();

  Serial.println("ready: http://192.168.4.1");
}

void loop() {
  server.handleClient();
}
