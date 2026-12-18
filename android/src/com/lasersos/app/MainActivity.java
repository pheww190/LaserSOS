package com.lasersos.app;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import android.util.Base64;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * OLED Sync — draw or type on the phone, the picture appears on an ESP32's
 * 128x64 OLED.
 *
 * Join the board's Wi-Fi ("OLED-Sync", password draw1234), then:
 *   - draw with a finger; "Send" pushes the frame, "Live" pushes it as you lift
 *   - type in the box and press "Text" to show a message instead
 *
 * Protocol: 1024 bytes, 1 bit per pixel, 8 pixels per byte, LSB = leftmost,
 * rows top to bottom — the same order U8g2's drawXBMP expects.
 */
public class MainActivity extends Activity {

    static final String VERSION = "OLED Sync 1.2 (2026-12-18)";

    private static final int BG = Color.parseColor("#0e1116");
    private static final int CARD = Color.parseColor("#171d25");
    private static final int LINE = Color.parseColor("#26303c");
    private static final int TEXT = Color.parseColor("#eef2f6");
    private static final int MUTED = Color.parseColor("#8d9aa8");
    private static final int ACCENT = Color.parseColor("#8fd0ff");

    private final Handler ui = new Handler(Looper.getMainLooper());

    private EditText hostField;
    private EditText textField;
    private TextView statusView;
    private Pad pad;
    private Button liveButton;

    private boolean eraser = false;
    private boolean live = false;
    private volatile boolean sending = false;
    private volatile boolean alive = true;
    private long lastLive = 0;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(buildUi());
    }

    @Override
    protected void onDestroy() {
        alive = false;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ------------------------------------------------------------- screen

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad0 = dp(16);
        root.setPadding(pad0, dp(22), pad0, pad0);

        TextView title = new TextView(this);
        title.setText("OLED Sync");
        title.setTextColor(TEXT);
        title.setTextSize(24);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("128 \u00d7 64 \u00b7 draw here, show it there");
        sub.setTextColor(MUTED);
        sub.setTextSize(13);
        sub.setPadding(0, dp(3), 0, dp(14));
        root.addView(sub);

        pad = new Pad();
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(pad, padLp);

        // tools
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toolsLp.topMargin = dp(12);

        Button pen = small("Pen", () -> { eraser = false; note("pen", MUTED); });
        Button er = small("Eraser", () -> { eraser = true; note("eraser", MUTED); });
        Button clr = small("Clear", this::clear);
        liveButton = small("Live: off", this::toggleLive);

        tools.addView(pen, weight());
        tools.addView(er, weight());
        tools.addView(clr, weight());
        tools.addView(liveButton, weight());
        root.addView(tools, toolsLp);

        Button send = new Button(this);
        send.setText("Send to OLED");
        send.setTextColor(Color.parseColor("#0b1620"));
        send.setTextSize(16);
        send.setAllCaps(false);
        send.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        send.setBackground(rounded(ACCENT, ACCENT, dp(12)));
        send.setOnClickListener(v -> sendFrame());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        sendLp.topMargin = dp(10);
        root.addView(send, sendLp);

        // text
        LinearLayout textRow = new LinearLayout(this);
        textRow.setOrientation(LinearLayout.HORIZONTAL);
        textRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.topMargin = dp(12);

        textField = new EditText(this);
        textField.setHint("type a message");
        textField.setHintTextColor(MUTED);
        textField.setTextColor(TEXT);
        textField.setTextSize(15);
        textField.setSingleLine(true);
        textField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        textField.setBackground(rounded(CARD, LINE, dp(10)));
        textField.setPadding(dp(12), dp(10), dp(12), dp(10));
        textRow.addView(textField, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button textGo = small("Text", this::sendText);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(dp(84), dp(48));
        goLp.leftMargin = dp(8);
        textRow.addView(textGo, goLp);
        root.addView(textRow, textLp);

        // board address + status
        LinearLayout addrRow = new LinearLayout(this);
        addrRow.setOrientation(LinearLayout.HORIZONTAL);
        addrRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams addrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addrLp.topMargin = dp(12);

        TextView l = new TextView(this);
        l.setText("Board");
        l.setTextColor(MUTED);
        l.setTextSize(13);
        l.setPadding(0, 0, dp(10), 0);
        addrRow.addView(l);

        hostField = new EditText(this);
        hostField.setText("192.168.4.1");
        hostField.setSingleLine(true);
        hostField.setTextColor(TEXT);
        hostField.setTextSize(15);
        hostField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostField.setBackground(rounded(CARD, LINE, dp(10)));
        hostField.setPadding(dp(12), dp(10), dp(12), dp(10));
        addrRow.addView(hostField, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(addrRow, addrLp);

        statusView = new TextView(this);
        statusView.setText("ready");
        statusView.setTextColor(MUTED);
        statusView.setTextSize(12);
        statusView.setPadding(0, dp(10), 0, 0);
        root.addView(statusView);

        TextView stamp = new TextView(this);
        stamp.setText(VERSION);
        stamp.setTextColor(Color.parseColor("#4c5866"));
        stamp.setTextSize(11);
        LinearLayout.LayoutParams stampLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stampLp.topMargin = dp(10);
        root.addView(stamp, stampLp);

        return root;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(6);
        return lp;
    }

    private Button small(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setBackground(rounded(CARD, LINE, dp(10)));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private GradientDrawable rounded(int fill, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // -------------------------------------------------------------- canvas

    /** 128x64 bitmap, shown scaled up, drawn with a finger. */
    private class Pad extends View {
        final Bitmap bmp = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888);
        final Canvas bc = new Canvas(bmp);
        final Paint ink = new Paint();
        final Paint framePaint = new Paint();
        final Rect dst = new Rect();
        float lastX = -1, lastY = -1;

        Pad() {
            super(MainActivity.this);
            ink.setColor(Color.BLACK);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(2.2f);
            ink.setStrokeCap(Paint.Cap.ROUND);
            ink.setAntiAlias(true);
            framePaint.setColor(LINE);
            framePaint.setStyle(Paint.Style.STROKE);
            framePaint.setStrokeWidth(2f);
            bmp.eraseColor(Color.WHITE);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            setMeasuredDimension(w, w / 2);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            dst.set(0, 0, getWidth(), getHeight());
            Paint p = new Paint();
            p.setFilterBitmap(false);                 // keep pixels square
            canvas.drawBitmap(bmp, null, dst, p);
            canvas.drawRect(1, 1, getWidth() - 1, getHeight() - 1, framePaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float sx = 128f / getWidth(), sy = 64f / getHeight();
            float x = e.getX() * sx, y = e.getY() * sy;
            ink.setColor(eraser ? Color.WHITE : Color.BLACK);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = x; lastY = y;
                    bc.drawPoint(x, y, ink);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    bc.drawLine(lastX, lastY, x, y, ink);
                    lastX = x; lastY = y;
                    invalidate();
                    if (live && System.currentTimeMillis() - lastLive > 400) {
                        lastLive = System.currentTimeMillis();
                        sendFrame();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    lastX = -1; lastY = -1;
                    if (live) sendFrame();
                    return true;
            }
            return super.onTouchEvent(e);
        }
    }

    private void clear() {
        pad.bmp.eraseColor(Color.WHITE);
        pad.invalidate();
        note("cleared", MUTED);
        send("/clear");
    }

    private void toggleLive() {
        live = !live;
        liveButton.setText(live ? "Live: on" : "Live: off");
        note(live ? "live: sends as you lift your finger" : "live off", MUTED);
    }

    // ------------------------------------------------------------- network

    private String base() {
        String h = hostField.getText().toString().trim();
        if (h.isEmpty()) return null;
        if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /** 128x64 bitmap -> 1024 bytes, 1 bit per pixel, LSB = leftmost, rows top to bottom. */
    private byte[] toXbm() {
        byte[] out = new byte[1024];
        int[] px = new int[128 * 64];
        pad.bmp.getPixels(px, 0, 128, 0, 0, 128, 64);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 128; x++) {
                int c = px[y * 128 + x];
                int lum = (((c >> 16) & 255) * 30 + ((c >> 8) & 255) * 59 + (c & 255) * 11) / 100;
                if (lum < 128) out[y * 16 + (x >> 3)] |= (byte) (1 << (x & 7));
            }
        }
        return out;
    }

    /**
     * The frame goes as a form field: d=<base64url of the 1024 bytes>.
     * The ESP32 web server parses form bodies reliably; a raw binary body
     * depends on content-type handling that varies between core versions.
     */
    private void sendFrame() {
        if (sending) { note("still sending\u2026", MUTED); return; }
        final String b = base();
        if (b == null) { note("enter the board address", Color.parseColor("#f0a0a0")); return; }
        final byte[] xbm = toXbm();
        final String form = "d=" + Base64.encodeToString(xbm,
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        sending = true;
        note("sending frame\u2026", MUTED);
        new Thread(() -> {
            try {
                byte[] payload = form.getBytes("US-ASCII");
                HttpURLConnection c = (HttpURLConnection) new URL(b + "/frame").openConnection();
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setConnectTimeout(3000);
                c.setReadTimeout(5000);
                c.setFixedLengthStreamingMode(payload.length);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                OutputStream os = c.getOutputStream();
                os.write(payload);
                os.flush();
                os.close();
                int code = c.getResponseCode();
                String reply = "";
                try {
                    java.io.InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
                    if (in != null) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(in));
                        String line;
                        while ((line = r.readLine()) != null) reply += line;
                        r.close();
                    }
                } catch (Exception ignored) { }
                c.disconnect();
                final String msg = reply.trim();
                ui.post(() -> {
                    sending = false;
                    if (code == 200) note("shown on OLED", ACCENT);
                    else note("HTTP " + code + (msg.isEmpty() ? "" : ": " + msg), Color.parseColor("#f0a0a0"));
                });
            } catch (Exception e) {
                ui.post(() -> { sending = false; fail(e); });
            }
        }).start();
    }

    private void sendText() {
        String m = textField.getText().toString().trim();
        if (m.isEmpty()) { note("type something first", MUTED); return; }
        try {
            send("/text?m=" + URLEncoder.encode(m, "UTF-8"));
        } catch (Exception e) {
            note("could not encode the text", Color.parseColor("#f0a0a0"));
        }
    }

    private void send(String path) {
        final String b = base();
        if (b == null) { note("enter the board address", Color.parseColor("#f0a0a0")); return; }
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(b + path).openConnection();
                c.setConnectTimeout(3000);
                c.setReadTimeout(4000);
                int code = c.getResponseCode();
                c.disconnect();
                ui.post(() -> note(code == 200 ? "ok" : "board said HTTP " + code,
                        code == 200 ? ACCENT : Color.parseColor("#f0a0a0")));
            } catch (Exception e) {
                ui.post(() -> fail(e));
            }
        }).start();
    }

    private void fail(Exception e) {
        if (!alive) return;
        if (e instanceof java.net.SocketTimeoutException) note("timed out \u2014 wrong address?", Color.parseColor("#f0a0a0"));
        else if (e instanceof java.net.ConnectException) note("no answer \u2014 is this phone on OLED-Sync Wi-Fi?", Color.parseColor("#f0a0a0"));
        else note(e.getClass().getSimpleName(), Color.parseColor("#f0a0a0"));
    }

    private void note(String text, int colour) {
        statusView.setText(text);
        statusView.setTextColor(colour);
    }
}
