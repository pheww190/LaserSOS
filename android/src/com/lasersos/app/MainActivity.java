package com.lasersos.app;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Laser SOS — remote for the ESP32 "LaserSOS" sketch.
 *
 * Join the board's Wi-Fi hotspot, then press ON, OFF or SOS. The board is at
 * 192.168.4.1 unless you changed it; the address field accepts any host.
 *
 * The board serves JSON only (no web page), and this app polls it slowly and
 * only while the screen is in front: fewer radio wake-ups, less heat.
 *
 * Endpoints used:  GET /on  /off  /sos  /status  ->  {"mode":"…","laser":true|false}
 */
public class MainActivity extends Activity {

    static final String VERSION = "LaserSOS 1.1 (2026-12-17)";

    private static final int BG = Color.parseColor("#0e1116");
    private static final int CARD = Color.parseColor("#171d25");
    private static final int LINE = Color.parseColor("#26303c");
    private static final int TEXT = Color.parseColor("#eef2f6");
    private static final int MUTED = Color.parseColor("#8d9aa8");
    private static final int GREEN = Color.parseColor("#8fe0a8");
    private static final int GREEN_BG = Color.parseColor("#14231a");
    private static final int RED = Color.parseColor("#f0a0a0");
    private static final int RED_BG = Color.parseColor("#231414");
    private static final int AMBER = Color.parseColor("#ffd45e");
    private static final int AMBER_BG = Color.parseColor("#241f10");
    private static final int DOT_OFF = Color.parseColor("#3a4552");
    private static final int DOT_ON = Color.parseColor("#ff3b30");

    private final Handler ui = new Handler(Looper.getMainLooper());

    private EditText hostField;
    private TextView stateView;
    private TextView messageView;
    private View dot;
    private Button sosButton;

    private volatile boolean busy = false;
    private volatile boolean alive = true;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(buildUi());
            }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(pollTask);
        ui.postDelayed(pollTask, 250);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(pollTask);          // no polling while the app is behind
        super.onPause();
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
        int pad = dp(20);
        root.setPadding(pad, dp(28), pad, pad);

        TextView title = new TextView(this);
        title.setText("Laser SOS");
        title.setTextColor(TEXT);
        title.setTextSize(26);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("ESP32 hotspot \u00b7 tap a button");
        sub.setTextColor(MUTED);
        sub.setTextSize(13);
        sub.setPadding(0, dp(4), 0, dp(20));
        root.addView(sub);

        root.addView(button("ON", GREEN, GREEN_BG, () -> send("on")));
        root.addView(button("OFF", RED, RED_BG, () -> send("off")));

        sosButton = button("SOS   . . .  \u2014 \u2014 \u2014  . . .", AMBER, AMBER_BG, () -> send("sos"));
        root.addView(sosButton);

        // status card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(rounded(CARD, LINE, dp(12)));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(20);

        dot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(12), dp(12));
        dotLp.rightMargin = dp(10);
        dot.setBackground(circle(DOT_OFF));
        card.addView(dot, dotLp);

        stateView = new TextView(this);
        stateView.setText("connecting\u2026");
        stateView.setTextColor(TEXT);
        stateView.setTextSize(14);
        card.addView(stateView);
        root.addView(card, cardLp);

        // address row
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(14);

        TextView label = new TextView(this);
        label.setText("Board");
        label.setTextColor(MUTED);
        label.setTextSize(13);
        label.setPadding(0, 0, dp(10), 0);
        row.addView(label);

        hostField = new EditText(this);
        hostField.setText("192.168.4.1");
        hostField.setSingleLine(true);
        hostField.setTextColor(TEXT);
        hostField.setTextSize(15);
        hostField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostField.setBackground(rounded(CARD, LINE, dp(10)));
        hostField.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(hostField, fieldLp);
        root.addView(row, rowLp);

        messageView = new TextView(this);
        messageView.setText(" ");
        messageView.setTextColor(MUTED);
        messageView.setTextSize(12);
        messageView.setPadding(0, dp(10), 0, 0);
        root.addView(messageView);

        TextView stamp = new TextView(this);
        stamp.setText(VERSION);
        stamp.setTextColor(Color.parseColor("#4c5866"));
        stamp.setTextSize(11);
        LinearLayout.LayoutParams stampLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stampLp.topMargin = dp(18);
        root.addView(stamp, stampLp);

        return root;
    }

    private Button button(String text, int fg, int bg, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(fg);
        b.setTextSize(19);
        b.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        b.setAllCaps(false);
        b.setBackground(rounded(bg, LINE, dp(14)));
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(76));
        lp.bottomMargin = dp(12);
        b.setLayoutParams(lp);
        return b;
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

    // ------------------------------------------------------------ network

    private String base() {
        String h = hostField.getText().toString().trim();
        if (h.isEmpty()) return null;
        if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    private void send(String command) {
        final String b = base();
        if (b == null) { note("Enter the board address first.", RED); return; }
        note("sending " + command + "\u2026", MUTED);
        new Thread(() -> {
            try {
                String body = get(b + "/" + command, 3000);
                ui.post(() -> apply(body));
            } catch (Exception e) {
                ui.post(() -> fail(e));
            }
        }).start();
    }

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!alive) return;
            if (!busy) {
                final String b = base();
                if (b != null) {
                    busy = true;
                    new Thread(() -> {
                        try {
                            String body = get(b + "/status", 2500);
                            ui.post(() -> { busy = false; apply(body); note("connected", MUTED); });
                        } catch (Exception e) {
                            ui.post(() -> { busy = false; fail(e); });
                        }
                    }).start();
                }
            }
            ui.postDelayed(this, 2500);
        }
    };

    private String get(String url, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()));
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    private void apply(String json) {
        String mode = "?";
        int i = json.indexOf("\"mode\"");
        if (i >= 0) {
            int q1 = json.indexOf('"', json.indexOf(':', i) + 1);
            int q2 = q1 >= 0 ? json.indexOf('"', q1 + 1) : -1;
            if (q1 >= 0 && q2 > q1) mode = json.substring(q1 + 1, q2);
        }
        boolean on = json.contains("\"laser\":true") || json.contains("\"laser\": true");

        dot.setBackground(circle(on ? DOT_ON : DOT_OFF));
        stateView.setText("Mode " + mode.toUpperCase() + " \u00b7 laser " + (on ? "ON" : "OFF"));
        sosButton.setBackground(rounded("sos".equals(mode) ? Color.parseColor("#3a3115") : AMBER_BG, LINE, dp(14)));
    }

    private void fail(Exception e) {
        dot.setBackground(circle(DOT_OFF));
        stateView.setText("no connection");
        String m = e.getMessage();
        if (e instanceof java.net.SocketTimeoutException) note("timed out \u2014 wrong address?", RED);
        else if (e instanceof java.net.ConnectException) note("no answer \u2014 is this phone on the LaserSOS Wi-Fi?", RED);
        else note(m == null ? e.getClass().getSimpleName() : m, RED);
    }

    private void note(String text, int colour) {
        messageView.setText(text);
        messageView.setTextColor(colour);
    }
}
