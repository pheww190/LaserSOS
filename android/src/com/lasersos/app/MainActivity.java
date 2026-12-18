package com.lasersos.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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

/**
 * OLED Sync — draw or type on the phone, the picture appears on an ESP32's
 * 128x64 OLED.
 *
 * Transport (unchanged): POST /frame with a form field d=<base64url of the
 * 1024-byte framebuffer>. The board also accepts a raw text/plain body.
 */
public class MainActivity extends Activity {

    static final String VERSION = "OLED Sync 1.3 (2026-12-18)";

    private static final int BG = Color.parseColor("#0b0e13");
    private static final int CARD = Color.parseColor("#151b23");
    private static final int CARD_HI = Color.parseColor("#1d2530");
    private static final int LINE = Color.parseColor("#232d39");
    private static final int TEXT = Color.parseColor("#eef2f6");
    private static final int MUTED = Color.parseColor("#7f8b99");
    private static final int ACCENT = Color.parseColor("#8fd0ff");
    private static final int OK = Color.parseColor("#7fe0a3");
    private static final int BAD = Color.parseColor("#ff8b80");

    private final Handler ui = new Handler(Looper.getMainLooper());

    private EditText hostField;
    private EditText textField;
    private TextView statusView;
    private View statusDot;
    private Pad pad;
    private Button penBtn, eraserBtn, liveBtn;

    private boolean eraser = false;
    private boolean live = false;
    private volatile boolean sending = false;
    private volatile boolean alive = true;
    private long lastLive = 0;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(buildUi());
        SharedPreferences p = getSharedPreferences("oled", MODE_PRIVATE);
        String host = p.getString("host", "192.168.4.1");
        if (host != null && !host.isEmpty()) hostField.setText(host);
        toolState();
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
        int m = dp(18);
        root.setPadding(m, dp(26), m, dp(18));

        // header
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(this);
        title.setText("OLED Sync");
        title.setTextColor(TEXT);
        title.setTextSize(26);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        titles.addView(title);

        TextView sub = new TextView(this);
        sub.setText("draw \u00b7 type \u00b7 send to 128\u00d764");
        sub.setTextColor(MUTED);
        sub.setTextSize(12.5f);
        sub.setPadding(0, dp(2), 0, 0);
        titles.addView(sub);

        head.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusDot = new View(this);
        statusDot.setBackground(circle(LINE));
        head.addView(statusDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        root.addView(head);

        // canvas card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(CARD, LINE, dp(16)));
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(18);

        pad = new Pad();
        card.addView(pad);
        root.addView(card, cardLp);

        // tools: pen / eraser on the left, clear and live on the right
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams toolsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toolsLp.topMargin = dp(14);

        penBtn = pill("Pen", () -> { eraser = false; toolState(); });
        eraserBtn = pill("Eraser", () -> { eraser = true; toolState(); });
        Button clearBtn = pill("Clear", this::clear);
        liveBtn = pill("Live", this::toggleLive);

        tools.addView(penBtn, weight(4));
        tools.addView(eraserBtn, weight(4));
        tools.addView(clearBtn, weight(4));
        tools.addView(liveBtn, weight(4));
        root.addView(tools, toolsLp);

        // send
        Button send = new Button(this);
        send.setText("Send to OLED");
        send.setTextColor(Color.parseColor("#08131c"));
        send.setTextSize(17);
        send.setAllCaps(false);
        send.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        send.setBackground(rounded(ACCENT, ACCENT, dp(14)));
        send.setStateListAnimator(null);
        send.setOnClickListener(v -> sendFrame());
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(58));
        sendLp.topMargin = dp(14);
        root.addView(send, sendLp);

        // text row
        LinearLayout textRow = new LinearLayout(this);
        textRow.setOrientation(LinearLayout.HORIZONTAL);
        textRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.topMargin = dp(14);

        textField = new EditText(this);
        textField.setHint("type a message");
        textField.setHintTextColor(MUTED);
        textField.setTextColor(TEXT);
        textField.setTextSize(15);
        textField.setSingleLine(true);
        textField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        textField.setBackground(rounded(CARD, LINE, dp(12)));
        textField.setPadding(dp(14), dp(12), dp(14), dp(12));
        textRow.addView(textField, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button textGo = pill("Text", this::sendText);
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(dp(88), dp(50));
        goLp.leftMargin = dp(10);
        textRow.addView(textGo, goLp);
        root.addView(textRow, textLp);

        // footer: address + status
        LinearLayout addrRow = new LinearLayout(this);
        addrRow.setOrientation(LinearLayout.HORIZONTAL);
        addrRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams addrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addrLp.topMargin = dp(16);

        TextView l = new TextView(this);
        l.setText("Board");
        l.setTextColor(MUTED);
        l.setTextSize(12.5f);
        l.setPadding(0, 0, dp(10), 0);
        addrRow.addView(l);

        hostField = new EditText(this);
        hostField.setSingleLine(true);
        hostField.setTextColor(TEXT);
        hostField.setTextSize(14);
        hostField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostField.setBackground(rounded(CARD, LINE, dp(10)));
        hostField.setPadding(dp(12), dp(9), dp(12), dp(9));
        addrRow.addView(hostField, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(addrRow, addrLp);

        statusView = new TextView(this);
        statusView.setText("ready");
        statusView.setTextColor(MUTED);
        statusView.setTextSize(12);
        statusView.setPadding(0, dp(12), 0, 0);
        root.addView(statusView);

        TextView stamp = new TextView(this);
        stamp.setText(VERSION);
        stamp.setTextColor(Color.parseColor("#3f4a57"));
        stamp.setTextSize(11);
        LinearLayout.LayoutParams stampLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stampLp.topMargin = dp(12);
        root.addView(stamp, stampLp);

        return root;
    }

    private LinearLayout.LayoutParams weight(int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(gap);
        return lp;
    }

    private Button pill(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13.5f);
        b.setAllCaps(false);
        b.setBackground(rounded(CARD, LINE, dp(12)));
        b.setTextColor(TEXT);
        b.setStateListAnimator(null);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    /** Reflects the current pen/eraser/live choice in the pills. */
    private void toolState() {
        style(penBtn, !eraser);
        style(eraserBtn, eraser);
        style(liveBtn, live);
        liveBtn.setText(live ? "Live: on" : "Live");
    }

    private void style(Button b, boolean on) {
        b.setBackground(rounded(on ? CARD_HI : CARD, on ? ACCENT : LINE, dp(12)));
        b.setTextColor(on ? ACCENT : TEXT);
    }

    private GradientDrawable rounded(int fill, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private GradientDrawable circle(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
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
        final Paint grid = new Paint();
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
            grid.setColor(Color.parseColor("#00000000"));
            bmp.eraseColor(Color.WHITE);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            setMeasuredDimension(w, w / 2);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            Paint p = new Paint();
            p.setFilterBitmap(false);                 // keep pixels square
            canvas.drawBitmap(bmp, null,
                    new android.graphics.Rect(0, 0, getWidth(), getHeight()), p);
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
        toolState();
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

    private void rememberHost() {
        try {
            getSharedPreferences("oled", MODE_PRIVATE).edit()
                    .putString("host", hostField.getText().toString().trim()).apply();
        } catch (Exception ignored) { }
    }

    private void sendFrame() {
        if (sending) { note("still sending\u2026", MUTED); return; }
        final String b = base();
        if (b == null) { note("enter the board address", BAD); return; }
        rememberHost();
        final String form = "d=" + Base64.encodeToString(toXbm(),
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
                    if (code == 200) ok("shown on OLED");
                    else fail("HTTP " + code + (msg.isEmpty() ? "" : ": " + msg));
                });
            } catch (Exception e) {
                ui.post(() -> { sending = false; fail(explain(e)); });
            }
        }).start();
    }

    private void sendText() {
        String m = textField.getText().toString().trim();
        if (m.isEmpty()) { note("type something first", MUTED); return; }
        rememberHost();
        try {
            send("/text?m=" + java.net.URLEncoder.encode(m, "UTF-8"));
        } catch (Exception e) {
            fail("could not encode the text");
        }
    }

    private void send(String path) {
        final String b = base();
        if (b == null) { note("enter the board address", BAD); return; }
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(b + path).openConnection();
                c.setConnectTimeout(3000);
                c.setReadTimeout(4000);
                int code = c.getResponseCode();
                c.disconnect();
                ui.post(() -> {
                    if (code == 200) ok("ok");
                    else fail("HTTP " + code);
                });
            } catch (Exception e) {
                ui.post(() -> fail(explain(e)));
            }
        }).start();
    }

    private String explain(Exception e) {
        if (e instanceof java.net.SocketTimeoutException) return "timed out \u2014 wrong address?";
        if (e instanceof java.net.ConnectException) return "no answer \u2014 on OLED-Sync Wi-Fi?";
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    private void ok(String text) {
        if (!alive) return;
        statusDot.setBackground(circle(OK));
        note(text, OK);
    }

    private void fail(String text) {
        if (!alive) return;
        statusDot.setBackground(circle(BAD));
        note(text, BAD);
    }

    private void note(String text, int colour) {
        statusView.setText(text);
        statusView.setTextColor(colour);
    }
}
